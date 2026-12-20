// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;
import cn.classfun.droidvm.lib.ui.SimpleTextWatcher;
import cn.classfun.droidvm.ui.widgets.row.TextInputRowWidget;

/**
 * Controller for the Windows Optional Features & CBS Packages tab.
 */
public final class WindowsFeaturesPackagesController {
    public interface Host {
        @Nullable
        String getSelectedDiskId();

        void runOperation(@NonNull JSONObject op, @NonNull Consumer<WindowsOperationClient.Status> onSuccess);

        void onPickHostFile(@NonNull Consumer<String> onSelected);

        void showToast(@Nullable String message);
    }

    private static final class Entry {
        final String name;
        final String state;
        final String extra;

        Entry(String name, String state, String extra) {
            this.name = name;
            this.state = state;
            this.extra = extra;
        }
    }

    private final Context context;
    private final Host host;
    private final MaterialButtonToggleGroup toggleMode;
    private final MaterialButton btnAddPackage;
    private final MaterialButton btnLoad;
    private final TextInputEditText inputSearch;
    private final TextView tvSummary;
    private final View cardEmpty;
    private final TextView tvEmpty;
    private final LinearLayout boxList;

    private boolean packagesMode = false;
    private boolean featuresLoaded = false;
    private boolean packagesLoaded = false;
    private final List<Entry> features = new ArrayList<>();
    private final List<Entry> packages = new ArrayList<>();
    private String searchQuery = "";

    public WindowsFeaturesPackagesController(
        @NonNull Context context,
        @NonNull View root,
        @NonNull Host host
    ) {
        this.context = context;
        this.host = host;

        toggleMode = root.findViewById(R.id.toggle_fp_mode);
        btnAddPackage = root.findViewById(R.id.btn_fp_add_package);
        btnLoad = root.findViewById(R.id.btn_fp_load);
        inputSearch = root.findViewById(R.id.input_fp_search);
        tvSummary = root.findViewById(R.id.tv_fp_summary);
        cardEmpty = root.findViewById(R.id.card_fp_empty);
        tvEmpty = root.findViewById(R.id.tv_fp_empty);
        boxList = root.findViewById(R.id.box_fp_list);

        toggleMode.check(R.id.btn_fp_mode_features);
        toggleMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            packagesMode = checkedId == R.id.btn_fp_mode_packages;
            btnAddPackage.setVisibility(packagesMode ? VISIBLE : GONE);
            render();
            if (host.getSelectedDiskId() != null && !host.getSelectedDiskId().isEmpty()) {
                loadIfNeeded();
            }
        });
        btnLoad.setOnClickListener(v -> loadCurrent());
        btnAddPackage.setOnClickListener(v -> onAddPackage());
        inputSearch.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                render();
            }
        });
        render();
    }

    public void setButtonsEnabled(boolean enabled) {
        btnLoad.setEnabled(enabled);
        btnAddPackage.setEnabled(enabled);
    }

    public void clear() {
        featuresLoaded = false;
        packagesLoaded = false;
        features.clear();
        packages.clear();
        render();
    }

    public void loadIfNeeded() {
        if (packagesMode) {
            if (!packagesLoaded) loadPackages();
        } else {
            if (!featuresLoaded) loadFeatures();
        }
    }

    private void loadCurrent() {
        if (packagesMode) loadPackages();
        else loadFeatures();
    }

    private void loadFeatures() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        try {
            host.runOperation(WindowsOperationClient.listFeaturesOp(diskId), status -> {
                features.clear();
                JSONObject payload = status.payload();
                JSONArray arr = payload == null ? null : payload.optJSONArray("features");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        String n = o.optString("name", "");
                        if (!n.isEmpty()) {
                            features.add(new Entry(n, o.optString("state", ""), ""));
                        }
                    }
                }
                featuresLoaded = true;
                render();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void loadPackages() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        try {
            host.runOperation(WindowsOperationClient.listPackagesOp(diskId), status -> {
                packages.clear();
                JSONObject payload = status.payload();
                JSONArray arr = payload == null ? null : payload.optJSONArray("packages");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        String id = o.optString("identity", "");
                        if (!id.isEmpty()) {
                            packages.add(new Entry(id, o.optString("state", ""), o.optString("install_client", "")));
                        }
                    }
                }
                packagesLoaded = true;
                render();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void render() {
        boxList.removeAllViews();
        boolean loaded = packagesMode ? packagesLoaded : featuresLoaded;
        List<Entry> source = packagesMode ? packages : features;
        if (!loaded) {
            tvSummary.setText(context.getString(R.string.windows_fp_empty_hint));
            tvEmpty.setText(R.string.windows_fp_empty_hint);
            cardEmpty.setVisibility(VISIBLE);
            return;
        }
        List<Entry> filtered = new ArrayList<>();
        for (Entry e : source) {
            String readable = packagesMode ? WindowsLocaleHelper.formatCbsPackageName(context, e.name) : e.name;
            String stateLabel = WindowsLocaleHelper.formatCbsState(context, e.state);
            if (searchQuery.isEmpty()
                || e.name.toLowerCase(Locale.ROOT).contains(searchQuery)
                || readable.toLowerCase(Locale.ROOT).contains(searchQuery)
                || e.state.toLowerCase(Locale.ROOT).contains(searchQuery)
                || stateLabel.toLowerCase(Locale.ROOT).contains(searchQuery)) {
                filtered.add(e);
            }
        }
        tvSummary.setText(context.getString(
            packagesMode ? R.string.windows_pkg_summary : R.string.windows_feat_summary,
            filtered.size(), source.size()
        ));
        if (filtered.isEmpty()) {
            tvEmpty.setText(R.string.windows_tools_empty_result);
            cardEmpty.setVisibility(VISIBLE);
            return;
        }
        cardEmpty.setVisibility(GONE);

        int surface = resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainerLow);
        int outline = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
        int subColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        int maxShow = Math.min(filtered.size(), 200);
        List<View> cards = new ArrayList<>(maxShow);
        for (int i = 0; i < maxShow; i++) {
            Entry e = filtered.get(i);
            String title = packagesMode ? WindowsLocaleHelper.formatCbsPackageName(context, e.name) : e.name;
            String stateLabel = WindowsLocaleHelper.formatCbsState(context, e.state);

            MaterialCardView card = new MaterialCardView(context);
            card.setRadius(dp(14));
            card.setCardElevation(0);
            card.setStrokeWidth(dp(1));
            card.setStrokeColor(outline);
            card.setCardBackgroundColor(surface);
            card.setClickable(true);
            card.setFocusable(true);

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(10), dp(14), dp(10));

            LinearLayout col = new LinearLayout(context);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(0, 0, dp(12), 0);
            col.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

            TextView tvName = new TextView(context);
            tvName.setText(title);
            tvName.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            tvName.setTypeface(null, Typeface.BOLD);
            tvName.setMaxLines(2);
            tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(tvName);

            String sub;
            if (packagesMode) {
                String ver = WindowsLocaleHelper.parseCbsPackageVersion(e.name);
                StringBuilder sb = new StringBuilder();
                if (!ver.isEmpty()) sb.append("v").append(ver);
                if (!e.extra.isEmpty()) {
                    if (sb.length() > 0) sb.append(" \u00b7 ");
                    sb.append(e.extra);
                }
                sub = sb.length() > 0 ? sb.toString() : stateLabel;
            } else {
                sub = e.extra.isEmpty() ? stateLabel : fmt("%s \u00b7 %s", stateLabel, e.extra);
            }
            TextView tvSub = new TextView(context);
            tvSub.setText(sub);
            tvSub.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            tvSub.setTextColor(subColor);
            tvSub.setMaxLines(1);
            tvSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(tvSub);

            row.addView(col);

            Chip chip = new Chip(context);
            chip.setText(stateLabel);
            chip.setClickable(false);
            chip.setCheckable(false);
            chip.setEnsureMinTouchTargetSize(false);
            row.addView(chip);

            card.addView(row);
            card.setOnClickListener(v -> {
                if (packagesMode) onPackageClicked(e);
                else onFeatureClicked(e);
            });
            cards.add(card);
        }
        WindowsDetailDialog.populateTwoColumnGrid(context, boxList, cards, 8);
    }

    private void onFeatureClicked(@NonNull Entry entry) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null) return;
        try {
            host.runOperation(WindowsOperationClient.featureInfoOp(diskId, entry.name), status -> {
                JSONObject p = status.payload();
                List<WindowsDetailDialog.Field> fields = new ArrayList<>();
                String title = entry.name;
                String rawState = p == null ? entry.state : p.optString("state", entry.state);
                if (p != null) {
                    String dn = p.optString("display_name", "");
                    if (!dn.isEmpty()) title = dn;
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_name), p.optString("name", entry.name)));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_state),
                        WindowsLocaleHelper.formatCbsState(context, rawState)));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_description), p.optString("description", "")));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_package), p.optString("package", "")));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_depends), p.optString("depends_on", "")));
                } else {
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_name), entry.name));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_state),
                        WindowsLocaleHelper.formatCbsState(context, rawState)));
                }
                boolean enabled = "Enabled".equalsIgnoreCase(rawState) || "Enable Pending".equalsIgnoreCase(rawState);
                List<WindowsDetailDialog.Action> actions = new ArrayList<>();
                if (enabled) {
                    actions.add(new WindowsDetailDialog.Action(
                        context.getString(R.string.windows_feat_disable), true,
                        () -> toggleFeature(entry.name, false)));
                } else {
                    actions.add(new WindowsDetailDialog.Action(
                        context.getString(R.string.windows_feat_enable), true,
                        () -> toggleFeature(entry.name, true)));
                }
                WindowsDetailDialog.show(context, title, null, fields, actions);
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void toggleFeature(@NonNull String name, boolean enable) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null) return;
        try {
            JSONObject op = enable
                ? WindowsOperationClient.enableFeatureOp(diskId, name)
                : WindowsOperationClient.disableFeatureOp(diskId, name);
            host.runOperation(op, s -> {
                host.showToast(context.getString(R.string.windows_tools_done));
                loadFeatures();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onPackageClicked(@NonNull Entry entry) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null) return;
        try {
            host.runOperation(WindowsOperationClient.packageInfoOp(diskId, entry.name), status -> {
                JSONObject p = status.payload();
                String readable = WindowsLocaleHelper.formatCbsPackageName(context, entry.name);
                String title = readable;
                List<WindowsDetailDialog.Field> fields = new ArrayList<>();
                if (p != null) {
                    String dn = p.optString("displayName", "");
                    if (!dn.isEmpty()) title = dn;
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_name), p.optString("identity", entry.name)));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_state),
                        WindowsLocaleHelper.formatCbsState(context, entry.state)));
                    if (!dn.isEmpty() && !dn.equals(readable)) {
                        fields.add(new WindowsDetailDialog.Field(
                            context.getString(R.string.windows_fp_field_display_name), dn));
                    }
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_description), p.optString("description", "")));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_pkg_field_release_type), p.optString("releaseType", "")));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_pkg_field_company), p.optString("company", "")));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_pkg_field_restart), p.optString("restart", "")));
                } else {
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_name), entry.name));
                    fields.add(new WindowsDetailDialog.Field(
                        context.getString(R.string.windows_fp_field_state),
                        WindowsLocaleHelper.formatCbsState(context, entry.state)));
                }
                List<WindowsDetailDialog.Action> actions = List.of(
                    new WindowsDetailDialog.Action(
                        context.getString(R.string.windows_pkg_remove_plan), false,
                        () -> removePackage(entry.name, true)),
                    new WindowsDetailDialog.Action(
                        context.getString(R.string.windows_pkg_remove), true,
                        () -> removePackage(entry.name, false))
                );
                WindowsDetailDialog.show(context, title, null, fields, actions);
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void removePackage(@NonNull String name, boolean planOnly) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null) return;
        try {
            host.runOperation(WindowsOperationClient.removePackageOp(diskId, name, planOnly), status -> {
                if (planOnly) {
                    JSONObject p = status.payload();
                    int pkgCount = p != null && p.optJSONArray("packages") != null ? p.optJSONArray("packages").length() : 0;
                    int compCount = p != null && p.optJSONArray("components") != null ? p.optJSONArray("components").length() : 0;
                    new MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.windows_pkg_remove_plan)
                        .setMessage(context.getString(R.string.windows_pkg_remove_plan_summary, name, pkgCount, compCount))
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
                } else {
                    host.showToast(context.getString(R.string.windows_tools_done));
                    loadPackages();
                }
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onAddPackage() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        TextInputRowWidget input = new TextInputRowWidget(context);
        input.setHint(context.getString(R.string.windows_pkg_add_path_hint));
        input.setPadding(dp(16), dp(8), dp(16), dp(8));
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_pkg_add)
            .setView(input)
            .setNeutralButton(R.string.windows_tools_pick_file, (d, w) -> host.onPickHostFile(file ->
                submitAddPackage(diskId, file)))
            .setPositiveButton(R.string.windows_pkg_add, (d, w) -> {
                String p = input.getText() == null ? "" : input.getText().trim();
                if (!p.startsWith("/")) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_path));
                    return;
                }
                submitAddPackage(diskId, p);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void submitAddPackage(@NonNull String diskId, @NonNull String path) {
        try {
            host.runOperation(WindowsOperationClient.addPackageOp(diskId, path), s -> {
                host.showToast(context.getString(R.string.windows_tools_done));
                loadPackages();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private static void appendLine(@NonNull StringBuilder sb, @NonNull String label, @NonNull String val) {
        if (!val.isEmpty()) {
            sb.append(label).append(": ").append(val).append('\n');
        }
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
}
