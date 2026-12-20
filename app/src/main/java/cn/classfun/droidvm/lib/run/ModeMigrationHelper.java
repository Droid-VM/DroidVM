// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.run;

import static cn.classfun.droidvm.lib.utils.RunUtils.escapedString;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import cn.classfun.droidvm.lib.run.root.RootRunContext;
import cn.classfun.droidvm.lib.run.shizuku.IShizukuShellService;
import cn.classfun.droidvm.lib.run.shizuku.ShizukuManager;

/**
 * Copies DroidVM configuration JSON files between Root mode
 * ({@code /data/data/<pkg>/files}) and ADB/Shizuku mode
 * ({@code /data/local/tmp/droidvm/files}) when the user switches execution modes.
 */
public final class ModeMigrationHelper {
    private static final String TAG = "ModeMigrationHelper";

    public static final class MigrationResult {
        public final int copiedCount;
        @NonNull
        public final List<String> copiedFiles;
        @NonNull
        public final List<String> errors;

        public MigrationResult(int copiedCount, @NonNull List<String> copiedFiles, @NonNull List<String> errors) {
            this.copiedCount = copiedCount;
            this.copiedFiles = copiedFiles;
            this.errors = errors;
        }
    }

    private ModeMigrationHelper() {
    }

    /**
     * Whether a filename inside {@code files/} is a user configuration file that
     * should be copied on mode switch (excludes backup/temp/ownership-gate files).
     */
    public static boolean isMigratableConfigFile(@NonNull String name) {
        if (name.isEmpty() || name.contains("/") || name.startsWith(".")) return false;
        var lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".json")) return false;
        return !lower.endsWith(".bak.json") && !lower.endsWith(".tmp.json");
    }

    /**
     * Rewrites built-in kernel/initrd/EDK2 paths inside {@code vms.json} when migrating
     * between Root and ADB data directories so VMs keep booting cleanly after mode switch.
     */
    @NonNull
    public static byte[] rewriteBuiltinPaths(
        @NonNull String fileName,
        @NonNull byte[] data,
        @NonNull ExecutionMode from,
        @NonNull ExecutionMode to
    ) {
        if (from == to || !"vms.json".equalsIgnoreCase(fileName)) return data;
        var fromPrefix = pathJoin(ExecutionMode.dataDirFor(from), "usr/share/droidvm/");
        var toPrefix = pathJoin(ExecutionMode.dataDirFor(to), "usr/share/droidvm/");
        var fromEscaped = fromPrefix.replace("/", "\\/");
        var toEscaped = toPrefix.replace("/", "\\/");
        var text = new String(data, StandardCharsets.UTF_8);
        var updated = text.replace(fromPrefix, toPrefix).replace(fromEscaped, toEscaped);
        if (updated.equals(text)) return data;
        return updated.getBytes(StandardCharsets.UTF_8);
    }

    @NonNull
    public static MigrationResult copyConfigFiles(
        @NonNull Context context,
        @NonNull ExecutionMode from,
        @NonNull ExecutionMode to
    ) {
        var copied = new ArrayList<String>();
        var errors = new ArrayList<String>();
        if (from == to) return new MigrationResult(0, copied, errors);

        if (from == ExecutionMode.ROOT && to == ExecutionMode.ADB) {
            migrateRootToAdb(context, copied, errors);
        } else {
            migrateAdbToRoot(context, copied, errors);
        }
        Log.i(TAG, fmt("Mode config migration %s -> %s: copied=%d errors=%d",
            from.key(), to.key(), copied.size(), errors.size()));
        return new MigrationResult(copied.size(), copied, errors);
    }

    private static void migrateRootToAdb(
        @NonNull Context context,
        @NonNull List<String> copied,
        @NonNull List<String> errors
    ) {
        var service = ShizukuManager.ensureService();
        if (service == null) {
            errors.add("Shizuku service is not connected");
            return;
        }
        var srcDir = context.getFilesDir();
        var dstDir = ExecutionMode.filesDirFor(ExecutionMode.ADB);
        var names = listRootConfigNames(srcDir);
        for (var name : names) {
            if (!isMigratableConfigFile(name)) continue;
            byte[] data = readRootFile(new File(srcDir, name));
            if (data == null) {
                errors.add(fmt("Failed to read %s", name));
                continue;
            }
            try {
                var migrated = rewriteBuiltinPaths(name, data, ExecutionMode.ROOT, ExecutionMode.ADB);
                if (service.writeFile(pathJoin(dstDir, name), migrated, 0600)) {
                    copied.add(name);
                } else {
                    errors.add(fmt("Failed to write %s to ADB data dir", name));
                }
            } catch (Throwable t) {
                errors.add(fmt("Failed to write %s: %s", name, t.getMessage()));
            }
        }
    }

    private static void migrateAdbToRoot(
        @NonNull Context context,
        @NonNull List<String> copied,
        @NonNull List<String> errors
    ) {
        var srcDir = ExecutionMode.filesDirFor(ExecutionMode.ADB);
        var dstDir = context.getFilesDir();
        if (!dstDir.isDirectory()) dstDir.mkdirs();

        IShizukuShellService service = ShizukuManager.isGranted() ? ShizukuManager.ensureService() : null;
        List<String> names = listAdbConfigNames(service, srcDir);
        for (var name : names) {
            if (!isMigratableConfigFile(name)) continue;
            var srcPath = pathJoin(srcDir, name);
            var dstFile = new File(dstDir, name);
            byte[] data = readAdbFile(service, srcPath);
            if (data != null) {
                var migrated = rewriteBuiltinPaths(name, data, ExecutionMode.ADB, ExecutionMode.ROOT);
                if (writeRootConfigFile(dstFile, migrated)) {
                    copied.add(name);
                } else {
                    errors.add(fmt("Failed to write %s to Root data dir", name));
                }
            } else {
                // Fallback when Shizuku is offline: root can read directly from /data/local/tmp/droidvm/files.
                byte[] rootRead = readRootFile(new File(srcPath));
                if (rootRead != null) {
                    var migrated = rewriteBuiltinPaths(name, rootRead, ExecutionMode.ADB, ExecutionMode.ROOT);
                    if (writeRootConfigFile(dstFile, migrated)) {
                        copied.add(name);
                        continue;
                    }
                }
                var cmd = fmt("cp -f %s %s && chmod 0600 %s",
                    escapedString(srcPath),
                    escapedString(dstFile.getAbsolutePath()),
                    escapedString(dstFile.getAbsolutePath()));
                if (RootRunContext.getContext().runQuiet(cmd).isSuccess()) {
                    copied.add(name);
                } else {
                    errors.add(fmt("Failed to copy %s from ADB data dir", name));
                }
            }
        }
    }

    @NonNull
    private static List<String> listRootConfigNames(@NonNull File srcDir) {
        var result = new ArrayList<String>();
        var direct = srcDir.list();
        if (direct != null) {
            for (var name : direct) {
                if (isMigratableConfigFile(name)) result.add(name);
            }
            if (!result.isEmpty()) return result;
        }
        var cmd = fmt("ls -1 %s 2>/dev/null", escapedString(srcDir.getAbsolutePath()));
        var res = RootRunContext.getContext().runQuiet(cmd);
        if (res.isSuccess()) {
            for (var line : res.getOut()) {
                var trimmed = line.trim();
                if (isMigratableConfigFile(trimmed) && !result.contains(trimmed)) {
                    result.add(trimmed);
                }
            }
        }
        return result;
    }

    @NonNull
    private static List<String> listAdbConfigNames(
        @Nullable IShizukuShellService service,
        @NonNull String srcDir
    ) {
        var result = new ArrayList<String>();
        if (service != null) {
            try {
                var files = service.listFiles(srcDir);
                if (files != null) {
                    for (var name : files) {
                        if (isMigratableConfigFile(name)) result.add(name);
                    }
                    return result;
                }
            } catch (Throwable ignored) {
            }
        }
        var cmd = fmt("ls -1 %s 2>/dev/null", escapedString(srcDir));
        var res = RootRunContext.getContext().runQuiet(cmd);
        if (res.isSuccess()) {
            for (var line : res.getOut()) {
                var trimmed = line.trim();
                if (isMigratableConfigFile(trimmed)) result.add(trimmed);
            }
        }
        return result;
    }

    private static byte[] readRootFile(@NonNull File file) {
        if (file.canRead()) {
            try (var in = new FileInputStream(file); var out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toByteArray();
            } catch (IOException ignored) {
            }
        }
        // Root-owned 0600 files cannot be opened directly by the app uid; read via root shell.
        var res = RootRunContext.getContext().runQuiet(
            fmt("base64 %s", escapedString(file.getAbsolutePath()))
        );
        if (!res.isSuccess()) return null;
        var b64 = res.getOutString().replaceAll("\\s+", "");
        if (b64.isEmpty()) return new byte[0];
        try {
            return android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
        } catch (Throwable t) {
            Log.w(TAG, fmt("Failed to decode base64 for %s", file), t);
            return null;
        }
    }

    private static byte[] readAdbFile(@Nullable IShizukuShellService service, @NonNull String path) {
        if (service == null) return null;
        try {
            return service.readFile(path);
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean writeRootConfigFile(@NonNull File dstFile, @NonNull byte[] data) {
        var tmp = new File(dstFile.getParentFile(), fmt("%s.migrate.tmp", dstFile.getName()));
        try (var out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        } catch (IOException e) {
            tmp.delete();
            return false;
        }
        if (tmp.renameTo(dstFile)) {
            dstFile.setReadable(true, true);
            dstFile.setWritable(true, true);
            return true;
        }
        var cmd = fmt("mv -f %s %s && chmod 0600 %s",
            escapedString(tmp.getAbsolutePath()),
            escapedString(dstFile.getAbsolutePath()),
            escapedString(dstFile.getAbsolutePath()));
        var ok = RootRunContext.getContext().runQuiet(cmd).isSuccess();
        if (!ok) tmp.delete();
        return ok;
    }
}
