// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.base;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import cn.classfun.droidvm.R;

/**
 * Pointer input mode shared by both display backends (VNC and native). The control bar exposes a
 * selector; each console interprets the current mode when it turns on-screen touches into guest
 * input (both through the InputForwarder, the VNC console's tablet through RFB too):
 *
 * <ul>
 *   <li>{@link #TOUCH} -- absolute multi-touch: fingers map straight to guest coordinates, multiple
 *       contacts preserved (the default; what a touchscreen guest expects).</li>
 *   <li>{@link #MOUSE} -- relative pointer: drags become REL_X/REL_Y deltas with button/wheel
 *       emulation. Android has no absolute-mouse concept, so this is the only faithful mouse path
 *       for guests that want relative motion (FPS games, desktops with pointer acceleration).</li>
 *   <li>{@link #TABLET} -- absolute single pointer (stylus/graphics-tablet): one contact mapped to
 *       absolute guest coordinates, no multi-finger gestures.</li>
 *   <li>{@link #TRACKPAD} -- the screen as the VM's multi-finger trackpad: every finger's position
 *       on it, in millimetres, for the guest's own pointer, taps and gestures. Shares the mouse
 *       button with {@link #MOUSE}: tapping it again switches between the two.</li>
 * </ul>
 *
 * The ordinal is persisted (SharedPreferences {@code display_input_mode}); TOUCH/MOUSE keep their
 * historical 0/1 values so existing settings stay valid, TABLET is appended as 2, TRACKPAD as 3.
 */
public enum InputMode {
    TOUCH(R.string.vnc_menu_input_mode_touch),
    MOUSE(R.string.vnc_menu_input_mode_mouse),
    TABLET(R.string.vnc_menu_input_mode_tablet),
    TRACKPAD(R.string.vnc_menu_input_mode_trackpad);

    @StringRes
    public final int labelResId;

    InputMode(@StringRes int labelResId) {
        this.labelResId = labelResId;
    }

    /** Persisted-ordinal lookup that never throws; unknown/out-of-range values fall back to TOUCH. */
    @NonNull
    public static InputMode fromOrdinal(int ordinal) {
        InputMode[] values = values();
        return (ordinal >= 0 && ordinal < values.length) ? values[ordinal] : TOUCH;
    }

    /** Whether the mode drives one of the VM's pointers rather than a screen's own device. */
    public boolean isVmPointer() {
        return this == MOUSE || this == TRACKPAD;
    }

    /**
     * Whether the mode drives a device that is virtio's whatever the VM's keyboard and mouse are
     * (VMXhciConfig.usesUsbInput): a touchscreen or a trackpad is neither of the two.
     */
    public boolean needsVirtioDriver() {
        return this == TOUCH || this == TRACKPAD;
    }

    /** The mode that does the same through the mouse: absolute for the screen, else relative. */
    @NonNull
    public InputMode usbCounterpart() {
        return this == TOUCH ? TABLET : this == TRACKPAD ? MOUSE : this;
    }
}
