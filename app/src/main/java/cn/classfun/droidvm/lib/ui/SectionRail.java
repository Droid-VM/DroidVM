// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.lib.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.tabs.TabLayout;

import cn.classfun.droidvm.R;

/** Side navigation for wide tabbed editors. TabLayout still owns selection and swipe handling. */
public final class SectionRail extends ScrollView implements TabLayout.OnTabSelectedListener {
    private final LinearLayout buttons;
    private TabLayout tabs;
    private final OnLayoutChangeListener resize = (v, l, t, r, b, ol, ot, or, ob) -> {
        if (r - l != or - ol) post(() -> updateMode(v.getWidth()));
    };

    public SectionRail(Context context, AttributeSet attrs) {
        super(context, attrs);
        buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.VERTICAL);
        addView(buttons);
    }

    /** Rebind after the owner has rebuilt its tabs (some tabs depend on the selected disk or network). */
    public void bind(TabLayout model) {
        if (tabs != null) tabs.removeOnTabSelectedListener(this);
        tabs = model;
        buttons.removeAllViews();
        var inflater = LayoutInflater.from(getContext());
        int highlight = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer);
        var tint = new ColorStateList(new int[][]{{android.R.attr.state_selected}, {}},
            new int[]{highlight, Color.TRANSPARENT});
        for (int i = 0; i < tabs.getTabCount(); i++) {
            TabLayout.Tab tab = tabs.getTabAt(i);
            MaterialButton button = (MaterialButton) inflater.inflate(R.layout.item_section_tab, buttons, false);
            button.setText(tab.getText());
            button.setBackgroundTintList(tint);
            button.setOnClickListener(v -> tab.select());
            buttons.addView(button);
        }
        tabs.addOnTabSelectedListener(this);
        int width = ((View) getParent()).getWidth();
        if (width <= 0) {
            int screenWidthDp = getResources().getConfiguration().screenWidthDp;
            width = screenWidthDp > 0
                ? ReadableWidth.dp(getContext(), screenWidthDp)
                : getResources().getDisplayMetrics().widthPixels;
        }
        updateMode(width);
        showSelection();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ((View) getParent()).addOnLayoutChangeListener(resize);
    }

    @Override protected void onDetachedFromWindow() {
        if (getParent() instanceof View) ((View) getParent()).removeOnLayoutChangeListener(resize);
        super.onDetachedFromWindow();
    }

    @Override protected void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        updateMode(((View) getParent()).getWidth());
    }

    private void updateMode(int width) {
        if (tabs == null) return;
        var config = getResources().getConfiguration();
        boolean multiple = tabs.getTabCount() > 1;
        float scale = Math.max(1f, config.fontScale);
        boolean side = multiple && config.orientation == Configuration.ORIENTATION_LANDSCAPE
            && width >= ReadableWidth.dp(getContext(), Math.round(960 * scale));
        tabs.setVisibility(multiple && !side ? VISIBLE : GONE);
        setVisibility(side ? VISIBLE : GONE);
        if (side) showSelection();
    }

    private void showSelection() {
        int current = tabs.getSelectedTabPosition();
        for (int i = 0; i < buttons.getChildCount(); i++) {
            View button = buttons.getChildAt(i);
            button.setSelected(i == current);
            if (i == current && getVisibility() == VISIBLE) button.post(() -> {
                if (button.isSelected() && button.isShown())
                    button.requestRectangleOnScreen(new Rect(0, 0, button.getWidth(), button.getHeight()), true);
            });
        }
    }

    @Override public void onTabSelected(TabLayout.Tab tab) { showSelection(); }
    @Override public void onTabUnselected(TabLayout.Tab tab) {}
    @Override public void onTabReselected(TabLayout.Tab tab) {}
}
