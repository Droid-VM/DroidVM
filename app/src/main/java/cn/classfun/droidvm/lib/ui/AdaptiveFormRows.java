// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

/** Lays out the visible fields of one form section in reading order. An odd last field spans the row. */
public final class AdaptiveFormRows extends LinearLayout {
    private boolean paired;
    private int gutter;

    public AdaptiveFormRows(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
    }

    private int nextVisible(int index) {
        while (index < getChildCount() && getChildAt(index).getVisibility() == GONE) index++;
        return index;
    }

    private int measureField(View field, int width, int heightSpec) {
        var lp = (LayoutParams) field.getLayoutParams();
        lp.resolveLayoutDirection(getLayoutDirection());
        int inner = Math.max(0, width - lp.leftMargin - lp.rightMargin);
        field.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY),
            getChildMeasureSpec(heightSpec, getPaddingTop() + getPaddingBottom()
                + lp.topMargin + lp.bottomMargin, lp.height));
        return lp.topMargin + field.getMeasuredHeight() + lp.bottomMargin;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int inner = width - getPaddingLeft() - getPaddingRight();
        var config = getResources().getConfiguration();
        paired = MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY
            && PaneWidth.fits(inner / getResources().getDisplayMetrics().density,
                config.orientation == Configuration.ORIENTATION_LANDSCAPE, config.fontScale,
                PaneWidth.MIN_PANE_DP);
        if (!paired) {
            super.onMeasure(widthSpec, heightSpec);
            return;
        }
        gutter = ReadableWidth.dp(getContext(), PaneWidth.GUTTER_DP);
        int half = (inner - gutter) / 2;
        int height = getPaddingTop() + getPaddingBottom();
        for (int first = nextVisible(0); first < getChildCount();) {
            int second = nextVisible(first + 1);
            if (second == getChildCount()) {
                height += measureField(getChildAt(first), inner, heightSpec);
                break;
            }
            int a = measureField(getChildAt(first), half, heightSpec);
            int b = measureField(getChildAt(second), inner - gutter - half, heightSpec);
            height += Math.max(a, b);
            first = nextVisible(second + 1);
        }
        setMeasuredDimension(width, resolveSize(Math.max(height, getSuggestedMinimumHeight()), heightSpec));
    }

    private int place(View field, int left, int top) {
        var lp = (LayoutParams) field.getLayoutParams();
        int x = left + lp.leftMargin;
        int y = top + lp.topMargin;
        field.layout(x, y, x + field.getMeasuredWidth(), y + field.getMeasuredHeight());
        return y + field.getMeasuredHeight() + lp.bottomMargin;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        if (!paired) {
            super.onLayout(changed, left, top, right, bottom);
            return;
        }
        int inner = right - left - getPaddingLeft() - getPaddingRight();
        int half = (inner - gutter) / 2;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int y = getPaddingTop();
        for (int first = nextVisible(0); first < getChildCount();) {
            int second = nextVisible(first + 1);
            if (second == getChildCount()) {
                place(getChildAt(first), getPaddingLeft(), y);
                break;
            }
            int a = place(getChildAt(first), getPaddingLeft() + (rtl ? inner - half : 0), y);
            int b = place(getChildAt(second), getPaddingLeft() + (rtl ? 0 : half + gutter), y);
            y = Math.max(a, b);
            first = nextVisible(second + 1);
        }
    }
}
