// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;

import android.annotation.SuppressLint;

import cn.classfun.droidvm.BuildConfig;

@SuppressLint("SdCardPath")
public final class Constants {
    public static final String APEX_VIRT_PATH = "/apex/com.android.virt";
    /**
     * Absolute path of this app's private data directory.
     *
     * <p>This is NOT a hardcoded {@code /data/data/<package>}: that is only valid
     * for the owner user (user 0). When DroidVM is installed in a work profile or
     * any other secondary user (Island, Shelter, ...) the real directory is
     * {@code /data/user/<userId>/<package>}, and {@code /data/data} inside the
     * app's own mount namespace need not even contain the package.
     *
     * <p>Resolved by {@link DataDir#init(Context)} from {@link Context#getDataDir()}
     * in {@code Application.attachBaseContext()}, which runs before any code in
     * this app and therefore before this class is initialised. The fallback below
     * only applies when there is no Application at all (plain JVM unit tests),
     * where the owner user is the correct assumption.
     */
    public static final String DATA_DIR = resolvedDataDir();

    private static String resolvedDataDir() {
        var resolved = DataDir.peek();
        return resolved != null ? resolved : fmt("/data/data/%s", BuildConfig.APPLICATION_ID);
    }
    public static final String PATH_MICRODROID_KERNEL = pathJoin(APEX_VIRT_PATH, "/etc/fs/microdroid_kernel");
    public static final String PATH_MICRODROID_INITRD = pathJoin(APEX_VIRT_PATH, "/etc/microdroid_initrd_normal.img");
    public static final String PATH_MICRODROID_INITRD_DEBUG = pathJoin(APEX_VIRT_PATH, "/etc/microdroid_initrd_debuggable.img");
    public static final String PATH_BUILTIN_KERNEL = pathJoin(DATA_DIR, "/usr/share/droidvm/vmlinuz");
    public static final String PATH_BUILTIN_INITRD = pathJoin(DATA_DIR, "/usr/share/droidvm/initramfs.img");
    public static final String PATH_EDK2_FIRMWARE = pathJoin(DATA_DIR, "/usr/share/droidvm/edk2-gunyah.fd");
    public static final String PATH_EDK2_QEMU_FIRMWARE = pathJoin(DATA_DIR, "/usr/share/droidvm/edk2-qemu.fd");
    public static final String PATH_EDK2_VARS = pathJoin(DATA_DIR, "/usr/share/droidvm/edk2-gunyah.vars.fd");
    /** crosvm arm64 pflash window: AARCH64_PLATFORM_MMIO_SIZE (8 MiB). */
    public static final long PFLASH_MAX_SIZE = 8L * 1024 * 1024;
    public static final String GITHUB_ISSUE_URL = "https://github.com/Droid-VM/DroidVM/issues";
    // droidvm + daemon launcher + native droidvmd are CMake-built APK assets. The
    // third-party daemons (gvswitch/pbridge/bridgedhcp/netbox) and lbx now
    // arrive via the prebuilt tar.xz, extracted to DATA/bin/<name>.
    public static final String[] BINARIES_BUILT = {"droidvm", "daemon", "droidvmd"};
    /**
     * IFA_RT_PRIORITY magic that pbridge tags its ND/ARP-offload proxy
     * addresses with (its --offload-workaround-magic). Host-IP discovery
     * excludes addresses carrying this metric: they are guest addresses
     * pbridge parks on the uplink, not the phone's own addresses.
     */
    public static final long PBRIDGE_OFFLOAD_MAGIC = 4243672773L;

    private Constants() {
    }
}
