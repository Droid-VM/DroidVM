// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Requests the display's highest refresh rate at the current physical
 * resolution for normal app UI activities.
 *
 * <p>The app declares {@code android:appCategory="game"} in its manifest so
 * {@code GamePerfHint} can raise CPU/GPU clocks while a VM display is active.
 * On several OEM ROMs (such as Flyme), game-category windows are capped at
 * 60 Hz unless they explicitly request a higher refresh rate. Setting
 * {@link WindowManager.LayoutParams#preferredRefreshRate} votes for high
 * refresh rate on normal UI screens while still letting the system honor the
 * user's peak refresh rate setting and seamless/LTPO idle downclocking.
 *
 * <p>Activities that manage their own refresh rate opt out via
 * {@link UiRefreshRateExempt}.
 */
public final class UiRefreshRateApplier implements Application.ActivityLifecycleCallbacks {

    static final class ModeSpec {
        final int width;
        final int height;
        final float refreshRate;

        ModeSpec(int width, int height, float refreshRate) {
            this.width = width;
            this.height = height;
            this.refreshRate = refreshRate;
        }
    }

    static float selectPreferredRefreshRate(
        int currentWidth,
        int currentHeight,
        @Nullable List<ModeSpec> supportedModes
    ) {
        if (currentWidth <= 0 || currentHeight <= 0 || supportedModes == null) return 0f;
        float best = 0f;
        for (ModeSpec mode : supportedModes) {
            if (mode == null) continue;
            if (mode.width != currentWidth || mode.height != currentHeight) continue;
            if (mode.refreshRate > best) best = mode.refreshRate;
        }
        return best;
    }

    private static float findPreferredRefreshRate(@NonNull Display display) {
        Display.Mode current = display.getMode();
        if (current == null) return 0f;
        Display.Mode[] supported = display.getSupportedModes();
        if (supported == null || supported.length == 0) return current.getRefreshRate();
        List<ModeSpec> specs = new ArrayList<>(supported.length);
        for (Display.Mode mode : supported) {
            if (mode == null) continue;
            specs.add(new ModeSpec(
                mode.getPhysicalWidth(),
                mode.getPhysicalHeight(),
                mode.getRefreshRate()
            ));
        }
        float best = selectPreferredRefreshRate(
            current.getPhysicalWidth(),
            current.getPhysicalHeight(),
            specs
        );
        return best > 0f ? best : current.getRefreshRate();
    }

    private static void apply(@NonNull Activity activity) {
        if (activity instanceof UiRefreshRateExempt) return;
        Window window = activity.getWindow();
        if (window == null) return;
        Display display = activity.getDisplay();
        if (display == null) return;
        float preferred = findPreferredRefreshRate(display);
        if (preferred <= 0f) return;
        WindowManager.LayoutParams lp = window.getAttributes();
        if (lp == null) return;
        if (Math.abs(lp.preferredRefreshRate - preferred) < 0.01f) return;
        lp.preferredRefreshRate = preferred;
        window.setAttributes(lp);
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
    }

    @Override
    public void onActivityStarted(@NonNull Activity activity) {
    }

    @Override
    public void onActivityResumed(@NonNull Activity activity) {
        apply(activity);
    }

    @Override
    public void onActivityPaused(@NonNull Activity activity) {
    }

    @Override
    public void onActivityStopped(@NonNull Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
    }

    @Override
    public void onActivityDestroyed(@NonNull Activity activity) {
    }
}
