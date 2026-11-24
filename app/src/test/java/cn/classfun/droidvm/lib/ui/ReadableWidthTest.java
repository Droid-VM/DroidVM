// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The arithmetic behind the wide-window layouts, in pixels. */
public final class ReadableWidthTest {
    @Test
    public void narrowContentKeepsItsOwnPadding() {
        assertEquals(0, ReadableWidth.sideInset(1080, 0, 0, 2310));
        assertEquals(0, ReadableWidth.sideInset(2310, 0, 0, 2310));
    }

    /** A landscape Y700 Gen 4: 3040 px wide at 440 dpi, content capped at 840 dp = 2310 px. */
    @Test
    public void wideContentIsCentredAtTheCap() {
        int inset = ReadableWidth.sideInset(3040, 0, 0, 2310);
        assertEquals(365, inset);
        assertEquals(2310, 3040 - 2 * inset);
    }

    @Test
    public void layoutPaddingStaysTheMinimum() {
        // 3040 - 2*44 = 2952 between the paddings; 2952 - 2310 = 642 to share.
        assertEquals(321, ReadableWidth.sideInset(3040, 44, 44, 2310));
    }

    @Test
    public void gridIsAListOnAPhone() {
        // A 412 dp phone at 2.625x: 1081 px, columns of 360 dp = 945 px.
        assertEquals(1, AutoFitGridLayoutManager.columnsFor(1081, 945, 4));
    }

    @Test
    public void gridSpreadsOnATablet() {
        // Landscape Y700 beside an 80 dp rail: about 1025 dp, 2818 px; 360 dp = 990 px.
        assertEquals(2, AutoFitGridLayoutManager.columnsFor(2818, 990, 4));
        assertEquals(4, AutoFitGridLayoutManager.columnsFor(99999, 990, 4));
    }

    @Test
    public void gridNeverHasNoColumns() {
        assertEquals(1, AutoFitGridLayoutManager.columnsFor(0, 990, 4));
        assertEquals(1, AutoFitGridLayoutManager.columnsFor(500, 990, 4));
    }
}
