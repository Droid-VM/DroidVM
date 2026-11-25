// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.lib.ui;

import static org.junit.Assert.*;
import org.junit.Test;

public final class PaneWidthTest {
    @Test public void uprightTabletAndNarrowMultiWindowKeepTheirReadingOrder() {
        assertFalse(PaneWidth.fits(1000, false, 1, PaneWidth.MIN_PANE_DP));
        assertFalse(PaneWidth.fits(520, true, 1, PaneWidth.MIN_PANE_DP));
    }

    @Test public void largeTextCanReturnTheSameTabletToOneColumn() {
        assertTrue(PaneWidth.fits(1100, true, 1, PaneWidth.MIN_PANE_DP));
        assertFalse(PaneWidth.fits(1100, true, 1.5f, PaneWidth.MIN_PANE_DP));
    }

    @Test public void shortPhoneCanJoinKeyRowsBeforeComplexFormsFit() {
        assertTrue(PaneWidth.fits(760, true, 1, 360));
        assertFalse(PaneWidth.fits(760, true, 1, PaneWidth.MIN_PANE_DP));
        assertFalse(PaneWidth.fits(600, true, .85f, 360));
    }
}
