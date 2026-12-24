package cn.classfun.droidvm.ui.windows;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import cn.classfun.droidvm.R;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Helper for formatting Windows language tags (e.g. "English (US) (en-US)"),
 * Windows edition identifiers, and localized BCD enum values.
 */
public final class WindowsLocaleHelper {
    public static final String CUSTOM_VALUE = "__custom__";

    public static final String[] PRESET_LOCALE_TAGS = {
        "zh-CN",
        "en-US",
        "zh-TW",
        "zh-HK",
        "en-GB",
        "ja-JP",
        "ko-KR",
        "de-DE",
        "fr-FR",
        "es-ES",
        "ru-RU",
        "pt-BR",
        "it-IT",
        "ar-SA",
    };

    private static final Map<String, Integer> LOCALE_RES_MAP = new LinkedHashMap<>();
    private static final Map<String, String> LCID_TO_TAG = new LinkedHashMap<>();
    private static final Map<String, Integer> EDITION_RES_MAP = new LinkedHashMap<>();
    private static final Map<String, Integer> CBS_STATE_RES_MAP = new LinkedHashMap<>();
    private static final Map<String, Integer> CERT_STORE_RES_MAP = new LinkedHashMap<>();
    private static final Map<String, Integer> WUC_CLASS_RES_MAP = new LinkedHashMap<>();

    static {
        LOCALE_RES_MAP.put("zh-cn", R.string.windows_locale_zh_cn);
        LOCALE_RES_MAP.put("en-us", R.string.windows_locale_en_us);
        LOCALE_RES_MAP.put("zh-tw", R.string.windows_locale_zh_tw);
        LOCALE_RES_MAP.put("zh-hk", R.string.windows_locale_zh_hk);
        LOCALE_RES_MAP.put("en-gb", R.string.windows_locale_en_gb);
        LOCALE_RES_MAP.put("ja-jp", R.string.windows_locale_ja_jp);
        LOCALE_RES_MAP.put("ko-kr", R.string.windows_locale_ko_kr);
        LOCALE_RES_MAP.put("de-de", R.string.windows_locale_de_de);
        LOCALE_RES_MAP.put("fr-fr", R.string.windows_locale_fr_fr);
        LOCALE_RES_MAP.put("es-es", R.string.windows_locale_es_es);
        LOCALE_RES_MAP.put("ru-ru", R.string.windows_locale_ru_ru);
        LOCALE_RES_MAP.put("pt-br", R.string.windows_locale_pt_br);
        LOCALE_RES_MAP.put("it-it", R.string.windows_locale_it_it);
        LOCALE_RES_MAP.put("ar-sa", R.string.windows_locale_ar_sa);

        LCID_TO_TAG.put("0804", "zh-CN");
        LCID_TO_TAG.put("0409", "en-US");
        LCID_TO_TAG.put("0404", "zh-TW");
        LCID_TO_TAG.put("0c04", "zh-HK");
        LCID_TO_TAG.put("1004", "zh-SG");
        LCID_TO_TAG.put("0809", "en-GB");
        LCID_TO_TAG.put("0411", "ja-JP");
        LCID_TO_TAG.put("0412", "ko-KR");
        LCID_TO_TAG.put("0407", "de-DE");
        LCID_TO_TAG.put("040c", "fr-FR");
        LCID_TO_TAG.put("0c0a", "es-ES");
        LCID_TO_TAG.put("040a", "es-ES");
        LCID_TO_TAG.put("0419", "ru-RU");
        LCID_TO_TAG.put("0416", "pt-BR");
        LCID_TO_TAG.put("0816", "pt-PT");
        LCID_TO_TAG.put("0410", "it-IT");
        LCID_TO_TAG.put("0401", "ar-SA");
        LCID_TO_TAG.put("0413", "nl-NL");
        LCID_TO_TAG.put("0415", "pl-PL");
        LCID_TO_TAG.put("041f", "tr-TR");
        LCID_TO_TAG.put("041d", "sv-SE");
        LCID_TO_TAG.put("041e", "th-TH");
        LCID_TO_TAG.put("042a", "vi-VN");
        LCID_TO_TAG.put("0422", "uk-UA");

        EDITION_RES_MAP.put("professional", R.string.windows_edition_pro);
        EDITION_RES_MAP.put("pro", R.string.windows_edition_pro);
        EDITION_RES_MAP.put("professionaln", R.string.windows_edition_pro_n);
        EDITION_RES_MAP.put("professionalsinglelanguage", R.string.windows_edition_pro_sl);
        EDITION_RES_MAP.put("professionalcountryspecific", R.string.windows_edition_pro_china);
        EDITION_RES_MAP.put("core", R.string.windows_edition_home);
        EDITION_RES_MAP.put("home", R.string.windows_edition_home);
        EDITION_RES_MAP.put("coren", R.string.windows_edition_home_n);
        EDITION_RES_MAP.put("corecountryspecific", R.string.windows_edition_home_china);
        EDITION_RES_MAP.put("coresinglelanguage", R.string.windows_edition_home_sl);
        EDITION_RES_MAP.put("education", R.string.windows_edition_edu);
        EDITION_RES_MAP.put("educationn", R.string.windows_edition_edu_n);
        EDITION_RES_MAP.put("enterprise", R.string.windows_edition_ent);
        EDITION_RES_MAP.put("enterprisen", R.string.windows_edition_ent_n);
        EDITION_RES_MAP.put("enterprises", R.string.windows_edition_ent_ltsc);
        EDITION_RES_MAP.put("enterprisesn", R.string.windows_edition_ent_ltsc_n);
        EDITION_RES_MAP.put("enterpriseg", R.string.windows_edition_ent_g);
        EDITION_RES_MAP.put("enterpriseeval", R.string.windows_edition_ent_eval);
        EDITION_RES_MAP.put("enterpriseseval", R.string.windows_edition_ent_ltsc_eval);
        EDITION_RES_MAP.put("professionalworkstation", R.string.windows_edition_pro_workstation);
        EDITION_RES_MAP.put("professionalworkstationn", R.string.windows_edition_pro_workstation);
        EDITION_RES_MAP.put("professionaleducation", R.string.windows_edition_pro_edu);
        EDITION_RES_MAP.put("professionaleducationn", R.string.windows_edition_pro_edu);
        EDITION_RES_MAP.put("cloudedition", R.string.windows_edition_cloud);
        EDITION_RES_MAP.put("cloudeditionn", R.string.windows_edition_cloud_n);
        EDITION_RES_MAP.put("cloud", R.string.windows_edition_cloud);
        EDITION_RES_MAP.put("iotenterprise", R.string.windows_edition_iot_ent);
        EDITION_RES_MAP.put("iotenterprisek", R.string.windows_edition_iot_ent);
        EDITION_RES_MAP.put("iotenterprises", R.string.windows_edition_iot_ent_ltsc);
        EDITION_RES_MAP.put("iotenterprisesk", R.string.windows_edition_iot_ent_ltsc);
        EDITION_RES_MAP.put("serverstandard", R.string.windows_edition_server_std);
        EDITION_RES_MAP.put("serverdatacenter", R.string.windows_edition_server_dc);
        EDITION_RES_MAP.put("serverrdsh", R.string.windows_edition_ent_multisession);
        EDITION_RES_MAP.put("windowspe", R.string.windows_edition_winpe);

        CBS_STATE_RES_MAP.put("installed", R.string.windows_cbs_state_installed);
        CBS_STATE_RES_MAP.put("superseded", R.string.windows_cbs_state_superseded);
        CBS_STATE_RES_MAP.put("staged", R.string.windows_cbs_state_staged);
        CBS_STATE_RES_MAP.put("absent", R.string.windows_cbs_state_absent);
        CBS_STATE_RES_MAP.put("notpresent", R.string.windows_cbs_state_absent);
        CBS_STATE_RES_MAP.put("enabled", R.string.windows_cbs_state_enabled);
        CBS_STATE_RES_MAP.put("disabled", R.string.windows_cbs_state_disabled);
        CBS_STATE_RES_MAP.put("enablepending", R.string.windows_cbs_state_enable_pending);
        CBS_STATE_RES_MAP.put("disablepending", R.string.windows_cbs_state_disable_pending);
        CBS_STATE_RES_MAP.put("installpending", R.string.windows_cbs_state_install_pending);
        CBS_STATE_RES_MAP.put("uninstallpending", R.string.windows_cbs_state_uninstall_pending);
        CBS_STATE_RES_MAP.put("removed", R.string.windows_cbs_state_removed);
        CBS_STATE_RES_MAP.put("disabledwithpayloadremoved", R.string.windows_cbs_state_disabled_removed);
        CBS_STATE_RES_MAP.put("partiallyinstalled", R.string.windows_cbs_state_partially_installed);
        CBS_STATE_RES_MAP.put("unknown", R.string.windows_cbs_state_unknown);
        CBS_STATE_RES_MAP.put("healthy", R.string.windows_winsxs_health_healthy);
        CBS_STATE_RES_MAP.put("repairable", R.string.windows_winsxs_health_repairable);
        CBS_STATE_RES_MAP.put("nonrepairable", R.string.windows_winsxs_health_nonrepairable);

        CERT_STORE_RES_MAP.put("root", R.string.windows_cert_store_root);
        CERT_STORE_RES_MAP.put("trustedpublisher", R.string.windows_cert_store_trusted_publisher);
        CERT_STORE_RES_MAP.put("ca", R.string.windows_cert_store_ca);
        CERT_STORE_RES_MAP.put("trustedpeople", R.string.windows_cert_store_trusted_people);
        CERT_STORE_RES_MAP.put("disallowed", R.string.windows_cert_store_disallowed);
        CERT_STORE_RES_MAP.put("my", R.string.windows_cert_store_my);

        WUC_CLASS_RES_MAP.put("drivers", R.string.windows_wuc_class_drivers);
        WUC_CLASS_RES_MAP.put("security updates", R.string.windows_wuc_class_security);
        WUC_CLASS_RES_MAP.put("critical updates", R.string.windows_wuc_class_critical);
        WUC_CLASS_RES_MAP.put("updates", R.string.windows_wuc_class_updates);
        WUC_CLASS_RES_MAP.put("update rollups", R.string.windows_wuc_class_rollups);
        WUC_CLASS_RES_MAP.put("feature packs", R.string.windows_wuc_class_feature_packs);
        WUC_CLASS_RES_MAP.put("upgrades", R.string.windows_wuc_class_upgrades);
        WUC_CLASS_RES_MAP.put("service packs", R.string.windows_wuc_class_service_packs);
        WUC_CLASS_RES_MAP.put("definition updates", R.string.windows_wuc_class_definitions);
    }

    public static final class ChoiceList {
        @NonNull public final String[] labels;
        @NonNull public final String[] values;

        public ChoiceList(@NonNull String[] labels, @NonNull String[] values) {
            this.labels = labels;
            this.values = values;
        }
    }

    private WindowsLocaleHelper() {}

    @NonNull
    public static String formatLocale(@NonNull Context context, @Nullable String rawTag) {
        String tag = rawTag == null ? "" : rawTag.trim();
        if (tag.isEmpty()) return "";
        String key = tag.replace('_', '-').toLowerCase(Locale.ROOT);
        Integer resId = LOCALE_RES_MAP.get(key);
        if (resId != null) {
            return fmt("%s(%s)", context.getString(resId), canonicalizeTag(tag));
        }
        Locale parsed = Locale.forLanguageTag(tag.replace('_', '-'));
        String display = parsed.getDisplayName(Locale.getDefault());
        if (display != null && !display.trim().isEmpty() && !display.equalsIgnoreCase(tag)) {
            return fmt("%s(%s)", display.trim(), canonicalizeTag(tag));
        }
        return tag;
    }

    @NonNull
    public static String canonicalizeTag(@NonNull String tag) {
        String trimmed = tag.trim().replace('_', '-');
        int dash = trimmed.indexOf('-');
        if (dash > 0 && dash < trimmed.length() - 1) {
            String lang = trimmed.substring(0, dash).toLowerCase(Locale.ROOT);
            String rest = trimmed.substring(dash + 1);
            if (rest.length() == 2) {
                return fmt("%s-%s", lang, rest.toUpperCase(Locale.ROOT));
            }
            return fmt("%s-%s", lang, rest);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    @NonNull
    public static ChoiceList buildLocaleChoices(
            @NonNull Context context, @Nullable List<String> availableTags) {
        List<String> values = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        if (availableTags != null && !availableTags.isEmpty()) {
            for (String tag : availableTags) {
                if (tag == null || tag.trim().isEmpty()) continue;
                String canonical = canonicalizeTag(tag);
                String lower = canonical.toLowerCase(Locale.ROOT);
                if (seen.contains(lower)) continue;
                seen.add(lower);
                values.add(canonical);
                labels.add(formatLocale(context, canonical));
            }
        } else {
            for (String tag : PRESET_LOCALE_TAGS) {
                values.add(tag);
                labels.add(formatLocale(context, tag));
            }
        }
        values.add(CUSTOM_VALUE);
        labels.add(context.getString(R.string.windows_locale_custom));
        return new ChoiceList(labels.toArray(new String[0]), values.toArray(new String[0]));
    }

    public static int findLocaleIndex(@NonNull String[] values, @Nullable String rawTag) {
        if (rawTag == null || rawTag.trim().isEmpty()) return -1;
        String target = rawTag.trim().replace('_', '-');
        for (int i = 0; i < values.length; i++) {
            if (!CUSTOM_VALUE.equals(values[i]) && values[i].equalsIgnoreCase(target)) {
                return i;
            }
        }
        return -1;
    }

    @NonNull
    public static String formatEdition(
            @NonNull Context context, @Nullable String editionId, @Nullable String fallbackName) {
        String key = editionId == null ? "" : editionId.trim().toLowerCase(Locale.ROOT)
                .replace("-", "").replace("_", "").replace(" ", "");
        Integer resId = EDITION_RES_MAP.get(key);
        if (resId != null) {
            return context.getString(resId);
        }
        if (fallbackName != null && !fallbackName.trim().isEmpty()) {
            String fb = fallbackName.trim();
            String fbKey = fb.toLowerCase(Locale.ROOT)
                    .replace("windows 11 ", "")
                    .replace("windows 10 ", "")
                    .replace("windows ", "")
                    .replace("-", "")
                    .replace("_", "")
                    .replace(" ", "");
            Integer fbRes = EDITION_RES_MAP.get(fbKey);
            if (fbRes != null) {
                return context.getString(fbRes);
            }
            return fb;
        }
        return editionId == null ? "" : editionId.trim();
    }

    @NonNull
    public static String formatEditionWithCode(@NonNull Context context, @Nullable String editionId) {
        String raw = editionId == null ? "" : editionId.trim();
        if (raw.isEmpty() || "-".equals(raw)) return "-";
        String label = formatEdition(context, raw, raw);
        if (!label.equalsIgnoreCase(raw)) {
            return fmt("%s (%s)", label, raw);
        }
        return raw;
    }

    @NonNull
    public static String formatLocaleOrLcid(@NonNull Context context, @Nullable String raw) {
        String val = raw == null ? "" : raw.trim();
        if (val.isEmpty() || "-".equals(val)) return "-";
        String lower = val.toLowerCase(Locale.ROOT);
        if (lower.startsWith("0x")) lower = lower.substring(2);
        if (lower.matches("[0-9a-f]+")) {
            while (lower.length() > 4 && lower.startsWith("0")) lower = lower.substring(1);
            while (lower.length() < 4) lower = fmt("0%s", lower);
        }
        String mappedTag = LCID_TO_TAG.get(lower);
        if (mappedTag != null) {
            return formatLocale(context, mappedTag);
        }
        return formatLocale(context, val);
    }

    @NonNull
    public static String formatInputLocale(@NonNull Context context, @Nullable String raw) {
        String val = raw == null ? "" : raw.trim();
        if (val.isEmpty() || "-".equals(val)) return "-";
        String lcidPart = val;
        int colon = val.indexOf(':');
        if (colon > 0) {
            lcidPart = val.substring(0, colon).trim();
        }
        String formatted = formatLocaleOrLcid(context, lcidPart);
        if (!formatted.equalsIgnoreCase(lcidPart)) {
            return fmt("%s (%s)", formatted, val);
        }
        return val;
    }

    @NonNull
    public static String formatHealthDetail(@NonNull Context context, @Nullable String rawDetail) {
        String raw = rawDetail == null ? "" : rawDetail.trim();
        if (raw.isEmpty()) return "";
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.contains("no component store corruption detected")) {
            return context.getString(R.string.windows_winsxs_health_no_corruption);
        }
        if (lower.contains("component store is repairable")) {
            return context.getString(R.string.windows_winsxs_health_repairable_detail);
        }
        return raw;
    }

    @NonNull
    public static String formatOperationPhase(@NonNull Context context, @Nullable String rawPhase) {
        String raw = rawPhase == null ? "" : rawPhase.trim();
        if (raw.isEmpty()) return context.getString(R.string.windows_tools_running);
        String key = raw.toLowerCase(Locale.ROOT).replace('-', '_');
        switch (key) {
            case "queued":
            case "starting":
            case "running":
                return context.getString(R.string.windows_tools_running);
            case "inspect_disk":
                return context.getString(R.string.windows_op_phase_inspect_disk);
            case "verify_disk":
                return context.getString(R.string.windows_op_phase_verify_disk);
            case "catalog_search":
                return context.getString(R.string.windows_op_phase_catalog_search);
            case "catalog_files":
                return context.getString(R.string.windows_op_phase_catalog_files);
            case "catalog_download":
                return context.getString(R.string.windows_op_phase_catalog_download);
            case "catalog_install_driver":
                return context.getString(R.string.windows_op_phase_catalog_install_driver);
            case "list_features":
                return context.getString(R.string.windows_op_phase_list_features);
            case "list_packages":
                return context.getString(R.string.windows_op_phase_list_packages);
            case "add_package":
                return context.getString(R.string.windows_op_phase_add_package);
            case "remove_package":
                return context.getString(R.string.windows_op_phase_remove_package);
            case "list_capabilities":
                return context.getString(R.string.windows_op_phase_list_capabilities);
            case "list_appx":
                return context.getString(R.string.windows_op_phase_list_appx);
            case "get_system_state":
                return context.getString(R.string.windows_op_phase_get_system_state);
            case "component_maintenance":
                return context.getString(R.string.windows_op_phase_component_maintenance);
            case "reg_list":
                return context.getString(R.string.windows_op_phase_reg_list);
            case "reg_set":
            case "reg_create_key":
            case "reg_delete_key":
            case "reg_delete_value":
                return context.getString(R.string.windows_op_phase_reg_write);
            case "uup_servicing_plan":
                return context.getString(R.string.windows_op_phase_uup_plan);
            case "fetch":
            case "download":
                return context.getString(R.string.windows_op_phase_fetch);
            case "select_revision":
            case "sync_updates":
                return context.getString(R.string.windows_op_phase_select_revision);
            case "read_manifest":
                return context.getString(R.string.windows_op_phase_read_manifest);
            case "select_edition":
                return context.getString(R.string.windows_op_phase_select_edition);
            case "resolve_cbs_parents":
                return context.getString(R.string.windows_op_phase_resolve_cbs_parents);
            case "preflight_servicing_stack":
                return context.getString(R.string.windows_op_phase_preflight_servicing_stack);
            case "plan_download":
                return context.getString(R.string.windows_op_phase_plan_download);
            case "resolve":
                return context.getString(R.string.windows_op_phase_resolve);
            case "transfer":
            case "resume_transfer":
                return context.getString(R.string.windows_op_phase_transfer);
            case "verify_package":
            case "verify_resources":
            case "verified_files":
                return context.getString(R.string.windows_op_phase_verify_package);
            case "index_cabinets":
                return context.getString(R.string.windows_op_phase_index_cabinets);
            case "preflight_image":
                return context.getString(R.string.windows_op_phase_preflight_image);
            case "partition":
                return context.getString(R.string.windows_op_phase_partition);
            case "format":
                return context.getString(R.string.windows_op_phase_format);
            case "apply_windows":
            case "build_disk":
            case "uup_build":
                return context.getString(R.string.windows_op_phase_apply_windows);
            case "service_windows":
                return context.getString(R.string.windows_op_phase_service_windows);
            case "read_canonical_cbs_state":
                return context.getString(R.string.windows_op_phase_read_cbs_state);
            case "select_servicing_stack":
            case "stage_servicing_stack":
                return context.getString(R.string.windows_op_phase_servicing_stack);
            case "resolve_cbs_transaction":
                return context.getString(R.string.windows_op_phase_cbs_transaction);
            case "read_express_index":
            case "reconstruct_component":
                return context.getString(R.string.windows_op_phase_reconstruct);
            case "stage_package_content":
            case "install_package_content":
            case "install_rollup_payloads":
                return context.getString(R.string.windows_op_phase_install_payloads);
            case "configure_boot":
                return context.getString(R.string.windows_op_phase_configure_boot);
            case "verify":
            case "verify_ntfs_projection":
            case "verify_serviced_image":
                return context.getString(R.string.windows_op_phase_verify_image);
            case "commit":
                return context.getString(R.string.windows_op_phase_commit);
            case "convert_disk":
                return context.getString(R.string.windows_op_phase_convert_disk);
            case "set_tweaks":
                return context.getString(R.string.windows_op_phase_set_tweaks);
            case "set_unattend":
                return context.getString(R.string.windows_op_phase_set_unattend);
            case "add_certificate":
                return context.getString(R.string.windows_op_phase_add_certificate);
            case "add_builtin_drivers":
                return context.getString(R.string.windows_op_phase_add_builtin_drivers);
            case "add_root_device":
                return context.getString(R.string.windows_op_phase_add_root_device);
            case "add_driver":
                return context.getString(R.string.windows_op_phase_add_driver);
            case "scan_windows":
                return context.getString(R.string.windows_op_phase_inspect_disk);
            case "uup_iso":
            case "write_iso":
                return context.getString(R.string.windows_op_phase_export_iso);
            case "uup_wim":
            case "export_wim":
            case "write_wim":
                return context.getString(R.string.windows_op_phase_export_wim);
            case "uup_esd":
            case "export_esd":
            case "write_esd":
                return context.getString(R.string.windows_op_phase_export_esd);
            case "disk_fs_read":
            case "list_disk_files":
                return context.getString(R.string.windows_op_phase_disk_fs_read);
            case "disk_fs_extract":
                return context.getString(R.string.windows_op_phase_disk_fs_extract);
            case "disk_fs_write":
            case "disk_fs_mkdir":
            case "disk_fs_delete":
            case "disk_fs_rename":
            case "disk_fs_clear_dirty":
                return context.getString(R.string.windows_op_phase_disk_fs_write);
            default:
                return raw;
        }
    }

    @NonNull
    public static String formatCbsState(@NonNull Context context, @Nullable String rawState) {
        String raw = rawState == null ? "" : rawState.trim();
        if (raw.isEmpty()) return "";
        String key = raw.toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "").replace("-", "");
        Integer resId = CBS_STATE_RES_MAP.get(key);
        return resId != null ? context.getString(resId) : raw;
    }

    @NonNull
    public static String formatCertStore(@NonNull Context context, @Nullable String store) {
        String raw = store == null ? "" : store.trim();
        if (raw.isEmpty()) return "";
        Integer resId = CERT_STORE_RES_MAP.get(raw.toLowerCase(Locale.ROOT));
        if (resId != null) {
            return fmt("%s (%s)", context.getString(resId), raw);
        }
        return raw;
    }

    @NonNull
    public static String formatWucClassification(@NonNull Context context, @Nullable String classification) {
        String raw = classification == null ? "" : classification.trim();
        if (raw.isEmpty()) return "";
        Integer resId = WUC_CLASS_RES_MAP.get(raw.toLowerCase(Locale.ROOT));
        return resId != null ? context.getString(resId) : raw;
    }

    /**
     * Converts a raw CBS package identity (e.g. {@code Package_for_RollupFix~31bf3856ad364e35~arm64~~26100.9457.1.12})
     * into a concise, human-readable title while keeping the raw identity available for details.
     */
    @NonNull
    public static String formatCbsPackageName(@NonNull Context context, @Nullable String identity) {
        String raw = identity == null ? "" : identity.trim();
        if (raw.isEmpty()) return "";
        String[] parts = raw.split("~", -1);
        String base = parts[0];
        String langPart = parts.length > 3 ? parts[3].trim() : "";

        String lower = base.toLowerCase(Locale.ROOT);
        if (lower.startsWith("package_for_rollupfix")) {
            return context.getString(R.string.windows_pkg_readable_rollup);
        }
        if (lower.startsWith("package_for_servicingstack")) {
            return context.getString(R.string.windows_pkg_readable_ssu);
        }
        if (lower.startsWith("package_for_dotnetrollup")) {
            return context.getString(R.string.windows_pkg_readable_dotnet_rollup);
        }
        if (lower.startsWith("package_for_kb")) {
            String kb = base.substring("Package_for_".length());
            int under = kb.indexOf('_');
            if (under > 0) kb = kb.substring(0, under);
            return context.getString(R.string.windows_pkg_readable_kb, kb.toUpperCase(Locale.ROOT));
        }
        if (lower.startsWith("microsoft-windows-client-languagepack-package")) {
            String loc = langPart.isEmpty() ? "" : formatLocale(context, langPart);
            return loc.isEmpty()
                ? context.getString(R.string.windows_pkg_readable_langpack_plain)
                : context.getString(R.string.windows_pkg_readable_langpack, loc);
        }
        if (lower.startsWith("microsoft-windows-languagefeatures-")) {
            String rest = base.substring("Microsoft-Windows-LanguageFeatures-".length());
            rest = stripPackageSuffix(rest);
            String[] segs = rest.split("-", 2);
            String kind = segs[0].toLowerCase(Locale.ROOT);
            String tag = segs.length > 1 ? segs[1] : langPart;
            String loc = tag.isEmpty() ? "" : formatLocale(context, tag);
            int kindRes = 0;
            if ("basic".equals(kind)) kindRes = R.string.windows_pkg_readable_lf_basic;
            else if ("handwriting".equals(kind)) kindRes = R.string.windows_pkg_readable_lf_handwriting;
            else if ("ocr".equals(kind)) kindRes = R.string.windows_pkg_readable_lf_ocr;
            else if ("speech".equals(kind)) kindRes = R.string.windows_pkg_readable_lf_speech;
            else if ("texttospeech".equals(kind)) kindRes = R.string.windows_pkg_readable_lf_tts;
            else if ("fonts".equals(kind)) kindRes = R.string.windows_pkg_readable_lf_fonts;
            if (kindRes != 0) {
                String prefix = context.getString(kindRes);
                return loc.isEmpty() ? prefix : fmt("%s (%s)", prefix, loc);
            }
        }
        if (lower.startsWith("microsoft-windows-editionpack-")) {
            String ed = stripPackageSuffix(base.substring("Microsoft-Windows-EditionPack-".length()));
            return context.getString(R.string.windows_pkg_readable_edition_pack, formatEdition(context, ed, ed));
        }
        if (lower.startsWith("microsoft-windows-editionspecific-")) {
            String ed = stripPackageSuffix(base.substring("Microsoft-Windows-EditionSpecific-".length()));
            return context.getString(R.string.windows_pkg_readable_edition_specific, formatEdition(context, ed, ed));
        }
        if (lower.equals("microsoft-windows-foundation-package")) {
            return context.getString(R.string.windows_pkg_readable_foundation);
        }
        if (lower.startsWith("microsoft-windows-hello-face")) {
            return context.getString(R.string.windows_pkg_readable_hello_face);
        }
        if (lower.startsWith("microsoft-windows-netfx3-ondemand")) {
            return context.getString(R.string.windows_pkg_readable_netfx3);
        }
        if (lower.startsWith("microsoft-windows-powershell-ise")) {
            return "Windows PowerShell ISE";
        }
        if (lower.startsWith("openssh-client")) {
            return context.getString(R.string.windows_pkg_readable_openssh_client);
        }
        if (lower.startsWith("openssh-server")) {
            return context.getString(R.string.windows_pkg_readable_openssh_server);
        }
        if (lower.startsWith("microsoft-windows-stepsrecorder")) {
            return context.getString(R.string.windows_pkg_readable_steps_recorder);
        }
        if (lower.startsWith("microsoft-windows-quickassist")) {
            return context.getString(R.string.windows_pkg_readable_quick_assist);
        }
        if (lower.startsWith("microsoft-windows-notepad-system")) {
            return context.getString(R.string.windows_pkg_readable_notepad);
        }
        if (lower.startsWith("microsoft-windows-mspaint")) {
            return context.getString(R.string.windows_pkg_readable_paint);
        }
        if (lower.startsWith("microsoft-windows-wordpad")) {
            return context.getString(R.string.windows_pkg_readable_wordpad);
        }
        if (lower.startsWith("microsoft-windows-mediaplayer")) {
            return "Windows Media Player";
        }
        if (lower.startsWith("microsoft-windows-userexperience-desktop")) {
            return context.getString(R.string.windows_pkg_readable_desktop_exp);
        }
        if (lower.startsWith("microsoft-windows-regulatedpackages")) {
            return context.getString(R.string.windows_pkg_readable_regulated);
        }
        if (lower.startsWith("microsoft-windows-fodmetadata")) {
            return context.getString(R.string.windows_pkg_readable_fod_metadata);
        }
        if (lower.startsWith("microsoft-windows-wmic")) {
            return "WMIC";
        }
        if (lower.startsWith("microsoft-windows-vbscript")) {
            return "VBScript";
        }
        if (lower.startsWith("microsoft-windows-senseclient")) {
            return "Microsoft Defender for Endpoint";
        }

        // Clean generic fallback: strip vendor prefix & package suffixes, replace separators with spaces
        String clean = base;
        if (clean.startsWith("Microsoft-Windows-")) {
            clean = clean.substring("Microsoft-Windows-".length());
        } else if (clean.startsWith("Microsoft-OneCore-")) {
            clean = clean.substring("Microsoft-OneCore-".length());
        } else if (clean.startsWith("Package_for_")) {
            clean = clean.substring("Package_for_".length());
        }
        clean = stripPackageSuffix(clean);
        clean = clean.replace('-', ' ').replace('_', ' ').replaceAll("\\s+", " ").trim();
        if (!langPart.isEmpty()) {
            clean = fmt("%s (%s)", clean, formatLocale(context, langPart));
        }
        return clean.isEmpty() ? raw : clean;
    }

    @NonNull
    private static String stripPackageSuffix(@NonNull String name) {
        String s = name;
        String[] suffixes = {
            "-fod-package", "-ondemand-package", "-wow64-package",
            "-package", "-wrapper", "-fod"
        };
        boolean changed = true;
        while (changed) {
            changed = false;
            String lower = s.toLowerCase(Locale.ROOT);
            for (String suf : suffixes) {
                if (lower.endsWith(suf) && s.length() > suf.length()) {
                    s = s.substring(0, s.length() - suf.length());
                    changed = true;
                    break;
                }
            }
        }
        return s;
    }

    @NonNull
    public static String parseCbsPackageVersion(@Nullable String identity) {
        if (identity == null) return "";
        String[] parts = identity.split("~", -1);
        return parts.length >= 5 ? parts[4].trim() : "";
    }

    /**
     * Infers the marketing OS name (e.g. "Windows 11" for build >= 22000 even when registry
     * ProductName still reports "Windows 10 Pro").
     */
    @NonNull
    public static String inferWindowsMarketingOs(@Nullable String productName, @Nullable String version) {
        String prod = productName == null ? "" : productName.trim();
        if (prod.toLowerCase(Locale.ROOT).contains("server")) {
            return prod.contains("2025") ? "Windows Server 2025"
                : (prod.contains("2022") ? "Windows Server 2022" : "Windows Server");
        }
        int build = parseWindowsBuildNumber(version);
        if (build >= 22000) return "Windows 11";
        if (build >= 10240) return "Windows 10";
        return prod.isEmpty() ? "Windows 11" : prod;
    }

    public static int parseWindowsBuildNumber(@Nullable String version) {
        if (version == null || version.isEmpty()) return 0;
        String[] parts = version.trim().split("\\.");
        try {
            if (parts.length >= 3) return Integer.parseInt(parts[2]);
            if (parts.length >= 1) return Integer.parseInt(parts[0]);
        } catch (NumberFormatException ignored) {
        }
        return 0;
    }

    public static int parseWindowsUbr(@Nullable String version) {
        if (version == null || version.isEmpty()) return 0;
        String[] parts = version.trim().split("\\.");
        try {
            if (parts.length >= 4) return Integer.parseInt(parts[3]);
        } catch (NumberFormatException ignored) {
        }
        return 0;
    }
}
