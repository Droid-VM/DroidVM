// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Space;

import com.google.android.material.divider.MaterialDivider;

import cn.classfun.droidvm.R;

/**
 * Two related sections, stacked in reading order or side by side in a wide landscape window.
 * The same views keep their focus, state and accessibility order across resizes. The XML
 * supplies each pane's height; this container owns their widths and the gutter between them.
 */
public final class AdaptivePairLayout extends LinearLayout {
    private final float minPaneDp;

    public AdaptivePairLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
        setBaselineAligned(false);
        float density = getResources().getDisplayMetrics().density;
        try (TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.AdaptivePairLayout)) {
            minPaneDp = a.getDimension(R.styleable.AdaptivePairLayout_minPaneWidth,
                PaneWidth.MIN_PANE_DP * density) / density;
        }
    }

    /** Optional sections (for example, an import destination) may all be hidden initially. */
    private static boolean hasContent(View pane) {
        if (pane.getVisibility() == GONE) return false;
        if (!(pane instanceof LinearLayout)) return true;
        var group = (LinearLayout) pane;
        if (group.getOrientation() != VERTICAL) return true;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != GONE && !(child instanceof Space)
                && !(child instanceof MaterialDivider)) return true;
        }
        return false;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        var config = getResources().getConfiguration();
        boolean split = MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY
            && getChildCount() == 2 && hasContent(getChildAt(0)) && hasContent(getChildAt(1))
            && PaneWidth.fits(available / getResources().getDisplayMetrics().density,
                config.orientation == Configuration.ORIENTATION_LANDSCAPE, config.fontScale, minPaneDp);
        int gutter = split ? ReadableWidth.dp(getContext(), PaneWidth.GUTTER_DP) : 0;
        int first = (available - gutter) / 2;
        setOrientation(split ? HORIZONTAL : VERTICAL);
        for (int i = 0; i < getChildCount(); i++) {
            var params = (LayoutParams) getChildAt(i).getLayoutParams();
            // Exact widths avoid an unbounded first measure of Compose previews and editors.
            params.width = split ? (i == 0 ? first : available - gutter - first) : LayoutParams.MATCH_PARENT;
            params.setMarginStart(split && i == 1 ? gutter : 0);
            params.resolveLayoutDirection(getLayoutDirection());
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
