// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;

final class WindowsDriverClasses {
    private static final Map<String, Integer> CLASS_GUID_NAMES = new HashMap<>();

    static {
        CLASS_GUID_NAMES.put("{4d36e968-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_display);
        CLASS_GUID_NAMES.put("{4d36e972-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_net);
        CLASS_GUID_NAMES.put("{4d36e97b-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_storage);
        CLASS_GUID_NAMES.put("{4d36e967-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_disk);
        CLASS_GUID_NAMES.put("{4d36e97d-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_system);
        CLASS_GUID_NAMES.put("{4d36e96c-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_media);
        CLASS_GUID_NAMES.put("{36fc9e60-c465-11cf-8056-444553540000}", R.string.windows_drv_class_usb);
        CLASS_GUID_NAMES.put("{745a17a0-74d3-11d0-b6fe-00a0c90f57da}", R.string.windows_drv_class_hid);
        CLASS_GUID_NAMES.put("{4d36e96e-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_monitor);
        CLASS_GUID_NAMES.put("{4d36e979-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_printer);
        CLASS_GUID_NAMES.put("{f2e7dd72-6468-4e36-b6f1-6488f42c1b52}", R.string.windows_drv_class_firmware);
        CLASS_GUID_NAMES.put("{5c4c3332-344d-483c-8739-259e934c9cc8}", R.string.windows_drv_class_software);
        CLASS_GUID_NAMES.put("{c166523c-fe0c-4a94-a586-f1a80cfbbf3e}", R.string.windows_drv_class_audio_endpoint);
        CLASS_GUID_NAMES.put("{5989fce8-9cd0-467d-8a6a-5419e31529d4}", R.string.windows_drv_class_audio_apo);
        CLASS_GUID_NAMES.put("{4d36e96f-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_mouse);
        CLASS_GUID_NAMES.put("{4d36e96b-e325-11ce-bfc1-08002be10318}", R.string.windows_drv_class_keyboard);
        CLASS_GUID_NAMES.put("{e0cbf06c-cd8b-4647-bb8a-263b43f0f974}", R.string.windows_drv_class_bluetooth);
        CLASS_GUID_NAMES.put("{50127dc3-0f36-415e-a6cc-4cb3be910b65}", R.string.windows_drv_class_processor);
        CLASS_GUID_NAMES.put("{72631e54-78a4-11d0-bcf7-00aa00b7b32a}", R.string.windows_drv_class_battery);
    }

    private WindowsDriverClasses() {}

    @NonNull
    static String classDisplayName(@NonNull Context context, String classGuid) {
        if (classGuid == null || classGuid.isEmpty()) {
            return context.getString(R.string.windows_drv_class_other);
        }
        String norm = classGuid.trim().toLowerCase(Locale.ROOT);
        if (!norm.startsWith("{")) norm = fmt("{%s}", norm);
        Integer resId = CLASS_GUID_NAMES.get(norm);
        if (resId != null) {
            return context.getString(resId);
        }
        return context.getString(R.string.windows_drv_class_other);
    }

    @NonNull
    static String formatDate(long dateUnix) {
        if (dateUnix <= 0) return "-";
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy/MM/dd", Locale.ROOT);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(dateUnix * 1000L));
    }

    enum BcdCategory {
        BOOTMGR(R.string.windows_bcd_cat_bootmgr),
        APPLICATION(R.string.windows_bcd_cat_application),
        RESUME(R.string.windows_bcd_cat_resume),
        TOOLS(R.string.windows_bcd_cat_tools),
        INHERITABLE(R.string.windows_bcd_cat_inheritable),
        DEVICE(R.string.windows_bcd_cat_device);

        @StringRes
        final int titleRes;

        BcdCategory(@StringRes int titleRes) {
            this.titleRes = titleRes;
        }
    }

    @NonNull
    static BcdCategory classifyBcdObject(@NonNull WindowsOperationClient.BcdObject obj) {
        String alias = obj.alias.toLowerCase(Locale.ROOT);
        String type = obj.type.toLowerCase(Locale.ROOT);
        if ("{bootmgr}".equals(alias) || type.contains("bootmgr")) {
            return BcdCategory.BOOTMGR;
        }
        if (type.contains("resume") || alias.contains("resume")) {
            return BcdCategory.RESUME;
        }
        if ("{memdiag}".equals(alias) || type.contains("memdiag") || type.contains("tool")) {
            return BcdCategory.TOOLS;
        }
        if (type.contains("inherit") || alias.contains("settings")) {
            return BcdCategory.INHERITABLE;
        }
        if (type.contains("device") || alias.contains("ramdisk")) {
            return BcdCategory.DEVICE;
        }
        return BcdCategory.APPLICATION;
    }

    static boolean isOsLoader(@NonNull WindowsOperationClient.BcdObject obj) {
        if (classifyBcdObject(obj) != BcdCategory.APPLICATION) return false;
        String type = obj.type.toLowerCase(Locale.ROOT);
        if (type.contains("osloader")) return true;
        String path = obj.element("path").toLowerCase(Locale.ROOT);
        String sysroot = obj.element("systemroot");
        return path.contains("winload") || !sysroot.isEmpty();
    }

    @NonNull
    static String bcdObjectLabel(@NonNull WindowsOperationClient.BcdObject obj) {
        if (!obj.description.isEmpty()) return obj.description;
        String desc = obj.element("description");
        if (!desc.isEmpty()) return desc;
        if (!obj.alias.isEmpty()) return obj.alias;
        return obj.id;
    }

    static boolean parseBcdBool(String value) {
        if (value == null) return false;
        String v = value.trim().toLowerCase(Locale.ROOT);
        return "yes".equals(v) || "true".equals(v) || "on".equals(v) || "1".equals(v);
    }
}
