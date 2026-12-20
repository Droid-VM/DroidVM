// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static android.view.View.INVISIBLE;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

import cn.classfun.droidvm.lib.ui.AdaptivePairLayout;

/**
 * Shared 2-column adaptive grid builder and structured detail + bottom-actions dialog
 * used across AppX, Features &amp; Packages, Update Catalog (WUC), and Capabilities tabs.
 */
public final class WindowsDetailDialog {
    public static final class Field {
        @NonNull public final String label;
        @NonNull public final String value;

        public Field(@NonNull String label, @NonNull String value) {
            this.label = label;
            this.value = value;
        }
    }

    public static final class Action {
        @NonNull public final String label;
        public final boolean primary;
        @NonNull public final Runnable onClick;

        public Action(@NonNull String label, boolean primary, @NonNull Runnable onClick) {
            this.label = label;
            this.primary = primary;
            this.onClick = onClick;
        }
    }

    private WindowsDetailDialog() {}

    /**
     * Populates {@code container} with 2-column {@link AdaptivePairLayout} rows on wide screens
     * and single-column rows on narrow screens.
     */
    public static void populateTwoColumnGrid(
        @NonNull Context context,
        @NonNull LinearLayout container,
        @NonNull List<View> cards,
        int bottomMarginDp
    ) {
        container.removeAllViews();
        int marginPx = dp(context, bottomMarginDp);
        int count = cards.size();
        for (int i = 0; i < count; i += 2) {
            AdaptivePairLayout pair = new AdaptivePairLayout(context, null);
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
            lp1.bottomMargin = marginPx;
            pair.addView(cards.get(i), lp1);
            if (i + 1 < count) {
                LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
                lp2.bottomMargin = marginPx;
                pair.addView(cards.get(i + 1), lp2);
            } else if (count > 1) {
                View spacer = new View(context);
                spacer.setVisibility(INVISIBLE);
                pair.addView(spacer, new LinearLayout.LayoutParams(MATCH_PARENT, 1));
            }
            container.addView(pair, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        }
    }

    /**
     * Shows a Material 3 dialog presenting structured detail fields above a bottom bar of action buttons.
     */
    public static AlertDialog show(
        @NonNull Context context,
        @NonNull String title,
        @Nullable String subtitle,
        @NonNull List<Field> fields,
        @NonNull List<Action> actions
    ) {
        int outlineColor = resolveAttrColor(context, com.google.android.material.R.attr.colorOutlineVariant);
        int secondaryColor = resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(context, 22), dp(context, 8), dp(context, 22), dp(context, 14));

        ScrollView scroll = new ScrollView(context);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);

        if (subtitle != null && !subtitle.trim().isEmpty()) {
            TextView tvSub = new TextView(context);
            tvSub.setText(subtitle.trim());
            tvSub.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            tvSub.setTextColor(secondaryColor);
            tvSub.setTextIsSelectable(true);
            tvSub.setPadding(0, 0, 0, dp(context, 10));
            body.addView(tvSub);
        }

        for (Field field : fields) {
            if (field.value.isEmpty()) continue;
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(context, 4), 0, dp(context, 6));

            TextView tvLabel = new TextView(context);
            tvLabel.setText(field.label);
            tvLabel.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
            tvLabel.setTextColor(secondaryColor);
            row.addView(tvLabel);

            TextView tvVal = new TextView(context);
            tvVal.setText(field.value);
            tvVal.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            tvVal.setTextIsSelectable(true);
            tvVal.setPadding(0, dp(context, 2), 0, 0);
            row.addView(tvVal);

            body.addView(row);
        }

        scroll.addView(body, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f);
        root.addView(scroll, scrollLp);

        AlertDialog[] holder = new AlertDialog[1];

        if (!actions.isEmpty()) {
            View divider = new View(context);
            divider.setBackgroundColor(outlineColor);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(MATCH_PARENT, dp(context, 1));
            divLp.topMargin = dp(context, 10);
            divLp.bottomMargin = dp(context, 10);
            root.addView(divider, divLp);

            LinearLayout actionColumn = new LinearLayout(context);
            actionColumn.setOrientation(LinearLayout.VERTICAL);
            for (int i = 0; i < actions.size(); i += 2) {
                LinearLayout btnRow = new LinearLayout(context);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                btnRow.setGravity(Gravity.END);
                if (i > 0) {
                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
                    rLp.topMargin = dp(context, 8);
                    btnRow.setLayoutParams(rLp);
                }
                Action first = actions.get(i);
                MaterialButton b1 = makeActionButton(context, first, holder);
                LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
                btnRow.addView(b1, b1Lp);
                if (i + 1 < actions.size()) {
                    Action second = actions.get(i + 1);
                    MaterialButton b2 = makeActionButton(context, second, holder);
                    LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
                    b2Lp.setMarginStart(dp(context, 8));
                    btnRow.addView(b2, b2Lp);
                }
                actionColumn.addView(btnRow);
            }
            root.addView(actionColumn, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(root)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        holder[0] = dialog;
        dialog.show();
        return dialog;
    }

    @NonNull
    private static MaterialButton makeActionButton(
        @NonNull Context context,
        @NonNull Action action,
        @NonNull AlertDialog[] holder
    ) {
        MaterialButton btn = new MaterialButton(
            context,
            null,
            action.primary
                ? com.google.android.material.R.attr.materialButtonTonalStyle
                : com.google.android.material.R.attr.materialButtonOutlinedStyle
        );
        btn.setText(action.label);
        btn.setMaxLines(1);
        btn.setMinWidth(0);
        btn.setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8));
        btn.setOnClickListener(v -> {
            if (holder[0] != null) holder[0].dismiss();
            action.onClick.run();
        });
        return btn;
    }

    private static int dp(@NonNull Context context, int v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, context.getResources().getDisplayMetrics()));
    }

    private static int resolveAttrColor(@NonNull Context context, int attr) {
        TypedValue tv = new TypedValue();
        context.getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }
}
