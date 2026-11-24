// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.view.View;

import androidx.annotation.NonNull;

/**
 * Keeps content to a readable width on wide windows (tablets, landscape, split screen).
 *
 * <p>The app's pages were laid out for a phone held upright: rows put a label at one edge and
 * its switch or value at the other, and inputs fill the width. Stretched across a landscape
 * tablet that puts a switch a screen away from what it switches. Rather than a second set of
 * layouts, the scrolling container keeps its content to at most {@link #DEFAULT_MAX_DP} and
 * centres it, by growing its own side padding.
 *
 * <p>The main app screens declare {@code configChanges} for orientation and size, so nothing is
 * recreated on a rotation or a window resize and resource qualifiers would never be re-read.
 * Everything in this class therefore works from the width the view is actually given, at
 * measure or layout time, which follows every such change by itself.
 */
public final class ReadableWidth {
    /** Material's widest window class for a single pane of reading content. */
    public static final int DEFAULT_MAX_DP = 840;
    /** From this window width on, a landscape window navigates with a side rail. */
    public static final int NAV_RAIL_MIN_WIDTH_DP = 600;

    private ReadableWidth() {
    }

    public static int dp(@NonNull Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    /** Extra padding for each side so that {@code width} leaves at most {@code maxPx} between. */
    public static int sideInset(int width, int basePaddingStart, int basePaddingEnd, int maxPx) {
        int content = width - basePaddingStart - basePaddingEnd;
        return content > maxPx ? (content - maxPx) / 2 : 0;
    }

    /**
     * Whether a window this shape should use a side navigation rail: a wide one held sideways.
     * An upright window keeps the bottom bar even on a tablet (a Y700 upright is still ~690 dp
     * wide), so turning the device upright gives back the phone layout it was designed with.
     */
    public static boolean wantsNavRail(@NonNull Configuration config) {
        return config.screenWidthDp >= NAV_RAIL_MIN_WIDTH_DP
            && config.screenWidthDp > config.screenHeightDp;
    }

    /**
     * Keeps {@code view}'s content (a RecyclerView's rows, a scroll view's child) to at most
     * {@code maxDp} wide, centred, for as long as the view lives. The padding it had in the
     * layout stays the minimum on each side.
     */
    public static void attach(@NonNull View view, int maxDp) {
        int baseStart = view.getPaddingStart();
        int baseEnd = view.getPaddingEnd();
        int maxPx = dp(view.getContext(), maxDp);
        view.addOnLayoutChangeListener((v, left, top, right, bottom, ol, ot, or, ob) -> {
            int inset = sideInset(right - left, baseStart, baseEnd, maxPx);
            int start = baseStart + inset;
            int end = baseEnd + inset;
            if (v.getPaddingStart() == start && v.getPaddingEnd() == end) return;
            // Not from inside this layout pass: padding changes request another one.
            v.post(() -> v.setPaddingRelative(start, v.getPaddingTop(), end, v.getPaddingBottom()));
        });
    }
}
