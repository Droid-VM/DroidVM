// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.NestedScrollView;

import cn.classfun.droidvm.R;

/**
 * A {@link NestedScrollView} whose content is kept to a readable width and centred once the
 * view is wider than that (see {@link ReadableWidth}). On a phone held upright it is exactly a
 * NestedScrollView. Set {@code app:readableMaxWidth} for a page that should spread wider, such as
 * the home dashboard.
 */
public class ReadableScrollView extends NestedScrollView {
    private int maxContentWidth;
    private final int basePaddingStart;
    private final int basePaddingEnd;

    public ReadableScrollView(@NonNull Context context) {
        this(context, null);
    }

    public ReadableScrollView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, androidx.core.R.attr.nestedScrollViewStyle);
    }

    public ReadableScrollView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        int fallback = ReadableWidth.dp(context, ReadableWidth.DEFAULT_MAX_DP);
        try (TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.ReadableScrollView)) {
            maxContentWidth = a.getDimensionPixelSize(R.styleable.ReadableScrollView_readableMaxWidth, fallback);
        }
        basePaddingStart = getPaddingStart();
        basePaddingEnd = getPaddingEnd();
    }

    /** Changes the width limit for a programmatically created tab. */
    public void setMaxContentWidth(int pixels) {
        if (maxContentWidth == pixels) return;
        maxContentWidth = pixels;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // Before measuring the child, which is given the width between the paddings. Setting
        // the same padding again is a no-op, so a steady width does not re-request layout.
        if (View.MeasureSpec.getMode(widthMeasureSpec) != View.MeasureSpec.UNSPECIFIED) {
            int width = View.MeasureSpec.getSize(widthMeasureSpec);
            var config = getResources().getConfiguration();
            boolean wide = PaneWidth.fits((width - basePaddingStart - basePaddingEnd)
                / getResources().getDisplayMetrics().density,
                config.orientation == Configuration.ORIENTATION_LANDSCAPE,
                config.fontScale, PaneWidth.MIN_PANE_DP);
            int limit = wide ? maxContentWidth
                : Math.min(maxContentWidth, ReadableWidth.dp(getContext(), ReadableWidth.DEFAULT_MAX_DP));
            int inset = ReadableWidth.sideInset(width, basePaddingStart, basePaddingEnd, limit);
            int start = basePaddingStart + inset;
            int end = basePaddingEnd + inset;
            if (getPaddingStart() != start || getPaddingEnd() != end)
                setPaddingRelative(start, getPaddingTop(), end, getPaddingBottom());
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
