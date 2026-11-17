// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.vm;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The options through which a VM configuration reaches the host beyond its own disks: host
 * directories shared with the guest, the VM process environment (e.g. LD_PRELOAD), raw
 * crosvm/QEMU arguments, serial ports backed by a host file, socket or PTY path and, when a
 * trusted-boot-file test is given, boot files at host paths it does not trust. The VM process
 * runs as root, so each of these is host access, and configurations from VM packages and
 * backups should carry them only when the user accepts.
 *
 * <p>A port of droidvmd's config::vm_host_access and strip_vm_host_access (store/vm_config.cpp):
 * the app previews packages and merges backups itself, so it has to see the same list the
 * daemon would act on. {@link #strip} removes exactly what {@link #findings} reports, so a
 * configuration without findings is left untouched.
 */
public final class VmHostAccess {
    public static final String SHARED_DIR = "shared_dir";
    public static final String ENVIRONMENT_VARIABLE = "environment_variable";
    public static final String EXTRA_OPTION = "extra_option";
    public static final String SERIAL_PORT = "serial_port";
    public static final String BOOT_FILE = "boot_file";

    private static final int DISPLAY_LIMIT = 512;
    private static final Set<String> HOST_SERIAL_BACKENDS = Set.of("FILE", "UNIX", "UNIX_STREAM", "PTY");
    private static final String[][] BOOT_FILES = {
        {"uefi", "firmware"}, {"uefi", "vars"}, {"linux", "kernel"}, {"linux", "initrd"},
    };

    private VmHostAccess() {
    }

    /** One option that reaches the host. */
    public static final class Finding {
        @NonNull
        public final String kind;
        /** The configuration key, e.g. shared_dirs[0] or boot.uefi.vars. */
        @NonNull
        public final String option;
        /** Bounded display text of the value. */
        @NonNull
        public final String value;
        /** shared_dir only: the host side runs as root (always under QEMU). */
        public final boolean rootAccess;

        Finding(@NonNull String kind, @NonNull String option, @NonNull String value, boolean rootAccess) {
            this.kind = kind;
            this.option = display(option);
            this.value = display(value);
            this.rootAccess = rootAccess;
        }
    }

    @NonNull
    public static List<Finding> findings(@NonNull JSONObject vm, @Nullable Predicate<String> trustedBootFile) {
        var result = new ArrayList<Finding>();
        // QEMU exports a directory as its own (root) user; crosvm maps it to the app unless root_access.
        boolean qemu = "QEMU".equals(upper(vm.optString("backend", "CROSVM")));
        entries(vm.opt("shared_dirs"), "shared_dirs", (option, dir) -> {
            if (!exportedDir(dir)) return;
            var row = (JSONObject) dir;
            result.add(new Finding(SHARED_DIR, option,
                fmt("%s (tag %s)", row.optString("path"), row.optString("tag")),
                qemu || row.optBoolean("root_access", false)));
        });
        var environment = vm.optJSONArray("environment_variables");
        if (environment != null) for (int i = 0; i < environment.length(); i++) {
            var entry = environment.opt(i);
            if (environmentEntry(entry))
                result.add(new Finding(ENVIRONMENT_VARIABLE, fmt("environment_variables[%d]", i), (String) entry, false));
        }
        var extra = vm.opt("extra_options");
        if (extra instanceof JSONArray || extra instanceof JSONObject) {
            entries(extra, "extra_options", (option, argument) -> result.add(new Finding(EXTRA_OPTION, option,
                argument instanceof String ? (String) argument : "(not a string)", false)));
        } else if (present(extra)) {
            result.add(new Finding(EXTRA_OPTION, "extra_options", "(invalid)", false));
        }
        var ports = vm.optJSONArray("serial_ports");
        if (ports != null) for (int i = 0; i < ports.length(); i++) {
            var port = ports.optJSONObject(i);
            if (hostSerialPort(port))
                result.add(new Finding(SERIAL_PORT, fmt("serial_ports[%d]", i),
                    fmt("%s %s", upper(port.optString("backend", "SINK")), port.optString("path")), false));
        }
        if (trustedBootFile != null) {
            var boot = vm.optJSONObject("boot");
            for (var file : BOOT_FILES) {
                var section = boot == null ? null : boot.optJSONObject(file[0]);
                var path = section == null ? "" : section.optString(file[1], "");
                if (!path.isEmpty() && !trustedBootFile.test(path))
                    result.add(new Finding(BOOT_FILE, fmt("boot.%s.%s", file[0], file[1]), path, false));
            }
        }
        return result;
    }

    /** Removes, in place, every option {@link #findings} reports with the same test. */
    public static void strip(@NonNull JSONObject vm, @Nullable Predicate<String> trustedBootFile) {
        var exported = new boolean[]{false};
        entries(vm.opt("shared_dirs"), "", (option, dir) -> exported[0] |= exportedDir(dir));
        if (exported[0]) vm.remove("shared_dirs");
        var environment = vm.optJSONArray("environment_variables");
        if (environment != null) for (int i = 0; i < environment.length(); i++) {
            if (environmentEntry(environment.opt(i))) {
                vm.remove("environment_variables");
                break;
            }
        }
        var extra = vm.opt("extra_options");
        if (extra instanceof JSONArray ? ((JSONArray) extra).length() > 0
            : extra instanceof JSONObject ? ((JSONObject) extra).length() > 0 : present(extra))
            vm.remove("extra_options");
        var ports = vm.optJSONArray("serial_ports");
        if (ports != null) for (int i = 0; i < ports.length(); i++) {
            var port = ports.optJSONObject(i);
            if (!hostSerialPort(port)) continue;
            // A PTY without a path is allocated by the VMM; the other backends become a sink.
            if (!"PTY".equals(upper(port.optString("backend", "SINK")))) put(port, "backend", "sink");
            port.remove("path");
        }
        var boot = vm.optJSONObject("boot");
        if (trustedBootFile != null && boot != null) for (var file : BOOT_FILES) {
            var section = boot.optJSONObject(file[0]);
            if (section == null) continue;
            var path = section.optString(file[1], "");
            if (!path.isEmpty() && !trustedBootFile.test(path)) section.remove(file[1]);
        }
    }

    // The VM backends accept both arrays and objects for these lists.
    private interface Visit {
        void visit(@NonNull String option, @Nullable Object value);
    }

    private static void entries(@Nullable Object value, @NonNull String key, @NonNull Visit visit) {
        if (value instanceof JSONArray) {
            var array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) visit.visit(fmt("%s[%d]", key, i), array.opt(i));
        } else if (value instanceof JSONObject) {
            var object = (JSONObject) value;
            // jsoncpp visits members sorted by name; keep the daemon's order.
            var names = new ArrayList<String>();
            var keys = object.keys();
            while (keys.hasNext()) names.add(keys.next());
            Collections.sort(names);
            for (var name : names) visit.visit(fmt("%s.%s", key, name), object.opt(name));
        }
    }

    // Exactly the entries crosvm and QEMU export.
    private static boolean exportedDir(@Nullable Object dir) {
        if (!(dir instanceof JSONObject)) return false;
        var row = (JSONObject) dir;
        return !row.optString("path", "").isEmpty() && !row.optString("tag", "").isEmpty();
    }

    // A superset of the entries the VM process environment receives.
    private static boolean environmentEntry(@Nullable Object entry) {
        return entry instanceof String && ((String) entry).indexOf('=') >= 0;
    }

    private static boolean hostSerialPort(@Nullable JSONObject port) {
        return port != null && HOST_SERIAL_BACKENDS.contains(upper(port.optString("backend", "SINK")))
            && !port.optString("path", "").isEmpty();
    }

    private static boolean present(@Nullable Object value) {
        return value != null && value != JSONObject.NULL;
    }

    @NonNull
    private static String upper(@NonNull String value) {
        return value.toUpperCase(Locale.ROOT);
    }

    private static void put(@NonNull JSONObject object, @NonNull String key, @NonNull Object value) {
        try {
            object.put(key, value);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Display text: no control characters, bounded. */
    @NonNull
    static String display(@NonNull String text) {
        var result = new StringBuilder();
        int i = 0;
        while (i < text.length() && result.length() < DISPLAY_LIMIT) {
            int point = text.codePointAt(i);
            result.appendCodePoint(point < 0x20 || point == 0x7f ? '?' : point);
            i += Character.charCount(point);
        }
        if (i < text.length()) result.append("...");
        return result.toString();
    }
}
