// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

/** Both panes must fit their controls, including at the user's chosen text size. */
final class PaneWidth {
    static final int GUTTER_DP = 16;
    static final int MIN_PANE_DP = 412;

    private PaneWidth() {}

    static boolean fits(float availableDp, boolean landscape, float fontScale, float minPaneDp) {
        return landscape && availableDp >= GUTTER_DP + 2 * minPaneDp * Math.max(1f, fontScale);
    }
}
