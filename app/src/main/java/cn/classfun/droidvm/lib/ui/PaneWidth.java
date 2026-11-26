// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

/** Both panes must fit their controls, including at the user's chosen text size. */
final class PaneWidth {
    static final int GUTTER_DP = 16;
    // Two 376 dp forms and a 16 dp gap fit an 832 dp handheld after page padding.
    // Increasing the system font still stacks them when labels need more space.
    static final int MIN_PANE_DP = 376;

    private PaneWidth() {}

    static boolean fits(float availableDp, boolean landscape, float fontScale, float minPaneDp) {
        return landscape && availableDp >= GUTTER_DP + 2 * minPaneDp * Math.max(1f, fontScale);
    }
}
