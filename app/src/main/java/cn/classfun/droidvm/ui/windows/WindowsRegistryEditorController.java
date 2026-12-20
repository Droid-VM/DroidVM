// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.SubMenu;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;
import cn.classfun.droidvm.lib.ui.SimpleTextWatcher;
import cn.classfun.droidvm.ui.widgets.row.DropdownRowWidget;
import cn.classfun.droidvm.ui.widgets.row.TextInputRowWidget;

/**
 * Full offline Windows Registry Editor controller (Regedit-style 2-pane key tree &amp; value table).
 */
public final class WindowsRegistryEditorController {
    public interface Host {
        @Nullable
        String getSelectedDiskId();

        void runOperation(@NonNull JSONObject op, @NonNull Consumer<WindowsOperationClient.Status> onSuccess);

        default void runOperation(
            @NonNull JSONObject op,
            @NonNull Consumer<WindowsOperationClient.Status> onSuccess,
            @Nullable Runnable onFailure
        ) {
            runOperation(op, onSuccess);
        }

        void showToast(@Nullable String message);
    }

    private static final class RegValue {
        final String name;
        final String type;
        final String data;
        final String rawHex;
        final int sizeBytes;

        RegValue(JSONObject o) {
            this.name = o.optString("name", "");
            this.type = o.optString("type", "REG_SZ");
            String hex = o.optString("hex", o.optString("raw_hex", ""));
            this.rawHex = hex;
            this.sizeBytes = o.has("size_bytes") ? o.optInt("size_bytes", hex.length() / 2) : (hex.length() / 2);
            Object rawData = o.opt("data");
            if (rawData == null || rawData == JSONObject.NULL) {
                this.data = hex;
            } else if (rawData instanceof JSONArray) {
                JSONArray arr = (JSONArray) rawData;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    if (i > 0) sb.append('\n');
                    sb.append(arr.optString(i, ""));
                }
                this.data = sb.toString();
            } else {
                this.data = String.valueOf(rawData);
            }
        }
    }

    static final String ROOT_COMPUTER = "";
    static final String ROOT_HKCR = "HKEY_CLASSES_ROOT";
    static final String ROOT_HKLM = "HKEY_LOCAL_MACHINE";
    static final String ROOT_HKU = "HKEY_USERS";
    static final String ROOT_HKCC = "HKEY_CURRENT_CONFIG";

    private static final String[] ROOT_HIVES = {
        ROOT_HKCR,
        ROOT_HKLM,
        ROOT_HKU,
        ROOT_HKCC,
    };

    private static final String[] HKLM_HIVES = {
        "COMPONENTS",
        "DRIVERS",
        "SAM",
        "SECURITY",
        "SOFTWARE",
        "SYSTEM",
    };

    private static final String[] HKU_HIVES = {
        ".DEFAULT",
        "DefaultUser",
    };

    private static final String[] EDITABLE_TYPES = {
        "REG_SZ", "REG_EXPAND_SZ", "REG_DWORD", "REG_QWORD", "REG_MULTI_SZ", "REG_BINARY"
    };

    private static final String[] QUICK_JUMP_KEYS = {
        "HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion",
        "HKEY_LOCAL_MACHINE\\SYSTEM\\CurrentControlSet\\Control",
        "HKEY_LOCAL_MACHINE\\SYSTEM\\CurrentControlSet\\Services",
        "HKEY_LOCAL_MACHINE\\SOFTWARE\\Policies\\Microsoft\\Windows\\DataCollection",
        "HKEY_LOCAL_MACHINE\\SYSTEM\\CurrentControlSet\\Control\\BitLocker",
        "HKEY_LOCAL_MACHINE\\SYSTEM\\Setup",
    };

    private static final int[] QUICK_JUMP_LABELS = {
        R.string.windows_reg_jump_current_version,
        R.string.windows_reg_jump_ccs_control,
        R.string.windows_reg_jump_ccs_services,
        R.string.windows_reg_preset_disable_telemetry,
        R.string.windows_reg_preset_disable_bitlocker,
        R.string.windows_reg_jump_setup,
    };

    private static final int MENU_JUMP_TO_PATH = 1001;
    private static final int MENU_COPY_PATH = 1002;
    private static final int MENU_PRESET_BASE = 2000;

    private final Context context;
    private final Host host;

    private final HorizontalScrollView scrollBreadcrumbs;
    private final LinearLayout boxBreadcrumbs;
    private final MaterialButton btnMenu;
    private final TextView tvSummary;
    private final MaterialButton btnAddKey;
    private final MaterialButton btnAddValue;
    private final MaterialButton btnRefresh;
    private final View cardEmpty;
    private final TextView tvEmpty;
    private final LinearLayout panelContent;
    private final View cardKeys;
    private final View cardValues;
    private final TextView tvSubkeysHeader;
    private final TextInputEditText inputFilter;
    private final LinearLayout boxSubkeys;
    private final TextView tvCurrentKey;
    private final TextView tvResolvedKey;
    private final Chip chipAccess;
    private final LinearLayout boxValues;

    private boolean loaded = false;
    private String currentKey = ROOT_COMPUTER;
    private String resolvedKey = ROOT_COMPUTER;
    private boolean currentWritable = false;
    private final List<String> subkeys = new ArrayList<>();
    private final List<RegValue> values = new ArrayList<>();
    private String filterQuery = "";

    public WindowsRegistryEditorController(
        @NonNull Context context,
        @NonNull View root,
        @NonNull Host host
    ) {
        this.context = context;
        this.host = host;

        scrollBreadcrumbs = root.findViewById(R.id.scroll_reg_breadcrumbs);
        boxBreadcrumbs = root.findViewById(R.id.box_reg_breadcrumbs);
        btnMenu = root.findViewById(R.id.btn_reg_menu);
        tvSummary = root.findViewById(R.id.tv_reg_status_summary);
        btnAddKey = root.findViewById(R.id.btn_reg_add_key);
        btnAddValue = root.findViewById(R.id.btn_reg_add_value);
        btnRefresh = root.findViewById(R.id.btn_reg_refresh);
        cardEmpty = root.findViewById(R.id.card_reg_empty);
        tvEmpty = root.findViewById(R.id.tv_reg_empty);
        panelContent = root.findViewById(R.id.panel_reg_content);
        cardKeys = root.findViewById(R.id.card_reg_keys);
        cardValues = root.findViewById(R.id.card_reg_values);
        tvSubkeysHeader = root.findViewById(R.id.tv_reg_subkeys_header);
        inputFilter = root.findViewById(R.id.input_reg_filter);
        boxSubkeys = root.findViewById(R.id.box_reg_subkeys);
        tvCurrentKey = root.findViewById(R.id.tv_reg_current_key);
        tvResolvedKey = root.findViewById(R.id.tv_reg_resolved_key);
        chipAccess = root.findViewById(R.id.chip_reg_access);
        boxValues = root.findViewById(R.id.box_reg_values);

        btnMenu.setOnClickListener(v -> showNavigationMenu());
        btnRefresh.setOnClickListener(v -> navigateTo(currentKey));
        btnAddKey.setOnClickListener(v -> showCreateKeyDialog());
        btnAddValue.setOnClickListener(v -> showEditValueDialog(null));
        inputFilter.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                filterQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                renderContent();
            }
        });
        render();
    }

    public void setButtonsEnabled(boolean enabled) {
        btnRefresh.setEnabled(enabled);
        btnMenu.setEnabled(enabled);
        boolean realKey = loaded && !isVirtualContainer(currentKey);
        btnAddKey.setEnabled(enabled && realKey);
        btnAddValue.setEnabled(enabled && realKey && !isHiveRoot(currentKey));
    }

    public void applyResponsiveLayout(int screenWidthDp) {
        boolean wide = screenWidthDp >= 720;
        int gap = dp(14);
        panelContent.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
            wide ? 0 : MATCH_PARENT, WRAP_CONTENT, wide ? 36f : 0f);
        kLp.setMarginEnd(wide ? gap : 0);
        kLp.bottomMargin = wide ? 0 : gap;
        cardKeys.setLayoutParams(kLp);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
            wide ? 0 : MATCH_PARENT, WRAP_CONTENT, wide ? 64f : 0f);
        cardValues.setLayoutParams(vLp);
    }

    public void clear() {
        loaded = false;
        currentKey = ROOT_COMPUTER;
        resolvedKey = ROOT_COMPUTER;
        currentWritable = false;
        subkeys.clear();
        values.clear();
        filterQuery = "";
        render();
    }

    public void loadIfNeeded() {
        if (!loaded) {
            String diskId = host.getSelectedDiskId();
            if (diskId != null && !diskId.isEmpty()) {
                navigateTo(ROOT_COMPUTER);
            }
        }
    }

    public void navigateTo(@NonNull String keyPath) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        String displayTarget = normalizeDisplayPath(keyPath);
        if (isVirtualContainer(displayTarget)) {
            currentKey = displayTarget;
            resolvedKey = displayTarget;
            currentWritable = false;
            subkeys.clear();
            if (ROOT_COMPUTER.equals(displayTarget)) {
                subkeys.addAll(Arrays.asList(ROOT_HIVES));
            } else if (ROOT_HKLM.equals(displayTarget)) {
                subkeys.addAll(Arrays.asList(HKLM_HIVES));
            } else if (ROOT_HKU.equals(displayTarget)) {
                subkeys.addAll(Arrays.asList(HKU_HIVES));
            }
            values.clear();
            loaded = true;
            render();
            return;
        }

        String wintoolTarget = toWintoolPath(displayTarget);
        if (wintoolTarget == null) {
            host.showToast(context.getString(R.string.windows_tools_invalid_params));
            return;
        }

        try {
            host.runOperation(WindowsOperationClient.regListOp(diskId, wintoolTarget), status -> {
                JSONObject p = status.payload();
                if (p == null) return;
                String returnedWintoolKey = p.optString("key", wintoolTarget);
                String returnedDisplay = fromWintoolPath(returnedWintoolKey);
                boolean keepAlias = displayTarget.equalsIgnoreCase(ROOT_HKCR)
                    || displayTarget.toLowerCase(Locale.ROOT).startsWith("hkey_classes_root\\")
                    || displayTarget.equalsIgnoreCase(ROOT_HKCC)
                    || displayTarget.toLowerCase(Locale.ROOT).startsWith("hkey_current_config\\")
                    || displayTarget.toLowerCase(Locale.ROOT).contains("\\currentcontrolset");
                if (keepAlias) {
                    currentKey = displayTarget;
                    resolvedKey = returnedDisplay;
                } else {
                    currentKey = returnedDisplay;
                    resolvedKey = returnedDisplay;
                }
                currentWritable = true;
                subkeys.clear();
                JSONArray skArr = p.optJSONArray("subkeys");
                boolean hasCcs = false;
                if (skArr != null) {
                    for (int i = 0; i < skArr.length(); i++) {
                        String s = skArr.optString(i, "");
                        if (!s.isEmpty()) {
                            if ("currentcontrolset".equalsIgnoreCase(s)) hasCcs = true;
                            subkeys.add(s);
                        }
                    }
                }
                if ("HKEY_LOCAL_MACHINE\\SYSTEM".equalsIgnoreCase(currentKey) && !hasCcs) {
                    subkeys.add(0, "CurrentControlSet");
                }
                values.clear();
                JSONArray valArr = p.optJSONArray("values");
                if (valArr != null) {
                    for (int i = 0; i < valArr.length(); i++) {
                        JSONObject vo = valArr.optJSONObject(i);
                        if (vo != null) values.add(new RegValue(vo));
                    }
                }
                loaded = true;
                render();
            }, null);
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void showNavigationMenu() {
        PopupMenu popup = new PopupMenu(context, btnMenu);
        Menu menu = popup.getMenu();
        menu.add(Menu.NONE, MENU_JUMP_TO_PATH, 0, R.string.windows_reg_jump_to_path);

        SubMenu presetsSub = menu.addSubMenu(Menu.NONE, Menu.NONE, 1, R.string.windows_reg_preset);
        for (int i = 0; i < QUICK_JUMP_KEYS.length; i++) {
            presetsSub.add(Menu.NONE, MENU_PRESET_BASE + i, i, QUICK_JUMP_LABELS[i]);
        }

        if (!currentKey.isEmpty()) {
            menu.add(Menu.NONE, MENU_COPY_PATH, 2, R.string.windows_reg_copy_path);
        }

        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == MENU_JUMP_TO_PATH) {
                showJumpToPathDialog();
                return true;
            }
            if (id == MENU_COPY_PATH) {
                copyCurrentPath();
                return true;
            }
            if (id >= MENU_PRESET_BASE && id < MENU_PRESET_BASE + QUICK_JUMP_KEYS.length) {
                navigateTo(QUICK_JUMP_KEYS[id - MENU_PRESET_BASE]);
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void showJumpToPathDialog() {
        TextInputLayout til = new TextInputLayout(
            context, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint(context.getString(R.string.windows_reg_jump_path_hint));
        TextInputEditText input = new TextInputEditText(til.getContext());
        input.setSingleLine(true);
        if (!currentKey.isEmpty()) {
            input.setText(currentKey);
            input.setSelection(currentKey.length());
        }
        til.addView(input);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        box.addView(til);
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_reg_jump_to_path)
            .setView(box)
            .setPositiveButton(R.string.windows_reg_go, (d, w) -> {
                String path = input.getText() == null ? "" : input.getText().toString().trim();
                navigateTo(path);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void copyCurrentPath() {
        if (currentKey.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("registry_path", currentKey));
            host.showToast(context.getString(R.string.windows_reg_path_copied));
        }
    }

    private void render() {
        renderBreadcrumbs();
        if (!loaded) {
            tvSummary.setText(R.string.windows_reg_empty_hint);
            tvEmpty.setText(R.string.windows_reg_empty_hint);
            cardEmpty.setVisibility(VISIBLE);
            panelContent.setVisibility(GONE);
            btnAddKey.setEnabled(false);
            btnAddValue.setEnabled(false);
            return;
        }
        cardEmpty.setVisibility(GONE);
        panelContent.setVisibility(VISIBLE);

        boolean virtual = isVirtualContainer(currentKey);
        if (ROOT_COMPUTER.equals(currentKey)) {
            tvSummary.setText(context.getString(R.string.windows_reg_roots_count, ROOT_HIVES.length));
            tvCurrentKey.setText(R.string.windows_reg_computer);
        } else if (virtual) {
            tvSummary.setText(context.getString(R.string.windows_reg_subkeys_count, subkeys.size()));
            tvCurrentKey.setText(currentKey);
        } else {
            tvSummary.setText(context.getString(R.string.windows_reg_summary_fmt, subkeys.size(), values.size()));
            tvCurrentKey.setText(currentKey);
        }
        btnAddKey.setEnabled(!virtual);
        btnAddValue.setEnabled(!virtual && !isHiveRoot(currentKey));

        if (!virtual && !resolvedKey.isEmpty() && !resolvedKey.equalsIgnoreCase(currentKey)) {
            tvResolvedKey.setText(fmt("\u2192 %s", resolvedKey));
            tvResolvedKey.setVisibility(VISIBLE);
        } else {
            tvResolvedKey.setVisibility(GONE);
        }
        if (virtual) {
            chipAccess.setVisibility(GONE);
        } else {
            chipAccess.setVisibility(VISIBLE);
            chipAccess.setText(currentWritable ? R.string.windows_reg_writable : R.string.windows_reg_readonly);
        }
        renderContent();
    }

    private void renderBreadcrumbs() {
        boxBreadcrumbs.removeAllViews();
        int primaryColor = resolveAttrColor(androidx.appcompat.R.attr.colorPrimary);
        int subColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        int selectable = resolveSelectableBg();

        boolean atRoot = currentKey.isEmpty();
        addCrumb(context.getString(R.string.windows_reg_computer), ROOT_COMPUTER, atRoot, primaryColor, selectable);
        if (!atRoot) {
            String[] parts = currentKey.split("\\\\");
            StringBuilder pathSoFar = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                TextView sep = new TextView(context);
                sep.setText(" \u203a ");
                sep.setTextColor(subColor);
                sep.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
                boxBreadcrumbs.addView(sep);

                if (i > 0) pathSoFar.append('\\');
                pathSoFar.append(parts[i]);
                addCrumb(parts[i], pathSoFar.toString(), i == parts.length - 1, primaryColor, selectable);
            }
        }
        scrollBreadcrumbs.post(() -> scrollBreadcrumbs.fullScroll(View.FOCUS_RIGHT));
    }

    private void addCrumb(
        @NonNull String label,
        @NonNull String fullPath,
        boolean isCurrent,
        int primaryColor,
        int selectableBg
    ) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        tv.setPadding(dp(6), dp(4), dp(6), dp(4));
        if (isCurrent) {
            tv.setTypeface(null, Typeface.BOLD);
        } else {
            tv.setTextColor(primaryColor);
            tv.setBackgroundResource(selectableBg);
            tv.setClickable(true);
            tv.setFocusable(true);
            tv.setOnClickListener(v -> navigateTo(fullPath));
        }
        boxBreadcrumbs.addView(tv);
    }

    private void renderContent() {
        boxSubkeys.removeAllViews();
        boxValues.removeAllViews();

        int selectable = resolveSelectableBg();
        int outline = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
        int subColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        int primaryColor = resolveAttrColor(androidx.appcompat.R.attr.colorPrimary);
        int selBgColor = resolveAttrColor(com.google.android.material.R.attr.colorSecondaryContainer);
        int selTextColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSecondaryContainer);

        TreeRowPalette palette = new TreeRowPalette(primaryColor, subColor, selBgColor, selTextColor, selectable);

        // Regedit-style hierarchical tree in left pane
        boolean atComputer = ROOT_COMPUTER.equals(currentKey);
        addTreeRow(
            new TreeRowSpec(context.getString(R.string.windows_reg_computer), ROOT_COMPUTER, 0)
                .expanded(true)
                .selected(atComputer)
                .computerNode(true),
            palette
        );

        int shownChildren = 0;
        if (atComputer) {
            for (String rootHive : ROOT_HIVES) {
                if (!filterQuery.isEmpty() && !rootHive.toLowerCase(Locale.ROOT).contains(filterQuery)) {
                    continue;
                }
                shownChildren++;
                addTreeRow(new TreeRowSpec(rootHive, rootHive, 1), palette);
            }
            tvSubkeysHeader.setText(context.getString(R.string.windows_reg_computer));
        } else if (ROOT_HKLM.equals(currentKey) || ROOT_HKU.equals(currentKey)) {
            for (String rootHive : ROOT_HIVES) {
                boolean isCurrentRoot = rootHive.equals(currentKey);
                addTreeRow(
                    new TreeRowSpec(rootHive, rootHive, 1)
                        .expanded(isCurrentRoot)
                        .selected(isCurrentRoot),
                    palette
                );
                if (isCurrentRoot) {
                    for (String hive : subkeys) {
                        if (!filterQuery.isEmpty() && !hive.toLowerCase(Locale.ROOT).contains(filterQuery)) {
                            continue;
                        }
                        shownChildren++;
                        addTreeRow(
                            new TreeRowSpec(hive, fmt("%s\\%s", currentKey, hive), 2),
                            palette
                        );
                    }
                }
            }
            tvSubkeysHeader.setText(context.getString(R.string.windows_reg_subkeys_count, subkeys.size()));
        } else {
            String[] parts = currentKey.split("\\\\");
            StringBuilder pathSoFar = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) pathSoFar.append('\\');
                pathSoFar.append(parts[i]);
                boolean isCurrent = (i == parts.length - 1);
                addTreeRow(
                    new TreeRowSpec(parts[i], pathSoFar.toString(), i + 1)
                        .expanded(true)
                        .selected(isCurrent),
                    palette
                );
            }
            int childDepth = parts.length + 1;
            for (String sk : subkeys) {
                if (!filterQuery.isEmpty() && !sk.toLowerCase(Locale.ROOT).contains(filterQuery)) continue;
                if (shownChildren >= 250) break;
                shownChildren++;
                boolean isVirtualCcs = "HKEY_LOCAL_MACHINE\\SYSTEM".equalsIgnoreCase(currentKey)
                    && "CurrentControlSet".equalsIgnoreCase(sk);
                addTreeRow(
                    new TreeRowSpec(sk, fmt("%s\\%s", currentKey, sk), childDepth)
                        .deletable(!isVirtualCcs),
                    palette
                );
            }
            tvSubkeysHeader.setText(context.getString(R.string.windows_reg_subkeys_count, subkeys.size()));
            if (shownChildren == 0) {
                TextView empty = new TextView(context);
                empty.setText(R.string.windows_reg_no_subkeys);
                empty.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                empty.setTextColor(subColor);
                empty.setPadding(dp(8 + Math.min(childDepth, 4) * 14), dp(8), dp(8), dp(8));
                boxSubkeys.addView(empty);
            }
        }

        if (isVirtualContainer(currentKey)) {
            TextView hint = new TextView(context);
            hint.setText(R.string.windows_reg_virtual_node_hint);
            hint.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            hint.setTextColor(subColor);
            hint.setPadding(dp(12), dp(20), dp(12), dp(20));
            boxValues.addView(hint);
            return;
        }

        int shownVals = 0;
        for (RegValue val : values) {
            String displayName = val.name.isEmpty()
                ? context.getString(R.string.windows_reg_default_value)
                : val.name;
            String displayData = formatValuePreview(val);
            if (!filterQuery.isEmpty()
                && !displayName.toLowerCase(Locale.ROOT).contains(filterQuery)
                && !val.type.toLowerCase(Locale.ROOT).contains(filterQuery)
                && !displayData.toLowerCase(Locale.ROOT).contains(filterQuery)) {
                continue;
            }
            if (shownVals >= 300) break;
            shownVals++;

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setBackgroundResource(selectable);
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> onValueClicked(val));

            TextView tvName = new TextView(context);
            tvName.setText(displayName);
            tvName.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            tvName.setTypeface(null, val.name.isEmpty() ? Typeface.ITALIC : Typeface.BOLD);
            tvName.setMaxLines(2);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tvName, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 34f));

            TextView tvType = new TextView(context);
            tvType.setText(val.type);
            tvType.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall);
            tvType.setTextColor(subColor);
            tvType.setPadding(dp(8), 0, 0, 0);
            tvType.setMaxLines(1);
            tvType.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tvType, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 24f));

            TextView tvData = new TextView(context);
            tvData.setText(displayData);
            tvData.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            tvData.setPadding(dp(8), 0, 0, 0);
            tvData.setMaxLines(2);
            tvData.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tvData, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 42f));

            boxValues.addView(row);

            View div = new View(context);
            div.setBackgroundColor(outline);
            boxValues.addView(div, new LinearLayout.LayoutParams(MATCH_PARENT, 1));
        }

        if (shownVals == 0) {
            TextView empty = new TextView(context);
            empty.setText(R.string.windows_reg_no_values);
            empty.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            empty.setTextColor(subColor);
            empty.setPadding(dp(12), dp(16), dp(12), dp(16));
            boxValues.addView(empty);
        }
    }

    private static final class TreeRowSpec {
        final String label;
        final String targetPath;
        final int depth;
        boolean expanded;
        boolean selected;
        boolean isComputerNode;
        boolean deletable;

        TreeRowSpec(@NonNull String label, @NonNull String targetPath, int depth) {
            this.label = label;
            this.targetPath = targetPath;
            this.depth = depth;
        }

        TreeRowSpec expanded(boolean expanded) {
            this.expanded = expanded;
            return this;
        }

        TreeRowSpec selected(boolean selected) {
            this.selected = selected;
            return this;
        }

        TreeRowSpec computerNode(boolean isComputerNode) {
            this.isComputerNode = isComputerNode;
            return this;
        }

        TreeRowSpec deletable(boolean deletable) {
            this.deletable = deletable;
            return this;
        }
    }

    private static final class TreeRowPalette {
        final int primaryColor;
        final int subColor;
        final int selBgColor;
        final int selTextColor;
        final int selectableBg;

        TreeRowPalette(
            int primaryColor,
            int subColor,
            int selBgColor,
            int selTextColor,
            int selectableBg
        ) {
            this.primaryColor = primaryColor;
            this.subColor = subColor;
            this.selBgColor = selBgColor;
            this.selTextColor = selTextColor;
            this.selectableBg = selectableBg;
        }
    }

    private void addTreeRow(@NonNull TreeRowSpec spec, @NonNull TreeRowPalette palette) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int indentPx = dp(6 + Math.min(spec.depth, 5) * 14);
        row.setPadding(indentPx, dp(6), dp(4), dp(6));

        if (spec.selected) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(palette.selBgColor);
            bg.setCornerRadius(dp(8));
            row.setBackground(bg);
        } else {
            row.setBackgroundResource(palette.selectableBg);
        }

        ImageView chevron = new ImageView(context);
        chevron.setImageResource(R.drawable.ic_expand_more);
        chevron.setRotation(spec.expanded ? 0f : -90f);
        chevron.setColorFilter(spec.selected ? palette.selTextColor : palette.subColor);
        LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        chevLp.setMarginEnd(dp(4));
        row.addView(chevron, chevLp);

        ImageView icon = new ImageView(context);
        icon.setImageResource(spec.isComputerNode ? R.drawable.ic_remote_desktop : R.drawable.ic_folder);
        icon.setColorFilter(spec.selected ? palette.selTextColor : palette.primaryColor);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        iconLp.setMarginEnd(dp(8));
        row.addView(icon, iconLp);

        TextView tv = new TextView(context);
        tv.setText(spec.label);
        tv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        if (spec.selected) {
            tv.setTypeface(null, Typeface.BOLD);
            tv.setTextColor(palette.selTextColor);
        }
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(tv, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        if (spec.deletable) {
            ImageView btnDel = new ImageView(context);
            btnDel.setImageResource(R.drawable.ic_delete);
            btnDel.setColorFilter(palette.subColor);
            btnDel.setPadding(dp(7), dp(7), dp(7), dp(7));
            btnDel.setBackgroundResource(palette.selectableBg);
            btnDel.setContentDescription(context.getString(R.string.windows_reg_delete_key));
            btnDel.setOnClickListener(v -> confirmDeleteKey(spec.targetPath));
            row.addView(btnDel, new LinearLayout.LayoutParams(dp(32), dp(32)));
        }

        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> navigateTo(spec.targetPath));
        boxSubkeys.addView(row);
    }

    private void onValueClicked(@NonNull RegValue val) {
        String title = val.name.isEmpty()
            ? context.getString(R.string.windows_reg_default_value)
            : val.name;
        List<WindowsDetailDialog.Field> fields = new ArrayList<>();
        fields.add(new WindowsDetailDialog.Field(context.getString(R.string.windows_reg_key), currentKey));
        fields.add(new WindowsDetailDialog.Field(context.getString(R.string.windows_reg_col_type), val.type));
        fields.add(new WindowsDetailDialog.Field(
            context.getString(R.string.windows_reg_col_data), formatValuePreview(val)));
        fields.add(new WindowsDetailDialog.Field(
            context.getString(R.string.windows_reg_field_size),
            context.getString(R.string.windows_reg_bytes_fmt, val.sizeBytes)));
        if (!val.rawHex.isEmpty() && !"REG_BINARY".equals(val.type)) {
            fields.add(new WindowsDetailDialog.Field("Hex", val.rawHex));
        }

        List<WindowsDetailDialog.Action> actions = new ArrayList<>();
        if (currentWritable) {
            actions.add(new WindowsDetailDialog.Action(
                context.getString(R.string.windows_bcd_edit), true,
                () -> showEditValueDialog(val)));
            actions.add(new WindowsDetailDialog.Action(
                context.getString(R.string.windows_reg_delete_value), false,
                () -> confirmDeleteValue(val)));
        }
        WindowsDetailDialog.show(context, title, null, fields, actions);
    }

    private void showCreateKeyDialog() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        if (isVirtualContainer(currentKey)) return;
        TextInputRowWidget input = new TextInputRowWidget(context);
        input.setHint(context.getString(R.string.windows_reg_new_key_hint));
        input.setPadding(dp(16), dp(8), dp(16), dp(4));
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_reg_new_key)
            .setMessage(currentKey)
            .setView(input)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                String sub = input.getText() == null ? "" : input.getText().trim().replace('/', '\\');
                while (sub.startsWith("\\")) sub = sub.substring(1);
                if (sub.isEmpty()) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_params));
                    return;
                }
                String fullDisplayKey = fmt("%s\\%s", currentKey, sub);
                String wintoolKey = toWintoolPath(fullDisplayKey);
                if (wintoolKey == null) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_params));
                    return;
                }
                try {
                    host.runOperation(WindowsOperationClient.regCreateKeyOp(diskId, wintoolKey), s -> {
                        host.showToast(context.getString(R.string.windows_tools_done));
                        navigateTo(fullDisplayKey);
                    });
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void confirmDeleteKey(@NonNull String fullDisplayKey) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) return;
        String wintoolKey = toWintoolPath(fullDisplayKey);
        if (wintoolKey == null) return;
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_reg_delete_key)
            .setMessage(context.getString(R.string.windows_reg_delete_key_confirm, fullDisplayKey))
            .setPositiveButton(R.string.windows_reg_delete_key, (d, w) -> {
                try {
                    host.runOperation(WindowsOperationClient.regDeleteKeyOp(diskId, wintoolKey), s -> {
                        host.showToast(context.getString(R.string.windows_tools_done));
                        navigateTo(currentKey);
                    });
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void confirmDeleteValue(@NonNull RegValue val) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) return;
        String wintoolKey = toWintoolPath(currentKey);
        if (wintoolKey == null) return;
        String displayName = val.name.isEmpty()
            ? context.getString(R.string.windows_reg_default_value)
            : val.name;
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_reg_delete_value)
            .setMessage(context.getString(R.string.windows_reg_delete_value_confirm, displayName, currentKey))
            .setPositiveButton(R.string.windows_reg_delete_value, (d, w) -> {
                try {
                    host.runOperation(WindowsOperationClient.regDeleteValueOp(diskId, wintoolKey, val.name), s -> {
                        host.showToast(context.getString(R.string.windows_tools_done));
                        navigateTo(currentKey);
                    });
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void showEditValueDialog(@Nullable RegValue existing) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        if (isVirtualContainer(currentKey)) return;
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));

        TextInputRowWidget inputKey = new TextInputRowWidget(context);
        inputKey.setHint(context.getString(R.string.windows_reg_key));
        inputKey.setText(currentKey);
        box.addView(inputKey);

        TextInputRowWidget inputName = new TextInputRowWidget(context);
        inputName.setHint(context.getString(R.string.windows_reg_name));
        if (existing != null) inputName.setText(existing.name);
        box.addView(inputName);

        DropdownRowWidget ddType = new DropdownRowWidget(context);
        ddType.setHint(context.getString(R.string.windows_reg_type));
        int typeIdx = 0;
        if (existing != null) {
            for (int i = 0; i < EDITABLE_TYPES.length; i++) {
                if (EDITABLE_TYPES[i].equalsIgnoreCase(existing.type)) {
                    typeIdx = i;
                    break;
                }
            }
        }
        final String[] chosenType = {EDITABLE_TYPES[typeIdx]};
        bindDropdown(ddType, EDITABLE_TYPES, typeIdx, pos -> chosenType[0] = EDITABLE_TYPES[pos]);
        box.addView(ddType);

        TextInputRowWidget inputData = new TextInputRowWidget(context);
        inputData.setHint(context.getString(R.string.windows_reg_data));
        if (existing != null) {
            inputData.setText("REG_MULTI_SZ".equals(existing.type)
                ? existing.data.replace("\n", "\\0")
                : existing.data);
        }
        box.addView(inputData);

        new MaterialAlertDialogBuilder(context)
            .setTitle(existing == null ? R.string.windows_reg_new_value : R.string.windows_reg_edit_value)
            .setView(box)
            .setPositiveButton(R.string.windows_reg_apply, (d, w) -> {
                String kDisplay = normalizeDisplayPath(inputKey.getText() == null ? "" : inputKey.getText());
                String kWintool = toWintoolPath(kDisplay);
                String n = inputName.getText() == null ? "" : inputName.getText().trim();
                String data = inputData.getText() == null ? "" : inputData.getText();
                if (kWintool == null) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_params));
                    return;
                }
                try {
                    host.runOperation(
                        WindowsOperationClient.setRegistryOp(diskId, kWintool, n, chosenType[0], data),
                        s -> {
                            host.showToast(context.getString(R.string.windows_tools_done));
                            navigateTo(kDisplay);
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    static boolean isVirtualContainer(@NonNull String displayKey) {
        return displayKey.isEmpty()
            || ROOT_HKLM.equalsIgnoreCase(displayKey)
            || ROOT_HKU.equalsIgnoreCase(displayKey);
    }

    static boolean isHiveRoot(@NonNull String displayKey) {
        String wintool = toWintoolPath(displayKey);
        if (wintool == null) return true;
        return wintool.split("\\\\").length <= 2;
    }

    @NonNull
    static String normalizeDisplayPath(@NonNull String raw) {
        String k = raw.trim().replace('/', '\\');
        while (k.startsWith("\\")) k = k.substring(1);
        while (k.endsWith("\\") && k.length() > 1) k = k.substring(0, k.length() - 1);
        String lower = k.toLowerCase(Locale.ROOT);
        if (lower.isEmpty() || "computer".equals(lower) || "\u8ba1\u7b97\u673a".equals(lower) || "\u96fb\u8166".equals(lower)) {
            return ROOT_COMPUTER;
        }
        if (lower.startsWith("computer\\")) {
            k = k.substring(9);
        } else if (lower.startsWith("\u8ba1\u7b97\u673a\\") || lower.startsWith("\u96fb\u8166\\")) {
            k = k.substring(4);
        }
        lower = k.toLowerCase(Locale.ROOT);
        if ("hklm".equals(lower) || "hkey_local_machine".equals(lower)) {
            return ROOT_HKLM;
        }
        if (lower.startsWith("hklm\\")) {
            k = ROOT_HKLM + k.substring(4);
        } else if (lower.startsWith("hkey_local_machine\\")) {
            k = ROOT_HKLM + k.substring(18);
        } else if ("hku".equals(lower) || "hkey_users".equals(lower)) {
            return ROOT_HKU;
        } else if (lower.startsWith("hku\\")) {
            k = ROOT_HKU + k.substring(3);
        } else if (lower.startsWith("hkey_users\\")) {
            k = ROOT_HKU + k.substring(10);
        } else if ("hkcr".equals(lower) || "hkey_classes_root".equals(lower)) {
            return ROOT_HKCR;
        } else if (lower.startsWith("hkcr\\")) {
            k = ROOT_HKCR + k.substring(4);
        } else if (lower.startsWith("hkey_classes_root\\")) {
            k = ROOT_HKCR + k.substring(17);
        } else if ("hkcc".equals(lower) || "hkey_current_config".equals(lower)) {
            return ROOT_HKCC;
        } else if (lower.startsWith("hkcc\\")) {
            k = ROOT_HKCC + k.substring(4);
        } else if (lower.startsWith("hkey_current_config\\")) {
            k = ROOT_HKCC + k.substring(19);
        }

        // Canonicalize known hive names under HKEY_LOCAL_MACHINE / HKEY_USERS
        String[] parts = k.split("\\\\");
        if (parts.length >= 2) {
            if (ROOT_HKLM.equals(parts[0])) {
                for (String hive : HKLM_HIVES) {
                    if (hive.equalsIgnoreCase(parts[1])) {
                        parts[1] = hive;
                        break;
                    }
                }
                return String.join("\\", parts);
            }
            if (ROOT_HKU.equals(parts[0])) {
                for (String hive : HKU_HIVES) {
                    if (hive.equalsIgnoreCase(parts[1])) {
                        parts[1] = hive;
                        break;
                    }
                }
                return String.join("\\", parts);
            }
        }
        return k;
    }

    @Nullable
    static String toWintoolPath(@NonNull String displayPath) {
        String norm = normalizeDisplayPath(displayPath);
        if (isVirtualContainer(norm)) return null;
        if (ROOT_HKCR.equals(norm)) {
            return "HKLM\\SOFTWARE\\Classes";
        }
        if (norm.startsWith(fmt("%s\\", ROOT_HKCR))) {
            return fmt("HKLM\\SOFTWARE\\Classes\\%s", norm.substring(ROOT_HKCR.length() + 1));
        }
        if (ROOT_HKCC.equals(norm)) {
            return "HKLM\\SYSTEM\\CurrentControlSet\\Hardware Profiles\\Current";
        }
        if (norm.startsWith(fmt("%s\\", ROOT_HKCC))) {
            return fmt("HKLM\\SYSTEM\\CurrentControlSet\\Hardware Profiles\\Current\\%s",
                norm.substring(ROOT_HKCC.length() + 1));
        }
        if (norm.startsWith(fmt("%s\\", ROOT_HKLM))) {
            return fmt("HKLM\\%s", norm.substring(ROOT_HKLM.length() + 1));
        }
        if (norm.startsWith(fmt("%s\\", ROOT_HKU))) {
            return fmt("HKU\\%s", norm.substring(ROOT_HKU.length() + 1));
        }
        return null;
    }

    @NonNull
    static String fromWintoolPath(@NonNull String wintoolPath) {
        return normalizeDisplayPath(wintoolPath);
    }

    @NonNull
    private String formatValuePreview(@NonNull RegValue val) {
        if ("REG_DWORD".equals(val.type) || "REG_DWORD_BIG_ENDIAN".equals(val.type)) {
            try {
                long v = Long.parseLong(val.data.trim());
                return String.format(Locale.US, "0x%08x (%d)", v & 0xFFFFFFFFL, v);
            } catch (NumberFormatException ignored) {
            }
        } else if ("REG_QWORD".equals(val.type)) {
            try {
                long v = Long.parseLong(val.data.trim());
                return String.format(Locale.US, "0x%016x (%d)", v, v);
            } catch (NumberFormatException ignored) {
            }
        } else if ("REG_MULTI_SZ".equals(val.type)) {
            return val.data.replace('\n', ' ');
        } else if ("REG_BINARY".equals(val.type)) {
            if (val.rawHex.isEmpty()) return fmt("(%s)", context.getString(R.string.windows_reg_empty_value));
            return val.rawHex.length() > 64 ? fmt("%s\u2026", val.rawHex.substring(0, 64)) : val.rawHex;
        }
        return val.data.isEmpty() ? fmt("(%s)", context.getString(R.string.windows_reg_empty_value)) : val.data;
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

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, context.getResources().getDisplayMetrics()));
    }

    private int resolveAttrColor(int attr) {
        TypedValue tv = new TypedValue();
        context.getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    private int resolveSelectableBg() {
        TypedValue tv = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }
}
