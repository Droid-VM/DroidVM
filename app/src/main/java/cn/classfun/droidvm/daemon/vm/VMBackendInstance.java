// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.daemon.vm;

import static cn.classfun.droidvm.lib.Constants.DATA_DIR;
import static cn.classfun.droidvm.lib.natives.NativeProcess.RLIM_INFINITY;
import static cn.classfun.droidvm.lib.utils.AssetUtils.getPrebuiltBinaryPath;
import static cn.classfun.droidvm.lib.utils.RunUtils.run;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;
import static cn.classfun.droidvm.ui.main.settings.MainSettingsFragment.KEY_OPTIMIZE_SDCARD;

import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cn.classfun.droidvm.daemon.console.ConsoleStream;
import cn.classfun.droidvm.daemon.server.ServerContext;
import cn.classfun.droidvm.lib.natives.NativeProcess;
import cn.classfun.droidvm.lib.store.base.DataItem;
import cn.classfun.droidvm.lib.store.vm.VMConfig;
import cn.classfun.droidvm.lib.utils.FileUtils;

public abstract class VMBackendInstance {
    private static final String TAG = "VMBackendInstance";
    protected final Map<String, ConsoleStream> streams = new LinkedHashMap<>();
    protected final VMConfig config;
    protected final ServerContext context;
    private boolean stracePrepared = false;

    protected VMBackendInstance(@NonNull ServerContext context, @NonNull VMConfig config) {
        this.context = context;
        this.config = config;
    }

    @NonNull
    public abstract VMStartResult start();

    public abstract int runControlCommand(@NonNull String command);

    public abstract boolean hasControlSocket();

    /**
     * Path of the backend's own control socket, for host-side tools that have to speak to the
     * VMM directly (the crosvm usb CLI). Null when the backend has none or is not running.
     */
    @Nullable
    public String getControlSocketPath() {
        return null;
    }

    public abstract void cleanup();

    /**
     * Writes pre-encoded evdev bytes to the running backend's native-display input channel on
     * behalf of the UI. [screenId] is the screen the console sending them is showing; it selects
     * the device for the absolute channels and is ignored by the VM-wide ones. Only the crosvm
     * backend implements this; others report not-delivered.
     */
    public boolean writeNativeInput(@NonNull String screenId, int channel, @NonNull byte[] data) {
        return false;
    }

    @NonNull
    @SuppressWarnings("unused")
    public Map<String, ConsoleStream> getStreams() {
        return streams;
    }

    public void addStream(@NonNull ConsoleStream stream) {
        streams.put(stream.getName(), stream);
    }

    private void cleanUpMemory() {
        run("echo madvise > /sys/kernel/mm/transparent_hugepage/enabled");
        run("echo madvise > /sys/kernel/mm/transparent_hugepage/defrag");
        run("echo advise > /sys/kernel/mm/transparent_hugepage/shmem_enabled");
        run("echo 3 > /proc/sys/vm/drop_caches");
        run("echo 1 > /proc/sys/vm/compact_memory");
    }

    private void applyConfiguredEnvironment(@NonNull NativeProcess.Builder builder) {
        var environment = config.item.opt("environment_variables", DataItem.newArray());
        if (environment == null || !environment.is(DataItem.Type.ARRAY)) return;
        for (var entry : environment.asArray()) {
            if (entry == null || !entry.is(DataItem.Type.STRING)) continue;
            var raw = entry.asString().trim();
            var separator = raw.indexOf('=');
            if (separator <= 0) {
                Log.w(TAG, "Ignoring invalid VM environment variable entry");
                continue;
            }
            var key = raw.substring(0, separator).trim();
            if (key.isEmpty()) {
                Log.w(TAG, "Ignoring VM environment variable with an empty name");
                continue;
            }
            builder.environment(key, raw.substring(separator + 1));
        }
    }

    protected void prepareProcess(@NonNull NativeProcess.Builder builder) {
        String[] preload = {
            pathJoin(DATA_DIR, "lib", "libsimpledump.so"),
            pathJoin(DATA_DIR, "lib", fmt("libcompat_a%s.so", Build.VERSION.RELEASE)),
        };
        builder.environment("LD_PRELOAD", String.join(":", preload));
        builder.environment("LD_LIBRARY_PATH", pathJoin(DATA_DIR, "usr", "lib"));
        applyConfiguredEnvironment(builder);
        builder.maxOpenFiles(65536);
        builder.maxLockedMemory(RLIM_INFINITY);
        cleanUpMemory();
    }

    @NonNull
    protected String getStraceFolder() {
        var dirName = fmt("strace-%s", config.getId());
        var dir = pathJoin(DATA_DIR, "cache", dirName);
        var dirObj = new File(dir);
        if (!stracePrepared) {
            stracePrepared = true;
            if (dirObj.exists())
                FileUtils.shellRemoveTree(dir);
            if (!dirObj.mkdir())
                Log.w(TAG, "Failed to create strace directory");
        }
        return dir;
    }

    protected void prepareStraceArguments(@NonNull List<String> args) {
        var item = config.item;
        if (!item.optBoolean("strace", false)) return;
        var strace = getPrebuiltBinaryPath("strace");
        if (!new File(strace).exists())
            strace = FileUtils.findExecute("strace", null);
        if (strace == null || !new File(strace).exists()) {
            Log.e(TAG, "no strace binary found");
            return;
        }
        var dir = getStraceFolder();
        args.add(strace);
        args.add("-Tttrvyyff");
        args.add("-s");
        args.add("8192");
        args.add("-o");
        args.add(pathJoin(dir, "strace.log"));
    }

    // Backend option-list encoding; these values never pass through a shell.
    protected static String qemuOptionValue(@NonNull String value) {
        if (value.indexOf('\0') >= 0) throw new IllegalArgumentException("NUL in QEMU option value");
        return value.replace(",", ",,");
    }

    protected static String crosvmOptionValue(@NonNull String value) {
        if (value.indexOf('\0') >= 0) throw new IllegalArgumentException("NUL in crosvm option value");
        if (!value.isEmpty() && value.indexOf(',') < 0 && value.indexOf('[') < 0
                && value.indexOf(']') < 0 && value.indexOf('"') < 0 && value.indexOf('\'') < 0) return value;
        return fmt("\"%s\"", value.replace("\\", "\\\\").replace("\"", "\\\""));
    }

    protected String patchOptimizedPath(@NonNull String path) {
        return FileUtils.patchOptimizedPath(
            path,
            context.appConfig.optBoolean(KEY_OPTIMIZE_SDCARD, true)
        );
    }
}
