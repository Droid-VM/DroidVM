// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.base;

import android.content.pm.ActivityInfo;

import androidx.annotation.NonNull;

/**
 * The Screen orientation a console asks Android for. Independent of the Display orientation (the
 * turn of the guest's picture in the console's window).
 */
public enum ScreenMode {
    /** Android turns the console with the device, all four ways, unless the system's rotation lock is on. */
    FOLLOW_SYSTEM(ActivityInfo.SCREEN_ORIENTATION_FULL_USER),
    /** Landscape: either way up, as the system's rotation lock allows. */
    LANDSCAPE(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE),
    /** Portrait: either way up, as the system's rotation lock allows. */
    PORTRAIT(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT);

    /** What Activity.setRequestedOrientation is given. */
    public final int request;

    ScreenMode(int request) {
        this.request = request;
    }

    /** The one the Screen button turns to: landscape, portrait, the system's, and round again. */
    @NonNull
    public ScreenMode next() {
        switch (this) {
            case LANDSCAPE:
                return PORTRAIT;
            case PORTRAIT:
                return FOLLOW_SYSTEM;
            default:
                return LANDSCAPE;
        }
    }

    @NonNull
    public static ScreenMode fromOrdinal(int ordinal) {
        var modes = values();
        return ordinal >= 0 && ordinal < modes.length ? modes[ordinal] : FOLLOW_SYSTEM;
    }

    public static ScreenMode forRequest(int request) {
        switch (request) {
            case ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE:
                return LANDSCAPE;
            case ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:
            case ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT:
            case ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT:
                return PORTRAIT;
            default:
                return FOLLOW_SYSTEM;
        }
    }

    enum Outcome { NO_NOTICE, LETTERBOXED, IGNORED }

    Outcome outcome(int displayW, int displayH, int windowW, int windowH, boolean multiWindow) {
        if (this == FOLLOW_SYSTEM || windowW <= 0 || windowH <= 0) return Outcome.NO_NOTICE;
        int wanted = this == LANDSCAPE ? 1 : -1;
        if (Integer.compare(windowW, windowH) != wanted) return Outcome.IGNORED;
        // A split-screen or freeform window can simply have a different shape from its
        // display. Its matching shape is not evidence that the OS has letterboxed it.
        if (!multiWindow && displayW > 0 && displayH > 0 && Integer.compare(displayW, displayH) == -wanted)
            return Outcome.LETTERBOXED;
        return Outcome.NO_NOTICE;
    }
}
