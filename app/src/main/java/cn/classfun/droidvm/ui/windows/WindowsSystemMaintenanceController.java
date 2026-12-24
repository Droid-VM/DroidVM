// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;
import cn.classfun.droidvm.ui.widgets.row.DropdownRowWidget;
import cn.classfun.droidvm.ui.widgets.row.SwitchRowWidget;
import cn.classfun.droidvm.ui.widgets.row.TextInputRowWidget;
import cn.classfun.droidvm.ui.widgets.row.TextRowWidget;

/**
 * Controller for the System, Region/Intl, Edition, Reserved Storage, WinSxS Maintenance,
 * and UUP Servicing Plan tab.
 */
public final class WindowsSystemMaintenanceController {
    public interface Host {
        @Nullable
        String getSelectedDiskId();

        void runOperation(@NonNull JSONObject op, @NonNull Consumer<WindowsOperationClient.Status> onSuccess);

        void showToast(@Nullable String message);
    }

    private static final String[] INTL_FIELDS = {
        "all", "ui-lang", "sys-ui-lang", "user-locale", "sys-locale",
        "input-locale", "timezone", "layered-driver"
    };
    private static final String[] UUP_ARCHS = {"arm64", "amd64"};
    private static final String[] UUP_EDITION_SKUS = {
        "professional", "core", "corecountryspecific", "enterprise", "education",
        "professionalworkstation", "cloudedition", WindowsLocaleHelper.CUSTOM_VALUE
    };

    private final Context context;
    private final Host host;

    private final TextView tvHeaderSummary;
    private final MaterialButton btnLoad;

    private final TextRowWidget rowIntlUiLang;
    private final TextRowWidget rowIntlLocales;
    private final TextRowWidget rowIntlTimezone;
    private final TextRowWidget rowIntlInput;
    private final MaterialButton btnIntlEdit;

    private final TextRowWidget rowEditionCurrent;
    private final DropdownRowWidget ddTargetEdition;
    private final TextInputRowWidget inputEditionKey;
    private final MaterialButton btnSetEdition;
    private final SwitchRowWidget swReservedStorage;

    private final TextView tvWinsxsResult;
    private final MaterialButton btnWinsxsCheck;
    private final MaterialButton btnWinsxsScan;
    private final MaterialButton btnWinsxsAnalyze;
    private final MaterialButton btnWinsxsCleanup;
    private final MaterialButton btnWinsxsResetBase;
    private final MaterialButton btnWinsxsRevert;

    private final DropdownRowWidget ddUupPlanArch;
    private final DropdownRowWidget ddUupPlanLang;
    private final TextInputRowWidget inputUupPlanLangCustom;
    private final DropdownRowWidget ddUupPlanEdition;
    private final TextInputRowWidget inputUupPlanEditionCustom;
    private final SwitchRowWidget swUupPlanOffline;
    private final MaterialButton btnUupPlanCheck;
    private final TextView tvUupPlanResult;

    private final List<MaterialButton> actionButtons;
    private boolean loaded = false;
    private boolean suppressingReservedSwitch = false;
    private String loadedLocale = "en-US";
    private String loadedTimezone = "China Standard Time";
    private String loadedInputLocale = "0409:00000409";
    private final List<String> targetEditions = new ArrayList<>();
    private String selectedTargetEdition = "";
    private String selectedUupPlanArch = "arm64";
    private final WindowsLocaleHelper.ChoiceList uupLocaleChoices;
    private String selectedUupPlanLang = "zh-CN";
    private boolean uupPlanLangCustom = false;
    private String selectedUupPlanEdition = "professional";
    private boolean uupPlanEditionCustom = false;

    public WindowsSystemMaintenanceController(
        @NonNull Context context,
        @NonNull View root,
        @NonNull Host host
    ) {
        this.context = context;
        this.host = host;

        tvHeaderSummary = root.findViewById(R.id.tv_maint_header_summary);
        btnLoad = root.findViewById(R.id.btn_maint_load);

        rowIntlUiLang = root.findViewById(R.id.row_intl_ui_lang);
        rowIntlLocales = root.findViewById(R.id.row_intl_locales);
        rowIntlTimezone = root.findViewById(R.id.row_intl_timezone);
        rowIntlInput = root.findViewById(R.id.row_intl_input);
        btnIntlEdit = root.findViewById(R.id.btn_intl_edit);

        rowEditionCurrent = root.findViewById(R.id.row_edition_current);
        ddTargetEdition = root.findViewById(R.id.dd_target_edition);
        inputEditionKey = root.findViewById(R.id.input_edition_key);
        btnSetEdition = root.findViewById(R.id.btn_set_edition);
        swReservedStorage = root.findViewById(R.id.sw_reserved_storage);

        tvWinsxsResult = root.findViewById(R.id.tv_winsxs_result);
        btnWinsxsCheck = root.findViewById(R.id.btn_winsxs_check);
        btnWinsxsScan = root.findViewById(R.id.btn_winsxs_scan);
        btnWinsxsAnalyze = root.findViewById(R.id.btn_winsxs_analyze);
        btnWinsxsCleanup = root.findViewById(R.id.btn_winsxs_cleanup);
        btnWinsxsResetBase = root.findViewById(R.id.btn_winsxs_reset_base);
        btnWinsxsRevert = root.findViewById(R.id.btn_winsxs_revert);

        ddUupPlanArch = root.findViewById(R.id.dd_uup_plan_arch);
        ddUupPlanLang = root.findViewById(R.id.dd_uup_plan_lang);
        inputUupPlanLangCustom = root.findViewById(R.id.input_uup_plan_lang_custom);
        ddUupPlanEdition = root.findViewById(R.id.dd_uup_plan_edition);
        inputUupPlanEditionCustom = root.findViewById(R.id.input_uup_plan_edition_custom);
        swUupPlanOffline = root.findViewById(R.id.sw_uup_plan_offline);
        btnUupPlanCheck = root.findViewById(R.id.btn_uup_plan_check);
        tvUupPlanResult = root.findViewById(R.id.tv_uup_plan_result);

        actionButtons = List.of(
            btnLoad, btnIntlEdit, btnSetEdition,
            btnWinsxsCheck, btnWinsxsScan, btnWinsxsAnalyze,
            btnWinsxsCleanup, btnWinsxsResetBase, btnWinsxsRevert,
            btnUupPlanCheck
        );

        bindDropdown(ddUupPlanArch, new String[]{"ARM64", "AMD64 (x64)"}, 0,
            pos -> selectedUupPlanArch = UUP_ARCHS[pos]);
        uupLocaleChoices = WindowsLocaleHelper.buildLocaleChoices(context, null);
        bindDropdown(ddUupPlanLang, uupLocaleChoices.labels, 0, pos -> {
            String val = uupLocaleChoices.values[pos];
            uupPlanLangCustom = WindowsLocaleHelper.CUSTOM_VALUE.equals(val);
            if (!uupPlanLangCustom) selectedUupPlanLang = val;
            inputUupPlanLangCustom.setVisibility(uupPlanLangCustom ? VISIBLE : GONE);
        });
        String[] edLabels = new String[UUP_EDITION_SKUS.length];
        for (int i = 0; i < UUP_EDITION_SKUS.length; i++) {
            String sku = UUP_EDITION_SKUS[i];
            edLabels[i] = WindowsLocaleHelper.CUSTOM_VALUE.equals(sku)
                ? context.getString(R.string.windows_locale_custom)
                : WindowsLocaleHelper.formatEditionWithCode(context, sku);
        }
        bindDropdown(ddUupPlanEdition, edLabels, 0, pos -> {
            String sku = UUP_EDITION_SKUS[pos];
            uupPlanEditionCustom = WindowsLocaleHelper.CUSTOM_VALUE.equals(sku);
            if (!uupPlanEditionCustom) selectedUupPlanEdition = sku;
            inputUupPlanEditionCustom.setVisibility(uupPlanEditionCustom ? VISIBLE : GONE);
        });
        swUupPlanOffline.setChecked(false);

        btnLoad.setOnClickListener(v -> load());
        btnIntlEdit.setOnClickListener(v -> showIntlEditDialog());
        btnSetEdition.setOnClickListener(v -> onSetEdition());
        swReservedStorage.setOnCheckedChangeListener((btn, checked) -> {
            if (suppressingReservedSwitch) return;
            onSetReservedStorage(checked);
        });

        btnWinsxsCheck.setOnClickListener(v -> runComponentOp("check-health"));
        btnWinsxsScan.setOnClickListener(v -> promptScanHealth());
        btnWinsxsAnalyze.setOnClickListener(v -> runComponentOp("analyze"));
        btnWinsxsCleanup.setOnClickListener(v -> confirmComponentOp("cleanup", R.string.windows_winsxs_cleanup));
        btnWinsxsResetBase.setOnClickListener(v -> confirmComponentOp("cleanup-reset-base", R.string.windows_winsxs_reset_base));
        btnWinsxsRevert.setOnClickListener(v -> confirmComponentOp("revert-pending", R.string.windows_winsxs_revert_pending));
        btnUupPlanCheck.setOnClickListener(v -> onCheckUupPlan());
    }

    public void setButtonsEnabled(boolean enabled) {
        for (MaterialButton b : actionButtons) b.setEnabled(enabled);
        swReservedStorage.setEnabled(enabled);
    }

    public void clear() {
        loaded = false;
        targetEditions.clear();
        selectedTargetEdition = "";
        tvHeaderSummary.setText(R.string.windows_maint_load_hint);
        rowIntlUiLang.setSubtitle("-");
        rowIntlLocales.setSubtitle("-");
        rowIntlTimezone.setSubtitle("-");
        rowIntlInput.setSubtitle("-");
        rowEditionCurrent.setSubtitle("-");
        tvWinsxsResult.setText(R.string.windows_winsxs_idle);
        tvUupPlanResult.setVisibility(GONE);
    }

    public void loadIfNeeded() {
        if (!loaded) load();
    }

    public void load() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        try {
            host.runOperation(WindowsOperationClient.getSystemStateOp(diskId), status -> {
                loaded = true;
                JSONObject p = status.payload();
                if (p == null) return;
                renderIntl(p.optJSONObject("intl"));
                renderEditions(p.optJSONObject("targetEditions"));
                renderReservedStorage(p.optJSONObject("reservedStorage"));
                renderHealth(p.optJSONObject("health"));
                tvHeaderSummary.setText(R.string.windows_maint_loaded);
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void renderIntl(@Nullable JSONObject intl) {
        if (intl == null || intl.has("error")) {
            rowIntlUiLang.setSubtitle(intl == null ? "-" : intl.optString("error", "-"));
            return;
        }
        String ui = intl.optString("default_ui_language_id", "");
        JSONArray installed = intl.optJSONArray("installed_ui_languages");
        StringBuilder uiSb = new StringBuilder();
        if (installed != null && installed.length() > 0) {
            for (int i = 0; i < installed.length(); i++) {
                String tag = installed.optString(i, "");
                if (tag.isEmpty()) continue;
                if (uiSb.length() > 0) uiSb.append(" \u00b7 ");
                uiSb.append(WindowsLocaleHelper.formatLocale(context, tag));
            }
            String firstLang = installed.optString(0, "");
            if (!firstLang.isEmpty()) {
                selectUupPlanLocale(firstLang);
                loadedLocale = firstLang;
            }
        } else if (!ui.isEmpty()) {
            uiSb.append(WindowsLocaleHelper.formatLocaleOrLcid(context, ui));
        }
        rowIntlUiLang.setSubtitle(uiSb.length() > 0 ? uiSb.toString() : "-");

        String userLoc = intl.optString("user_locale", "-");
        if (!userLoc.isEmpty() && !"-".equals(userLoc)) loadedLocale = userLoc;
        String sysLoc = intl.optString("system_locale_id", "-");
        rowIntlLocales.setSubtitle(context.getString(
            R.string.windows_intl_locales_fmt,
            WindowsLocaleHelper.formatLocaleOrLcid(context, userLoc),
            WindowsLocaleHelper.formatLocaleOrLcid(context, sysLoc)
        ));
        String tz = intl.optString("time_zone", "-");
        if (!tz.isEmpty() && !"-".equals(tz)) loadedTimezone = tz;
        rowIntlTimezone.setSubtitle(tz);

        JSONArray kbds = intl.optJSONArray("keyboard_layouts");
        StringBuilder kbdSb = new StringBuilder();
        if (kbds != null) {
            for (int i = 0; i < kbds.length(); i++) {
                String k = kbds.optString(i, "");
                if (!k.isEmpty()) {
                    if (kbdSb.length() == 0) {
                        loadedInputLocale = fmt("%s:%s", ui.isEmpty() ? "0409" : ui, k);
                    }
                    if (kbdSb.length() > 0) kbdSb.append("; ");
                    kbdSb.append(WindowsLocaleHelper.formatInputLocale(context, k));
                }
            }
        }
        String layered = intl.optString("keyboard_layered_driver", "");
        if (!layered.isEmpty()) {
            if (kbdSb.length() > 0) kbdSb.append(" \u00b7 ");
            kbdSb.append(context.getString(R.string.windows_intl_layer_fmt, layered));
        }
        rowIntlInput.setSubtitle(kbdSb.length() > 0 ? kbdSb.toString() : "-");
    }

    private void renderEditions(@Nullable JSONObject ed) {
        targetEditions.clear();
        selectedTargetEdition = "";
        if (ed == null || ed.has("error")) {
            rowEditionCurrent.setSubtitle(ed == null ? "-" : ed.optString("error", "-"));
            bindDropdown(ddTargetEdition, new String[]{context.getString(R.string.windows_edition_none)}, 0, pos -> {});
            return;
        }
        String cur = ed.optString("current_edition", "-");
        rowEditionCurrent.setSubtitle(WindowsLocaleHelper.formatEditionWithCode(context, cur));
        if (!cur.isEmpty() && !"-".equals(cur)) {
            selectUupPlanEdition(cur);
        }
        // Of the editions Windows knows for this one, only some can be set without edition packages.
        JSONArray arr = ed.optJSONArray("offline_editions");
        if (arr == null) arr = ed.optJSONArray("target_editions");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String t = arr.optString(i, "");
                if (!t.isEmpty()) targetEditions.add(t);
            }
        }
        if (targetEditions.isEmpty()) {
            bindDropdown(ddTargetEdition, new String[]{context.getString(R.string.windows_edition_none)}, 0, pos -> {});
        } else {
            selectedTargetEdition = targetEditions.get(0);
            String[] labels = new String[targetEditions.size()];
            for (int i = 0; i < targetEditions.size(); i++) {
                labels[i] = WindowsLocaleHelper.formatEditionWithCode(context, targetEditions.get(i));
            }
            bindDropdown(ddTargetEdition, labels, 0,
                pos -> selectedTargetEdition = targetEditions.get(pos));
        }
    }

    private void renderReservedStorage(@Nullable JSONObject rs) {
        if (rs == null || rs.has("error")) return;
        suppressingReservedSwitch = true;
        swReservedStorage.setChecked(rs.optBoolean("reserved_storage_enabled", false));
        suppressingReservedSwitch = false;
    }

    private void renderHealth(@Nullable JSONObject health) {
        if (health == null || health.has("error")) return;
        String state = health.optString("state", "");
        String msg = WindowsLocaleHelper.formatHealthDetail(context, health.optString("message", ""));
        String stateLabel = WindowsLocaleHelper.formatCbsState(context, state);
        tvWinsxsResult.setText(stateLabel.isEmpty()
            ? msg
            : (msg.isEmpty() ? stateLabel : fmt("%s \u00b7 %s", stateLabel, msg)));
    }

    private void showIntlEditDialog() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        String[] labels = {
            context.getString(R.string.windows_intl_field_all),
            context.getString(R.string.windows_intl_field_ui_lang),
            context.getString(R.string.windows_intl_field_sys_ui_lang),
            context.getString(R.string.windows_intl_field_user_locale),
            context.getString(R.string.windows_intl_field_sys_locale),
            context.getString(R.string.windows_intl_field_input_locale),
            context.getString(R.string.windows_intl_field_timezone),
            context.getString(R.string.windows_intl_field_layered_driver),
        };
        final int[] idx = {0};

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));

        DropdownRowWidget ddField = new DropdownRowWidget(context);
        ddField.setHint(context.getString(R.string.windows_intl_edit_field));
        box.addView(ddField);

        TextInputRowWidget inputVal = new TextInputRowWidget(context);
        inputVal.setHint(context.getString(R.string.windows_intl_edit_value));
        inputVal.setText(loadedLocale);
        box.addView(inputVal);

        bindDropdown(ddField, labels, 0, pos -> {
            idx[0] = pos;
            String f = INTL_FIELDS[pos];
            if ("timezone".equals(f)) inputVal.setText(loadedTimezone);
            else if ("layered-driver".equals(f)) inputVal.setText("1");
            else if ("input-locale".equals(f)) inputVal.setText(loadedInputLocale);
            else inputVal.setText(loadedLocale);
        });

        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_intl_edit)
            .setView(box)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                String val = inputVal.getText() == null ? "" : inputVal.getText().trim();
                if (val.isEmpty()) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_params));
                    return;
                }
                try {
                    host.runOperation(WindowsOperationClient.setIntlOp(diskId, INTL_FIELDS[idx[0]], val), s -> {
                        host.showToast(context.getString(R.string.windows_tools_done));
                        load();
                    });
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onSetEdition() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        String key = inputEditionKey.getText() == null ? "" : inputEditionKey.getText().trim();
        if (selectedTargetEdition.isEmpty() || key.length() < 5) {
            host.showToast(context.getString(R.string.windows_edition_key_required));
            return;
        }
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_edition_apply)
            .setMessage(context.getString(R.string.windows_edition_confirm, selectedTargetEdition))
            .setPositiveButton(R.string.windows_edition_apply, (d, w) -> {
                try {
                    host.runOperation(WindowsOperationClient.setEditionOp(diskId, selectedTargetEdition, key), s -> {
                        host.showToast(context.getString(R.string.windows_tools_done));
                        load();
                    });
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onSetReservedStorage(boolean enabled) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) return;
        try {
            host.runOperation(WindowsOperationClient.setReservedStorageOp(diskId, enabled), s ->
                host.showToast(context.getString(R.string.windows_tools_done)));
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void promptScanHealth() {
        String[] options = {
            context.getString(R.string.windows_winsxs_scan_readonly),
            context.getString(R.string.windows_winsxs_scan_write),
        };
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_winsxs_scan_health)
            .setItems(options, (d, which) ->
                runComponentOp(which == 0 ? "scan-health-readonly" : "scan-health"))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void confirmComponentOp(@NonNull String mode, int titleRes) {
        new MaterialAlertDialogBuilder(context)
            .setTitle(titleRes)
            .setMessage(R.string.windows_winsxs_confirm_write)
            .setPositiveButton(android.R.string.ok, (d, w) -> runComponentOp(mode))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void runComponentOp(@NonNull String mode) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        try {
            host.runOperation(WindowsOperationClient.componentMaintenanceOp(diskId, mode), status -> {
                JSONObject p = status.payload();
                if (p == null) {
                    tvWinsxsResult.setText(R.string.windows_tools_done);
                    return;
                }
                StringBuilder sb = new StringBuilder();
                if ("analyze".equals(mode)) {
                    sb.append(context.getString(
                        R.string.windows_winsxs_analyze_summary,
                        formatBytes(p.optLong("actual_size", 0L)),
                        formatBytes(p.optLong("shared_with_windows", 0L)),
                        formatBytes(p.optLong("backups_and_disabled_features", 0L)),
                        p.optInt("reclaimable_packages", 0),
                        p.optBoolean("cleanup_recommended", false)
                            ? context.getString(R.string.windows_bcd_val_yes)
                            : context.getString(R.string.windows_bcd_val_no)
                    ));
                } else if (mode.startsWith("scan-health")) {
                    sb.append(WindowsLocaleHelper.formatCbsState(context, p.optString("state", "")))
                        .append(" \u00b7 ").append(p.optString("message", ""))
                        .append('\n')
                        .append(context.getString(
                            R.string.windows_winsxs_scan_counts,
                            p.optLong("components", 0L),
                            p.optLong("files", 0L),
                            p.optLong("manifest_missing", 0L) + p.optLong("manifest_corrupt", 0L),
                            p.optLong("payload_missing", 0L) + p.optLong("payload_corrupt", 0L)
                        ));
                } else if ("check-health".equals(mode)) {
                    sb.append(WindowsLocaleHelper.formatCbsState(context, p.optString("state", "")))
                        .append(" \u00b7 ").append(p.optString("message", ""));
                } else if (mode.startsWith("cleanup")) {
                    sb.append(context.getString(
                        R.string.windows_winsxs_cleanup_done,
                        p.optString("servicing_stack", "-"),
                        p.optString("last_cleanup", "-")
                    ));
                    if (p.has("last_reset_base")) {
                        sb.append("\nResetBase: ").append(p.optString("last_reset_base", ""));
                    }
                } else {
                    sb.append(p.optString("message", context.getString(R.string.windows_tools_done)));
                }
                tvWinsxsResult.setText(sb.toString());
                host.showToast(context.getString(R.string.windows_tools_done));
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void selectUupPlanLocale(@NonNull String rawTag) {
        int idx = WindowsLocaleHelper.findLocaleIndex(uupLocaleChoices.values, rawTag);
        if (idx >= 0) {
            uupPlanLangCustom = false;
            selectedUupPlanLang = uupLocaleChoices.values[idx];
            ddUupPlanLang.setText(uupLocaleChoices.labels[idx]);
            inputUupPlanLangCustom.setVisibility(GONE);
        } else {
            uupPlanLangCustom = true;
            ddUupPlanLang.setText(uupLocaleChoices.labels[uupLocaleChoices.labels.length - 1]);
            inputUupPlanLangCustom.setText(rawTag);
            inputUupPlanLangCustom.setVisibility(VISIBLE);
        }
    }

    private void selectUupPlanEdition(@NonNull String rawSku) {
        String key = rawSku.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < UUP_EDITION_SKUS.length - 1; i++) {
            if (UUP_EDITION_SKUS[i].equalsIgnoreCase(key)) {
                uupPlanEditionCustom = false;
                selectedUupPlanEdition = UUP_EDITION_SKUS[i];
                ddUupPlanEdition.setText(WindowsLocaleHelper.formatEditionWithCode(context, UUP_EDITION_SKUS[i]));
                inputUupPlanEditionCustom.setVisibility(GONE);
                return;
            }
        }
        uupPlanEditionCustom = true;
        ddUupPlanEdition.setText(context.getString(R.string.windows_locale_custom));
        inputUupPlanEditionCustom.setText(rawSku);
        inputUupPlanEditionCustom.setVisibility(VISIBLE);
    }

    private void onCheckUupPlan() {
        String diskId = host.getSelectedDiskId();
        String lang = uupPlanLangCustom
            ? (inputUupPlanLangCustom.getText() == null ? "" : inputUupPlanLangCustom.getText().trim().toLowerCase(Locale.ROOT))
            : selectedUupPlanLang.toLowerCase(Locale.ROOT);
        String ed = uupPlanEditionCustom
            ? (inputUupPlanEditionCustom.getText() == null ? "" : inputUupPlanEditionCustom.getText().trim().toLowerCase(Locale.ROOT))
            : selectedUupPlanEdition.toLowerCase(Locale.ROOT);
        if (lang.isEmpty() || ed.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_invalid_params));
            return;
        }
        try {
            host.runOperation(
                WindowsOperationClient.uupServicingPlanOp(
                    diskId, selectedUupPlanArch, null, lang, ed, swUupPlanOffline.isChecked()),
                status -> {
                    JSONObject p = status.payload();
                    if (p == null) return;
                    StringBuilder sb = new StringBuilder();
                    sb.append(p.optString("base_version", "-"))
                        .append(" \u2192 ").append(p.optString("target_version", "-"))
                        .append(" (").append(p.optString("architecture", selectedUupPlanArch)).append(")\n");
                    sb.append(context.getString(
                        p.optBoolean("chain_complete", false)
                            ? R.string.windows_uup_plan_chain_ok
                            : R.string.windows_uup_plan_chain_incomplete));
                    JSONArray steps = p.optJSONArray("steps");
                    if (steps != null) {
                        for (int i = 0; i < steps.length(); i++) {
                            JSONObject st = steps.optJSONObject(i);
                            if (st == null) continue;
                            sb.append("\n\u2022 ").append(st.optString("kb", "CU"))
                                .append(": ").append(st.optString("from", ""))
                                .append(" \u2192 ").append(st.optString("to", ""))
                                .append(" (").append(formatBytes(st.optLong("bytes", 0L))).append(')');
                        }
                    }
                    tvUupPlanResult.setText(sb.toString());
                    tvUupPlanResult.setVisibility(VISIBLE);
                }
            );
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void bindDropdown(
        @NonNull DropdownRowWidget dd,
        @NonNull String[] labels,
        int sel,
        @NonNull java.util.function.IntConsumer onSelected
    ) {
        dd.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_list_item_1, labels));
        if (labels.length > 0 && sel >= 0 && sel < labels.length) {
            dd.setText(labels[sel]);
        }
        dd.setOnItemClickListener((parent, view, pos, id) -> onSelected.accept(pos));
    }

    private static String formatBytes(long bytes) {
        double mib = bytes / (1024.0 * 1024.0);
        if (mib >= 1024.0) return String.format(Locale.ROOT, "%.2f GiB", mib / 1024.0);
        return String.format(Locale.ROOT, "%.1f MiB", mib);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, context.getResources().getDisplayMetrics()));
    }
}
