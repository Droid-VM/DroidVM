// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.daemon.vm.backend;

import static android.net.LocalSocketAddress.Namespace.FILESYSTEM;
import static java.nio.charset.StandardCharsets.UTF_8;
import static cn.classfun.droidvm.lib.Constants.DATA_DIR;
import static cn.classfun.droidvm.lib.Constants.PATH_EDK2_QEMU_FIRMWARE;
import static cn.classfun.droidvm.lib.Constants.PATH_EDK2_VARS;
import static cn.classfun.droidvm.lib.store.enums.Enums.optEnum;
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

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import cn.classfun.droidvm.daemon.console.InputConsoleStream;
import cn.classfun.droidvm.daemon.console.LocalSocketConsoleStream;
import cn.classfun.droidvm.daemon.console.SimpleConsoleStream;
import cn.classfun.droidvm.daemon.server.ServerContext;
import cn.classfun.droidvm.daemon.vm.BootPlan;
import cn.classfun.droidvm.daemon.vm.VMBackendInstance;
import cn.classfun.droidvm.daemon.vm.VMStartResult;
import cn.classfun.droidvm.lib.natives.NativeProcess;
import cn.classfun.droidvm.lib.store.base.DataItem;
import cn.classfun.droidvm.lib.store.disk.DiskBus;
import cn.classfun.droidvm.lib.store.vm.DisplayExporter;
import cn.classfun.droidvm.lib.store.vm.VMScreenConfig;
import cn.classfun.droidvm.lib.store.vm.GpuBackend;
import cn.classfun.droidvm.lib.store.vm.PeripheralType;
import cn.classfun.droidvm.lib.store.vm.ProtectedVM;
import cn.classfun.droidvm.lib.store.vm.SharedDirCache;
import cn.classfun.droidvm.lib.store.vm.VMBackend;
import cn.classfun.droidvm.lib.store.vm.VMConfig;
import cn.classfun.droidvm.lib.store.vm.VMHypervisor;
import cn.classfun.droidvm.lib.store.vm.VMPeripheralConfig;
import cn.classfun.droidvm.lib.store.vm.VMXhciConfig;

@SuppressWarnings("FieldCanBeLocal")
public final class QemuBackendInstance extends VMBackendInstance {
    private static final String TAG = "QemuBackendInstance";
    private static final String RUN_PATH = pathJoin(DATA_DIR, "run");
    /** The bus of the first xHCI controller, whose name a guest may have come to know. */
    private static final String FIRST_USB_BUS = "usb-bus";
    private String qmpSocketPath = null;
    private String uartSocketPath = null;
    private String agentSocketPath = null;
    private int ioThreadCounter = 0;
    private int driveCounter = 0;
    private final boolean agentMode;
    private final LocalSocketConsoleStream uartStream;
    @Nullable
    private final LocalSocketConsoleStream agentStream;
    private final InputConsoleStream stdoutStream;
    private final InputConsoleStream stderrStream;
    private final SimpleConsoleStream stdioStream;

    public QemuBackendInstance(
        @NonNull ServerContext context,
        @NonNull VMConfig config
    ) {
        super(context, config);
        agentMode = config.item.optBoolean("agent_mode", false);
        uartStream = new LocalSocketConsoleStream(config, "uart", null);
        agentStream = agentMode
            ? new LocalSocketConsoleStream(config, "agent", null) : null;
        if (agentStream != null)
            agentStream.setPersistentLogEnabled(false);
        stdoutStream = new InputConsoleStream(config, "stdout", null);
        stderrStream = new InputConsoleStream(config, "stderr", null);
        stdioStream = new SimpleConsoleStream(config, "stdio");
        addStream(stdoutStream);
        addStream(stderrStream);
        addStream(stdioStream);
        addStream(uartStream);
        if (agentStream != null) addStream(agentStream);
    }

    @NonNull
    @Override
    public VMStartResult start() {
        var result = new VMStartResult();
        if (!new File(RUN_PATH).mkdirs())
            Log.w(TAG, fmt("Failed to create run directory: %s", RUN_PATH));
        qmpSocketPath = pathJoin(RUN_PATH, fmt("%s-qmp.sock", config.getName()));
        deleteFile(qmpSocketPath);
        uartSocketPath = pathJoin(RUN_PATH, fmt("%s-uart.sock", config.getName()));
        deleteFile(uartSocketPath);
        if (agentMode) {
            agentSocketPath = pathJoin(RUN_PATH, fmt("%s-agent.sock", config.getName()));
            deleteFile(agentSocketPath);
        }
        Log.i(TAG, fmt("QMP socket path: %s", qmpSocketPath));
        var args = buildCommand();
        Log.i(TAG, fmt("Executing: %s", String.join(" ", args)));
        try {
            var builder = new NativeProcess.Builder(args.toArray(new String[0]));
            prepareProcess(builder);
            var process = builder.start();
            result.setProcess(process);
            stdoutStream.setInputStream(process.getInputStream());
            stderrStream.setInputStream(process.getErrorStream());
        } catch (IOException e) {
            Log.e(TAG, "Failed to start qemu process", e);
            return result;
        }
        // agent0 is declared before the blocking UART chardev. Connect it first, then release
        // QEMU's UART wait so no hvc0 boot output can race ahead of the daemon reader.
        if (agentStream != null)
            waitForSocketClient("agent", agentSocketPath, agentStream);
        waitForSocketClient("UART", uartSocketPath, uartStream);
        return result;
    }

    private void waitForSocketClient(
        @NonNull String label,
        @NonNull String socketPath,
        @NonNull LocalSocketConsoleStream stream
    ) {
        int i = 0;
        Log.i(TAG, fmt("%s socket path: %s", label, socketPath));
        while (true) {
            try {
                var socket = new LocalSocket(LocalSocket.SOCKET_STREAM);
                socket.connect(new LocalSocketAddress(socketPath, FILESYSTEM));
                Log.i(TAG, fmt("%s client connected", label));
                stream.setSocket(socket);
                return;
            } catch (Exception e) {
                if (i >= 50) {
                    Log.e(TAG, fmt(
                        "failed to connect %s socket after multiple attempts, giving up", label));
                    throw new RuntimeException(e);
                }
                i++;
            }
            threadSleep(100);
        }
    }

    @NonNull
    private List<String> buildCommand() {
        var item = config.item;
        var args = new ArrayList<String>();
        prepareStraceArguments(args);
        args.add(getPrebuiltBinaryPath("qemu-system-aarch64"));
        args.add("-name");
        args.add(config.getName());
        args.add("-L");
        args.add(pathJoin(DATA_DIR, "usr", "share", "qemu"));
        var hyp = item.optString("hypervisor", "auto");
        var hypervisor = VMHypervisor.valueOf(hyp.toUpperCase());
        hypervisor = VMHypervisor.resolveConfigured(VMBackend.QEMU, hypervisor);
        if (hypervisor == null) throw new RuntimeException("No supported hypervisor found for QEMU backend");
        args.add("-accel");
        var defProtectedMode = ProtectedVM.PROTECTED_NORMAL;
        switch (hypervisor) {
            case KVM:
                args.add("kvm");
                break;
            case GUNYAH:
                args.add("gunyah");
                defProtectedMode = ProtectedVM.PROTECTED_WITHOUT_FIRMWARE;
                break;
            case SOFT:
                args.add("tcg,thread=multi,tb-size=128");
                break;
            default:throw new IllegalArgumentException(fmt("Unsupported hypervisor: %s", hypervisor));
        }
        args.add("-machine");
        var machine = item.optString("machine_type", "virt");
        var protectedVm = optEnum(item, "protected_vm", defProtectedMode);
        if (hypervisor == VMHypervisor.SOFT)
            protectedVm = ProtectedVM.PROTECTED_NORMAL;
        switch (protectedVm) {
            case PROTECTED_PROTECTED:
            case PROTECTED_WITHOUT_FIRMWARE:
                machine += ",confidential-guest-support=prot0";
                break;
        }
        args.add(machine);
        args.add("-cpu");
        var cpu = "host";
        if (hypervisor == VMHypervisor.SOFT)
            cpu = item.optString("cpu_model", "cortex-a710");
        if (!item.optBoolean("pmu", false)) cpu += ",pmu=off";
        args.add(cpu);
        long cpuCount = Math.max(item.optLong("cpu_count", 1), 1);
        boolean smt = item.optBoolean("smt", true);
        long threads = smt && cpuCount % 2 == 0 ? 2 : 1;
        long cores = cpuCount / threads;
        args.add("-smp");
        args.add(fmt("%d,sockets=1,cores=%d,threads=%d", cpuCount, cores, threads));
        long memMb = Math.max(item.optLong("memory_mb", 512), 64);
        args.add("-m");
        args.add(fmt("%dM", memMb));
        switch (protectedVm) {
            case PROTECTED_PROTECTED:
            case PROTECTED_WITHOUT_FIRMWARE:
                long swiotlbMb = Math.max(item.optLong("swiotlb_mb", 256), 1);
                args.add("-object");
                args.add(fmt("arm-confidential-guest,id=prot0,swiotlb-size=%dM", swiotlbMb));
                break;
        }
        var boot = BootPlan.of(config);
        if (boot.uefi) {
            args.add("-bios");
            args.add(boot.firmware.isEmpty() ? PATH_EDK2_QEMU_FIRMWARE : boot.firmware);
            if (boot.varsEnabled) {
                var vars = boot.vars.isEmpty() ? PATH_EDK2_VARS : boot.vars;
                args.add("-drive");
                args.add(fmt("file=%s,if=pflash,format=raw", vars));
            }
        }
        if (!boot.kernel.isEmpty()) {
            args.add("-kernel");
            args.add(boot.kernel);
        }
        if (!boot.initrd.isEmpty()) {
            args.add("-initrd");
            args.add(boot.initrd);
        }
        if (!boot.cmdline.isEmpty()) {
            args.add("-append");
            args.add(boot.cmdline);
        }
        if (item.optBoolean("hugepages", true))
            args.add("-mem-prealloc");
        if (!agentMode && item.optBoolean("rng", true)) {
            args.add("-object");
            args.add("rng-random,filename=/dev/urandom,id=rng0");
            args.add("-device");
            args.add("virtio-rng-pci,rng=rng0,disable-legacy=on,disable-modern=off");
        }
        if (item.optBoolean("balloon", false)) {
            args.add("-device");
            args.add("virtio-balloon-pci,disable-legacy=on,disable-modern=off");
        }
        if (!agentMode) buildInputCommand(args);
        if (!agentMode) buildUsbCommand(args);
        buildDiskCommand(args);
        if (!agentMode) {
            buildNetCommand(args);
            buildSharedDirCommand(args);
            buildAudioCommand(args);
            buildGpuCommand(args);
            buildVncCommand(args);
        }
        if (agentMode) {
            args.add("-chardev");
            args.add(fmt(
                "socket,id=agent0,path=%s,server=on,wait=off", agentSocketPath));
            args.add("-device");
            args.add("virtio-serial-pci,id=agent-bus,disable-legacy=on,disable-modern=off");
            args.add("-device");
            args.add("virtconsole,chardev=agent0,name=org.droidvm.agent");
        }
        args.add("-chardev");
        args.add(fmt("socket,id=uart0,path=%s,server=on,wait=on", uartSocketPath));
        args.add("-serial");
        args.add("chardev:uart0");
        args.add("-qmp");
        args.add(fmt("unix:%s,server,nowait", qmpSocketPath));
        args.add("-nodefaults");
        item.opt("extra_options", DataItem.newArray())
            .forEach(arg -> args.add(arg.getValue().asString()));
        return args;
    }

    private void buildDiskCommand(@NonNull List<String> args) {
        var disks = config.item.opt("disks", null);
        if (disks == null) return;
        int bootIndex = 1;
        boolean scsiAdded = false;
        int pmemCounter = 0;
        for (var iter : disks) {
            var disk = iter.getValue();
            var path = disk.optString("path", "");
            if (path.isEmpty()) continue;
            path = patchOptimizedPath(path);
            var readonly = disk.optBoolean("readonly", false);
            var bus = optEnum(disk, "bus", DiskBus.VIRTIO);
            switch (bus) {
                case PFLASH:
                    args.add("-drive");
                    args.add(fmt("file=%s,if=pflash,format=raw", path));
                    break;
                case USB_CDROM: {
                    if (VMXhciConfig.isEnabled(config.item)) {
                        var cdId = fmt("cd%d", driveCounter++);
                        args.add("-drive");
                        args.add(fmt("file=%s,if=none,id=%s,media=cdrom,readonly=on", path, cdId));
                        args.add("-device");
                        args.add(fmt("usb-storage,bus=%s.0,drive=%s,removable=on",
                            FIRST_USB_BUS, cdId));
                        break;
                    }
                    // The editor asks for a controller; a config from elsewhere may have none.
                    Log.w(TAG, fmt("no xHCI controller for the USB CDROM %s: a VirtIO one", path));
                }
                // fall through
                case CDROM: {
                    if (!scsiAdded) {
                        args.add("-device");
                        args.add("virtio-scsi-pci,id=scsi0,disable-legacy=on,disable-modern=off");
                        scsiAdded = true;
                    }
                    var cdId = fmt("cd%d", driveCounter++);
                    args.add("-drive");
                    args.add(fmt("file=%s,if=none,id=%s,media=cdrom,readonly=on", path, cdId));
                    args.add("-device");
                    args.add(fmt("scsi-cd,drive=%s,bus=scsi0.0", cdId));
                    break;
                }
                case SCSI: {
                    if (!scsiAdded) {
                        args.add("-device");
                        args.add("virtio-scsi-pci,id=scsi0,disable-legacy=on,disable-modern=off");
                        scsiAdded = true;
                    }
                    var drId = fmt("scsi%d", driveCounter++);
                    var driveArg = new StringBuilder();
                    driveArg.append(fmt("file=%s,if=none,id=%s", path, drId));
                    if (readonly) driveArg.append(",readonly=on");
                    args.add("-drive");
                    args.add(driveArg.toString());
                    args.add("-device");
                    args.add(fmt("scsi-hd,drive=%s,bus=scsi0.0,bootindex=%d",
                        drId, bootIndex++));
                    break;
                }
                case PMEM: {
                    var pmId = fmt("pmem%d", pmemCounter++);
                    long fileSize = new File(path).length();
                    if (fileSize <= 0) fileSize = 64L * 1024 * 1024;
                    args.add("-object");
                    args.add(fmt("memory-backend-file,id=%s,mem-path=%s,share=on,size=%d",
                        pmId, path, fileSize));
                    args.add("-device");
                    args.add(fmt("virtio-pmem-pci,memdev=%s,disable-legacy=on,disable-modern=off",
                        pmId));
                    break;
                }
                case VIRTIO: {
                    var ioId = fmt("io%d", ioThreadCounter++);
                    var drId = fmt("dr%d", driveCounter++);
                    args.add("-object");
                    args.add(fmt("iothread,id=%s", ioId));
                    var driveArg = new StringBuilder();
                    driveArg.append(fmt("file=%s,if=none,id=%s", path, drId));
                    driveArg.append(agentMode
                        ? ",cache=writeback,aio=threads,discard=unmap"
                        : ",cache=unsafe,aio=threads,discard=unmap");
                    if (readonly) driveArg.append(",readonly=on");
                    args.add("-drive");
                    args.add(driveArg.toString());
                    args.add("-device");
                    args.add(fmt(
                        "virtio-blk-pci,drive=%s,iothread=%s,disable-legacy=on,disable-modern=off,bootindex=%d",
                        drId, ioId, bootIndex++));
                    break;
                }
            }
        }
    }

    private void buildInputCommand(@NonNull List<String> args) {
        if (!hasAnyScreen()) return;
        args.add("-device");
        args.add("virtio-multitouch-pci,disable-legacy=on,disable-modern=off");
        // The USB keyboard is there with any controller (addUsbInput); this makes it the only one.
        if (VMXhciConfig.usesUsbInput(config.item)) return;
        args.add("-device");
        args.add("virtio-keyboard-pci,disable-legacy=on,disable-modern=off");
    }

    /**
     * One qemu-xhci per xHCI controller the config carries, with that controller's port counts.
     *
     * <p>QEMU is the backend that can honour several controllers and both counts, so it reads the
     * list rather than a boolean: a card that says two ports must not silently get fifteen. The
     * first controller keeps the historic {@code usb-bus} id and the guest's USB pointer and
     * keyboard, so a Windows guest that enumerated devices on that bus does not see them move
     * because a second controller was added.</p>
     *
     * <p>No controller means no {@code qemu-xhci} and no USB tablet or keyboard either, which is
     * also what a config with no {@code "usb"} key at all gets: {@link VMXhciConfig#migrate} runs
     * in the constructor of every config either process reads and turns an absent key into
     * {@code false}, so this backend can no longer tell that shape from a VM whose owner turned
     * USB off. It used to default such a config to on; the guest keeps its pointer and keyboard
     * through virtio ({@link #buildInputCommand}), and adding the card back says so explicitly.</p>
     */
    private void buildUsbCommand(@NonNull List<String> args) {
        var controllers = VMXhciConfig.listControllers(config.item);
        if (controllers.isEmpty()) return;
        for (int i = 0; i < controllers.size(); i++) {
            var controller = controllers.get(i);
            var busId = i == 0 ? FIRST_USB_BUS : fmt("usb-%s", controller.getControllerId());
            args.add("-device");
            args.add(fmt("qemu-xhci,id=%s,p2=%d,p3=%d", busId,
                qemuPorts(controller.getUsb2Ports(), busId),
                qemuPorts(controller.getUsb3Ports(), busId)));
            if (i == 0) addUsbInput(args, busId);
        }
    }

    /** The guest's USB pointer and keyboard, which only a VM with a screen has a use for. */
    private void addUsbInput(@NonNull List<String> args, @NonNull String busId) {
        if (!hasAnyScreen()) return;
        args.add("-device");
        args.add(fmt("usb-tablet,bus=%s.0", busId));
        args.add("-device");
        args.add(fmt("usb-kbd,bus=%s.0", busId));
    }

    /**
     * qemu-xhci refuses a root hub with no ports, while the editor offers 0 because that is the
     * range the user asked for; a zero therefore becomes one rather than a VM that will not start.
     */
    private static int qemuPorts(int ports, @NonNull String busId) {
        if (ports >= 1) return Math.min(ports, VMXhciConfig.MAX_PORTS);
        Log.w(TAG, fmt("xHCI %s asked for 0 ports; qemu-xhci needs at least one", busId));
        return 1;
    }

    private void buildSharedDirCommand(@NonNull List<String> args) {
        var dirs = config.item.opt("shared_dirs", null);
        if (dirs == null) return;
        for (var iter : dirs) {
            var dir = iter.getValue();
            var path = dir.optString("path", "");
            var tag = dir.optString("tag", "");
            if (path.isEmpty() || tag.isEmpty()) continue;
            var fsArg = new StringBuilder();
            fsArg.append(fmt("local,path=%s,mount_tag=%s,security_model=mapped-xattr", path, tag));
            var cache = optEnum(dir, "cache", SharedDirCache.AUTO);
            switch (cache) {
                case NEVER:
                    fsArg.append(",writeout=immediate");
                    break;
                case ALWAYS:
                    fsArg.append(",writeout=immediate,fmode=0644,dmode=0755");
                    break;
            }
            if (dir.optBoolean("readonly", false))
                fsArg.append(",readonly=on");
            args.add("-virtfs");
            args.add(fsArg.toString());
        }
    }

    /**
     * One virtio-sound-pci card on QEMU's aaudio driver, present when the VM has any audio
     * peripheral.
     *
     * <p>Only the on/off decision is plumbed here. The mode, host endpoint, buffer and underrun
     * settings of a VirtIO Sound peripheral are all crosvm-side concepts -- QEMU's aaudio driver
     * opens whatever the platform routes to, in one process, as whatever uid QEMU runs as -- so
     * they are ignored rather than half-honoured. Intel HDA is ignored here too, even though
     * this QEMU does emulate one: wiring it would be a separate piece of work with its own
     * verification. A config that predates the peripheral tab still works through the old
     * {@code audio_enabled} key, which also stays available as an override.</p>
     */
    private void buildAudioCommand(@NonNull List<String> args) {
        boolean anyAudio = false;
        for (var peripheral : VMPeripheralConfig.listOf(config.item)) {
            if (peripheral.getType() == PeripheralType.VIRTIO_SOUND)
                anyAudio = true;
        }
        if (!anyAudio) {
            if (!config.item.optBoolean("audio_enabled", hasAnyScreen())) return;
        }
        args.add("-audiodev");
        args.add("aaudio,id=snd0");
        args.add("-device");
        args.add("virtio-sound-pci,audiodev=snd0,disable-legacy=on,disable-modern=off");
    }

    private void buildNetCommand(@NonNull List<String> args) {
        var nets = config.item.opt("networks", null);
        if (nets == null) {
            args.add("-device");
            args.add("virtio-net-pci,disable-legacy=on,disable-modern=off");
            return;
        }
        boolean hasNet = false;
        for (var iter : nets) {
            var net = iter.getValue();
            var tapName = net.optString("tap_name", "");
            if (tapName.isEmpty()) continue;
            hasNet = true;
            var netArg = new StringBuilder();
            netArg.append(fmt("tap,ifname=%s,script=no,downscript=no", tapName));
            var mac = net.optString("mac_address", "");
            if (!mac.isEmpty()) {
                args.add("-device");
                args.add(fmt("virtio-net-pci,netdev=net_%s,mac=%s,disable-legacy=on,disable-modern=off",
                    tapName, mac));
            } else {
                args.add("-device");
                args.add(fmt("virtio-net-pci,netdev=net_%s,disable-legacy=on,disable-modern=off",
                    tapName));
            }
            args.add("-netdev");
            args.add(fmt("%s,id=net_%s", netArg, tapName));
        }
        if (!hasNet) {
            args.add("-device");
            args.add("virtio-net-pci,disable-legacy=on,disable-modern=off");
        }
    }

    /**
     * The virtio-gpu device (with its renderer, if any) and QEMU's nearest thing to simplefb.
     *
     * <p>The virtio-gpu screen's switch is the device, exactly as on crosvm; the renderer only
     * decides which QEMU device model implements it. The geometry is that screen's own, so a VM
     * with both screens no longer has to give them one size.</p>
     */
    private void buildGpuCommand(@NonNull List<String> args) {
        var item = config.item;
        var gpuScreen = isScreenEnabled(VMScreenConfig.ID_GPU0);
        var fbScreen = isScreenEnabled(VMScreenConfig.ID_SIMPLEFB);
        if (!gpuScreen && !fbScreen) return;
        if (gpuScreen) {
            var gpu0 = VMScreenConfig.of(item, VMScreenConfig.ID_GPU0);
            var gpuBackend = optEnum(item, "gpu_backend", GpuBackend.NONE);
            var gpuArg = new StringBuilder();
            boolean use3d = false;
            switch (gpuBackend) {
                case GPU_VIRGLRENDERER:
                    gpuArg.append("virtio-gpu-gl-pci");
                    use3d = true;
                    break;
                case GPU_GFXSTREAM:
                    gpuArg.append("virtio-gpu-rutabaga-pci");
                    use3d = true;
                    break;
                default:
                    // 2D, or a config that never named a renderer: the plain device, which is what
                    // "display without acceleration" is on this backend too.
                    gpuArg.append("virtio-gpu-pci");
                    break;
            }
            gpuArg.append(",disable-legacy=on,disable-modern=off");
            gpuArg.append(fmt(",xres=%d,yres=%d", gpu0.getWidth(), gpu0.getHeight()));
            gpuArg.append(",edid=on");
            if (use3d) {
                gpuArg.append(",blob=on");
                args.add("-display");
                args.add("egl-headless");
            }
            args.add("-device");
            args.add(gpuArg.toString());
        }
        // ramfb takes no size: QEMU's firmware-programmed framebuffer gets its geometry from the
        // guest, so the simplefb screen's width and height have nowhere to go here.
        if (fbScreen) {
            args.add("-device");
            args.add("ramfb");
        }
    }

    /**
     * Whether the config asks for [screenId]'s display device.
     *
     * <p>QEMU has no {@code screen=} to bind an exporter to -- one {@code -vnc} serves whatever
     * the machine displays -- so the per-screen model only reaches this far: the screen switches
     * decide which devices exist, and the first screen exporting over VNC supplies the server's
     * settings. Native display is refused for this backend in the editor, so it never appears
     * here at all.</p>
     */
    private boolean hasAnyScreen() {
        for (var screen : VMScreenConfig.listOf(config.item))
            if (screen.isEnabled()) return true;
        return false;
    }

    private boolean isScreenEnabled(@NonNull String screenId) {
        var screen = VMScreenConfig.find(config.item, screenId);
        return screen != null && screen.isEnabled();
    }

    private void buildVncCommand(@NonNull List<String> args) {
        VMScreenConfig bound = null;
        for (var screen : VMScreenConfig.listOf(config.item))
            if (screen.isEnabled() && screen.getExporter() == DisplayExporter.VNC) {
                bound = screen;
                break;
            }
        if (bound == null) return;
        var host = bound.getVncHost();
        if (host.isEmpty()) host = "0.0.0.0";
        long port = Math.max(bound.getVncPort(), 1);
        long displayNum = port - 5900;
        if (displayNum < 0) displayNum = 0;
        var vncArg = new StringBuilder();
        // "host:display", so an IPv6 literal has to be bracketed or its own colons are read as the
        // separator. Reachable now that the host field offers the phone's own addresses and half of
        // those are v6; an IPv4 address is untouched.
        if (host.indexOf(':') >= 0) host = fmt("[%s]", host);
        vncArg.append(fmt("%s:%d", host, displayNum));
        var password = bound.getVncPassword();
        if (!password.isEmpty()) {
            args.add("-object");
            args.add(fmt("secret,id=vnc-password,data=%s", password));
            vncArg.append(",password-secret=vnc-password");
        }
        args.add("-vnc");
        args.add(vncArg.toString());
    }

    @Nullable
    private JSONObject sendQMP(@NonNull JSONObject command) {
        if (qmpSocketPath == null) return null;
        try (var socket = new LocalSocket(LocalSocket.SOCKET_STREAM)) {
            socket.connect(new LocalSocketAddress(qmpSocketPath, FILESYSTEM));
            socket.setSoTimeout(5000);
            var in = socket.getInputStream();
            var out = socket.getOutputStream();
            var buf = new byte[4096];
            int n = in.read(buf);
            if (n <= 0) return null;
            Log.d(TAG, fmt("QMP greeting: %s", new String(buf, 0, n, UTF_8)));
            var caps = new JSONObject();
            caps.put("execute", "qmp_capabilities");
            out.write(caps.toString().getBytes(UTF_8));
            out.write('\n');
            n = in.read(buf);
            if (n > 0)
                Log.d(TAG, fmt("QMP caps response: %s", new String(buf, 0, n, UTF_8)));
            out.write(command.toString().getBytes(UTF_8));
            out.write('\n');
            n = in.read(buf);
            if (n <= 0) return null;
            var response = new String(buf, 0, n, UTF_8);
            Log.d(TAG, fmt("QMP response: %s", response));
            return new JSONObject(response);
        } catch (IOException | JSONException e) {
            Log.e(TAG, "QMP command failed", e);
            return null;
        }
    }

    @Override
    public synchronized int runControlCommand(@NonNull String command) {
        if (qmpSocketPath == null) {
            Log.w(TAG, fmt("Cannot run qemu %s: no QMP socket", command));
            return -1;
        }
        try {
            var qmpCommand = mapControlCommand(command);
            if (qmpCommand == null) {
                Log.w(TAG, fmt("Unknown control command: %s", command));
                return -1;
            }
            var response = sendQMP(qmpCommand);
            if (response == null) return -1;
            if (response.has("return")) return 0;
            if (response.has("error")) {
                Log.w(TAG, fmt("QMP error for %s: %s", command, response.toString()));
                return -1;
            }
            return 0;
        } catch (JSONException e) {
            Log.e(TAG, fmt("Failed to build QMP command for %s", command), e);
            return -1;
        }
    }

    @Nullable
    private static JSONObject mapControlCommand(@NonNull String command) throws JSONException {
        var cmd = new JSONObject();
        switch (command) {
            case "stop":
                cmd.put("execute", "quit");
                return cmd;
            case "powerbtn":
                cmd.put("execute", "system_powerdown");
                return cmd;
            case "sleepbtn": {
                cmd.put("execute", "human-monitor-command");
                var cmdArgs = new JSONObject();
                cmdArgs.put("command-line", "system_sleepbutton");
                cmd.put("arguments", cmdArgs);
                return cmd;
            }
            case "resume":
                cmd.put("execute", "cont");
                return cmd;
            case "suspend":
                cmd.put("execute", "stop");
                return cmd;
            default:
                return null;
        }
    }

    @Override
    public boolean hasControlSocket() {
        return qmpSocketPath != null;
    }

    @Override
    public void cleanup() {
        uartStream.close();
        if (agentStream != null) agentStream.close();
        if (qmpSocketPath != null) {
            deleteFile(qmpSocketPath);
            qmpSocketPath = null;
        }
        if (uartSocketPath != null) {
            deleteFile(uartSocketPath);
            uartSocketPath = null;
        }
        if (agentSocketPath != null) {
            deleteFile(agentSocketPath);
            agentSocketPath = null;
        }
    }
}
