// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.appbar.AppBarLayout;

/**
 * An app bar that starts collapsed when the window is short and wide.
 *
 * <p>The pages use Material's medium collapsing toolbar: a second, large title row that is
 * handsome on a phone held upright but takes a sixth of a landscape tablet's height (and more
 * of a landscape phone's) before any content. In such a window the bar starts collapsed, with
 * the title in the toolbar row, and can still be pulled open. It re-decides when the window
 * changes shape, since the activities are not recreated on rotation (see {@link ReadableWidth}).
 */
public class AdaptiveAppBarLayout extends AppBarLayout {
    /** Below this window height in landscape, the large title row costs more than it shows. */
    public static final int COMPACT_MAX_HEIGHT_DP = 720;
    private boolean compact;

    public AdaptiveAppBarLayout(@NonNull Context context) {
        this(context, null);
    }

    public AdaptiveAppBarLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, com.google.android.material.R.attr.appBarLayoutStyle);
    }

    public AdaptiveAppBarLayout(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        compact = isCompact(context.getResources().getConfiguration());
        if (compact) setExpanded(false, false);
    }

    /** Whether a window this shape should keep the large title row collapsed. */
    public static boolean isCompact(@NonNull Configuration config) {
        return config.screenWidthDp > config.screenHeightDp
            && config.screenHeightDp < COMPACT_MAX_HEIGHT_DP;
    }

    /** {@link #setExpanded(boolean, boolean) setExpanded(true, animate)} unless the window is short. */
    public void expandIfRoomy(boolean animate) {
        if (!compact) setExpanded(true, animate);
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean now = isCompact(newConfig);
        if (now == compact) return;
        compact = now;
        setExpanded(!now, false);
    }
}
