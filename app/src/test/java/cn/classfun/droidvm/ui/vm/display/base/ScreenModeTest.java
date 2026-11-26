// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.vm.display.base;

import static android.content.pm.ActivityInfo.*;
import static cn.classfun.droidvm.ui.vm.display.base.ScreenMode.Outcome.*;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class ScreenModeTest {
    @Test public void narrowPaneDoesNotRotateJustBecauseTheTabletIsLandscape() {
        assertEquals(IGNORED, ScreenMode.LANDSCAPE.outcome(2560, 1600, 800, 1200, true));
        assertEquals(NO_NOTICE, ScreenMode.PORTRAIT.outcome(2560, 1600, 800, 1200, true));
        assertEquals(LETTERBOXED, ScreenMode.PORTRAIT.outcome(2560, 1600, 800, 1200, false));
    }

    @Test public void fixedHandheldReportsAnIgnoredPortraitRequest() {
        assertEquals(IGNORED, ScreenMode.PORTRAIT.outcome(1920, 1080, 1920, 1080, false));
        assertEquals(NO_NOTICE, ScreenMode.FOLLOW_SYSTEM.outcome(1920, 1080, 1920, 1080, false));
    }

    @Test public void reverseRequestsUseTheSameShapeAndSquareIsNotPortrait() {
        assertEquals(ScreenMode.LANDSCAPE, ScreenMode.forRequest(SCREEN_ORIENTATION_REVERSE_LANDSCAPE));
        assertEquals(ScreenMode.PORTRAIT, ScreenMode.forRequest(SCREEN_ORIENTATION_REVERSE_PORTRAIT));
        assertEquals(ScreenMode.FOLLOW_SYSTEM, ScreenMode.forRequest(SCREEN_ORIENTATION_UNSPECIFIED));
        assertEquals(IGNORED, ScreenMode.PORTRAIT.outcome(1600, 2560, 800, 800, true));
    }
}
