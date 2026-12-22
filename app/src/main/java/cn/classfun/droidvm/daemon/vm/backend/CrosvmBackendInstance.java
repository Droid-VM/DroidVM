// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.daemon.vm.backend;

import static android.net.LocalSocketAddress.Namespace.FILESYSTEM;
import static java.nio.charset.StandardCharsets.UTF_8;
import static cn.classfun.droidvm.lib.Constants.DATA_DIR;
import static cn.classfun.droidvm.lib.Constants.PATH_EDK2_FIRMWARE;
import static cn.classfun.droidvm.lib.Constants.PATH_EDK2_VARS;
import static cn.classfun.droidvm.lib.store.enums.Enums.optEnum;
import static cn.classfun.droidvm.lib.store.vm.GpuApi.VULKAN;
import static cn.classfun.droidvm.lib.utils.AssetUtils.getPrebuiltBinaryPath;
import static cn.classfun.droidvm.lib.utils.FileUtils.deleteFile;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.threadSleep;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;

import cn.classfun.droidvm.BuildConfig;
import cn.classfun.droidvm.daemon.console.FDPipeConsoleStream;
import cn.classfun.droidvm.daemon.console.InputConsoleStream;
import cn.classfun.droidvm.daemon.console.SimpleConsoleStream;
import cn.classfun.droidvm.daemon.display.DaemonSystemContext;
import cn.classfun.droidvm.daemon.gnss.GnssHub;
import cn.classfun.droidvm.daemon.gnss.GnssPort;
import cn.classfun.droidvm.daemon.input.HostVibrator;
import cn.classfun.droidvm.daemon.server.ServerContext;
import cn.classfun.droidvm.daemon.vm.BootPlan;
import cn.classfun.droidvm.daemon.vm.SerialPipe;
import cn.classfun.droidvm.daemon.vm.UsbAcmPool;
import cn.classfun.droidvm.daemon.vm.VMBackendInstance;
import cn.classfun.droidvm.daemon.vm.VMStartResult;
import cn.classfun.droidvm.daemon.audio.HostAudioTable;
import cn.classfun.droidvm.lib.data.HostAudioDevices;
import cn.classfun.droidvm.lib.natives.NativeProcess;
import cn.classfun.droidvm.lib.utils.RunUtils;
import cn.classfun.droidvm.lib.store.base.DataItem;
import cn.classfun.droidvm.lib.store.disk.DiskBus;
import cn.classfun.droidvm.lib.store.vm.CpuPlacementPlan;
import cn.classfun.droidvm.lib.store.vm.DisplayExporter;
import cn.classfun.droidvm.lib.store.vm.DisplayTransportCap;
import cn.classfun.droidvm.lib.store.vm.Gnss;
import cn.classfun.droidvm.lib.store.vm.GpuApi;
import cn.classfun.droidvm.lib.store.vm.GpuMode;
import cn.classfun.droidvm.lib.store.vm.GuestPoolSizing;
import cn.classfun.droidvm.lib.store.vm.GpuBackend;
import cn.classfun.droidvm.lib.store.vm.GpuBlitProvider;
import cn.classfun.droidvm.lib.store.vm.LendMthpMode;
import cn.classfun.droidvm.lib.store.vm.MotionSensors;
import cn.classfun.droidvm.lib.store.vm.NativeDisplay;
import cn.classfun.droidvm.lib.store.vm.PeripheralType;
import cn.classfun.droidvm.lib.store.vm.SerialBackend;
import cn.classfun.droidvm.lib.store.vm.SerialHardware;
import cn.classfun.droidvm.lib.store.vm.VMSerialConfig;
import cn.classfun.droidvm.lib.store.vm.SoundMode;
import cn.classfun.droidvm.lib.store.vm.ProtectedVM;
import cn.classfun.droidvm.lib.store.vm.SharedDirCache;
import cn.classfun.droidvm.lib.store.vm.SharedDirType;
import cn.classfun.droidvm.lib.store.vm.VMBackend;
import cn.classfun.droidvm.lib.store.vm.VMConfig;
import cn.classfun.droidvm.lib.store.vm.VirtioTransport;
import cn.classfun.droidvm.lib.store.vm.VMHypervisor;
import cn.classfun.droidvm.lib.store.vm.VMPeripheralConfig;
import cn.classfun.droidvm.lib.store.vm.VMScreenConfig;
import cn.classfun.droidvm.lib.store.vm.VMXhciConfig;
import cn.classfun.droidvm.lib.store.vm.VmmLogLevel;
import cn.classfun.droidvm.lib.store.vm.VpuConfig;
import cn.classfun.droidvm.lib.store.vm.VpuDecoderBackend;
import cn.classfun.droidvm.lib.store.vm.VpuEncoderBackend;

@SuppressWarnings("FieldCanBeLocal")
public final class CrosvmBackendInstance extends VMBackendInstance {
    private static final String TAG = "CrosvmBackendInstance";
    private static final String RUN_PATH = pathJoin(DATA_DIR, "run");
    private String controlSocketPath = null;
    /** Set by prepareGpuCgroup() once the cpuset exists and holds cores; else null. */
    private String gpuCgroupPath = null;
    /** Owns the per-VM native-display input sockets (crosvm-facing + UI-facing); see start(). */
    private final NativeDisplayInputBridge inputBridge = new NativeDisplayInputBridge();
    private final InputConsoleStream stdoutStream;
    private final InputConsoleStream stderrStream;
    private final SimpleConsoleStream stdioStream;

    /**
     * One configured serial port resolved for a run: its config plus whatever host resource
     * backs it this time. The daemon owns every resource here; the UI only ever sees the
     * config and the console stream. The pty backend holds nothing -- that is crosvm's own
     * serial type.
     */
    private static final class ResolvedSerial {
        final VMSerialConfig port;
        SerialPipe pipe;   // APP_CONSOLE
        String acmDevPath; // USB_ACM: pool member's ttyGSn that crosvm opens

        ResolvedSerial(@NonNull VMSerialConfig port) {
            this.port = port;
        }
    }

    private final List<ResolvedSerial> resolvedSerials = new ArrayList<>();
    /**
     * The VM's GNSS receiver for this run, or null: one more virtio-console port beside the
     * configured ones, named so the guest can tell it apart (Gnss). Opened and closed with them.
     */
    private GnssPort gnssPort;
    /** Console streams for APP_CONSOLE ports, keyed by stream name; registered once. */
    private final Map<String, FDPipeConsoleStream> serialStreams = new LinkedHashMap<>();

    public CrosvmBackendInstance(
        @NonNull ServerContext context,
        @NonNull VMConfig config
    ) {
        super(context, config);
        stdoutStream = new InputConsoleStream(config, "stdout", null);
        stderrStream = new InputConsoleStream(config, "stderr", null);
        stdioStream = new SimpleConsoleStream(config, "stdio");
        addStream(stdoutStream);
        addStream(stderrStream);
        addStream(stdioStream);
        // One text console per app-console serial port. Registered here, like the old fixed
        // "uart" stream, so the stream list is stable across VM restarts.
        VMSerialConfig.ensureDefaults(config.item);
        for (var port : VMSerialConfig.listOf(config.item)) {
            if (port.getBackend() != SerialBackend.APP_CONSOLE) continue;
            var name = port.getStreamName();
            if (serialStreams.containsKey(name)) continue;
            var stream = new FDPipeConsoleStream(config, name, -1, -1);
            serialStreams.put(name, stream);
            addStream(stream);
        }
    }

    @NonNull
    @Override
    public VMStartResult start() {
        var result = new VMStartResult();
        if (!new File(RUN_PATH).mkdirs())
            Log.w(TAG, fmt("Failed to create run directory: %s", RUN_PATH));
        try {
            resolveSerialPorts();
        } catch (IOException e) {
            // A refused serial slot fails the whole start; the reason lands on the stdio
            // console where every other boot failure already goes.
            Log.e(TAG, "Serial setup refused", e);
            stdioStream.appendBuffer(fmt("serial setup failed: %s\n", e.getMessage()));
            closeSerialPorts();
            return result;
        }
        controlSocketPath = pathJoin(RUN_PATH, fmt("%s.sock", config.getName()));
        deleteFile(controlSocketPath);
        Log.i(TAG, fmt("Control socket path: %s", controlSocketPath));
        // Native display: crosvm's --input <kind>[path=...] connects to a unix socket whose inode
        // must already exist (crosvm is the *client*), and the display-page entry only appears after
        // the VM is up - so the daemon is the only process that can both bind the socket before
        // crosvm starts and stay alive to feed it. We pre-bind + accept here; the UI forwards evdev
        // to us via the vm_input IPC command (see InputHandler). Server fds released on cleanup().
        // Single source of truth: isInputBridgeNeeded() gates both this pre-bind and the --input
        // args in buildCommand(), and touchscreenScreens()/nativeInputScreens() decide which
        // screens get which per-screen device in both places, so the sockets and devices never
        // diverge. The two lists differ: a VNC-exported screen's tablet and keyboard are crosvm's,
        // not ours.
        if (isInputBridgeNeeded()) {
            // What the guest says back about its keyboard -- the caps/num lamps -- goes to the
            // grab manager: it is what lights the lamp on the physical keyboard and what a
            // console shows. Set before the sockets are bound, because the reader that carries it
            // starts with crosvm's first connection.
            // The vibrator's say is the rumble it wants, and the trackpad's the haptic feedback a
            // guest's driver plays on it; the phone's motor plays both.
            inputBridge.setStatusListener((screenId, channel, records) -> {
                if (channel == NativeDisplay.VIBRATOR)
                    HostVibrator.get().onGuestStatus(config.getId().toString(), records);
                else if (channel == NativeDisplay.TRACKPAD)
                    HostVibrator.get().onTrackpadStatus(config.getId().toString(), records);
                else
                    context.getKeyboard().onGuestStatus(
                        config.getId().toString(), screenId, records);
            });
            try {
                if (!inputBridge.startListening(config.getId().toString(),
                    touchscreenScreens(), nativeInputScreens(),
                    MotionSensors.enabled(config.item), hasVibrator())) {
                    Log.e(TAG, "Display input sockets unavailable; crosvm will likely fail");
                }
            } catch (IllegalArgumentException e) {
                // A socket path too long for sun_path. crosvm would refuse the command line and
                // our own bind() would truncate it in silence, so there is no half-working start
                // to attempt: fail here, with the path and its length on the console the user is
                // already looking at, the way a refused serial slot does.
                Log.e(TAG, "Display input socket path refused", e);
                stdioStream.appendBuffer(fmt("display input setup failed: %s\n", e.getMessage()));
                inputBridge.release();
                closeSerialPorts();
                controlSocketPath = null;
                return result;
            }
        }
        // Must happen before buildCommand(): crosvm opens <cgroup>/tasks and never
        // creates the directory, and buildCommand() only passes the flag if this worked.
        prepareGpuCgroup();
        var args = buildCommand();
        Log.i(TAG, fmt("Executing: %s", String.join(" ", args)));
        try {
            var builder = new NativeProcess.Builder(args.toArray(new String[0]));
            prepareProcess(builder);
            applyGfxstreamEnv(builder);
            applyUdmabufLimit();
            applyDisplayBlitEnv(builder);
            applyGpuRtPrioEnv(builder);
            for (var rs : resolvedSerials) {
                if (rs.pipe != null) {
                    builder.preserveFd(rs.pipe.getOutputRemoteFd());
                    builder.preserveFd(rs.pipe.getInputRemoteFd());
                }
            }
            if (gnssPort != null) builder.preserveFd(gnssPort.getReadFd());
            var process = builder.start();
            for (var rs : resolvedSerials)
                if (rs.pipe != null) rs.pipe.closeRemoteFd();
            if (gnssPort != null) {
                gnssPort.closeReadFd();
                GnssHub.get().register(gnssPort);
            }
            result.setProcess(process);
            stdoutStream.setInputStream(process.getInputStream());
            stderrStream.setInputStream(process.getErrorStream());
        } catch (IOException e) {
            Log.e(TAG, "Failed to start crosvm process", e);
            closeSerialPorts();
            controlSocketPath = null;
            inputBridge.release();
            return result;
        }
        return result;
    }

    /**
     * Turns the config's serial list into live host resources for this run: a daemon pipe pair
     * per app-console port. A port whose pipes cannot be opened degrades to a sink in
     * buildSerialCommand rather than failing the start.
     */
    private void resolveSerialPorts() throws IOException {
        closeSerialPorts();
        openGnssPort();
        for (var port : VMSerialConfig.listOf(config.item)) {
            var rs = new ResolvedSerial(port);
            var backend = port.getBackend();
            if (backend == SerialBackend.APP_CONSOLE) {
                var stream = serialStreams.get(port.getStreamName());
                if (stream != null) {
                    try {
                        var pipe = new SerialPipe(stream, port.getStreamName());
                        if (pipe.isReady()) {
                            rs.pipe = pipe;
                        } else {
                            Log.w(TAG, fmt("Serial pipe %s not ready, discarding",
                                port.getStreamName()));
                            pipe.close();
                        }
                    } catch (Exception e) {
                        Log.w(TAG, fmt("Failed to create serial pipe %s",
                            port.getStreamName()), e);
                    }
                }
            } else if (backend == SerialBackend.USB_ACM) {
                // Attaches the configured slot of the daemon-wide ACM pool; only the pool's
                // first-time build rebinds USB. A busy or out-of-range slot aborts the start
                // (SlotUnavailableException propagates): a VM silently landing on another
                // host COM port -- or stealing one -- is worse than not booting. Only a
                // broken gadget degrades to a sink.
                try {
                    rs.acmDevPath = UsbAcmPool.acquire(port.getUsbSlot(),
                        acmOwnerToken(port), context.appConfig);
                } catch (UsbAcmPool.SlotUnavailableException e) {
                    throw e;
                } catch (IOException e) {
                    Log.w(TAG, fmt("USB ACM for %s unavailable; port degrades to sink",
                        port.getStreamName()), e);
                }
            }
            resolvedSerials.add(rs);
        }
    }

    @NonNull
    private String acmOwnerToken(@NonNull VMSerialConfig port) {
        return fmt("%s/%s", config.getId(), port.getStreamName());
    }

    private void closeSerialPorts() {
        for (var rs : resolvedSerials) {
            if (rs.pipe != null) rs.pipe.close();
            if (rs.acmDevPath != null) UsbAcmPool.release(acmOwnerToken(rs.port));
        }
        resolvedSerials.clear();
        if (gnssPort != null) {
            GnssHub.get().unregister(gnssPort);
            gnssPort.close();
            gnssPort = null;
        }
    }

    /**
     * Opens the GNSS port when the VM has a VirtIO GNSS row. AUTO is resolved here, against this
     * phone, so a VM moved to a phone without a receiver reports its location instead. A port
     * that cannot be opened leaves the VM without a receiver rather than failing the start: the
     * guest sees no port, which is what a VM without the row sees too.
     */
    private void openGnssPort() {
        var row = Gnss.rowOf(config.item);
        if (row == null || !PeripheralType.VIRTIO_GNSS.isAttachedTo(config.item)) return;
        var source = row.getGnssSource().resolve(
            Gnss.hostHasReceiver(DaemonSystemContext.get()));
        try {
            gnssPort = new GnssPort(config.getName(), source, row.getGnssMarkSimulated());
            Log.i(TAG, fmt("GNSS receiver from the phone's %s", source));
        } catch (IOException e) {
            Log.w(TAG, "GNSS port could not be opened; the VM starts without it", e);
        }
    }

    /** A virtio-console number no configured port uses (crosvm keys serials by type and number). */
    private int freeVirtioConsoleNum() {
        int max = 0;
        for (var rs : resolvedSerials)
            if (rs.port.getHardware() == SerialHardware.VIRTIO_CONSOLE)
                max = Math.max(max, rs.port.getNum());
        return max + 1;
    }

    /**
     * Adds one {@code key=value} to the VM's single {@code --pre-alloc} argument.
     *
     * <p>There is one such argument for the whole VM whatever it asks for: crosvm declares
     * {@code --pre-alloc} as a single value rather than a repeatable one, so a second one would
     * replace the first instead of adding to it, and every pool a route did not build would
     * silently vanish. Hence the leading-comma discipline here rather than at each call site.</p>
     */
    static void appendPreAllocKey(@NonNull StringBuilder preAlloc, @NonNull String kv) {
        if (preAlloc.length() > 0) preAlloc.append(',');
        preAlloc.append(kv);
    }

    /**
     * Appends the virtio-media pools, when this VM asked for video acceleration.
     *
     * <p>Two pools, and the direction of the data decides which one a buffer comes from. What the
     * host produces -- camera frames, decoded frames -- is allocated by the host out of
     * {@code media_host} and mapped by the guest at the pool's base. What the guest produces --
     * the bitstream to decode, the frames to encode -- is allocated by the guest driver out of
     * {@code media_guest}, and exists only where the host cannot otherwise read guest memory;
     * everywhere else the driver's ordinary allocation is already reachable and a pool would
     * replace a working path with a bounded one. {@link VpuConfig#guestPoolMbFor} holds that
     * rule, shared with the huge-page preflight so the reserve is budgeted for exactly what is
     * passed here.</p>
     *
     * <p>Unlike the three renderer pools this one does not need a GPU device: a VM whose only
     * accelerator is the video unit is a real configuration and has to get its pools. Only called
     * under Gunyah -- the pools are a Gunyah memory-lending construct, and on KVM the device
     * falls back to its own memfds behind a PCI shm BAR. See {@code plans/VPU_DESIGN.md}
     * sections 2.2, 2.3 and 8.</p>
     *
     * <p>Both pools come from the switch and from nothing else. A media device does not buy one
     * for itself: on Gunyah crosvm refuses to create a virtio-media device with no
     * {@code media_host} pool (VPU_DESIGN.md 3.3), so rather than let a peripheral row conjure
     * memory the user never asked for, the device depends on the switch instead -- a camera row
     * on a VM with video acceleration off is skipped, and this VM is passed nothing media-related
     * at all. {@link VpuConfig#hostPoolMbFor} holds the size rule, including the one case where
     * a stored zero cannot be honoured.</p>
     */
    // Package-private, not private, so CrosvmMediaPoolTest can assert the exact fragment this
    // produces per protection mode without standing up a VM.
    static void appendMediaPoolOptions(
        @NonNull StringBuilder preAlloc,
        @NonNull DataItem item,
        @Nullable ProtectedVM pvm
    ) {
        long mediaHost = VpuConfig.hostPoolMbFor(item);
        if (mediaHost > 0) {
            if (VpuConfig.hostPoolIsDefaulted(item))
                Log.w(TAG, fmt("video acceleration is on with a stored host pool size of %d: "
                    + "using media-host-mb=%d instead, which crosvm requires before it will "
                    + "create a virtio-media device on gunyah",
                    VpuConfig.getHostPoolMb(item), mediaHost));
            appendPreAllocKey(preAlloc, fmt("media-host-mb=%d", mediaHost));
        }
        // The guest pool is the opposite direction of data (what the guest produces for the host
        // to read), so it exists only where the host cannot otherwise reach guest memory --
        // hence the protection mode in the rule and not just the switch.
        long mediaGuest = VpuConfig.guestPoolMbFor(item, pvm);
        if (mediaGuest > 0)
            appendPreAllocKey(preAlloc, fmt("media-guest-mb=%d", mediaGuest));
    }

    /**
     * Appends the guest-owned VRAM pool settings. Older configs only have the total pool size;
     * their defaults keep the whole pool preallocated and leave dynamic grants disabled. The
     * editor writes exactly those values (prealloc = pool, step 0, no grants) whenever its
     * dynamic-vram switch is off over a guest pool, so a non-zero step here means the user
     * asked for runtime growth. Only called under Gunyah.
     */
    private static void appendGuestPoolOptions(
        @NonNull StringBuilder preAlloc,
        @NonNull DataItem item,
        long guestPool
    ) {
        if (guestPool <= 0) return;
        long step = item.optLong("gpu_guest_step_mb", 0);
        appendPreAllocKey(preAlloc, fmt("gpu-guest-mb=%d", guestPool));
        preAlloc.append(fmt(",gpu-guest-prealloc-mb=%d",
            item.optLong("gpu_guest_prealloc_mb", guestPool)));
        preAlloc.append(fmt(",gpu-guest-step-mb=%d", step));
        preAlloc.append(fmt(",gpu-guest-max-grants=%d",
            item.optLong("gpu_guest_max_grants", 0)));
    }

    @NonNull
    private List<String> buildCommand() {
        var item = config.item;
        var args = new ArrayList<String>();
        prepareStraceArguments(args);
        args.add(getPrebuiltBinaryPath("crosvm"));
        // Top-level flag (must precede `run`): makes crosvm surface CommandStatus
        // exit codes (see CrosvmExit) so runVM() can tell reset/crash/panic apart.
        args.add("--extended-status");
        appendLogLevel(args, item);
        args.add("run");
        args.add("--name");
        args.add(config.getName());
        args.add("--mem");
        args.add(String.valueOf(Math.max(item.optLong("memory_mb", 512), 64)));
        args.add("--cpus");
        args.add(String.valueOf(Math.max(item.optLong("cpu_count", 1), 1)));
        buildCpuPlacementCommand(args);
        var hyp = item.optString("hypervisor", "auto");
        var hypervisor = VMHypervisor.valueOf(hyp.toUpperCase());
        hypervisor = VMHypervisor.resolveConfigured(VMBackend.CROSVM, hypervisor);
        if (hypervisor == null) throw new RuntimeException("No supported hypervisor found for CROSVM backend");
        // Resolved before the pool block, not after it: whether a media_guest pool is built at
        // all is a question about the protection mode (VPU_DESIGN.md 2.3), and the block that
        // decides it runs inside the switch below. The stored value wins either way; only its
        // default follows the hypervisor, because Gunyah is the one that protects a VM by
        // default and the others have no such mode to fall into.
        var defProtectedMode = hypervisor == VMHypervisor.GUNYAH
            ? ProtectedVM.PROTECTED_WITHOUT_FIRMWARE
            : ProtectedVM.PROTECTED_NORMAL;
        var configuredProtection = optEnum(item, "protected_vm", defProtectedMode);
        var protectedVm = ProtectedVM.resolveFor(configuredProtection, VMBackend.CROSVM, hypervisor);
        if (protectedVm != configuredProtection) {
            Log.w(TAG, fmt("Pseudo-unprotected requires Gunyah; using normal mode for %s", hypervisor));
        }
        args.add("--hypervisor");
        switch (hypervisor) {
            case KVM:
                args.add("kvm");
                break;
            case GUNYAH: {
                boolean hasGpu = VMScreenConfig.hasGpuDevice(item);
                boolean gfxstreamGpu = hasGpu
                    && optEnum(item, "gpu_backend", GpuBackend.NONE) == GpuBackend.GPU_GFXSTREAM;
                boolean drm2kgslGpu = hasGpu
                    && optEnum(item, "gpu_backend", GpuBackend.NONE) == GpuBackend.GPU_VIRGLRENDERER
                    && effectiveGpuMode(item) == GpuMode.NATIVE;
                boolean venusGpu = hasGpu
                    && optEnum(item, "gpu_backend", GpuBackend.NONE) == GpuBackend.GPU_VIRGLRENDERER
                    && effectiveGpuMode(item) == GpuMode.VULKAN;
                // Dynamic mappings keep the normal RegisterMemory interface. The Gunyah backend
                // transparently supplies the protected-VM SHARE/accept transport.
                args.add("gunyah");
                // The guest-alloc pool buys the host access to buffers the guest allocated, which
                // in an ordinary protected VM it does not otherwise have. When the host can
                // already reach the guest's RAM -- an unprotected VM, or a pseudo-unprotected one
                // whose window is shared back before the payload runs -- the pool is memory taken
                // from the guest to solve a problem that is not happening, and virtio-gpu with no
                // pool node to find allocates from system RAM instead, which the host can read
                // for the same reason. The editor hides the field in those modes; a config from
                // the daemon API, or one saved before switching mode, still arrives with a size
                // in it, so it is zeroed here rather than trusted.
                // GuestPoolSizing holds that rule, shared with the huge-page preflight so the
                // reserve is budgeted for exactly what is passed here.
                long guestPool = GuestPoolSizing.bootGuestPoolMb(item);
                // One --pre-alloc for the whole VM. It is a single-valued option on the crosvm
                // side, so every contributor -- whichever renderer route this VM takes, plus the
                // video pools, which belong to no route and can be the only thing here -- appends
                // to the same string and it is passed once at the end. See appendPreAllocKey.
                var preAlloc = new StringBuilder();
                // Pre-allocate the gfxstream host-visible pools (host arena + optional guest-alloc
                // pool). Only meaningful for gfxstream on Gunyah.
                if (gfxstreamGpu) {
                    boolean udmabuf = item.optBoolean("gpu_udmabuf", true);
                    long hostPool = item.optLong("gpu_host_pool_mb", 0);
                    if (hostPool > 0 || udmabuf) {
                        appendPreAllocKey(preAlloc, fmt("gfx-host-mb=%d", hostPool));
                        if (udmabuf)
                            appendGuestPoolOptions(preAlloc, item, guestPool);
                    }
                }
                // DRM native context. Two pools, and they hold different things:
                //   drm-host-mb  the host arena, now only the per-context msm shmem rings, so
                //                single-digit MB rather than the gigabyte the BOs used to need.
                //   gpu-guest-mb the guest's drm_buddy pool, where every BO comes from. Same
                //                region and flag as the gfxstream guest pool -- the guest driver
                //                keeps one allocator and cannot tell the renderers apart.
                // The guest pool needs udmabuf=true as well; that is what gates
                // VIRTIO_GPU_F_CREATE_GUEST_HANDLE, and without it guest mesa silently keeps a
                // host-allocating path this host no longer implements.
                if (drm2kgslGpu) {
                    long drmHostPool = item.optLong("gpu_drm2kgsl_pool_mb", 0);
                    if (drmHostPool > 0)
                        appendPreAllocKey(preAlloc, fmt("drm-host-mb=%d", drmHostPool));
                    appendGuestPoolOptions(preAlloc, item, guestPool);
                }
                // Venus host pool: the venus command-stream transport shmems (per-instance ring +
                // CS/reply chunks) live here (venus-host-mb -> VenusPool). vkr sub-allocates every
                // blob_id==0 shmem from this pre-shared region and the guest maps pool_base+offset
                // with no runtime SHARE. venus's real VkDeviceMemory is separately guest-alloc and
                // comes from the shared guest pool (gpu-guest-mb) -- the same region/flag drm2kgsl
                // and gfxstream guest-alloc use; the guest driver keeps one allocator and cannot
                // tell the renderers apart. Default sized for the KDE+vkmark transport peak (cs
                // pool alone is >=8M/instance): too small forces a per-blob memfd fallback ->
                // runtime SHARE, which SoC-resets the fragile sm8650 (8gen3) RM.
                if (venusGpu) {
                    long venusHostPool = item.optLong("gpu_venus_pool_mb", 256);
                    if (venusHostPool > 0)
                        appendPreAllocKey(preAlloc, fmt("venus-host-mb=%d", venusHostPool));
                    appendGuestPoolOptions(preAlloc, item, guestPool);
                }
                // Not gated on a GPU: a VM whose only accelerator is the video unit gets its
                // pools and nothing else.
                appendMediaPoolOptions(preAlloc, item, protectedVm);
                if (preAlloc.length() > 0) {
                    args.add("--pre-alloc");
                    args.add(preAlloc.toString());
                }
                break;
            }
            case GENIEZONE:
                args.add("geniezone");
                break;
            default:throw new IllegalArgumentException(fmt("Unsupported hypervisor: %s", hypervisor));
        }
        switch (protectedVm) {
            case PROTECTED_PROTECTED:
                args.add("--protected-vm");
                break;
            case PROTECTED_WITHOUT_FIRMWARE:
                args.add("--protected-vm-without-firmware");
                break;
            case PSEUDO_UNPROTECTED:
                args.add("--protected-vm-pseudo-unprotected");
                break;
            default:
                break;
        }
        if (!item.optBoolean("balloon", false))
            args.add("--no-balloon");
        if (!item.optBoolean("pmu", false))
            args.add("--no-pmu");
        if (!item.optBoolean("rng", false))
            args.add("--no-rng");
        if (!item.optBoolean("smt", false))
            args.add("--no-smt");
        // crosvm emulates one xHCI with 8 USB2 and 8 USB3 root ports and takes no argument about
        // it, so the only thing the config can decide here is whether the controller exists at
        // all. The rest of what a controller entry says is reported as ignored, in
        // buildPeripheralCommand.
        if (!VMXhciConfig.isEnabled(item))
            args.add("--no-usb");
        // The keyboards and mice below stay --input devices on this command line, fed through the
        // same sockets; the switch makes crosvm mux them, and what its VNC servers inject, into
        // one USB device instead of giving the guest a virtio device for each.
        if (VMXhciConfig.usesUsbInput(item))
            args.add("--usb-input");
        if (!item.optBoolean("sandbox", false))
            args.add("--disable-sandbox");
        if (item.optBoolean("hugepages", true))
            args.add("--hugepages");
        switch (LendMthpMode.fromItem(item)) {
            case SINGLE:
                args.add("--prepare-lend-mthp-mode");
                args.add("single");
                break;
            case CHUNKED:
                args.add("--prepare-lend-mthp-mode");
                args.add("chunked");
                break;
            default:
                break;
        }
        var swiotlbMb = item.optLong("swiotlb_mb", 0);
        // A pseudo-unprotected VM has nothing to bounce through -- its RAM is shared to it, so the
        // host can already reach every buffer the guest hands a device. A pool here would do only
        // harm: it puts a restricted-dma-pool node in the tree of a guest that was never built to
        // honour one, which is the exact thing this mode exists to avoid. Ignore the stored value
        // rather than asking everyone who switches to this mode to zero it by hand.
        if (protectedVm == ProtectedVM.PSEUDO_UNPROTECTED)
            swiotlbMb = 0;
        if (swiotlbMb > 0) {
            args.add("--swiotlb");
            args.add(String.valueOf(swiotlbMb));
        }
        var boot = BootPlan.of(config);
        if (!boot.initrd.isEmpty()) {
            args.add("--initrd");
            args.add(boot.initrd);
        }
        if (!boot.cmdline.isEmpty()) {
            args.add("--params");
            args.add(boot.cmdline);
        }
        if (controlSocketPath != null) {
            args.add("--socket");
            args.add(controlSocketPath);
        }
        // Real host CPU name for the guest: crosvm forwards it via FDT /chosen and EDK2 publishes
        // it as SMBIOS Type 4 processor version, so UEFI guests (Windows) show e.g.
        // "Qualcomm Snapdragon 8 Elite" instead of the firmware default "Gunyah vCPU".
        var socName = HostSocName.get();
        if (socName != null) {
            args.add("--smbios");
            args.add(fmt("processor-version=%s", socName));
        }
        buildDiskCommand(args);
        buildNetCommand(args);
        buildSharedDirCommand(args);
        buildGpuCommand(args);
        buildScreenExportersCommand(args);
        // The evdev --input devices ride along whenever any app display path is active: the native
        // display routes everything through them; the VNC display routes its MOUSE (relative) and
        // TOUCH (multi-touch) modes here while the tablet pointer + keyboard stay on RFB.
        if (isInputBridgeNeeded()) {
            buildInputDevicesCommand(args);
        }
        buildMotionSensorCommand(args);
        buildVibratorCommand(args);
        if (isInputBridgeNeeded()) {
            buildPenDevicesCommand(args);
            buildTrackpadCommand(args);
        }
        buildVirtioTransportCommand(args);
        buildPeripheralCommand(args);
        // After the peripheral rows, not before: those rows are the user's own list and the guest
        // numbers /dev/videoN in the order the devices appear here, so putting the codecs last
        // means a VM that gains a codec device on this build keeps the camera node numbers a guest
        // configuration may already name. The codecs move instead, and they are appended to
        // VpuConfig.CODEC_KINDS in turn so each one that arrives leaves the earlier ones put.
        buildCodecCommand(args, hypervisor);
        buildSerialCommand(args);
        appendMbiOptions(args, item, hypervisor,
            boot.uefi ? (boot.firmware.isEmpty() ? PATH_EDK2_FIRMWARE : boot.firmware) : null);
        item.opt("extra_options", DataItem.newArray())
            .forEach(arg -> args.add(arg.getValue().asString()));
        if (boot.uefi) {
            args.add(boot.firmware.isEmpty() ? PATH_EDK2_FIRMWARE : boot.firmware);
            if (boot.varsEnabled) {
                var vars = boot.vars.isEmpty() ? PATH_EDK2_VARS : boot.vars;
                args.add("--pflash");
                args.add(fmt("path=%s,block_size=%d", vars, pflashBlockSize(vars)));
            }
        } else if (!boot.kernel.isEmpty()) {
            args.add(boot.kernel);
        }
        return args;
    }

    private static long pflashBlockSize(@NonNull String path) {
        long size = new File(path).length();
        for (long blockSize : new long[]{262144, 65536, 4096})
            if (size > 0 && size % blockSize == 0) return blockSize;
        return 262144;
    }

    /**
     * Creates and configures the gpuworker cpuset cgroup before crosvm starts.
     * crosvm opens {@code <path>/tasks} without creating the directory; the cpuset
     * requires non-empty {@code cpus}/{@code mems} before threads can join it.
     *
     * <p>Soft-fail: any error is logged and {@link #gpuCgroupPath} stays null so
     * {@link #buildCpuPlacementCommand} simply omits the flag. Better to run
     * without GPU thread isolation than to refuse to start the VM.
     */
    private void prepareGpuCgroup() {
        gpuCgroupPath = null;
        var item = config.item;
        // The switch and the device both: the threads this cpuset exists to hold are the
        // virtio-gpu device's workers, so with no device there is nobody to put in it.
        if (!CpuPlacementPlan.wantsGpuCgroup(item)) return;
        var path = item.optString(CpuPlacementPlan.KEY_GPU_CGROUP_PATH,
            CpuPlacementPlan.DEFAULT_GPU_CGROUP_PATH).trim();
        var cpus = item.optString(CpuPlacementPlan.KEY_GPU_CGROUP_CPUS, "").trim();
        if (path.isEmpty() || !path.startsWith("/")) {
            Log.w(TAG, fmt("gpu-cgroup-path is not an absolute path: '%s'; skipping", path));
            return;
        }
        if (cpus.isEmpty()) {
            Log.w(TAG, "gpu_cgroup_cpus is empty; cannot set up cpuset, skipping");
            return;
        }
        // Parent dir for inheriting cpuset.mems (single NUMA node = "0" on all
        // Android devices, but copy the parent rather than hard-coding it).
        var parent = new java.io.File(path).getParent();
        if (parent == null) parent = "/dev/cpuset";
        var ep = RunUtils.escapedString(path);
        var ec = RunUtils.escapedString(cpus);
        var eq = RunUtils.escapedString(parent);
        // Shell.cmd feeds the whole string to the persistent root shell; newlines work.
        // The three paths go in as shell variables, so the body below stays a plain
        // literal instead of interleaving quoting with concatenation.
        var script = fmt(
            "p=%s\n" +
            "c=%s\n" +
            "q=%s\n" +
            "mkdir -p \"$p\" || exit 1\n" +
            // mems first: some kernels validate cpus against a non-empty mems
            "for n in mems cpuset.mems; do\n" +
            "  if [ -e \"$p/$n\" ] && [ ! -s \"$p/$n\" ]; then\n" +
            "    v=$(cat \"$q/$n\" 2>/dev/null); [ -n \"$v\" ] || v=0\n" +
            "    echo \"$v\" > \"$p/$n\"\n" +
            "  fi\n" +
            "done\n" +
            // cpuset v1 (noprefix) uses 'cpus'; v2 uses 'cpuset.cpus' -- try both
            "for n in cpus cpuset.cpus; do\n" +
            "  if [ -e \"$p/$n\" ]; then echo \"$c\" > \"$p/$n\"; fi\n" +
            "done\n" +
            // Last line output verifies the write; also becomes the script exit code
            "cat \"$p/cpus\" 2>/dev/null || cat \"$p/cpuset.cpus\" 2>/dev/null",
            ep, ec, eq);
        var result = RunUtils.run(script);
        if (!result.isSuccess() || result.getOutString().trim().isEmpty()) {
            Log.e(TAG, fmt("Failed to set up gpuworker cpuset at %s (cpus=%s): %s",
                path, cpus, result.getErrString()));
            return;
        }
        Log.i(TAG, fmt("gpuworker cpuset ready: %s (cpus=%s)", path, result.getOutString().trim()));
        gpuCgroupPath = path;
    }

    /**
     * Appends CPU placement flags: per-vCPU host affinity, guest capacity, guest
     * clusters, and (when the cpuset was successfully prepared) the GPU cgroup.
     */
    private void buildCpuPlacementCommand(@NonNull List<String> args) {
        CpuPlacementPlan.of(config.item).appendArgs(args);
        if (gpuCgroupPath != null) {
            args.add("--gpu-cgroup-path");
            args.add(gpuCgroupPath);
        }
    }

    /**
     * A disc in an optical drive on the xHCI controller. However many there are, crosvm makes them
     * the drives of one USB device, on one port.
     */
    static void appendUsbCdrom(@NonNull List<String> args, @NonNull String path) {
        args.add("--usb-cdrom");
        args.add(fmt("%s,lock=false", path));
    }

    private void buildDiskCommand(@NonNull List<String> args) {
        var disks = config.item.opt("disks", null);
        if (disks == null) return;
        for (var iter : disks) {
            var disk = iter.getValue();
            var path = disk.optString("path", "");
            if (path.isEmpty()) continue;
            path = patchOptimizedPath(path);
            var readonly = disk.optBoolean("readonly", false);
            var bus = optEnum(disk, "bus", DiskBus.VIRTIO);
            var arg = new StringBuilder(path);
            switch (bus) {
                case SCSI:
                    arg.append(",lock=false");
                    if (readonly) arg.append(",ro=true");
                    args.add("--scsi-block");
                    args.add(arg.toString());
                    break;
                case PMEM:
                    if (readonly) arg.append(",ro=true");
                    args.add("--pmem");
                    args.add(arg.toString());
                    break;
                case USB_CDROM:
                    if (VMXhciConfig.isEnabled(config.item)) {
                        appendUsbCdrom(args, path);
                        break;
                    }
                    // The editor asks for a controller; a config from elsewhere may have none.
                    Log.w(TAG, fmt("no xHCI controller for the USB CDROM %s: a VirtIO one", path));
                    // fall through
                case CDROM:
                    args.add("--scsi-block");
                    arg.append(",ro=true,type=cdrom,lock=false");
                    args.add(arg.toString());
                    break;
                case VIRTIO:
                    arg.append(",lock=false");
                    if (readonly) arg.append(",ro=true");
                    // A disk is the one virtio device crosvm moves to MMIO one at a time.
                    args.add(VirtioTransport.fromItem(config.item) == VirtioTransport.MMIO
                        ? "--virtio-mmio-block" : "--block");
                    args.add(arg.toString());
                    break;
            }
        }
    }

    /**
     * The VM's motion sensors: crosvm reads the phone's own (host-sensors), and a console that
     * corrects them overrides them through the SENSOR socket, which exists whenever the input bridge
     * does. Without a bridge nothing can override, so the device gets no path.
     *
     * <p>Emitted after the other input devices: on an MMIO VM the input windows follow the command
     * line order, so the screens' devices keep their addresses whether or not this one is there
     * (the network card and the GPU, which crosvm places after every input device, do not).</p>
     */
    /** Whether the VM carries a VirtIO Vibrator row this backend can serve. */
    private boolean hasVibrator() {
        for (var peripheral : VMPeripheralConfig.listOf(config.item))
            if (peripheral.getType() == PeripheralType.VIRTIO_VIBRATOR) return true;
        return false;
    }

    /**
     * The vibrator: a virtio-input device that only listens, whose socket is the daemon's like the
     * console's devices, so it rides the same bridge. A VM with no screen exported has no bridge
     * and so no vibrator; the row is then skipped, and says so.
     */
    private void buildVibratorCommand(@NonNull List<String> args) {
        if (!hasVibrator()) return;
        if (!isInputBridgeNeeded()) {
            Log.w(TAG, "peripheral virtio_vibrator skipped: the VM exports no screen, so there is "
                + "no input bridge for its socket");
            return;
        }
        args.add("--input");
        args.add(fmt("vibrator[path=%s,name=%s]", NativeDisplay.inputSocketPath(
            config.getId().toString(), "", NativeDisplay.VIBRATOR),
            NativeDisplay.VIBRATOR_DEVICE_NAME));
    }

    private void buildMotionSensorCommand(@NonNull List<String> args) {
        if (!MotionSensors.enabled(config.item)) return;
        var spec = new StringBuilder("motion[");
        if (isInputBridgeNeeded()) {
            spec.append("path=").append(NativeDisplay.inputSocketPath(
                config.getId().toString(), "", NativeDisplay.SENSOR)).append(',');
        }
        spec.append("host-sensors=true");
        if (MotionSensors.magnetometer(config.item)) spec.append(",magnetometer=true");
        spec.append(",name=").append(NativeDisplay.MOTION_DEVICE_NAME).append(']');
        args.add("--input");
        args.add(spec.toString());
    }

    /**
     * Each natively exported screen's pen: crosvm's stylus device (pen digitizer: tip and eraser,
     * pressure, hover distance, tilt, barrel buttons), in the normalized range like the screen's
     * touch device, which the console fills from the phone's stylus.
     *
     * <p>Emitted after the other input devices but the trackpad, the motion sensors included, for
     * the reason {@link #buildMotionSensorCommand} gives: on an MMIO VM the input windows follow the command
     * line order, so the devices a guest already knows keep their addresses.</p>
     */
    private void buildPenDevicesCommand(@NonNull List<String> args) {
        var vmId = config.getId().toString();
        for (var screenId : nativeInputScreens()) {
            args.add("--input");
            args.add(fmt(
                "stylus[path=%s,name=%s]",
                NativeDisplay.inputSocketPath(vmId, screenId, NativeDisplay.PEN),
                NativeDisplay.penDeviceName(screenId)
            ));
        }
    }

    /**
     * The VM's trackpad, which the console's TRACKPAD mode drives: crosvm's trackpad with
     * {@code contacts}, a multi-finger trackpad with no buttons (the guest's taps click; a phone's
     * screen cannot be pressed). A square as wide as the phone's screen is long, in units of a
     * twentieth of a millimetre, so guests get its real size; contact size only when the phone's
     * panel reports it. One per VM, as the relative mouse. With haptics: the waveforms a guest's
     * driver can send it back, which the phone's motor plays ({@link HostVibrator}); no guest's own
     * driver reads them, so a guest without one sees the trackpad it always did.
     *
     * <p>Emitted last of the input devices, for the reason {@link #buildMotionSensorCommand} gives.</p>
     */
    private void buildTrackpadCommand(@NonNull List<String> args) {
        int side = PhoneTouchPanel.trackpadSideUnits();
        args.add("--input");
        args.add(fmt(
            "trackpad[path=%s,width=%d,height=%d,res=%d,contacts=%d,touch-size=%b,haptics=true,"
                + "name=%s]",
            NativeDisplay.inputSocketPath(config.getId().toString(), "", NativeDisplay.TRACKPAD),
            side, side, NativeDisplay.TRACKPAD_UNITS_PER_MM, NativeDisplay.TRACKPAD_CONTACTS,
            PhoneTouchPanel.reportsContactSize(), NativeDisplay.TRACKPAD_DEVICE_NAME
        ));
    }

    /**
     * On an MMIO VM, crosvm's switches that move the input devices, the network cards and the GPU
     * to virtio-mmio (the disks moved one by one in buildDiskCommand). A switch already among the
     * extra options -- how such a VM was configured before the setting existed -- is not repeated.
     */
    private void buildVirtioTransportCommand(@NonNull List<String> args) {
        if (VirtioTransport.fromItem(config.item) != VirtioTransport.MMIO) return;
        var extra = new HashSet<String>();
        config.item.opt("extra_options", DataItem.newArray())
            .forEach(arg -> extra.add(arg.getValue().asString()));
        for (var flag : new String[]{
            "--virtio-mmio-input", "--virtio-mmio-net", "--virtio-mmio-gpu"}) {
            if (!extra.contains(flag)) args.add(flag);
        }
        // The sound card's switch only when there is a card: it moves every --virtio-snd the
        // peripheral list emits, and a VM without one has nothing for it to move.
        boolean sound = false;
        for (var peripheral : VMPeripheralConfig.listOf(config.item))
            if (peripheral.getType() == PeripheralType.VIRTIO_SOUND) sound = true;
        if (sound && !extra.contains("--virtio-mmio-snd")) args.add("--virtio-mmio-snd");
        // The virtio-console switch only when there is a console device: it moves the configured
        // virtio-console ports and the GNSS receiver's named port (buildSerialCommand).
        boolean console = gnssPort != null;
        for (var rs : resolvedSerials)
            if (rs.port.getHardware() == SerialHardware.VIRTIO_CONSOLE) console = true;
        if (console && !extra.contains("--virtio-mmio-console")) args.add("--virtio-mmio-console");
        appendMmioMediaSwitch(args, config.item, extra);
    }

    /**
     * On an MMIO VM, the virtio-media switch whenever the VM can have a media device (the codecs,
     * a camera): all of them ride the video-acceleration switch
     * ({@link VpuConfig#mediaDevicesAttached}). Left out, they stayed on PCI, which a guest that
     * serves only virtio-mmio never finds. Not repeated when the extra options carry it.
     */
    static void appendMmioMediaSwitch(
        @NonNull List<String> args, @NonNull DataItem item, @NonNull Set<String> extra
    ) {
        if (VpuConfig.mediaDevicesAttached(item) && !extra.contains("--virtio-mmio-media"))
            args.add("--virtio-mmio-media");
    }

    private void buildNetCommand(@NonNull List<String> args) {
        var nets = config.item.opt("networks", null);
        if (nets == null) return;
        for (var iter : nets) {
            var net = iter.getValue();
            var tapName = net.optString("tap_name", "");
            if (tapName.isEmpty()) continue;
            var netArg = new StringBuilder();
            netArg.append("tap-name=");
            netArg.append(tapName);
            var mac = net.optString("mac_address", "");
            if (!mac.isEmpty()) {
                netArg.append(",mac=");
                netArg.append(mac);
            }
            args.add("--net");
            args.add(netArg.toString());
        }
    }

    private void buildSharedDirCommand(@NonNull List<String> args) {
        var dirs = config.item.opt("shared_dirs", null);
        if (dirs == null) return;
        for (var iter : dirs) {
            var dir = iter.getValue();
            var path = dir.optString("path", "");
            var tag = dir.optString("tag", "");
            if (path.isEmpty() || tag.isEmpty()) continue;
            // Only virtio-fs is wired up. The editor forces it, but a hand-edited vms.json can
            // still say p9 -- and that is not a degraded mode, it is a VM that will not start:
            // crosvm's 9p config accepts `ascii_casefold` and nothing else, so every key below
            // makes the whole `--shared-dir` argument fail to parse.
            if (optEnum(dir, "type", SharedDirType.FS) != SharedDirType.FS)
                Log.w(TAG, fmt("Shared dir '%s': 9P is not implemented, using virtio-fs", tag));
            // `dax` is deliberately absent: the fs device gates DAX on cfg!(target_arch =
            // "x86_64"), so on this platform the key would only describe something that cannot
            // happen.
            var cache = optEnum(dir, "cache", SharedDirCache.AUTO);
            var arg = new StringBuilder(fmt(
                "%s:%s:type=fs:cache=%s:timeout=%d:writeback=%s:posix_acl=%s",
                path, tag,
                cache.name().toLowerCase(),
                dir.optLong("timeout", 5),
                dir.optBoolean("writeback", false),
                dir.optBoolean("posix_acl", true)
            ));
            // Root access off -- the default -- means the file server serves as the app rather
            // than as the VMM. crosvm forks and pivot_roots this device either way; these keys
            // only decide who it is once it gets there. Left as root it reaches every file root
            // can, which under /storage/emulated/0 is every other app's data as well.
            if (!dir.optBoolean("root_access", false)) {
                int uid = getAppUid();
                var gids = uid > 0 ? AppGroups.resolve(uid) : null;
                if (gids == null) {
                    // Quietly serving as root instead would make the switch mean its opposite.
                    // That is the one outcome worth losing a shared directory over.
                    Log.e(TAG, fmt(
                        "Shared dir '%s': cannot resolve the app identity (uid=%d); skipped. "
                            + "Open DroidVM once, or turn on root access for this directory.",
                        tag, uid
                    ));
                    continue;
                }
                // An Android app's primary group is its uid. Say so rather than leaving gid
                // unset, which would leave the process in root's group with the app's uid.
                arg.append(fmt(":uid=%d:gid=%d", uid, uid));
                if (gids.length > 0)
                    arg.append(fmt(":supp_gids=%s", AppGroups.join(gids)));
            }
            args.add("--shared-dir");
            args.add(arg.toString());
        }
    }

    // Resolve the effective hypervisor (mirrors buildCommand's --hypervisor logic) to gate
    // Gunyah-only GPU behavior such as gunyah-pvm.
    private boolean isGunyahHypervisor() {
        var hyp = config.item.optString("hypervisor", "auto");
        var hypervisor = VMHypervisor.valueOf(hyp.toUpperCase());
        hypervisor = VMHypervisor.resolveConfigured(VMBackend.CROSVM, hypervisor);
        return hypervisor == VMHypervisor.GUNYAH;
    }

    /**
     * What the guest hands to the host: the {@code gpu_mode} row of the editor's three-level
     * GPU section (renderer / mode / provider).
     *
     * <p>Configs written before that split carry only {@code gpu_api}, whose meaning depended on
     * the renderer, so fall back to the same migration the editor shows. Reading {@code gpu_api}
     * directly is what this replaces: a VM configured through the new rows stores
     * {@code gpu_mode=native} and no longer sets {@code gpu_api=drm2kgsl}, so the drm2kgsl branch below
     * would silently not fire and the VM would come up without context-types=drm.
     */
    @NonNull
    private static GpuMode effectiveGpuMode(@NonNull DataItem item) {
        var mode = optEnum(item, "gpu_mode", GpuMode.NONE);
        if (mode != GpuMode.NONE) return mode;
        return GpuMode.fromLegacyApi(optEnum(item, "gpu_api", GpuApi.NONE));
    }

    /**
     * The two display devices: {@code --gpu} for the virtio-gpu screen, {@code --simplefb} for the
     * simplefb screen, each emitted exactly when its own switch is on.
     *
     * <p>One predicate per device, which is the whole point of the split. The arbitration-era
     * version emitted the GPU device's {@code displays=} for either screen, because back then the
     * simplefb bridge had no display of its own and handed its frames to this device -- so a VM
     * with only the simplefb screen on still got a virtio-gpu scanout, a Linux guest saw a
     * virtio-gpu output, drew its desktop onto it, and nobody exported it. That bridge is gone
     * (crosvm's simplefb screen opens its own sink), so the geometry belongs to the screen it
     * describes and to nothing else.</p>
     *
     * <p>{@code --gpu} and its {@code displays=} are one thing, never two: a virtio-gpu device
     * with no scanout was tried and no guest desktop ever came up on it, so it is not a
     * configuration this emits.</p>
     */
    private void buildGpuCommand(@NonNull List<String> args) {
        var item = config.item;
        var gpuScreen = isScreenEnabled(VMScreenConfig.ID_GPU0);
        var fbScreen = isScreenEnabled(VMScreenConfig.ID_SIMPLEFB);
        var api = optEnum(item, "gpu_api", GpuApi.NONE);
        if (!gpuScreen && !fbScreen) return;
        if (gpuScreen) {
            var gpu0 = VMScreenConfig.of(item, VMScreenConfig.ID_GPU0);
            var gpuBackend = optEnum(item, "gpu_backend", GpuBackend.NONE);
            var isGfxstream = gpuBackend == GpuBackend.GPU_GFXSTREAM;
            var gpuArg = new StringBuilder();
            gpuArg.append(gpuBackend.getName());
            // gfxstream host-visible Vulkan: the guest turnip (VK) + zink (GL-on-VK)
            // stack needs the gfxstream-vulkan context type.
            if (isGfxstream) {
                gpuArg.append(",context-types=gfxstream-vulkan");
            }
            // This screen's own geometry, unconditionally: the device and its scanout are emitted
            // together or not at all. What the guest is told here is what it gets -- crosvm turns
            // it into the EDID and the display-info a Linux guest picks its mode from -- and it no
            // longer has anything to do with the simplefb screen, which now carries its own size
            // to its own device below.
            gpuArg.append(fmt(",displays=[[mode=windowed[%d,%d]",
                gpu0.getWidth(), gpu0.getHeight()));
            gpuArg.append(fmt(",refresh-rate=%d", gpu0.getRefreshRate()));
            gpuArg.append(fmt(",dpi=[%d,%d]]]", gpu0.getDpiH(), gpu0.getDpiV()));

            if (isGfxstream) {
                // gfxstream serves both VK (turnip) and GL (zink) clients, so both
                // capsets are on. pci-bar-size is the host-visible BAR window and
                // doubles as the GPU memory ceiling (the guest has no
                // device-local-only memory type); default 4 GiB.
                gpuArg.append(",vulkan=true,gles=true");
                gpuArg.append(fmt(",pci-bar-size=%d",
                    item.optLong("gpu_pci_bar_size", 0x100000000L)));
                // Dynamic vram: a defined vram-limit is what enables runtime-shared host-visible
                // memory (and, with a pre-alloc pool, fusion routing); leaving it undefined keeps
                // every allocation inside the pool. crosvm ignores it in guest-alloc mode, where
                // the guest pool is the cap, so only send it for host-alloc.
                boolean udmabufGpu = item.optBoolean("gpu_udmabuf", true);
                boolean dynamicVram = !udmabufGpu && item.optBoolean("gpu_dynamic_vram", false);
                if (dynamicVram) {
                    // vram-limit supplies gfxstream's folio quota, the VK_EXT_memory_budget
                    // capacity handed to the guest driver, and -- by being defined and non-zero
                    // at all -- enables fusion routing. All are ignored under guest-alloc.
                    gpuArg.append(
                        fmt(",vram-limit=%d", item.optLong("gpu_vram_quota_mb", 2048)));
                    // gfxstream allocation policy: only its fresh host-visible shmem is eligible
                    // for folio backing. Driver-exported DMA-BUFs remain untouched.
                    gpuArg.append(fmt(",vram-folio-threshold-kb=%d",
                        item.optLong("gpu_vram_folio_threshold_kb", 1024)));
                    // Fusion size gate: host-visible allocations up to this try the pre-alloc
                    // pool first, larger ones go straight to the runtime-SHARE path.
                    gpuArg.append(fmt(",pool-blob-max-kb=%d",
                        item.optLong("gpu_pool_blob_max_kb", 4096)));
                }
                // gunyah-pvm pins the RingBlob backing so the permanent Gunyah SHARE mapping
                // stays stable. Only meaningful under the Gunyah hypervisor; other SoCs skip it.
                if (isGunyahHypervisor()) {
                    gpuArg.append(",gunyah-pvm=true");
                }
                // Guest-allocated blobs: the guest owns the host-visible pool and hands
                // dma-bufs to gfxstream via udmabuf, instead of the host growing the arena.
                if (udmabufGpu) {
                    gpuArg.append(",udmabuf=true");
                }
            } else if (effectiveGpuMode(item) == GpuMode.NATIVE) {
                // DRM native context: the guest runs its own turnip over vdrm and virglrenderer
                // translates the msm protocol to KGSL ioctls, so nothing is remoted at the
                // GL/VK level and the host exposes no Vulkan capset.
                //
                // Only the DRM capset is advertised. rutabaga now keeps vrend (classic 2D
                // resources: fbcon, dumb buffers, llvmpipe scanout) initialised for every
                // virglrenderer configuration, so "drm" alone no longer fails the first
                // CREATE_2D. Not advertising VIRGL2 matters for a stock guest: with it, stock
                // Mesa picks host-GL virgl and our CPU-copy scanout cannot read those frames
                // back (black until the guest additions + mesa-guest-drm2kgsl are installed);
                // without it stock Mesa falls back to llvmpipe, which displays fine.
                gpuArg.append(",context-types=drm");
                // No external-blob: create_gpu_device overwrites it with
                // `is_sandboxed || fixed_blob_mapping` regardless of what the CLI said, so
                // passing it would only suggest it does something.
                gpuArg.append(",vulkan=false,egl=true,gles=true");
                // udmabuf builds the dma-buf for a guest-allocated blob, and -- less obviously --
                // it is what gates VIRTIO_GPU_F_CREATE_GUEST_HANDLE. Without it the feature is
                // never offered, the guest reports has_create_guest_handle=0, and guest mesa
                // falls back to a host-allocating path this host no longer implements. The VM
                // boots and the desktop comes up; the failure waits for the first large buffer.
                gpuArg.append(",udmabuf=true");
                gpuArg.append(fmt(",pci-bar-size=%d",
                    item.optLong("gpu_pci_bar_size", 0x100000000L)));
            } else if (effectiveGpuMode(item) == GpuMode.VULKAN) {
                // Venus: virglrenderer's Vulkan proxy (capset venus, guest-allocated blobs).
                // Only the venus capset is advertised (see the drm branch above: rutabaga keeps
                // vrend initialised for the classic 2D path regardless, and not advertising
                // VIRGL2 keeps a stock guest on llvmpipe instead of an unreadable host-GL
                // virgl). vulkan=true maps to use_venus on the virgl path; the venus capset also
                // forces use_venus and use_guest_vram host-side, so this is belt-and-suspenders.
                gpuArg.append(",context-types=venus");
                gpuArg.append(",vulkan=true,egl=true,gles=true");
                // udmabuf gates VIRTIO_GPU_F_CREATE_GUEST_HANDLE, the guest-alloc blob path venus
                // uses (guest owns the pool, hands the host dma-bufs) -- same contract as drm2kgsl.
                // No external-blob: create_gpu_device forces it from is_sandboxed||fixed_blob_mapping
                // (false under --disable-sandbox), so passing the CLI key would be inert.
                gpuArg.append(",udmabuf=true");
                gpuArg.append(fmt(",pci-bar-size=%d",
                    item.optLong("gpu_pci_bar_size", 0x100000000L)));
            } else {
                gpuArg.append(fmt(",vulkan=%s", String.valueOf(api == VULKAN)));
                switch (api) {
                    case EGL:
                        gpuArg.append(",egl=true");
                        break;
                    case OPENGLES:
                        gpuArg.append(",gles=true");
                        break;
                    case ANGLE:
                        // crosvm has no `angle` --gpu key and rejects unknown ones outright, so
                        // emitting it would stop the VM from starting. Treat a config that
                        // still carries ANGLE as GLES, which is what the editor migrates it to.
                        gpuArg.append(",gles=true");
                        break;
                }
            }
            args.add("--gpu");
            args.add(gpuArg.toString());
        }
        // The simplefb device is its own screen, so it rides on its own switch and carries its own
        // size -- which is no longer required to equal the GPU screen's, and usually should not be.
        //
        // poll-hz is this screen's whole answer to "how often is there a picture": nothing in the
        // device announces a frame, the guest maps the region write-combining and no write traps,
        // so the host's sampling rate is the frame rate. Sent explicitly rather than left to
        // crosvm's default, because it is a value the user can see in the editor and a default
        // that only one of the two sides knows is a value nobody can check.
        if (fbScreen) {
            var fb = VMScreenConfig.of(item, VMScreenConfig.ID_SIMPLEFB);
            args.add("--simplefb");
            args.add(fmt(
                "width=%d,height=%d,poll-hz=%d",
                fb.getWidth(), fb.getHeight(), fb.getPollHz()
            ));
        }
    }

    /**
     * One exporter per screen: {@code --android-display-service} or {@code --vnc-server}, each
     * naming the screen it is bound to.
     *
     * <p>Native display means crosvm registers an ICrosvmAndroidDisplayService binder under that
     * screen's name and renders its output straight into the Android Surface the UI hands it.
     * Touch/keyboard come back over the VM's input sockets, whose paths must match NativeDisplay.
     *
     * <p>Every binding names its screen explicitly. crosvm still accepts an exporter with no
     * {@code screen=} and resolves it to whichever screen a pre-screens command line would have
     * landed on, but writing it out means the app and the VMM agree in the config file rather
     * than in two copies of the same defaulting rule. crosvm rejects an exporter naming a screen
     * whose device is not configured, which is why every binding here is gated on
     * {@link #isScreenEnabled} -- the same predicate that decides whether {@code --gpu} and
     * {@code --simplefb} are emitted at all.</p>
     */
    private void buildScreenExportersCommand(@NonNull List<String> args) {
        for (var screen : VMScreenConfig.listOf(config.item)) {
            if (!isScreenEnabled(screen.id)) continue;
            switch (screen.getExporter()) {
                case NATIVE:
                    args.add("--android-display-service");
                    args.add(fmt("name=%s,screen=%s%s",
                        NativeDisplay.serviceName(config, screen.id), screen.id,
                        transportCapArg(screen)));
                    break;
                case VNC:
                    args.add("--vnc-server");
                    args.add(buildVncArg(screen) + transportCapArg(screen));
                    break;
                default:
                    // A screen nobody is watching. Legal, and not the same thing as no screen.
                    break;
            }
        }
    }

    /**
     * The ceiling on this binding's transport, as a key-value fragment for its exporter flag --
     * or nothing at all, which is what a default configuration gets.
     *
     * <p>A ceiling is emitted only where it asks for <em>less</em> than the pipeline would have
     * given anyway; see {@link DisplayTransportCap#emittedToken}, which is where the rule lives so
     * that a test can read the whole table off it. A flag whose presence and absence mean the same
     * thing is worse than no flag, so the top rung of each ladder is spelt by saying nothing.</p>
     *
     * <p>VNC's ladder gained a middle now that the encoder is above it, and {@code gpu} is that
     * middle: "blit this screen, but do not stand an encoder behind it". crosvm's
     * {@code transport-cap} enum grew the same way -- new tokens added beside {@code cpu}, nothing
     * re-spelt -- so this stays a lookup rather than a translation.</p>
     */
    @NonNull
    private static String transportCapArg(@NonNull VMScreenConfig screen) {
        var token = DisplayTransportCap.emittedToken(
            screen.id, screen.getExporter(), screen.getTransportCap());
        return token == null ? "" : fmt(",transport-cap=%s", token);
    }

    // The virtio-input devices the UI drives; the daemon pre-binds the matching sockets (see
    // start()) and the UI ships evdev records to them via vm_input / the direct sink.
    //
    // One of them is the VM's and three are each screen's. Only the relative pointer has no output
    // binding at all -- the guest compositor routes it by focus and it walks from one output to
    // the next -- so there is one of it for the VM. An absolute coordinate is only meaningful
    // against one output's geometry, so multi-touch and the absolute pointer exist once per screen
    // that has them, and each carries a name= built from the screen id: evdev has no "I belong to
    // output N" field, so the guest is told which touchscreen is which output by hand, keyed on
    // that name, in every guest OS. That is why the name is derived and never allocated -- it has
    // to come back identical after a reboot or the user's mapping quietly stops matching. The
    // keyboard is per screen on different grounds: input belongs to the scanout, so the screen's
    // switch has to be able to turn typing off on that screen and only that screen.
    //
    // The three per-screen devices do not cover the same screens. The touchscreen is ours on
    // either exporter, because multi-touch has no RFB representation -- the app synthesises it
    // and injects it into that screen's socket while its console is up. The absolute pointer and
    // the keyboard are ours only where the screen is exported natively: crosvm builds a
    // VNC-exported screen's pair itself, behind that screen's own VNC server, and drives them from
    // that server's RFB pointer and key events (see buildVncArg). Emitting either here too would
    // hand the guest two devices under one evdev name, and the socket one would be the half
    // nothing ever writes to.
    private void buildInputDevicesCommand(@NonNull List<String> args) {
        var vmId = config.getId().toString();
        // No screen for this one, and the empty string says exactly that: its socket name does not
        // take one, so there is no screen a console could name that would move it.
        //
        // Relative-pointer mouse (REL_X/Y + buttons + wheel) for InputMode.MOUSE; the guest renders
        // the cursor, which is what relative-motion consumers (FPS games) need.
        args.add("--input");
        args.add(fmt(
            "mouse[path=%s]",
            NativeDisplay.inputSocketPath(vmId, "", NativeDisplay.MOUSE)
        ));
        // multi-touch + absolute-mouse advertise a fixed normalized ABS range (crosvm
        // NORMALIZED_ABS_MAX) because width/height are OMITTED here; the UI scales view coords to
        // that range (EvdevEncoder.NORMALIZED_ABS_MAX / TouchScaleCalculator), so the mapping is
        // resolution-independent and survives guest auto-resize -- no display size needed.
        //
        // crosvm's VM-global RFB device set is gone: --vnc-server no longer turns on
        // display_window_mouse and no longer creates the "DroidVM VNC Touch"/Tablet/Mouse trio or
        // the display-window keyboard. Those were one set for the whole VM, so with two VNC
        // screens up both normalised into the same tablet and the guest had no way to tell which
        // output a coordinate came from; and the set only ever reached the guest at all when no
        // GPU device was configured. Each VNC binding now carries its own pair instead.
        var nativeInputs = nativeInputScreens();
        for (var screenId : touchscreenScreens()) {
            args.add("--input");
            args.add(fmt(
                "multi-touch[path=%s,name=%s]",
                NativeDisplay.inputSocketPath(vmId, screenId, NativeDisplay.MULTITOUCH),
                NativeDisplay.touchDeviceName(screenId)
            ));
            // Tablet = crosvm's absolute-pointing mouse (qemu usb-tablet): ABS position + buttons
            // + wheel, so it gives the guest pointer hover, right-click and scroll -- which
            // single-touch (a BTN_TOUCH touchscreen) can't. The UI maps a host mouse/stylus onto
            // it in TABLET mode.
            //
            // The tablet and the keyboard below are only for the natively exported screens; that
            // list is a subset of the one being walked, so the gate sits inside the loop rather
            // than beside it.
            //
            // It carries a name= for the same reason the touchscreen does. It could not before:
            // crosvm's AbsoluteMouse option had no name field and its enum is deny_unknown_fields,
            // so `absolute-mouse[...,name=X]` was not a device with an odd name but a command line
            // crosvm refuses, and this screen's tablet fell back to the generated "Crosvm Virtio
            // Absolute Mouse <idx>" -- an idx that counts emission order here and so moves when
            // another screen's input is switched off. Both devices of the pair are pinnable now.
            if (!nativeInputs.contains(screenId)) continue;
            args.add("--input");
            args.add(fmt(
                "absolute-mouse[path=%s,name=%s]",
                NativeDisplay.inputSocketPath(vmId, screenId, NativeDisplay.TABLET),
                NativeDisplay.tabletDeviceName(screenId)
            ));
            // This screen's keyboard. There is no VM-wide one any more: a keyboard shared by every
            // screen could not be switched off by any one of them, so a screen with its input off
            // still typed, which is not what the switch says. Now typing on a console goes to that
            // console's screen's keyboard and a screen with input off has none -- and the guest
            // sees several keyboards, which costs it nothing, because unlike an absolute device a
            // keyboard needs no output binding to be routed correctly: focus decides.
            args.add("--input");
            args.add(fmt(
                "keyboard[path=%s,name=%s]",
                NativeDisplay.inputSocketPath(vmId, screenId, NativeDisplay.KEYBOARD),
                NativeDisplay.keyboardDeviceName(screenId)
            ));
        }
    }

    /**
     * The screens that get their own multi-touch device, in schema order: the screen exists,
     * something is watching it, and its input switch is on.
     *
     * <p>Both exporters, because multi-touch is not an RFB protocol event: the app is what turns
     * finger contacts into evdev slots, on the VNC console exactly as on the native one, and
     * injects them into this screen's socket while that console is up. So a VNC-exported screen
     * keeps its touchscreen socket and its {@code --input multi-touch} on the same terms it
     * always had.</p>
     *
     * <p>One list, read by both the socket pre-bind and the {@code --input} args, because a screen
     * in one and not the other is either a device crosvm cannot connect to (the VM does not
     * start) or a socket nothing ever opens.</p>
     */
    @NonNull
    private List<String> touchscreenScreens() {
        var out = new ArrayList<String>();
        for (var screen : VMScreenConfig.absoluteInputOf(config.item))
            out.add(screen.id);
        return out;
    }

    /**
     * The screens whose absolute pointer and keyboard are ours to bind -- a subset of
     * {@link #touchscreenScreens}: the natively exported ones.
     *
     * <p>A VNC-exported screen has both of those too, but crosvm builds them behind that screen's
     * VNC server and writes the RFB pointer and key events straight into them, which is what makes
     * a coordinate land under the geometry of the binding it arrived on and a keystroke reach the
     * screen the client is looking at. There is no socket for the daemon to bind and no
     * {@code --input} for it to emit; the whole of the daemon's say in them is the
     * {@code view-only} flag on that screen's exporter (see {@link #buildVncArg}).</p>
     *
     * <p>One list for the pair, because the pair has one rule: both are the screen's, both exist
     * only where the screen's input switch is on, and both are crosvm's on a VNC binding. Read by
     * the socket pre-bind and the {@code --input} args alike, for the same reason the touchscreen
     * list is.</p>
     */
    @NonNull
    private List<String> nativeInputScreens() {
        var out = new ArrayList<String>();
        for (var screen : VMScreenConfig.absoluteInputOf(config.item))
            if (screen.getExporter() == DisplayExporter.NATIVE) out.add(screen.id);
        return out;
    }

    // crosvm can promote the virtio-gpu worker to SCHED_FIFO (CROSVM_GPU_RT_PRIO). On gfxstream its
    // per-context render threads inherit that policy and, spin-waiting on the guest command ring,
    // can starve the normal-priority vCPU that feeds them -- a priority inversion that caps the
    // native-display present rate. So RT is opt-in and off by default: the graphics tab's
    // "real-time scheduling" switch (inside the GPU Worker Cpuset section) stores gpu_rt_prio
    // ("97" on / "" off); pass it through only when set so crosvm leaves scheduling normal
    // otherwise.
    //
    // Requires the cpuset: RT confined to the picked cores trades vCPU latency for render
    // throughput on those cores, which is the point of the switch. RT with no cpuset is a
    // different thing entirely -- FIFO 97 threads eligible for every host core, above everything
    // else Android is running -- so it is refused rather than silently applied. Called after
    // prepareGpuCgroup(), whose gpuCgroupPath is non-null only once the cpuset exists, holds
    // cores and is about to be handed to crosvm.
    private void applyGpuRtPrioEnv(@NonNull NativeProcess.Builder builder) {
        var item = config.item;
        if (!VMScreenConfig.hasGpuDevice(item)) return;
        // gpu_rt_prio is the SCHED_FIFO level as a string, "" (unset) by default. Empty means leave
        // CROSVM_GPU_RT_PRIO unset so crosvm applies no real-time scheduling (RT is opt-in).
        String prio = item.optString("gpu_rt_prio", "");
        if (prio.isEmpty()) return;
        // The editor cannot save this combination; a config built straight through the daemon
        // API can still carry it, as can one whose cpuset setup soft-failed (no root, bad path).
        if (gpuCgroupPath == null) {
            Log.w(TAG, "gpu_rt_prio set without a GPU worker cpuset; skipping real-time "
                + "scheduling rather than leaving FIFO GPU threads free on every core");
            return;
        }
        builder.environment("CROSVM_GPU_RT_PRIO", prio);
    }

    /**
     * The host-Vulkan renderers (gfxstream, and venus on virglrenderer) need their host ICD
     * selected and gfxstream its host-visible folio/blob env. No-op for OpenGL, Native and 2D.
     * The udmabuf import cap they also need is raised by {@link #applyUdmabufLimit()}, which a
     * VM with no renderer can want too.
     */
    private void applyGfxstreamEnv(@NonNull NativeProcess.Builder builder) {
        var item = config.item;
        if (!VMScreenConfig.hasGpuDevice(item)) return;
        var backend = optEnum(item, "gpu_backend", GpuBackend.NONE);
        boolean gfxstream = backend == GpuBackend.GPU_GFXSTREAM;
        // Venus is Vulkan-on-virglrenderer: it drives the host GPU through the same host ICD
        // and the same guest-alloc udmabuf blobs as gfxstream, so it needs this env too.
        boolean venus = backend == GpuBackend.GPU_VIRGLRENDERER
            && effectiveGpuMode(item) == GpuMode.VULKAN;
        if (!gfxstream && !venus) return;
        // gfxstream-only: advertise a device-local memory type to the guest. The folio budget
        // (vram-limit) and Gunyah RingBlob pin (gunyah-pvm) are on the --gpu line.
        if (gfxstream)
            builder.environment("GFXSTREAM_DEVICE_LOCAL_MEMORY_TYPE", "1");
        // Host Vulkan driver, for gfxstream and venus alike (both dlopen ANDROID_EMU_VK_LOADER_PATH
        // ahead of the system loader: gfxstream's VulkanDispatch, venus's vkr_library). It follows
        // gpu_api, which the editor derives from the provider row: VULKAN_SYSTEM / VULKAN_PANVK use
        // the SoC's stock HAL (leave the env unset so the system loader picks the vendor ICD),
        // anything else -- VULKAN_TURNIP, or plain VULKAN from a pre-provider config -- the
        // bundled turnip. Either way the env falls back to the system HAL if the turnip file is
        // missing.
        var api = optEnum(item, "gpu_api", GpuApi.NONE);
        boolean systemDriver = api == GpuApi.VULKAN_SYSTEM || api == GpuApi.VULKAN_PANVK;
        if (!systemDriver) {
            var turnip = pathJoin(DATA_DIR, "usr", "lib", "libvulkan_freedreno.so");
            if (new File(turnip).exists()) {
                builder.environment("ANDROID_EMU_VK_LOADER_PATH", turnip);
            }
        }
    }

    /**
     * Raises udmabuf's per-handle size cap for every path that wraps a whole allocation as one
     * dma-buf.
     *
     * <p>The default is 64 MB a handle, which is smaller than a single host-visible blob and
     * smaller than a media pool. Three consumers need it lifted and they are not the same VMs:
     * gfxstream and venus import their guest-alloc blobs through it, and virtio-media imports
     * guest-owned buffers out of the media_guest pool the same way -- on a VM that may have no
     * GPU at all, which is why this is no longer inside the renderer env block. The glob covers
     * both the in-tree driver (/sys/module/udmabuf) and the app-shipped fallback module for
     * kernels without CONFIG_UDMABUF (/sys/module/udmabuf_gki_6.1 etc.). See
     * {@code plans/VPU_DESIGN.md} section 3.4.</p>
     */
    private void applyUdmabufLimit() {
        var item = config.item;
        var backend = optEnum(item, "gpu_backend", GpuBackend.NONE);
        boolean renderer = VMScreenConfig.hasGpuDevice(item)
            && (backend == GpuBackend.GPU_GFXSTREAM
            || (backend == GpuBackend.GPU_VIRGLRENDERER && effectiveGpuMode(item) == GpuMode.VULKAN));
        if (!renderer && !VpuConfig.isEnabled(item)) return;
        RunUtils.run("for p in /sys/module/udmabuf*/parameters/size_limit_mb; do " +
                "echo %d > \"$p\"; done 2>/dev/null || true",
            item.optLong("gpu_udmabuf_limit_mb", 4096));
    }

    /**
     * Host Vulkan provider for the GPU blit ({@link GpuBlitProvider}) -- the dmabuf-import path
     * every sink that does not memcpy goes through. It belongs to no one screen and to no one
     * exporter: the same driver imports the virtio-gpu scanout and the simplefb framebuffer, and
     * it is dlopened by the native bridge to blit into a Surface and by the VNC sink to blit into
     * a headless target of its own. Any of those needs this pointed somewhere before it can use
     * the GPU. This is a separate axis from the render host driver ({@link #applyGfxstreamEnv});
     * the two can name the same turnip .so or differ.
     *
     * <p>TURNIP points the crosvm bridge at the bundled turnip. OFF -- and, until they are wired,
     * PANVK/SYSTEM -- forces crosvm's CPU copy so a stale or hand-edited value degrades cleanly
     * instead of half-loading a wrong driver. (SYSTEM will instead leave the library unset and let
     * the bridge load the SoC driver once the capability probe that gates it exists.)
     */
    private void applyDisplayBlitEnv(@NonNull NativeProcess.Builder builder) {
        var item = config.item;
        // Any binding this VM actually has whose transport could be a GPU one -- not the native
        // display's in particular. The env var is process-wide, so it is set from whether that
        // path exists at all, and it exists for the VNC sink just as much since it grew a blit of
        // its own: same driver, same dma-buf import, a headless target instead of a Surface.
        // Naming the native display here was the rule from when it was the only sink that blitted.
        if (!VMScreenConfig.hasGpuBlitBinding(item)) return;
        var provider = optEnum(item, "display_blit_provider", GpuBlitProvider.TURNIP);
        switch (provider) {
            case TURNIP: {
                var turnip = pathJoin(DATA_DIR, "usr", "lib", "libvulkan_freedreno.so");
                if (new File(turnip).exists())
                    builder.environment("CROSVM_DISPLAY_VULKAN_LIBRARY", turnip);
                break;
            }
            case SYSTEM: {
                // The SoC's stock Vulkan performs the blit. The bridge dlopens whatever it is
                // pointed at as a hwvulkan HMI, and the vendor driver under /vendor/lib64/hw is one,
                // so aim it there instead of turnip. The bridge's own extension probe drops to the
                // CPU copy when the stock driver lacks raw-dmabuf import (as Qualcomm's does) or
                // cannot be loaded -- so SYSTEM attempts the system Vulkan and degrades, it never
                // forces the CPU path.
                var sysVk = resolveSystemVulkanHal();
                if (sysVk != null)
                    builder.environment("CROSVM_DISPLAY_VULKAN_LIBRARY", sysVk);
                break;
            }
            case OFF:
            case PANVK:
            default:
                // OFF is explicit; PANVK is not built yet (and is bounced in the editor). Force the
                // CPU copy rather than letting the bridge load the wrong driver.
                builder.environment("GPU_DISPLAY_COPY_MODE", "cpu");
                break;
        }
    }

    /**
     * The SoC's stock Vulkan hwvulkan HAL under {@code /vendor/lib64/hw} -- a real hwvulkan HMI the
     * display bridge can dlopen -- or null if only a software rasteriser is present. Used by the
     * SYSTEM {@link GpuBlitProvider}.
     */
    private static String resolveSystemVulkanHal() {
        var files = new File("/vendor/lib64/hw").listFiles(
            (d, name) -> name.startsWith("vulkan.") && name.endsWith(".so"));
        if (files == null) return null;
        for (var vf : files) {
            var n = vf.getName();
            // Skip the software fallbacks (lvp/swiftshader/pastel); we want the GPU driver.
            if (n.contains("lvp") || n.contains("swiftshader") || n.contains("pastel")) continue;
            return vf.getAbsolutePath();
        }
        return null;
    }

    /** Whether this VM has [screenId]'s display device -- the screen's own switch, and nothing else. */
    private boolean isScreenEnabled(@NonNull String screenId) {
        var screen = VMScreenConfig.find(config.item, screenId);
        return screen != null && screen.isEnabled();
    }

    /**
     * The evdev input bridge (and matching --input devices) is needed by both app display paths:
     * native uses it for every input; the VNC display uses it for MOUSE/TOUCH modes (tablet
     * pointer + keyboard ride the RFB channel instead). So: any screen with any exporter on it.
     *
     * <p>Single source of truth: this gates both the socket pre-bind in start() and the --input
     * args in buildCommand(), so the sockets and the devices never diverge. It is the gate on the
     * VM-wide relative pointer; which screens additionally get a touchscreen is
     * {@link #touchscreenScreens} and which get a socket tablet and keyboard is
     * {@link #nativeInputScreens}, and a VM with every screen's input switched off still gets the
     * relative pointer -- it is not a screen's to switch off. The keyboard used to be in that
     * sentence and no longer is.</p>
     */
    private boolean isInputBridgeNeeded() {
        for (var screen : VMScreenConfig.listOf(config.item)) {
            if (!isScreenEnabled(screen.id)) continue;
            if (screen.getExporter() != DisplayExporter.NONE) return true;
        }
        return false;
    }

    @NonNull
    private static String buildVncArg(@NonNull VMScreenConfig screen) {
        var vncArg = new StringBuilder();
        var host = screen.getVncHost();
        if (!host.isEmpty()) {
            vncArg.append("host=");
            vncArg.append(host);
            vncArg.append(",");
        }
        vncArg.append("port=");
        vncArg.append(Math.max(screen.getVncPort(), 1));
        var password = screen.getVncPassword();
        if (!password.isEmpty()) {
            vncArg.append(",password=");
            vncArg.append(password);
        }
        // No "h264-port=" here, and it must not come back: the hardware H.264 stream is served on
        // the RFB port as encoding 50, so there is no second listener to place. crosvm now refuses
        // to parse a command line that names the old key rather than ignoring it, which is what
        // makes a mixed deploy fail loudly at start instead of running with a silently dropped
        // flag. A config left over from before the change still carries the number; nothing reads
        // it (see VMScreenConfig).
        // This screen's input switch, spelt for the other side. false makes crosvm build one
        // tablet and one keyboard for this binding and inject its RFB pointer/key events into
        // them; true makes it build neither and drop both, which is the only way to say "watch,
        // don't touch" now that the devices belong to the binding rather than to the VM.
        //
        // The devices are the binding's, so a coordinate is read against the geometry of the
        // screen the client is actually looking at -- which is what the retired VM-global set
        // could not do with two VNC screens up. Pointer semantics stay absolute-tablet for every
        // client, third-party or the app's own console; the app's VNC console is an RFB client
        // like any other for pointer and keys, and reaches around RFB only for its TOUCH mode
        // (this screen's multi-touch socket) and its MOUSE mode (the VM's relative pointer).
        //
        // The old "input=tablet" key is not merely unused now: crosvm's VncConfig is
        // deny_unknown_fields, so emitting it would be a command line it refuses rather than a
        // flag it ignores. That is deliberate -- a half-updated pair fails at start.
        vncArg.append(",view-only=");
        vncArg.append(!screen.isInputEnabled());
        vncArg.append(",screen=");
        vncArg.append(screen.id);
        return vncArg.toString();
    }

    /**
     * Attaches the VM's peripherals. One peripheral is one guest device.
     *
     * <p>A VIRTIO_SOUND peripheral is `--virtio-snd` with a `uid`: the audio has to leave
     * the root process to be heard at all, because Android silences AAudio playback from uid 0
     * outright and hands back zeroed buffers for capture. Measured on device with the same probe
     * under different uids -- root muted both ways, shell, system and the app's own uid all fine.
     * crosvm does the moving itself, re-execing its own `device snd` backend under that uid and
     * reaching it over a socketpair. The daemon deliberately does not spawn that process: it did
     * once, and every part of doing so -- `su`, a rendezvous socket to wait for, a pid to kill on
     * teardown -- was a way to get it wrong.</p>
     *
     * <p>A VIRTIO_CAMERA peripheral is `--virtio-media kind=camera` with a `uid` for the same
     * reason: the host half is Camera2, which attributes the capture -- and the privacy
     * indicator -- to the uid that opened it, and refuses a root one outright. It is also the
     * one peripheral gated on something outside its own row: it rides the VM's virtio-media
     * transport, so it is attached only while that VM's VPU switch is on. Both halves of "will
     * this row really be attached" are {@link PeripheralType#isAttachedTo}, which the daemon's
     * foreground-service mask reads too, so the two cannot come to different answers.</p>
     *
     * <p>INTEL_HDA is accepted by the model and skipped here: crosvm emulates no HDA controller,
     * and starting a VM that claims hardware nothing can serve is worse than starting without
     * it. The UI says the same thing on the row.</p>
     *
     * <p>An XHCI_USB peripheral emits nothing at all: whether the controller exists is decided by
     * the --no-usb flag above, whether it carries the keyboard and mouse by --usb-input beside it,
     * and crosvm's xHCI is one controller with a fixed 8/8 geometry that
     * no argument reaches. What this loop does for it is name what it ignored -- a second
     * controller, or port counts that are not the ones crosvm has -- which is the same thing the
     * editor's red text says before the VM is ever started.</p>
     */
    private void buildPeripheralCommand(@NonNull List<String> args) {
        var peripherals = VMPeripheralConfig.listOf(config.item);
        int appUid = getAppUid();
        int xhciSeen = 0;
        for (var peripheral : peripherals) {
            var type = peripheral.getType();
            switch (type) {
                case XHCI_USB: {
                    // Nothing to emit: the controller is on unless --no-usb went out above. What
                    // the entry says beyond "exists" is out of reach of this VMM, so say what was
                    // dropped rather than start a VM that quietly differs from its config.
                    if (++xhciSeen > 1) {
                        Log.w(TAG, fmt("xHCI %s skipped: crosvm emulates one USB controller",
                            peripheral.getControllerId()));
                        continue;
                    }
                    if (peripheral.getUsb2Ports() != VMXhciConfig.DEFAULT_PORTS
                        || peripheral.getUsb3Ports() != VMXhciConfig.DEFAULT_PORTS)
                        Log.w(TAG, fmt(
                            "xHCI %s port counts %d/%d ignored: crosvm's xHCI is fixed at %d/%d",
                            peripheral.getControllerId(), peripheral.getUsb2Ports(),
                            peripheral.getUsb3Ports(), VMXhciConfig.DEFAULT_PORTS,
                            VMXhciConfig.DEFAULT_PORTS));
                    continue;
                }
                case VIRTIO_SOUND: {
                    if (appUid <= 0) {
                        Log.e(TAG, "cannot resolve app uid; sound device skipped");
                        continue;
                    }
                    if (peripheral.getEndpoints().isEmpty()) {
                        // A card with no endpoints is a device the guest would enumerate and find
                        // nothing behind, which is worse than not offering it.
                        Log.w(TAG, "virtio-snd card has no endpoints; skipped");
                        continue;
                    }
                    args.add("--virtio-snd");
                    args.add(buildSoundConfig(peripheral, appUid));
                    break;
                }
                case VIRTIO_CAMERA: {
                    // Whether this VM attaches the row at all: availability first -- the one
                    // switch that says "this build cannot serve this device", and a crosvm
                    // without the device refuses the whole command line rather than ignoring the
                    // flag -- and then this VM's VPU switch, because a camera is a virtio-media
                    // device served out of the media_host pool and on gunyah crosvm will not
                    // create one without that pool (VPU_DESIGN.md 3.3). One predicate for both,
                    // shared with the foreground-service mask so the two cannot disagree about
                    // which rows are real; the log line says which half of it said no. The
                    // editor turns the switch on when a camera is added, so reaching the second
                    // reason means a hand-edited vms.json or a switch turned off afterwards;
                    // either way the VM starts, without the camera, and says why.
                    if (!type.isAttachedTo(config.item)) {
                        Log.w(TAG, type.isAvailable()
                            ? "peripheral virtio_camera skipped: the camera needs this VM's "
                                + "video acceleration (VPU) switch, and it is off"
                            : "peripheral virtio_camera skipped: this crosvm has no "
                                + "virtio-media camera device");
                        continue;
                    }
                    if (appUid <= 0) {
                        Log.e(TAG, "cannot resolve app uid; camera device skipped");
                        continue;
                    }
                    args.add("--virtio-media");
                    args.add(buildCameraConfig(peripheral, appUid));
                    break;
                }
                case VIRTIO_GYROSCOPE:
                    // Emitted by buildMotionSensorCommand, after the other input devices.
                    continue;
                case VIRTIO_GNSS:
                    // A serial port: emitted by buildSerialCommand with the others.
                    continue;
                case VIRTIO_VIBRATOR:
                    // An input device: emitted by buildVibratorCommand after the motion sensors.
                    continue;
                case GOLDFISH_BATTERY:
                    appendBattery(args, config.item);
                    break;
                default:
                    Log.w(TAG, fmt("peripheral %s skipped: no host backend", type));
                    continue;
            }
        }
    }

    /**
     * The battery row: crosvm's goldfish battery, which mirrors the phone's. A VM configured
     * before the row existed passes {@code --battery} among its extra options, and crosvm takes
     * one battery, so then the row adds nothing.
     */
    static void appendBattery(@NonNull List<String> args, @NonNull DataItem item) {
        for (var arg : item.opt("extra_options", DataItem.newArray())) {
            if ("--battery".equals(arg.getValue().asString())) {
                Log.i(TAG, "peripheral goldfish_battery: --battery is among the extra options");
                return;
            }
        }
        args.add("--battery");
        args.add("type=goldfish");
    }

    /**
     * The `--virtio-media` configuration for one camera peripheral.
     *
     * <p>One entry is one camera is one /dev/videoN in the guest, because a virtio-media device
     * registers exactly one V4L2 node; a VM that wants front and back carries two rows and gets
     * two of these.</p>
     *
     * <p>"Let the host pick" ({@link cn.classfun.droidvm.lib.data.HostCameraDevices#DEFAULT_KEY},
     * the empty string) is spelt by leaving `camera_id` out, not by passing an empty one. The
     * field is an `Option<String>` on the crosvm side and `camera_id=""` parses -- as
     * `Some("")`, a camera whose id is the empty string, which is a value the host would then
     * have to know to treat as "unset". `None` already means that. Verified against crosvm's own
     * parser; see logs/vpu_wp/A2.md.</p>
     *
     * <p>Both string values are quoted the way the audio path quotes its host_device: the value
     * sits inside a comma-separated option list, and neither a platform camera id nor a human
     * label promises to avoid a comma -- the label routinely has spaces, and a quoted comma
     * round-trips through the parser. The `uid` is the app's own, so Android attributes the
     * camera to DroidVM and shows the indicator for it.</p>
     */
    // Package-private and static, not private, so CameraDeviceConfigTest can assert the exact
    // string this produces -- and hand it to crosvm's parser -- without standing up a VM.
    @NonNull
    static String buildCameraConfig(@NonNull VMPeripheralConfig peripheral, int appUid) {
        var cfg = new StringBuilder("kind=camera");
        var hostDevice = peripheral.getHostDevice();
        if (!hostDevice.isEmpty())
            cfg.append(fmt(",camera_id=\"%s\"", quotable(hostDevice)));
        // What the guest reads back as the V4L2 card name. The stored label is the host's own
        // name for the camera ("Back camera (0)"); a row saved before the picker ran has none,
        // and a card must still have a name.
        var label = peripheral.getHostLabel();
        if (label.isEmpty()) label = "DroidVM camera";
        cfg.append(fmt(",card=\"%s\"", quotable(label)));
        cfg.append(fmt(",uid=%d", appUid));
        Log.i(TAG, fmt("camera device: %s", cfg));
        return cfg.toString();
    }

    /**
     * Attaches this VM's codec devices -- what the video-acceleration switch itself buys, as
     * opposed to what the peripheral list asks for.
     *
     * <p>A decoder is not a row anyone adds, and neither is an encoder: turning the switch on is
     * what "this VM has a hardware video unit" means, so the devices come from
     * {@link VpuConfig#CODEC_KINDS} rather than from {@code peripherals}, one
     * {@code --virtio-media} line each -- today a decoder and an encoder, in that order
     * (VPU_DESIGN.md 7.3, 7.4).</p>
     *
     * <p>Every codec device runs in a helper process under the app's uid, like the camera and for
     * a related reason: MediaCodec resolves the caller from the real uid and the codec services
     * will not serve uid 0, and design 7.4 keeps every codec device on the one process model
     * whether or not it strictly has to be. Unlike the camera it needs no foreground service --
     * decoding is not a foreground-only permission -- so the daemon's service mask is untouched
     * by this and stays a question about peripheral rows.</p>
     */
    private void buildCodecCommand(@NonNull List<String> args, @Nullable VMHypervisor hypervisor) {
        appendCodecDevices(args, config.item, hypervisor, this::getAppUid);
    }

    /**
     * Appends {@code --log-level <filter>} when this VM asked for one, or nothing.
     *
     * <p>Between the binary and {@code run}, because {@code --log-level} is a member of
     * {@code CrosvmCmdlineArgs} and not of the {@code run} subcommand -- argh refuses it after
     * {@code run} and the VM never starts, which is exactly what {@code extra_options} does to it
     * and why that seam could not stand in for this ({@code arg parsing failed: Unrecognized
     * argument: --log-level}, measured in {@code logs/vpu_wp/B11-acceptance.md} section 8).</p>
     *
     * <p>Nothing is emitted for the default, so the ordinary command line is unchanged and the
     * VMM keeps argh's own {@code info}. A stored value that is not a filter is dropped with a
     * warning rather than thrown: the level is an instrument, and an instrument must not be the
     * reason a VM stops booting -- least of all one that boots today. The warning names the value
     * and the reason, because the alternative is a VM that runs at a level nobody chose and says
     * nothing about it.</p>
     *
     * <p>The VMM's level is also every device helper's: a helper is exec'd as
     * {@code /proc/self/exe --log-level <filter> device media ...}, so this one flag is what makes
     * a {@code debug!} in the camera, decoder or encoder backend reachable at all (defect D57 for
     * the forwarding, D60 for this end of it; {@code deploy/vpu/README.md}, "Measurement
     * traps").</p>
     */
    /** The GIC MBI SPIs a Gunyah VM gets for its PCI devices' MSI/MSI-X vectors. */
    static final int MBI_SPIS = 64;

    /**
     * Where an EDK2 image may start its code at the earliest for a VM with MBI SPIs: past 128 KB of
     * room for the device tree (see appendMbiOptions).
     */
    static final long MBI_MIN_FIRMWARE_CODE_OFFSET = 0x20000;

    /**
     * PCI MSI/MSI-X on Gunyah ({@code pci_msi}, on unless switched off): crosvm's
     * {@code --mbi-spis} puts a GICv2m-style MSI frame in front of {@link #MBI_SPIS} SPIs, so each
     * virtio-pci queue and the xHCI get an edge interrupt of their own instead of sharing INTx
     * lines. Nothing here asks what the guest is: each guest finds the frame or not -- Linux by the
     * device tree's {@code msi-parent}, Windows by the GIC MSI Frame edk2-gunyah writes into the
     * MADT -- and one that knows neither keeps INTx. Only Gunyah has the frame (the other irq
     * chips refuse it and the VM would not start), and a count the user put in
     * {@code extra_options} wins.
     *
     * <p>{@code firmware} is the UEFI image the VM boots, or null for a direct kernel boot. Gunyah
     * takes a VM's irqfds only from the device tree at start, so the lines are all there from the
     * first instruction and the resource manager adds a doorbell node for each: the tree grows by
     * about 9 KB. EDK2's PrePi copies the tree into the room after its image header, which
     * edk2-gunyah kept at 32 KB until a7903f0 -- an older image copies the tree over its own code
     * and the VM dies before UEFI prints a line. A firmware without the room is left without MSI
     * rather than not booted ({@link #firmwareCodeOffset}).</p>
     *
     * <p>Package-private and static so the tests can pin the tokens without a VM.</p>
     */
    static void appendMbiOptions(
        @NonNull List<String> args,
        @NonNull DataItem item,
        @NonNull VMHypervisor hypervisor,
        @Nullable String firmware
    ) {
        if (hypervisor != VMHypervisor.GUNYAH || !item.optBoolean("pci_msi", true)) return;
        var given = new boolean[1];
        item.opt("extra_options", DataItem.newArray()).forEach(arg -> {
            if ("--mbi-spis".equals(arg.getValue().asString())) given[0] = true;
        });
        if (given[0]) return;
        if (firmware != null) {
            long code = firmwareCodeOffset(firmware);
            if (code < MBI_MIN_FIRMWARE_CODE_OFFSET) {
                Log.w(TAG, fmt("PCI MSI off: %s starts its code at %d, under %d (an older edk2-gunyah)",
                    firmware, code, MBI_MIN_FIRMWARE_CODE_OFFSET));
                return;
            }
        }
        args.add("--mbi-spis");
        args.add(String.valueOf(MBI_SPIS));
    }

    /**
     * Where an EDK2 image of the arm64-Linux-header kind (edk2-gunyah's) starts its code: its
     * first word is {@code adr x1, .} and its second a {@code b} over the room PrePi copies the
     * device tree into, so the branch target is the end of that room. -1 for a file that does not
     * start that way or cannot be read.
     */
    static long firmwareCodeOffset(@NonNull String path) {
        var bytes = new byte[8];
        try (var in = new java.io.FileInputStream(path)) {
            int n = 0;
            while (n < bytes.length) {
                int got = in.read(bytes, n, bytes.length - n);
                if (got < 0) return -1;
                n += got;
            }
        } catch (IOException e) {
            return -1;
        }
        var words = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int code0 = words.getInt(0), code1 = words.getInt(4);
        // A forward branch only: imm26 is signed, and a header that branches back has no room.
        if (code0 != 0x10000001 || (code1 & 0xfe000000) != 0x14000000) return -1;
        return 4 + 4L * (code1 & 0x01ffffff);
    }

    // Package-private and static, not private, so VmmLogLevelTest can assert the exact tokens
    // and their position without standing up a VM.
    static void appendLogLevel(@NonNull List<String> args, @NonNull DataItem item) {
        String filter;
        try {
            filter = VmmLogLevel.filterFor(item);
        } catch (IllegalArgumentException e) {
            Log.w(TAG, fmt("%s; the VM keeps crosvm's default of %s",
                e.getMessage(), VmmLogLevel.DEFAULT));
            return;
        }
        if (filter == null) return;
        args.add("--log-level");
        args.add(filter);
    }

    /**
     * Whether this VM's command line really carries the {@code media_host} pool.
     *
     * <p>The pools are a Gunyah memory-lending construct and {@link #buildCommand} only builds a
     * {@code --pre-alloc} inside its Gunyah arm, so on any other hypervisor the answer is no
     * however the VM is configured. That matters here and not for the pool block itself, because
     * a helper is pool-mode only: the vhost-user frontend forwards a shared-memory BAR to the GPU
     * alone, so a {@code uid=} device on a VM with no pool is refused by crosvm at device
     * creation and the VM does not start (design 6.2; the refusal text is in
     * {@code device_helpers.rs}, {@code create_unprivileged_virtio_media_device}).</p>
     *
     * <p>So the codec devices ask this and a camera row does not, which is a difference in what
     * the two are rather than two rules about one thing. A camera is something the user added by
     * name, and the design's answer for a device that cannot be served is to refuse loudly rather
     * than to drop it quietly. A codec device is something the switch grants implicitly, and
     * nothing implicit should be the reason a VM stops booting -- least of all a VM that boots on
     * this build today. (A camera row on a poolless VM is refused by crosvm the same way; that is
     * the pre-existing question {@link PeripheralType#needsVpu()} records, not one this adds.)</p>
     */
    static boolean mediaHostPoolPassed(@NonNull DataItem item, @Nullable VMHypervisor hypervisor) {
        return hypervisor == VMHypervisor.GUNYAH && VpuConfig.hostPoolMbFor(item) > 0;
    }

    /**
     * Appends one {@code --virtio-media} device per {@link VpuConfig#CODEC_KINDS} entry, or
     * nothing, saying in the log which gate said no.
     *
     * <p>{@code appUid} is a supplier rather than an {@code int} so that the package-manager
     * lookup does not happen for a VM that is not getting any of these devices, and so that a
     * test can name a uid without a daemon Context.</p>
     */
    // Package-private and static, not private, so CodecDeviceConfigTest can assert the exact
    // lines this appends -- and how many -- without standing up a VM.
    static void appendCodecDevices(
        @NonNull List<String> args,
        @NonNull DataItem item,
        @Nullable VMHypervisor hypervisor,
        @NonNull IntSupplier appUid
    ) {
        if (!VpuConfig.isEnabled(item)) return;
        if (!VpuConfig.codecDevicesAttached(item)) {
            // Said out loud because the VM still has its pools and possibly a camera: from the
            // outside it is a VPU VM, and the one thing missing is the thing this key removed.
            Log.i(TAG, fmt("video acceleration is on and %s is off: this VM gets the media pools "
                + "but no hardware codec device", VpuConfig.KEY_CODEC_ENABLED));
            return;
        }
        if (!mediaHostPoolPassed(item, hypervisor)) {
            Log.w(TAG, fmt("codec devices skipped: they run in a helper process, which serves "
                + "buffers from the media_host pool only, and a %s VM is passed no pools",
                hypervisor == null ? "?" : hypervisor.name().toLowerCase()));
            return;
        }
        int uid = appUid.getAsInt();
        if (uid <= 0) {
            Log.e(TAG, "cannot resolve app uid; codec devices skipped");
            return;
        }
        var decoderBackend = VpuConfig.getDecoderBackend(item);
        var encoderBackend = VpuConfig.getEncoderBackend(item);
        for (var kind : VpuConfig.CODEC_KINDS) {
            args.add("--virtio-media");
            args.add(buildCodecConfig(kind, uid, decoderBackend, encoderBackend));
        }
    }

    /**
     * The {@code --virtio-media} configuration for one codec device.
     *
     * <p>Three things and no more: the kind, the card name the guest reads
     * ({@link VpuConfig#codecCard}), and the uid the helper runs as. {@code allow_sw} is
     * deliberately absent -- a guest that asks for a hardware decoder should get a hardware one,
     * and crosvm's default is off, so passing {@code allow_sw=false} would only be a key that
     * could later disagree with the host's own default. Software codecs would be a separate
     * decision with its own key, and nobody has asked for one.</p>
     *
     * <p>The card is quoted like the camera's, for the same reason and with the same round trip
     * through crosvm's parser behind it: the value sits in a comma-separated list and a quoted
     * value is what survives a space in it.</p>
     */
    // Package-private and static for CodecDeviceConfigTest, as buildCameraConfig is.
    @NonNull
    static String buildCodecConfig(
        @NonNull String kind, int appUid, @NonNull VpuDecoderBackend decoderBackend,
        @NonNull VpuEncoderBackend encoderBackend
    ) {
        var cfg = fmt("kind=%s,card=\"%s\",uid=%d",
            kind, quotable(VpuConfig.codecCard(kind)), appUid);
        // Each device's backend, when one was chosen: crosvm's own default is MediaCodec, so the
        // key is left out for it and a VM nobody touched keeps the command line it had.
        if (kind.equals("decoder") && decoderBackend != VpuDecoderBackend.MEDIACODEC)
            cfg += fmt(",backend=%s", decoderBackend.crosvmName());
        if (kind.equals("encoder") && encoderBackend != VpuEncoderBackend.MEDIACODEC)
            cfg += fmt(",backend=%s", encoderBackend.crosvmName());
        Log.i(TAG, fmt("codec device: %s", cfg));
        return cfg;
    }

    /**
     * Makes a value safe to sit inside a double-quoted crosvm option. A quote or a backslash in
     * one would end the value early and turn the rest of the line into keys crosvm does not know,
     * which its deny_unknown_fields parsers refuse -- so a name that contains one loses the
     * character rather than the VM losing its start.
     */
    @NonNull
    private static String quotable(@NonNull String value) {
        return value.replace("\\", " ").replace("\"", "'");
    }

    /**
     * The `--virtio-snd` configuration for one peripheral.
     *
     * <p>The `uid` is what makes this audible at all. Android decides whether a stream can be
     * heard from the uid that opened it and silences uid 0 in both directions, and crosvm runs as
     * root -- so crosvm re-execs itself under this uid and serves the device over a socketpair.
     * Using the app's own uid rather than any other non-root one is what makes Android attribute
     * the audio, and the microphone indicator, to DroidVM instead of to an anonymous process.</p>
     */
    @NonNull
    private String buildSoundConfig(@NonNull VMPeripheralConfig peripheral, int appUid) {
        var endpoints = peripheral.getEndpoints();
        var outputs = new ArrayList<VMPeripheralConfig.Endpoint>();
        var inputs = new ArrayList<VMPeripheralConfig.Endpoint>();
        for (var endpoint : endpoints) {
            (endpoint.getMode().isInput() ? inputs : outputs).add(endpoint);
        }

        // A diagnostic escape hatch: with this marker present the card writes the periods it
        // receives to stream-N.out instead of playing them, which is the only way to see what
        // actually crossed the virtqueue rather than what everyone reports having sent. Gated on
        // a file rather than a build so it can be turned off without shipping anything.
        var dump = new java.io.File("/data/local/tmp/viosnd_dump");
        var cfg = new StringBuilder(dump.exists() ? "backend=file" : "backend=aaudio");
        if (dump.exists()) {
            cfg.append(fmt(",playback_path=%s,playback_size=%d",
                "/data/data/cn.classfun.droidvm/cache", 4 * 1024 * 1024));
        }
        // capture= is the card's own flag for whether it has any input at all.
        cfg.append(fmt(",capture=%b", !inputs.isEmpty()));
        cfg.append(fmt(",num_output_devices=%d", outputs.size()));
        cfg.append(fmt(",num_input_devices=%d", inputs.size()));
        // The endpoints go over by name, not by number. A number is only what the platform calls
        // an endpoint today: reconnect a headset and it has a different one, while the name is
        // unchanged -- so crosvm looks each one up in the table for itself, every time it opens a
        // stream, and finds a returning device without being told.
        cfg.append(fmt(",device_table=%s", HostAudioTable.PATH));
        appendEndpoints(cfg, "output_device_config", outputs);
        appendEndpoints(cfg, "input_device_config", inputs);
        // Shared by every endpoint on the card, because they describe the device's queues rather
        // than any one endpoint: one underrun policy, one buffer depth. Separate cards keep their
        // own.
        cfg.append(fmt(",underrun=%s", peripheral.getUnderrun().name().toLowerCase()));
        // The latency knob. crosvm publishes it in the device's vendor config block; a driver
        // that does not read the block keeps its own default, which is why this can be a hint.
        cfg.append(fmt(",guest_outstanding_packets=%d", peripheral.getBuffer().getPackets()));
        // Same field name as --shared-dir and --pmem-ext2 use for the process a device runs as.
        // No supplementary groups: the VMM's are root's, and audio needs none -- recording was
        // measured working with an empty group list.
        cfg.append(fmt(",uid=%d", appUid));
        Log.i(TAG, fmt("sound device: %s", cfg));
        return cfg.toString();
    }

    /**
     * Appends one direction's endpoints as a list of per-device settings.
     *
     * <p>Their order here is their `hda_fn_nid` on the other side, which is what ties a stream to
     * the endpoint it belongs to -- so it has to match the order the counts were taken in.</p>
     */
    private void appendEndpoints(
        @NonNull StringBuilder cfg, @NonNull String field,
        @NonNull List<VMPeripheralConfig.Endpoint> endpoints
    ) {
        if (endpoints.isEmpty()) return;
        cfg.append(fmt(",%s=[", field));
        for (int i = 0; i < endpoints.size(); i++) {
            var endpoint = endpoints.get(i);
            // An unset field is what older configs stored for "follow the platform"; it names the
            // same endpoint now, so everything downstream sees a device rather than an absence.
            var hostKey = endpoint.getHostDevice();
            if (hostKey.isEmpty()) hostKey = HostAudioDevices.SYSTEM_DEFAULT_KEY;
            // Quoted, because a key is TYPE|address and the bar would otherwise read as a
            // separator to the option parser.
            cfg.append(fmt("%s[host_device=\"%s\"]", i == 0 ? "" : ",", hostKey));
            // Only to say in the log which endpoint that name means right now.
            resolveHostDevice(hostKey, endpoint.getMode().isInput(), endpoint.getMode());
        }
        cfg.append("]");
    }

    /** The app's uid, which the daemon can reach through its system context. */
    private int getAppUid() {
        try {
            var sys = DaemonSystemContext.get();
            if (sys != null) {
                return sys.getPackageManager()
                    .getApplicationInfo(BuildConfig.APPLICATION_ID, 0).uid;
            }
        } catch (Throwable t) {
            Log.w(TAG, "package manager lookup failed; falling back to the data dir owner", t);
        }
        // Fallback: the data directory belongs to the app uid by construction.
        try {
            return android.system.Os.stat(DATA_DIR).st_uid;
        } catch (Throwable t) {
            Log.w(TAG, "stat of the data dir failed", t);
            return -1;
        }
    }

    /**
     * Live AAudio device id for a stored host endpoint, or 0 (AAUDIO_UNSPECIFIED) when it asked
     * to follow the system or names something that is not connected right now. The ids are
     * per-boot, which is why the config stores a descriptor and this happens at start.
     */
    private int resolveHostDevice(
        @NonNull String key, boolean input, @NonNull SoundMode mode
    ) {
        if (key.isEmpty()) return HostAudioDevices.DEVICE_UNSPECIFIED;
        var sys = DaemonSystemContext.get();
        if (sys == null) {
            Log.w(TAG, fmt("no system context; %s falls back to default audio routing", key));
            return HostAudioDevices.DEVICE_UNSPECIFIED;
        }
        int id = HostAudioDevices.resolve(sys, input, key);
        Log.i(TAG, fmt("%s -> host device %s (id=%d)", mode, key, id));
        return id;
    }


    /** One port's crosvm argument pieces, resolved from its backend. */
    private static final class SerialArg {
        String type = "sink";
        String path;
        String input;
        boolean interactive;
    }

    @NonNull
    private SerialArg serialArgOf(@NonNull ResolvedSerial rs) {
        var arg = new SerialArg();
        var port = rs.port;
        switch (port.getBackend()) {
            case APP_CONSOLE:
                if (rs.pipe != null) {
                    arg.type = "file";
                    arg.path = fmt("/proc/self/fd/%d", rs.pipe.getOutputRemoteFd());
                    arg.input = fmt("/proc/self/fd/%d", rs.pipe.getInputRemoteFd());
                    arg.interactive = true;
                }
                break;
            case PTY:
                // crosvm's own pty type: it holds the master; the optional path becomes
                // a symlink to the slave for external consumers.
                arg.type = "pty";
                if (!port.getPath().isEmpty()) arg.path = port.getPath();
                arg.interactive = true;
                break;
            case FILE:
                arg.type = "file";
                arg.path = port.getPath();
                break;
            case UNIX:
                arg.type = "unix";
                arg.path = port.getPath();
                break;
            case UNIX_STREAM:
                // crosvm is the connecting side: the consumer must already listen there.
                arg.type = "unix-stream";
                arg.path = port.getPath();
                arg.interactive = true;
                break;
            case STDOUT:
                arg.type = "stdout";
                break;
            case SYSLOG:
                arg.type = "syslog";
                break;
            case USB_ACM:
                // A pool member was attached in resolveSerialPorts; crosvm opens the
                // ttyGSn raw and non-blocking (drops output when the external host is
                // not draining, so the guest console never stalls).
                if (rs.acmDevPath != null) {
                    arg.type = "dev";
                    arg.path = rs.acmDevPath;
                    arg.interactive = true;
                }
                break;
            case SINK:
            default:
                break;
        }
        return arg;
    }

    /**
     * One --serial per configured port. Exactly one port carries console+earlycon -- that is
     * what crosvm's FDT stdout-path (and so EDK2's SPCR, and so Windows EMS/SAC) points at.
     * The port the user marked as console wins, whatever its backend: a sink console is a
     * deliberate "discard the guest console". Only configs from before the explicit flag
     * fall back to the historical rule, the first port that can carry a conversation.
     */
    private void buildSerialCommand(@NonNull List<String> args) {
        var serialArgs = new ArrayList<SerialArg>(resolvedSerials.size());
        for (var rs : resolvedSerials)
            serialArgs.add(serialArgOf(rs));
        var consoleIdx = -1;
        for (int i = 0; i < resolvedSerials.size(); i++)
            if (resolvedSerials.get(i).port.isConsole()) {
                consoleIdx = i;
                break;
            }
        if (consoleIdx < 0)
            for (int i = 0; i < serialArgs.size(); i++)
                if (serialArgs.get(i).interactive) {
                    consoleIdx = i;
                    break;
                }
        for (int i = 0; i < resolvedSerials.size(); i++) {
            var port = resolvedSerials.get(i).port;
            var arg = serialArgs.get(i);
            var serial = new StringBuilder(fmt(
                "type=%s,hardware=%s,num=%d",
                arg.type, port.getHardware().getCrosvmName(), port.getNum()
            ));
            if (arg.path != null) serial.append(fmt(",path=%s", arg.path));
            if (arg.input != null) serial.append(fmt(",input=%s", arg.input));
            if (i == consoleIdx) {
                serial.append(",console");
                // earlycon is a UART notion; a virtio-console has no early MMIO registers.
                if (port.getHardware() != SerialHardware.VIRTIO_CONSOLE)
                    serial.append(",earlycon");
            }
            args.add("--serial");
            args.add(serial.toString());
        }
        if (gnssPort != null) {
            args.add("--serial");
            args.add(gnssPort.serialArg(freeVirtioConsoleNum()));
        }
    }

    @Nullable
    private static String mapControlCommand(@NonNull String command) {
        switch (command) {
            case "stop":
                return "Exit";
            case "powerbtn":
                return "Powerbtn";
            case "sleepbtn":
                return "Sleepbtn";
            case "resume":
                return "ResumeVcpus";
            case "suspend":
                return "SuspendVcpus";
            default:
                return null;
        }
    }

    @Override
    public synchronized int runControlCommand(@NonNull String command) {
        if (controlSocketPath == null) {
            Log.w(TAG, fmt("Cannot run crosvm %s: no control socket", command));
            return -1;
        }
        var vmRequest = mapControlCommand(command);
        if (vmRequest == null) {
            Log.w(TAG, fmt("Unknown control command: %s", command));
            return -1;
        }
        try (var socket = new LocalSocket(LocalSocket.SOCKET_SEQPACKET)) {
            socket.connect(new LocalSocketAddress(
                controlSocketPath, FILESYSTEM
            ));
            socket.setSoTimeout(5000);
            var request = fmt("\"%s\"", vmRequest).getBytes(UTF_8);
            Log.i(TAG, fmt(
                "Sending control: %s -> %s (%d bytes)",
                command, vmRequest, request.length
            ));
            socket.getOutputStream().write(request);
            var buf = new byte[4096];
            int n = socket.getInputStream().read(buf);
            if (n <= 0) {
                Log.w(TAG, fmt("No response for crosvm %s", command));
                return -1;
            }
            var response = new String(buf, 0, n, UTF_8);
            Log.i(TAG, fmt("Control response: %s", response));
            if (response.equals("\"Ok\"")) return 0;
            Log.w(TAG, fmt("crosvm %s returned: %s", command, response));
            return -1;
        } catch (IOException e) {
            Log.e(TAG, fmt("Control command %s failed", command), e);
            return -1;
        }
    }

    @Override
    public boolean hasControlSocket() {
        return controlSocketPath != null;
    }

    @Nullable
    @Override
    public String getControlSocketPath() {
        return controlSocketPath;
    }

    @Override
    public boolean writeNativeInput(@NonNull String screenId, int channel, @NonNull byte[] data) {
        return inputBridge.writeNativeInput(screenId, channel, data);
    }

    @Override
    public void cleanup() {
        if (controlSocketPath != null) {
            deleteFile(controlSocketPath);
            controlSocketPath = null;
        }
        inputBridge.release();
        closeSerialPorts();
        // A VM that stops mid-rumble must not leave the motor running.
        HostVibrator.get().release(config.getId().toString());
    }
}
