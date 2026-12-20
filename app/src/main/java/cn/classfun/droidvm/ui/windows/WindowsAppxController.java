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
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;
import cn.classfun.droidvm.lib.ui.SimpleTextWatcher;
import cn.classfun.droidvm.ui.widgets.row.SwitchRowWidget;
import cn.classfun.droidvm.ui.widgets.row.TextInputRowWidget;

/**
 * Controller for the Provisioned & Inbox AppX Packages tab.
 */
public final class WindowsAppxController {
    public interface Host {
        @Nullable
        String getSelectedDiskId();

        void runOperation(@NonNull JSONObject op, @NonNull Consumer<WindowsOperationClient.Status> onSuccess);

        void onPickHostFile(@NonNull Consumer<String> onSelected);

        void showToast(@Nullable String message);
    }

    private static final class AppEntry {
        final String fullName;
        final String displayName;
        final String version;
        final String arch;
        final String publisherId;
        final boolean inbox;

        AppEntry(JSONObject o, boolean inbox) {
            this.fullName = o.optString("package_full_name", "");
            this.displayName = o.optString("display_name", "");
            this.version = o.optString("version", "");
            this.arch = o.optString("architecture", "");
            this.publisherId = o.optString("publisher_id", "");
            this.inbox = inbox;
        }

        String packageFamily() {
            int firstUnder = fullName.indexOf('_');
            if (firstUnder > 0 && !publisherId.isEmpty()) {
                return fmt("%s_%s", fullName.substring(0, firstUnder), publisherId);
            }
            return fullName;
        }
    }

    private final Context context;
    private final Host host;
    private final TextInputEditText inputSearch;
    private final MaterialButton btnLoad;
    private final MaterialButton btnOptimize;
    private final MaterialButton btnAdd;
    private final TextView tvSummary;
    private final View cardEmpty;
    private final TextView tvEmpty;
    private final LinearLayout boxList;

    private boolean loaded = false;
    private final List<AppEntry> apps = new ArrayList<>();
    private final Set<String> nonRemovableFamilies = new LinkedHashSet<>();
    private String searchQuery = "";

    public WindowsAppxController(
        @NonNull Context context,
        @NonNull View root,
        @NonNull Host host
    ) {
        this.context = context;
        this.host = host;

        inputSearch = root.findViewById(R.id.input_appx_search);
        btnLoad = root.findViewById(R.id.btn_appx_load);
        btnOptimize = root.findViewById(R.id.btn_appx_optimize);
        btnAdd = root.findViewById(R.id.btn_appx_add);
        tvSummary = root.findViewById(R.id.tv_appx_summary);
        cardEmpty = root.findViewById(R.id.card_appx_empty);
        tvEmpty = root.findViewById(R.id.tv_appx_empty);
        boxList = root.findViewById(R.id.box_appx_list);

        btnLoad.setOnClickListener(v -> load());
        btnOptimize.setOnClickListener(v -> onOptimize());
        btnAdd.setOnClickListener(v -> onAddAppx());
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
        btnOptimize.setEnabled(enabled);
        btnAdd.setEnabled(enabled);
    }

    public void clear() {
        loaded = false;
        apps.clear();
        nonRemovableFamilies.clear();
        render();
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
            host.runOperation(WindowsOperationClient.listAppxOp(diskId), status -> {
                apps.clear();
                nonRemovableFamilies.clear();
                JSONObject payload = status.payload();
                if (payload != null) {
                    parseList(payload.optJSONArray("provisioned"), false);
                    parseList(payload.optJSONArray("inbox"), true);
                    JSONArray nr = payload.optJSONArray("nonremovable");
                    if (nr != null) {
                        for (int i = 0; i < nr.length(); i++) {
                            String fam = nr.optString(i, "");
                            if (!fam.isEmpty()) nonRemovableFamilies.add(fam.toLowerCase(Locale.ROOT));
                        }
                    }
                }
                loaded = true;
                render();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void parseList(@Nullable JSONArray arr, boolean inbox) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !o.optString("package_full_name", "").isEmpty()) {
                apps.add(new AppEntry(o, inbox));
            }
        }
    }

    private void render() {
        boxList.removeAllViews();
        if (!loaded) {
            tvSummary.setText(R.string.windows_appx_empty_hint);
            tvEmpty.setText(R.string.windows_appx_empty_hint);
            cardEmpty.setVisibility(VISIBLE);
            return;
        }
        List<AppEntry> filtered = new ArrayList<>();
        for (AppEntry a : apps) {
            if (searchQuery.isEmpty()
                || a.fullName.toLowerCase(Locale.ROOT).contains(searchQuery)
                || a.displayName.toLowerCase(Locale.ROOT).contains(searchQuery)) {
                filtered.add(a);
            }
        }
        tvSummary.setText(context.getString(
            R.string.windows_appx_summary, filtered.size(), apps.size(), nonRemovableFamilies.size()));
        if (filtered.isEmpty()) {
            tvEmpty.setText(R.string.windows_tools_empty_result);
            cardEmpty.setVisibility(VISIBLE);
            return;
        }
        cardEmpty.setVisibility(GONE);

        int surface = resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainerLow);
        int outline = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
        int subColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);

        List<View> cards = new ArrayList<>(filtered.size());
        for (AppEntry a : filtered) {
            boolean locked = nonRemovableFamilies.contains(a.packageFamily().toLowerCase(Locale.ROOT));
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

            TextView tvTitle = new TextView(context);
            tvTitle.setText(a.displayName.isEmpty() ? a.fullName : a.displayName);
            tvTitle.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            tvTitle.setTypeface(null, Typeface.BOLD);
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(tvTitle);

            StringBuilder sub = new StringBuilder();
            if (!a.version.isEmpty()) sub.append(a.version);
            if (!a.arch.isEmpty()) {
                if (sub.length() > 0) sub.append(" \u00b7 ");
                sub.append(a.arch);
            }
            if (locked) {
                if (sub.length() > 0) sub.append(" \u00b7 ");
                sub.append(context.getString(R.string.windows_appx_badge_nonremovable));
            }
            TextView tvSub = new TextView(context);
            tvSub.setText(sub.length() > 0 ? sub.toString() : a.fullName);
            tvSub.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            tvSub.setTextColor(subColor);
            tvSub.setMaxLines(1);
            tvSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(tvSub);

            row.addView(col);

            Chip chip = new Chip(context);
            chip.setText(a.inbox ? R.string.windows_appx_badge_inbox : R.string.windows_appx_badge_provisioned);
            chip.setClickable(false);
            chip.setCheckable(false);
            chip.setEnsureMinTouchTargetSize(false);
            row.addView(chip);

            card.addView(row);
            card.setOnClickListener(v -> onAppClicked(a, locked));
            cards.add(card);
        }
        WindowsDetailDialog.populateTwoColumnGrid(context, boxList, cards, 8);
    }

    private void onAppClicked(@NonNull AppEntry app, boolean locked) {
        String title = app.displayName.isEmpty() ? app.fullName : app.displayName;
        List<WindowsDetailDialog.Field> fields = new ArrayList<>();
        fields.add(new WindowsDetailDialog.Field(
            context.getString(R.string.windows_appx_field_full_name), app.fullName));
        fields.add(new WindowsDetailDialog.Field(
            context.getString(R.string.windows_appx_field_family), app.packageFamily()));
        if (!app.version.isEmpty()) {
            fields.add(new WindowsDetailDialog.Field(
                context.getString(R.string.windows_appx_field_version), app.version));
        }
        if (!app.arch.isEmpty()) {
            fields.add(new WindowsDetailDialog.Field(
                context.getString(R.string.windows_appx_field_arch), app.arch));
        }
        fields.add(new WindowsDetailDialog.Field(
            context.getString(R.string.windows_appx_field_type),
            context.getString(app.inbox ? R.string.windows_appx_badge_inbox : R.string.windows_appx_badge_provisioned)));
        fields.add(new WindowsDetailDialog.Field(
            context.getString(R.string.windows_appx_field_policy),
            context.getString(locked ? R.string.windows_appx_policy_locked : R.string.windows_appx_policy_removable)));

        List<WindowsDetailDialog.Action> actions = List.of(
            new WindowsDetailDialog.Action(
                context.getString(R.string.windows_appx_remove), true,
                () -> confirmRemoveApp(app)),
            new WindowsDetailDialog.Action(
                context.getString(locked ? R.string.windows_appx_unlock_nonremovable : R.string.windows_appx_lock_nonremovable),
                false,
                () -> toggleNonRemovable(app.packageFamily(), !locked)),
            new WindowsDetailDialog.Action(
                context.getString(R.string.windows_appx_set_data_file), false,
                () -> promptSetDataFile(app))
        );
        WindowsDetailDialog.show(context, title, null, fields, actions);
    }

    private void confirmRemoveApp(@NonNull AppEntry app) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null) return;
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_appx_remove)
            .setMessage(app.fullName)
            .setPositiveButton(R.string.windows_appx_remove, (d, w) -> {
                try {
                    host.runOperation(
                        WindowsOperationClient.removeAppxOp(diskId, Collections.singletonList(app.fullName)),
                        s -> {
                            host.showToast(context.getString(R.string.windows_tools_done));
                            load();
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void toggleNonRemovable(@NonNull String family, boolean lock) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null) return;
        try {
            host.runOperation(WindowsOperationClient.setNonremovableAppOp(diskId, family, lock), s -> {
                host.showToast(context.getString(R.string.windows_tools_done));
                load();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void promptSetDataFile(@NonNull AppEntry app) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null) return;
        TextInputRowWidget input = new TextInputRowWidget(context);
        input.setHint(context.getString(R.string.windows_appx_data_file_path));
        input.setPadding(dp(16), dp(8), dp(16), dp(8));
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_appx_set_data_file)
            .setView(input)
            .setNeutralButton(R.string.windows_tools_pick_file, (d, w) -> host.onPickHostFile(file ->
                submitDataFile(diskId, app.fullName, file)))
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                String p = input.getText() == null ? "" : input.getText().trim();
                if (!p.startsWith("/")) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_path));
                    return;
                }
                submitDataFile(diskId, app.fullName, p);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void submitDataFile(@NonNull String diskId, @NonNull String pkg, @NonNull String file) {
        try {
            host.runOperation(WindowsOperationClient.setAppxDataFileOp(diskId, pkg, file), s ->
                host.showToast(context.getString(R.string.windows_tools_done)));
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onOptimize() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        try {
            host.runOperation(WindowsOperationClient.optimizeAppxOp(diskId), status -> {
                JSONObject p = status.payload();
                if (p != null) {
                    long freedMb = p.optLong("freed_bytes", 0L) / (1024L * 1024L);
                    host.showToast(context.getString(
                        R.string.windows_appx_optimize_done,
                        p.optLong("relinked", 0L), freedMb));
                } else {
                    host.showToast(context.getString(R.string.windows_tools_done));
                }
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onAddAppx() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));

        TextInputRowWidget inputBundle = new TextInputRowWidget(context);
        inputBundle.setHint(context.getString(R.string.windows_appx_bundle_path));
        box.addView(inputBundle);

        SwitchRowWidget swSkipLic = new SwitchRowWidget(context);
        swSkipLic.setText(R.string.windows_appx_skip_license);
        swSkipLic.setChecked(true);
        box.addView(swSkipLic);

        TextInputRowWidget inputLicense = new TextInputRowWidget(context);
        inputLicense.setHint(context.getString(R.string.windows_appx_license_path));
        inputLicense.setVisibility(GONE);
        box.addView(inputLicense);

        swSkipLic.setOnCheckedChangeListener((b, checked) ->
            inputLicense.setVisibility(checked ? GONE : VISIBLE));

        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_appx_add)
            .setView(box)
            .setNeutralButton(R.string.windows_tools_pick_file, (d, w) -> host.onPickHostFile(file -> {
                try {
                    host.runOperation(WindowsOperationClient.addAppxOp(diskId, file, null, true), s -> {
                        host.showToast(context.getString(R.string.windows_tools_done));
                        load();
                    });
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            }))
            .setPositiveButton(R.string.windows_appx_add, (d, w) -> {
                String bundle = inputBundle.getText() == null ? "" : inputBundle.getText().trim();
                String lic = inputLicense.getText() == null ? "" : inputLicense.getText().trim();
                boolean skip = swSkipLic.isChecked();
                if (!bundle.startsWith("/") || (!skip && !lic.startsWith("/"))) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_path));
                    return;
                }
                try {
                    host.runOperation(WindowsOperationClient.addAppxOp(diskId, bundle, lic, skip), s -> {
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
