// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.nativedisplay.display;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DisplayRotationInputTest {
    private static final float EPS = 1e-4f;

    // Matches VMNativeDisplayActivity.unturnAbout(-90f * turns) on a 2D delta vector.
    private static float[] unturnDelta(float dx, float dy, int turns) {
        switch (turns & 3) {
            case 1:
                return new float[]{dy, -dx};
            case 2:
                return new float[]{-dx, -dy};
            case 3:
                return new float[]{-dy, dx};
            default:
                return new float[]{dx, dy};
        }
    }

    @Test
    public void digitizerAlwaysUnturnsByDisplayQuarterTurns() {
        assertEquals(0, DisplayRotationInput.digitizerUnturnTurns(0));
        assertEquals(1, DisplayRotationInput.digitizerUnturnTurns(1));
        assertEquals(2, DisplayRotationInput.digitizerUnturnTurns(2));
        assertEquals(3, DisplayRotationInput.digitizerUnturnTurns(3));
        assertEquals(0, DisplayRotationInput.digitizerUnturnTurns(4));
        assertEquals(3, DisplayRotationInput.digitizerUnturnTurns(-1));
    }

    @Test
    public void pointerUnturnsOnlyWhenGuestDidNotRotateDisplay() {
        for (int turns = 0; turns < 4; turns++) {
            assertEquals(turns, DisplayRotationInput.pointerUnturnTurns(turns, false));
            assertEquals(0, DisplayRotationInput.pointerUnturnTurns(turns, true));
        }
    }

    @Test
    public void unturnedZoomPanDeltaMapsBackToHostViewPixels() {
        float hostDx = 37.5f;
        float hostDy = -19.25f;
        for (int turns = 0; turns < 4; turns++) {
            float[] unturned = unturnDelta(hostDx, hostDy, turns);
            float[] restored = DisplayRotationInput.unturnedDeltaToHostView(
                unturned[0], unturned[1], turns);
            assertEquals(hostDx, restored[0], EPS);
            assertEquals(hostDy, restored[1], EPS);
        }
    }

    @Test
    public void unturnedZoomPanDeltaExactQuarterTurns() {
        float[] q0 = DisplayRotationInput.unturnedDeltaToHostView(10f, 20f, 0);
        assertEquals(10f, q0[0], EPS);
        assertEquals(20f, q0[1], EPS);

        float[] q1 = DisplayRotationInput.unturnedDeltaToHostView(10f, 20f, 1);
        assertEquals(-20f, q1[0], EPS);
        assertEquals(10f, q1[1], EPS);

        float[] q2 = DisplayRotationInput.unturnedDeltaToHostView(10f, 20f, 2);
        assertEquals(-10f, q2[0], EPS);
        assertEquals(-20f, q2[1], EPS);

        float[] q3 = DisplayRotationInput.unturnedDeltaToHostView(10f, 20f, 3);
        assertEquals(20f, q3[0], EPS);
        assertEquals(-10f, q3[1], EPS);
    }

    @Test
    public void unturnedZoomPanDeltaIdentityWhenGuestRotatedInputEnabled() {
        float hostDx = 24f;
        float hostDy = 61f;
        for (int turns = 0; turns < 4; turns++) {
            int pointerTurns = DisplayRotationInput.pointerUnturnTurns(turns, true);
            float[] out = DisplayRotationInput.unturnedDeltaToHostView(
                hostDx, hostDy, pointerTurns);
            assertEquals(hostDx, out[0], EPS);
            assertEquals(hostDy, out[1], EPS);
        }
    }
}
