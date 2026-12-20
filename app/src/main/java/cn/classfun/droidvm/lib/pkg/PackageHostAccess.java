// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.pkg;

import static cn.classfun.droidvm.lib.Constants.ADB_DATA_DIR;
import static cn.classfun.droidvm.lib.Constants.PATH_BUILTIN_INITRD;
import static cn.classfun.droidvm.lib.Constants.PATH_BUILTIN_KERNEL;
import static cn.classfun.droidvm.lib.Constants.PATH_EDK2_FIRMWARE;
import static cn.classfun.droidvm.lib.Constants.PATH_EDK2_QEMU_FIRMWARE;
import static cn.classfun.droidvm.lib.Constants.PATH_EDK2_VARS;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;

import androidx.annotation.NonNull;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import cn.classfun.droidvm.lib.store.vm.VmHostAccess;

/**
 * The host access a VM package would bring in, as droidvmd's pkg::package_host_access sees it:
 * vm_import removes these options unless the request carries accept_host_access, so the import
 * screen asks with the same list in front of the user.
 */
public final class PackageHostAccess {
    // pkg::builtin_boot_file: files the app ships, which export leaves out of packages.
    private static final Set<String> BUILTIN_BOOT_FILES = Set.of(
        PATH_BUILTIN_KERNEL, PATH_BUILTIN_INITRD, PATH_EDK2_FIRMWARE, PATH_EDK2_VARS, PATH_EDK2_QEMU_FIRMWARE,
        pathJoin(ADB_DATA_DIR, "usr/share/droidvm/vmlinuz"),
        pathJoin(ADB_DATA_DIR, "usr/share/droidvm/initramfs.img"),
        pathJoin(ADB_DATA_DIR, "usr/share/droidvm/edk2-gunyah.fd"),
        pathJoin(ADB_DATA_DIR, "usr/share/droidvm/edk2-gunyah.vars.fd"),
        pathJoin(ADB_DATA_DIR, "usr/share/droidvm/edk2-qemu.fd"),
        "/apex/com.android.virt/etc/fs/microdroid_kernel",
        "/apex/com.android.virt/etc/microdroid_initrd_normal.img",
        "/apex/com.android.virt/etc/microdroid_initrd_debuggable.img");

    private PackageHostAccess() {
    }

    @NonNull
    public static List<VmHostAccess.Finding> of(@NonNull PackageManifest manifest) throws JSONException {
        var vm = new JSONObject(manifest.vm.toJson().toString());
        // The import points these at the files extracted from the package.
        var supplied = new HashSet<String>();
        for (var boot : manifest.boots) if (boot.kind != null) supplied.add(boot.kind);
        var boot = vm.optJSONObject("boot");
        if (boot != null) {
            var uefi = boot.optJSONObject("uefi");
            var linux = boot.optJSONObject("linux");
            if (supplied.contains("uefi") && uefi != null) uefi.remove("firmware");
            if (supplied.contains("kernel") && linux != null) linux.remove("kernel");
            if (supplied.contains("initrd") && linux != null) linux.remove("initrd");
        }
        return VmHostAccess.findings(vm, BUILTIN_BOOT_FILES::contains);
    }
}
