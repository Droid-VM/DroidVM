// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.widgets.container;

import android.content.Context;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.google.android.material.color.MaterialColors;

import cn.classfun.droidvm.R;

@SuppressWarnings({"unused", "FieldCanBeLocal"})
public final class CollapsibleContainer extends LinearLayout {
    private static final int TRANSITION_DURATION = 200;
    private final Context context;
    private LinearLayout header;
    private LinearLayout contentContainer;
    private ImageView chevron;
    private TextView titleView;
    private boolean expanded = true;
    private boolean collapsible = true;

    public CollapsibleContainer(@NonNull Context context) {
        super(context);
        this.context = context;
        init(null);
    }

    public CollapsibleContainer(
        @NonNull Context context,
        @Nullable AttributeSet attrs
    ) {
        super(context, attrs);
        this.context = context;
        init(attrs);
    }

    public CollapsibleContainer(
        @NonNull Context context,
        @Nullable AttributeSet attrs,
        int defStyleAttr
    ) {
        super(context, attrs, defStyleAttr);
        this.context = context;
        init(attrs);
    }

    private void init(@Nullable AttributeSet attrs) {
        setOrientation(VERTICAL);
        var inf = LayoutInflater.from(context);
        inf.inflate(R.layout.widget_collapsible_container, this, true);
        header = findViewById(R.id.cc_header);
        titleView = findViewById(R.id.cc_title);
        chevron = findViewById(R.id.cc_chevron);
        contentContainer = findViewById(R.id.cc_content);
        initAttrs(attrs);
        applyExpandedState(false);
        if (isInEditMode()) return;
        if (collapsible)
            header.setOnClickListener(v -> toggle());
        chevron.setVisibility(collapsible ? VISIBLE : GONE);
    }

    private void initAttrs(@Nullable AttributeSet attrs) {
        if (attrs == null) return;
        try (var a = context.obtainStyledAttributes(attrs, R.styleable.CollapsibleContainer)) {
            var title = a.getString(R.styleable.CollapsibleContainer_android_title);
            if (title != null) titleView.setText(title);
            expanded = a.getBoolean(R.styleable.CollapsibleContainer_cc_expanded, true);
            collapsible = a.getBoolean(R.styleable.CollapsibleContainer_cc_collapsible, true);
            chevron.setVisibility(collapsible ? VISIBLE : GONE);
            int style = a.getInt(R.styleable.CollapsibleContainer_cc_style, 0);
            if (style != 0) applyStyle(style);
        }
    }

    private static final int STYLE_GROUP = 1;
    private static final int STYLE_NESTED = 2;

    /**
     * Sub-sections inside a card. The page-level header indents its title past the row icons and
     * leaves a wide gap above it, which inside a card reads as empty space and gives no boundary.
     * A group instead sets its rows on a rounded panel one tone lighter than the card, under a
     * short title; the panel edge is the boundary, so no divider lines. A group without a title
     * is the panel alone, for a single row whose own label already says what it is. A nested
     * section is a small grey label for a part of a group's panel.
     */
    private void applyStyle(int style) {
        float density = getResources().getDisplayMetrics().density;
        int side = Math.round(16 * density);
        if (style == STYLE_NESTED) {
            header.setPadding(side, Math.round(10 * density), side, 0);
            titleView.setTextSize(12);
            titleView.setTextColor(MaterialColors.getColor(titleView,
                com.google.android.material.R.attr.colorOnSurfaceVariant));
            return;
        }
        boolean titled = titleView.getText().length() > 0;
        header.setPadding(side, Math.round(14 * density), side, Math.round(6 * density));
        if (!titled) {
            header.setVisibility(GONE);
            collapsible = false;
            expanded = true;
        }
        contentContainer.setBackgroundResource(R.drawable.bg_collapsible_group);
        var lp = (LayoutParams) contentContainer.getLayoutParams();
        int inset = Math.round(10 * density);
        lp.setMarginStart(inset);
        lp.setMarginEnd(inset);
        if (!titled) lp.topMargin = inset;
        contentContainer.setLayoutParams(lp);
    }

    @Override
    public void addView(View child, int index, ViewGroup.LayoutParams params) {
        if (contentContainer != null) {
            contentContainer.addView(child, index, params);
        } else {
            super.addView(child, index, params);
        }
    }

    public boolean isExpanded() {
        return expanded;
    }

    public void setExpanded(boolean expanded) {
        if (!collapsible && !expanded)
            throw new IllegalStateException("Container is not collapsible");
        if (this.expanded == expanded) return;
        this.expanded = expanded;
        applyExpandedState(true);
    }

    public void toggle() {
        if (!collapsible) return;
        expanded = !expanded;
        applyExpandedState(true);
    }

    public void setTitle(@StringRes int resId) {
        titleView.setText(resId);
    }

    public void setTitle(@Nullable CharSequence text) {
        titleView.setText(text);
    }

    @NonNull
    public LinearLayout getContentContainer() {
        return contentContainer;
    }

    private void applyExpandedState(boolean animate) {
        if (!collapsible) return;
        if (animate) {
            var parent = getParent();
            ViewGroup transitionRoot = (parent instanceof ViewGroup) ? (ViewGroup) parent : this;
            var transition = new AutoTransition();
            transition.setDuration(TRANSITION_DURATION);
            TransitionManager.beginDelayedTransition(transitionRoot, transition);
        }
        contentContainer.setVisibility(expanded ? VISIBLE : GONE);
        chevron.setImageResource(
            expanded ? R.drawable.ic_expand_less : R.drawable.ic_expand_more
        );
    }
}
