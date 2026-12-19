// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class UiRefreshRateApplierTest {

    @Test
    public void picksHighestSeamlessModeForCurrentResolution() {
        UiRefreshRateApplier.ModeSpec current = new UiRefreshRateApplier.ModeSpec(
            1, 1440, 3200, 60f, new float[]{90f, 120f}
        );
        List<UiRefreshRateApplier.ModeSpec> modes = Arrays.asList(
            current,
            new UiRefreshRateApplier.ModeSpec(2, 1440, 3200, 120f, new float[]{60f, 90f}),
            new UiRefreshRateApplier.ModeSpec(3, 1440, 3200, 90f, new float[]{60f, 120f}),
            new UiRefreshRateApplier.ModeSpec(4, 1080, 2400, 165f, new float[]{60f, 120f})
        );
        UiRefreshRateApplier.ModeSpec selected = UiRefreshRateApplier.selectPreferredMode(
            current, modes, 0f
        );
        assertNotNull(selected);
        assertEquals(2, selected.modeId);
        assertEquals(120f, selected.refreshRate, 0.001f);
    }

    @Test
    public void respectsPeakRefreshRateCap() {
        UiRefreshRateApplier.ModeSpec current = new UiRefreshRateApplier.ModeSpec(
            5, 1904, 3040, 60f, new float[]{30f, 90f, 120f, 144f, 165f}
        );
        List<UiRefreshRateApplier.ModeSpec> modes = Arrays.asList(
            new UiRefreshRateApplier.ModeSpec(1, 1904, 3040, 120f, new float[]{60f, 90f, 144f, 165f}),
            new UiRefreshRateApplier.ModeSpec(2, 1904, 3040, 165f, new float[]{60f, 90f, 120f, 144f}),
            new UiRefreshRateApplier.ModeSpec(3, 1904, 3040, 144f, new float[]{60f, 90f, 120f, 165f}),
            new UiRefreshRateApplier.ModeSpec(4, 1904, 3040, 90f, new float[]{60f, 120f, 144f, 165f}),
            current
        );
        UiRefreshRateApplier.ModeSpec capped = UiRefreshRateApplier.selectPreferredMode(
            current, modes, 120f
        );
        assertNotNull(capped);
        assertEquals(1, capped.modeId);
        assertEquals(120f, capped.refreshRate, 0.001f);

        // User locked display to 60 Hz: do not boost.
        assertNull(UiRefreshRateApplier.selectPreferredMode(current, modes, 60f));

        // Positive infinity means uncapped.
        UiRefreshRateApplier.ModeSpec uncapped = UiRefreshRateApplier.selectPreferredMode(
            current, modes, Float.POSITIVE_INFINITY
        );
        assertNotNull(uncapped);
        assertEquals(2, uncapped.modeId);
        assertEquals(165f, uncapped.refreshRate, 0.001f);
    }

    @Test
    public void excludesNonSeamlessModes() {
        UiRefreshRateApplier.ModeSpec current = new UiRefreshRateApplier.ModeSpec(
            1, 1440, 3200, 60f, new float[]{120f}
        );
        List<UiRefreshRateApplier.ModeSpec> modes = Arrays.asList(
            current,
            new UiRefreshRateApplier.ModeSpec(2, 1440, 3200, 120f, new float[]{60f}),
            new UiRefreshRateApplier.ModeSpec(3, 1440, 3200, 144f, new float[0])
        );
        UiRefreshRateApplier.ModeSpec selected = UiRefreshRateApplier.selectPreferredMode(
            current, modes, 0f
        );
        assertNotNull(selected);
        assertEquals(2, selected.modeId);
        assertEquals(120f, selected.refreshRate, 0.001f);
    }

    @Test
    public void skipsBoostOn60HzOnlyDisplay() {
        UiRefreshRateApplier.ModeSpec current = new UiRefreshRateApplier.ModeSpec(
            1, 1080, 2400, 60f, new float[0]
        );
        List<UiRefreshRateApplier.ModeSpec> modes = Collections.singletonList(current);
        assertNull(UiRefreshRateApplier.selectPreferredMode(current, modes, 0f));
    }

    @Test
    public void handlesNullEmptyAndInvalidModes() {
        UiRefreshRateApplier.ModeSpec valid = new UiRefreshRateApplier.ModeSpec(
            1, 1080, 2400, 60f, new float[]{144f}
        );
        List<UiRefreshRateApplier.ModeSpec> modes = Arrays.asList(
            null,
            new UiRefreshRateApplier.ModeSpec(0, 1080, 2400, 144f, new float[]{60f}),
            valid,
            new UiRefreshRateApplier.ModeSpec(2, 1080, 2400, 144f, new float[]{60f})
        );
        UiRefreshRateApplier.ModeSpec selected = UiRefreshRateApplier.selectPreferredMode(
            valid, modes, 0f
        );
        assertNotNull(selected);
        assertEquals(2, selected.modeId);
        assertEquals(144f, selected.refreshRate, 0.001f);

        assertNull(UiRefreshRateApplier.selectPreferredMode(null, modes, 0f));
        assertNull(UiRefreshRateApplier.selectPreferredMode(valid, Collections.emptyList(), 0f));
        assertNull(UiRefreshRateApplier.selectPreferredMode(valid, null, 0f));
        assertNull(UiRefreshRateApplier.selectPreferredMode(
            new UiRefreshRateApplier.ModeSpec(1, 0, 2400, 60f, new float[]{144f}),
            modes,
            0f
        ));
    }
}
