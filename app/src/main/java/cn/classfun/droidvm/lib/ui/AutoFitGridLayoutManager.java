// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * A grid with as many columns as fit at {@code minColumnDp} each, capped at {@code maxColumns}:
 * one column (a plain list) on a phone held upright, two or more on a tablet or in landscape.
 * Counted from the width the list is laid out at, so it follows rotation and window resizes
 * without the activity being recreated (see {@link ReadableWidth}).
 */
public final class AutoFitGridLayoutManager extends GridLayoutManager {
    private final int minColumnPx;
    private final int maxColumns;

    public AutoFitGridLayoutManager(@NonNull Context context, int minColumnDp, int maxColumns) {
        super(context, 1);
        this.minColumnPx = ReadableWidth.dp(context, minColumnDp);
        this.maxColumns = maxColumns;
    }

    /** Columns for a list this wide inside its paddings. */
    public static int columnsFor(int contentWidth, int minColumnPx, int maxColumns) {
        if (contentWidth <= 0 || minColumnPx <= 0) return 1;
        return Math.max(1, Math.min(maxColumns, contentWidth / minColumnPx));
    }

    @Override
    public void onLayoutChildren(RecyclerView.Recycler recycler, RecyclerView.State state) {
        int columns = columnsFor(getWidth() - getPaddingLeft() - getPaddingRight(), minColumnPx, maxColumns);
        if (columns != getSpanCount()) setSpanCount(columns);
        super.onLayoutChildren(recycler, state);
    }
}
