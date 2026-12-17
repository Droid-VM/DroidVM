// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.nativedisplay.display;

import androidx.annotation.NonNull;

/**
 * Pure rotation policy and delta transforms for native-display input when the scanout is turned
 * clockwise by {@code displayQuarterTurns} quarter turns.
 *
 * <p>Panel-bound HID digitizers ({@code TOUCH} and {@code PEN}) always unturn by
 * {@code -displayQuarterTurns}: an unrotated guest expects unturned framebuffer coordinates, and a
 * guest that rotated its own display (such as Windows {@code DMDO_90}/{@code 270}) rotates
 * panel-bound digitizer input by {@code dmDisplayOrientation}, which cancels the unturn.</p>
 *
 * <p>Pointer devices ({@code MOUSE}, {@code TABLET}, hover, and {@link
 * cn.classfun.droidvm.ui.vm.display.base.StandardPointerCapture}) unturn by
 * {@code -displayQuarterTurns} for host-only rotation ({@code guestRotatedInput == false}) and stay
 * in shown upright coordinates ({@code shownWidth x shownHeight}) when the guest itself rotated its
 * desktop ({@code guestRotatedInput == true}).</p>
 */
public final class DisplayRotationInput {
    private DisplayRotationInput() {
    }

    /** Quarter turns to unturn panel-bound HID digitizer input ({@code TOUCH} and {@code PEN}). */
    public static int digitizerUnturnTurns(int displayQuarterTurns) {
        return displayQuarterTurns & 3;
    }

    /** Quarter turns to unturn pointer input ({@code MOUSE}, {@code TABLET}, hover, capture). */
    public static int pointerUnturnTurns(int displayQuarterTurns, boolean guestRotatedInput) {
        return guestRotatedInput ? 0 : (displayQuarterTurns & 3);
    }

    /**
     * Converts a 2D delta computed from an event that was unturned by {@code -90 * unturnTurns}
     * degrees back into host view pixels (clockwise by {@code +90 * unturnTurns} degrees).
     *
     * <p>Used so local 3-finger viewport pan stays aligned with the host screen even while
     * {@link cn.classfun.droidvm.ui.vm.display.base.PointerGestureTranslator} processes unturned
     * coordinates for an unrotated guest.</p>
     */
    @NonNull
    public static float[] unturnedDeltaToHostView(float dx, float dy, int unturnTurns) {
        switch (unturnTurns & 3) {
            case 1:
                return new float[]{-dy, dx};
            case 2:
                return new float[]{-dx, -dy};
            case 3:
                return new float[]{dy, -dx};
            default:
                return new float[]{dx, dy};
        }
    }
}
