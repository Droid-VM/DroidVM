// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.vm.display.base;

import android.app.Activity;
import android.widget.Toast;

import androidx.annotation.StringRes;

import cn.classfun.droidvm.R;

/** Report a user-requested orientation once, after Android has laid out the console. */
public final class ConsoleRotationNotice {
    private final Activity activity;
    private final int ignoredMessage;
    private ScreenMode requested = ScreenMode.FOLLOW_SYSTEM;
    private final Runnable report = this::report;

    public ConsoleRotationNotice(Activity activity, @StringRes int ignoredMessage) {
        this.activity = activity;
        this.ignoredMessage = ignoredMessage;
    }

    public void requested(int orientation) {
        cancel();
        requested = ScreenMode.forRequest(orientation);
        // An ignored request has no configuration-change callback.
        if (requested != ScreenMode.FOLLOW_SYSTEM)
            activity.getWindow().getDecorView().postDelayed(report, 1000);
    }

    public void cancel() {
        activity.getWindow().getDecorView().removeCallbacks(report);
    }

    private void report() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        var wm = activity.getWindowManager();
        var display = wm.getMaximumWindowMetrics().getBounds();
        var window = wm.getCurrentWindowMetrics().getBounds();
        var result = requested.outcome(display.width(), display.height(), window.width(),
            window.height(), activity.isInMultiWindowMode());
        if (result == ScreenMode.Outcome.LETTERBOXED)
            Toast.makeText(activity, R.string.screen_letterboxed, Toast.LENGTH_LONG).show();
        else if (result == ScreenMode.Outcome.IGNORED)
            Toast.makeText(activity, ignoredMessage, Toast.LENGTH_LONG).show();
    }
}
