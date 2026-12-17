// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class UiRefreshRateApplierTest {

    @Test
    public void picksHighestRefreshRateForCurrentResolution() {
        List<UiRefreshRateApplier.ModeSpec> modes = Arrays.asList(
            new UiRefreshRateApplier.ModeSpec(1440, 3200, 60f),
            new UiRefreshRateApplier.ModeSpec(1440, 3200, 120f),
            new UiRefreshRateApplier.ModeSpec(1440, 3200, 90f),
            new UiRefreshRateApplier.ModeSpec(1080, 2400, 165f)
        );
        assertEquals(
            120f,
            UiRefreshRateApplier.selectPreferredRefreshRate(1440, 3200, modes),
            0.001f
        );
    }

    @Test
    public void returnsZeroWhenNoModeMatchesResolutionOrEmpty() {
        List<UiRefreshRateApplier.ModeSpec> otherRes = Collections.singletonList(
            new UiRefreshRateApplier.ModeSpec(1080, 2400, 120f)
        );
        assertEquals(
            0f,
            UiRefreshRateApplier.selectPreferredRefreshRate(1440, 3200, otherRes),
            0.001f
        );
        assertEquals(
            0f,
            UiRefreshRateApplier.selectPreferredRefreshRate(1440, 3200, Collections.emptyList()),
            0.001f
        );
        assertEquals(
            0f,
            UiRefreshRateApplier.selectPreferredRefreshRate(1440, 3200, null),
            0.001f
        );
    }

    @Test
    public void ignoresInvalidResolutionAndNullEntries() {
        List<UiRefreshRateApplier.ModeSpec> modes = Arrays.asList(
            null,
            new UiRefreshRateApplier.ModeSpec(1080, 2400, 60f),
            new UiRefreshRateApplier.ModeSpec(1080, 2400, 144f)
        );
        assertEquals(
            144f,
            UiRefreshRateApplier.selectPreferredRefreshRate(1080, 2400, modes),
            0.001f
        );
        assertEquals(
            0f,
            UiRefreshRateApplier.selectPreferredRefreshRate(0, 2400, modes),
            0.001f
        );
    }
}
