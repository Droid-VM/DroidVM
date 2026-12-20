// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;

/**
 * Localized human-readable labels for BCD Advanced Mode object aliases,
 * element names, and {GUID}/{alias} reference extraction.
 */
public final class WindowsBcdLabels {
    private static final Pattern BRACE_REF_PATTERN = Pattern.compile("\\{[0-9a-zA-Z-]+\\}");

    private static final Map<String, Integer> ALIAS_RES = new LinkedHashMap<>();
    private static final Map<String, Integer> ELEMENT_RES = new LinkedHashMap<>();

    static {
        ALIAS_RES.put("{bootmgr}", R.string.windows_bcd_alias_bootmgr);
        ALIAS_RES.put("{bootloadersettings}", R.string.windows_bcd_alias_bootloadersettings);
        ALIAS_RES.put("{emssettings}", R.string.windows_bcd_alias_emssettings);
        ALIAS_RES.put("{dbgsettings}", R.string.windows_bcd_alias_dbgsettings);
        ALIAS_RES.put("{globalsettings}", R.string.windows_bcd_alias_globalsettings);
        ALIAS_RES.put("{resumeloadersettings}", R.string.windows_bcd_alias_resumeloadersettings);
        ALIAS_RES.put("{hypervisorsettings}", R.string.windows_bcd_alias_hypervisorsettings);
        ALIAS_RES.put("{badmemory}", R.string.windows_bcd_alias_badmemory);
        ALIAS_RES.put("{memdiag}", R.string.windows_bcd_alias_memdiag);
        ALIAS_RES.put("{ramdiskoptions}", R.string.windows_bcd_alias_ramdiskoptions);
        ALIAS_RES.put("{fwbootmgr}", R.string.windows_bcd_alias_fwbootmgr);
        ALIAS_RES.put("{ntldr}", R.string.windows_bcd_alias_ntldr);

        ELEMENT_RES.put("default", R.string.windows_bcd_el_default);
        ELEMENT_RES.put("description", R.string.windows_bcd_el_description);
        ELEMENT_RES.put("device", R.string.windows_bcd_el_device);
        ELEMENT_RES.put("osdevice", R.string.windows_bcd_el_osdevice);
        ELEMENT_RES.put("path", R.string.windows_bcd_el_path);
        ELEMENT_RES.put("systemroot", R.string.windows_bcd_el_systemroot);
        ELEMENT_RES.put("locale", R.string.windows_bcd_el_locale);
        ELEMENT_RES.put("timeout", R.string.windows_bcd_el_timeout);
        ELEMENT_RES.put("displayorder", R.string.windows_bcd_el_displayorder);
        ELEMENT_RES.put("toolsdisplayorder", R.string.windows_bcd_el_toolsdisplayorder);
        ELEMENT_RES.put("displaybootmenu", R.string.windows_bcd_el_displaybootmenu);
        ELEMENT_RES.put("inherit", R.string.windows_bcd_el_inherit);
        ELEMENT_RES.put("resumeobject", R.string.windows_bcd_el_resumeobject);
        ELEMENT_RES.put("nx", R.string.windows_bcd_el_nx);
        ELEMENT_RES.put("bootmenupolicy", R.string.windows_bcd_el_bootmenupolicy);
        ELEMENT_RES.put("hypervisorlaunchtype", R.string.windows_bcd_el_hypervisorlaunchtype);
        ELEMENT_RES.put("testsigning", R.string.windows_bcd_el_testsigning);
        ELEMENT_RES.put("nointegritychecks", R.string.windows_bcd_el_nointegritychecks);
        ELEMENT_RES.put("detecthal", R.string.windows_bcd_el_detecthal);
        ELEMENT_RES.put("winpe", R.string.windows_bcd_el_winpe);
        ELEMENT_RES.put("safeboot", R.string.windows_bcd_el_safeboot);
        ELEMENT_RES.put("ems", R.string.windows_bcd_el_ems);
        ELEMENT_RES.put("debug", R.string.windows_bcd_el_debug);
        ELEMENT_RES.put("bootdebug", R.string.windows_bcd_el_bootdebug);
        ELEMENT_RES.put("debugtype", R.string.windows_bcd_el_debugtype);
        ELEMENT_RES.put("debugport", R.string.windows_bcd_el_debugport);
        ELEMENT_RES.put("baudrate", R.string.windows_bcd_el_baudrate);
        ELEMENT_RES.put("debugaddress", R.string.windows_bcd_el_debugaddress);
        ELEMENT_RES.put("channel", R.string.windows_bcd_el_channel);
        ELEMENT_RES.put("targetname", R.string.windows_bcd_el_targetname);
        ELEMENT_RES.put("noumex", R.string.windows_bcd_el_noumex);
        ELEMENT_RES.put("debugstart", R.string.windows_bcd_el_debugstart);
        ELEMENT_RES.put("busparams", R.string.windows_bcd_el_busparams);
        ELEMENT_RES.put("hostip", R.string.windows_bcd_el_hostip);
        ELEMENT_RES.put("port", R.string.windows_bcd_el_port);
        ELEMENT_RES.put("dhcp", R.string.windows_bcd_el_dhcp);
        ELEMENT_RES.put("key", R.string.windows_bcd_el_key);
        ELEMENT_RES.put("dbgtransport", R.string.windows_bcd_el_dbgtransport);
        ELEMENT_RES.put("bootems", R.string.windows_bcd_el_bootems);
        ELEMENT_RES.put("emsport", R.string.windows_bcd_el_emsport);
        ELEMENT_RES.put("emsbaudrate", R.string.windows_bcd_el_emsbaudrate);
        ELEMENT_RES.put("isolatedcontext", R.string.windows_bcd_el_isolatedcontext);
        ELEMENT_RES.put("allowedinmemorysettings", R.string.windows_bcd_el_allowedinmemorysettings);
        ELEMENT_RES.put("recoveryenabled", R.string.windows_bcd_el_recoveryenabled);
        ELEMENT_RES.put("recoverysequence", R.string.windows_bcd_el_recoverysequence);
        ELEMENT_RES.put("customactions", R.string.windows_bcd_el_customactions);
    }

    private WindowsBcdLabels() {}

    @NonNull
    public static String formatElementName(
        @NonNull Context context,
        @NonNull String rawName,
        boolean readable
    ) {
        if (!readable) return rawName;
        Integer resId = ELEMENT_RES.get(rawName.trim().toLowerCase(Locale.ROOT));
        return resId != null ? context.getString(resId) : rawName;
    }

    @Nullable
    public static String formatAlias(@NonNull Context context, @Nullable String alias) {
        if (alias == null || alias.trim().isEmpty()) return null;
        Integer resId = ALIAS_RES.get(alias.trim().toLowerCase(Locale.ROOT));
        return resId != null ? context.getString(resId) : null;
    }

    @NonNull
    public static String formatObjectTitle(
        @NonNull Context context,
        @NonNull WindowsOperationClient.BcdObject obj,
        boolean readable
    ) {
        if (readable) {
            String aliasLabel = formatAlias(context, obj.alias);
            if (aliasLabel != null) return aliasLabel;
            if (!obj.description.isEmpty()) return obj.description;
            if (!obj.alias.isEmpty()) return obj.alias;
            return obj.id;
        }
        String base = WindowsDriverClasses.bcdObjectLabel(obj);
        if (!obj.alias.isEmpty() && !base.equalsIgnoreCase(obj.alias)) {
            return fmt("%s  %s", base, obj.alias);
        }
        return base;
    }

    @NonNull
    public static String formatElementValue(
        @NonNull Context context,
        @NonNull String rawName,
        @NonNull String rawValue,
        boolean readable
    ) {
        if (!readable) return rawValue;
        String trimmed = rawValue.trim();
        if (trimmed.isEmpty()) return rawValue;
        String key = rawName.trim().toLowerCase(Locale.ROOT);
        String low = trimmed.toLowerCase(Locale.ROOT);

        // Booleans ("Yes" / "No" / "True" / "False")
        if ("yes".equals(low) || "true".equals(low)) {
            return context.getString(R.string.windows_bcd_val_yes);
        }
        if ("no".equals(low) || "false".equals(low)) {
            return context.getString(R.string.windows_bcd_val_no);
        }

        // Locale elements
        if ("locale".equals(key) || "preferredlocale".equals(key)) {
            return WindowsLocaleHelper.formatLocale(context, trimmed);
        }

        // Boot menu policy
        if ("bootmenupolicy".equals(key)) {
            if ("standard".equals(low)) return context.getString(R.string.windows_bcd_val_standard);
            if ("legacy".equals(low)) return context.getString(R.string.windows_bcd_val_legacy);
        }

        // NX policy
        if ("nx".equals(key)) {
            switch (low) {
                case "optin": return context.getString(R.string.windows_bcd_nx_optin);
                case "optout": return context.getString(R.string.windows_bcd_nx_optout);
                case "alwayson": return context.getString(R.string.windows_bcd_nx_alwayson);
                case "alwaysoff": return context.getString(R.string.windows_bcd_nx_alwaysoff);
                default: break;
            }
        }

        // Hypervisor launch type
        if ("hypervisorlaunchtype".equals(key)) {
            if ("auto".equals(low)) return context.getString(R.string.windows_bcd_hypervisor_auto);
            if ("off".equals(low)) return context.getString(R.string.windows_bcd_hypervisor_off);
        }

        // SafeBoot
        if ("safeboot".equals(key)) {
            switch (low) {
                case "minimal": return context.getString(R.string.windows_bcd_safeboot_minimal);
                case "network": return context.getString(R.string.windows_bcd_safeboot_network);
                case "dsrepair": return context.getString(R.string.windows_bcd_safeboot_dsrepair);
                default: break;
            }
        }

        // Debug transport type
        if ("debugtype".equals(key)) {
            switch (low) {
                case "net": return context.getString(R.string.windows_bcd_debug_type_net);
                case "serial": return context.getString(R.string.windows_bcd_debug_type_serial);
                case "usb": return context.getString(R.string.windows_bcd_debug_type_usb);
                case "1394": return context.getString(R.string.windows_bcd_debug_type_1394);
                case "local": return context.getString(R.string.windows_bcd_debug_type_local);
                default: break;
            }
        }

        // Debug start policy
        if ("debugstart".equals(key)) {
            switch (low) {
                case "active": return context.getString(R.string.windows_bcd_val_debug_active);
                case "autoenable": return context.getString(R.string.windows_bcd_val_debug_autoenable);
                case "disable": return context.getString(R.string.windows_bcd_val_debug_disable);
                default: break;
            }
        }

        // PAE policy
        if ("pae".equals(key)) {
            switch (low) {
                case "default": return context.getString(R.string.windows_bcd_val_pae_default);
                case "forceenable": return context.getString(R.string.windows_bcd_val_pae_forceenable);
                case "forcedisable": return context.getString(R.string.windows_bcd_val_pae_forcedisable);
                default: break;
            }
        }

        // Integrity services / generic enable-disable enum
        if ("integrityservices".equals(key)) {
            if ("enable".equals(low)) return context.getString(R.string.windows_bcd_val_enable);
            if ("disable".equals(low)) return context.getString(R.string.windows_bcd_val_disable);
        }

        // Known standalone alias token
        String aliasLabel = formatAlias(context, trimmed);
        if (aliasLabel != null) {
            return aliasLabel;
        }
        return rawValue;
    }

    @NonNull
    public static List<String> extractBraceRefs(@Nullable String value) {
        List<String> refs = new ArrayList<>();
        if (value == null || value.isEmpty()) return refs;
        Matcher m = BRACE_REF_PATTERN.matcher(value);
        while (m.find()) {
            String token = m.group();
            if (!refs.contains(token)) refs.add(token);
        }
        return refs;
    }
}
