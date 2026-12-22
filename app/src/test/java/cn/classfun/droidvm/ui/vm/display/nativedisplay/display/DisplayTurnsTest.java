// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.nativedisplay.display;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DisplayTurnsTest {
    @Test
    public void allGuestAndManualTurnsRoundTrip() {
        for (int guest = 0; guest < 4; guest++) {
            for (int manual = 0; manual < 4; manual++) {
                int turns = DisplayTurns.combined(guest, manual);
                assertEquals((guest + manual) % 4, turns);
                boolean swap = DisplayTurns.sideways(turns);
                assertEquals((guest % 2) != (manual % 2), swap);
                float[] point = DisplayTurns.toShown(31, 87, swap ? 720 : 1280,
                    swap ? 1280 : 720, turns);
                assertArrayEquals(new float[]{31, 87},
                    DisplayTurns.toShown(point[0], point[1], 1280, 720, -turns), 0f);
            }
        }
    }
}
