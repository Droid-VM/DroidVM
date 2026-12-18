// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.disk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The I/O tuning parameters inside a disk's "options" string: the extra crosvm disk parameters the
 * daemon appends to the disk's --block, comma-separated key[=value]. The disk editor shows these
 * as controls; they stay in the string, so the daemon and older configs need nothing new, and every
 * other parameter in it is kept as written, in its place.
 * <ul>
 * <li>{@code async-executor=uring}: io_uring instead of epoll. With epoll crosvm reads and writes
 * a raw image synchronously, one request at a time per worker.</li>
 * <li>{@code multiple-workers=true}: one worker thread per virtqueue instead of one per disk.</li>
 * <li>{@code direct=true} [{@code direct-write=false}]: see {@link DiskDirectIo}.</li>
 * </ul>
 * Keys compare as crosvm (and the daemon) see them: case-insensitive, '_' same as '-'. A bare key
 * is a true boolean.
 */
public final class DiskIoOptions {
    public static final String EXECUTOR = "async-executor";
    public static final String WORKERS = "multiple-workers";
    public static final String DIRECT = "direct";
    public static final String DIRECT_WRITE = "direct-write";

    private DiskIoOptions() {
    }

    @NonNull
    private static String normalKey(@NonNull String key) {
        return key.trim().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    @NonNull
    private static List<String> split(@Nullable String options) {
        var out = new ArrayList<String>();
        if (options == null) return out;
        for (var part : options.split(",")) {
            var p = part.trim();
            if (!p.isEmpty()) out.add(p);
        }
        return out;
    }

    /** The value of key: "" for a bare key, null when absent (the first occurrence wins, as in the daemon). */
    @Nullable
    private static String get(@Nullable String options, @NonNull String key) {
        for (var part : split(options)) {
            int eq = part.indexOf('=');
            var k = normalKey(eq < 0 ? part : part.substring(0, eq));
            // crosvm accepts o_direct as an alias of direct
            if (k.equals(key) || (key.equals(DIRECT) && k.equals("o-direct")))
                return eq < 0 ? "" : part.substring(eq + 1).trim();
        }
        return null;
    }

    private static boolean isTrue(@Nullable String value, boolean absent) {
        if (value == null) return absent;
        return value.isEmpty() || value.equalsIgnoreCase("true");
    }

    /**
     * options with key removed and, when value is not null, key=value put in place of its first
     * occurrence (or appended).
     */
    @NonNull
    private static String with(@Nullable String options, @NonNull String key, @Nullable String value) {
        var out = new ArrayList<String>();
        boolean placed = false;
        for (var part : split(options)) {
            int eq = part.indexOf('=');
            var k = normalKey(eq < 0 ? part : part.substring(0, eq));
            if (k.equals(key) || (key.equals(DIRECT) && k.equals("o-direct"))) {
                if (value != null && !placed) out.add(key + "=" + value);
                placed = true;
                continue;
            }
            out.add(part);
        }
        if (value != null && !placed) out.add(key + "=" + value);
        return String.join(",", out);
    }

    public static boolean uring(@Nullable String options) {
        var value = get(options, EXECUTOR);
        return value != null && value.equalsIgnoreCase("uring");
    }

    @NonNull
    public static String withUring(@Nullable String options, boolean on) {
        return with(options, EXECUTOR, on ? "uring" : null);
    }

    public static boolean multipleWorkers(@Nullable String options) {
        return isTrue(get(options, WORKERS), false);
    }

    @NonNull
    public static String withMultipleWorkers(@Nullable String options, boolean on) {
        return with(options, WORKERS, on ? "true" : null);
    }

    @NonNull
    public static DiskDirectIo directIo(@Nullable String options) {
        if (!isTrue(get(options, DIRECT), false)) return DiskDirectIo.OFF;
        return isTrue(get(options, DIRECT_WRITE), true) ? DiskDirectIo.ALL : DiskDirectIo.READS;
    }

    @NonNull
    public static String withDirectIo(@Nullable String options, @NonNull DiskDirectIo mode) {
        var out = with(options, DIRECT, mode == DiskDirectIo.OFF ? null : "true");
        return with(out, DIRECT_WRITE, mode == DiskDirectIo.READS ? "false" : null);
    }

    /**
     * Whether path names an image O_DIRECT works on: not qcow2, whose reader in crosvm does
     * unaligned metadata I/O that O_DIRECT refuses.
     */
    public static boolean directIoAllowed(@Nullable String path) {
        return path == null || !path.toLowerCase(Locale.ROOT).endsWith(".qcow2");
    }
}
