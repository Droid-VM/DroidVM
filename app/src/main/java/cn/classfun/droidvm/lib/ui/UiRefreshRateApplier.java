// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.ActionMode;
import android.view.Display;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Keeps normal app UI activities at a high refresh rate during interaction,
 * scrolling, and page transitions while allowing idle downclocking once the
 * screen settles.
 *
 * <p>The app declares {@code android:appCategory="game"} in its manifest so
 * {@code GamePerfHint} can raise CPU/GPU clocks while a VM display is active.
 * On Android 15+ (where {@code DisplayModeDirector} sets
 * {@code mIgnorePreferredRefreshRate=true} by default) and on OEM ROMs such as
 * Flyme, game-category windows default to 60 Hz and ignore
 * {@link WindowManager.LayoutParams#preferredRefreshRate} alone once touch
 * boost ends, causing activity transitions to drop back to 60 Hz.
 *
 * <p>To stay smooth without breaking battery life or user display settings:
 * <ul>
 *   <li>Selects the highest refresh-rate {@link Display.Mode} at the current
 *       physical resolution that is seamless with the active mode
 *       ({@link Display.Mode#getAlternativeRefreshRates()}) and within the
 *       system {@code peak_refresh_rate} setting, skipping boost on 60 Hz
 *       configurations or in Battery Saver mode.</li>
 *   <li>Applies {@link WindowManager.LayoutParams#preferredDisplayModeId},
 *       {@link WindowManager.LayoutParams#preferredRefreshRate}, and (on
 *       API 35+) {@link View#setRequestedFrameRate(float)} from
 *       {@link #onActivityPostCreated} onward and extends the active window on
 *       touch, key, scroll, and focus events so flings and page transitions
 *       complete at high refresh rate.</li>
 *   <li>Releases the request back to system defaults after
 *       {@value #IDLE_TIMEOUT_MS} ms of inactivity (and on
 *       {@link #onActivityStopped}) so LTPO/VRR panels still downclock when
 *       idle, and re-resolves mode IDs on {@link DisplayManager.DisplayListener}
 *       changes so transient mode IDs are never retained across resolution or
 *       display switches.</li>
 * </ul>
 *
 * <p>Activities that manage their own refresh rate opt out via
 * {@link UiRefreshRateExempt}.
 */
public final class UiRefreshRateApplier implements Application.ActivityLifecycleCallbacks {

    static final float RATE_TOLERANCE_HZ = 0.01f;
    static final float HIGH_REFRESH_THRESHOLD_HZ = 60.5f;
    static final float MIN_VALID_PEAK_HZ = 30f;
    static final long IDLE_TIMEOUT_MS = 2500L;
    private static final long MOVE_RESCHEDULE_THROTTLE_MS = 250L;

    static final class ModeSpec {
        final int modeId;
        final int width;
        final int height;
        final float refreshRate;
        @Nullable
        final float[] alternativeRefreshRates;

        ModeSpec(
            int modeId,
            int width,
            int height,
            float refreshRate,
            @Nullable float[] alternativeRefreshRates
        ) {
            this.modeId = modeId;
            this.width = width;
            this.height = height;
            this.refreshRate = refreshRate;
            this.alternativeRefreshRates = alternativeRefreshRates;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<Activity, ActivityState> states = new WeakHashMap<>();
    private boolean displayListenerRegistered;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
        }

        @Override
        public void onDisplayRemoved(int displayId) {
        }

        @Override
        public void onDisplayChanged(int displayId) {
            for (Activity activity : new ArrayList<>(states.keySet())) {
                ActivityState state = states.get(activity);
                if (state == null || !state.boosted || state.stopped || state.destroyed) continue;
                if (activity.isFinishing() || activity.isDestroyed()) continue;
                Display display = activity.getDisplay();
                if (display != null && display.getDisplayId() == displayId) {
                    applyBoost(activity, state);
                }
            }
        }
    };

    private static final class ActivityState {
        boolean boosted;
        boolean stopped;
        boolean destroyed;
        long lastExtendUptimeMs;
        @NonNull
        final Runnable idleReleaseRunnable;

        ActivityState(@NonNull Runnable idleReleaseRunnable) {
            this.idleReleaseRunnable = idleReleaseRunnable;
        }
    }

    static boolean isSeamlessWith(@NonNull ModeSpec current, @NonNull ModeSpec candidate) {
        if (candidate.modeId == current.modeId) return true;
        if (Math.abs(candidate.refreshRate - current.refreshRate) <= RATE_TOLERANCE_HZ) {
            return true;
        }
        if (current.alternativeRefreshRates == null) return false;
        for (float alt : current.alternativeRefreshRates) {
            if (Math.abs(alt - candidate.refreshRate) <= RATE_TOLERANCE_HZ) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    static ModeSpec selectPreferredMode(
        @Nullable ModeSpec current,
        @Nullable List<ModeSpec> supportedModes,
        float maxAllowedRefreshRate
    ) {
        if (current == null || current.width <= 0 || current.height <= 0 || supportedModes == null) {
            return null;
        }
        boolean hasCap = Float.isFinite(maxAllowedRefreshRate)
            && maxAllowedRefreshRate >= MIN_VALID_PEAK_HZ;
        ModeSpec best = null;
        for (ModeSpec mode : supportedModes) {
            if (mode == null || mode.modeId <= 0) continue;
            if (!Float.isFinite(mode.refreshRate) || mode.refreshRate <= 0f) continue;
            if (mode.width != current.width || mode.height != current.height) continue;
            if (!isSeamlessWith(current, mode)) continue;
            if (hasCap && mode.refreshRate > maxAllowedRefreshRate + RATE_TOLERANCE_HZ) continue;
            if (best == null || mode.refreshRate > best.refreshRate + RATE_TOLERANCE_HZ) {
                best = mode;
            } else if (
                Math.abs(mode.refreshRate - best.refreshRate) <= RATE_TOLERANCE_HZ
                    && mode.modeId == current.modeId
            ) {
                best = mode;
            }
        }
        if (best == null || best.refreshRate <= HIGH_REFRESH_THRESHOLD_HZ) return null;
        return best;
    }

    private static float readPeakRefreshRate(@NonNull Context context) {
        try {
            float peak = Settings.System.getFloat(
                context.getContentResolver(),
                "peak_refresh_rate",
                0f
            );
            if (Float.isFinite(peak) && peak >= MIN_VALID_PEAK_HZ) return peak;
        } catch (Exception ignored) {
        }
        return 0f;
    }

    private static boolean isPowerSaveMode(@NonNull Context context) {
        PowerManager pm = context.getSystemService(PowerManager.class);
        return pm != null && pm.isPowerSaveMode();
    }

    @Nullable
    private static ModeSpec findPreferredMode(@NonNull Context context, @NonNull Display display) {
        Display.Mode current = display.getMode();
        if (current == null) return null;
        Display.Mode[] supported = display.getSupportedModes();
        if (supported == null || supported.length == 0) return null;
        ModeSpec currentSpec = new ModeSpec(
            current.getModeId(),
            current.getPhysicalWidth(),
            current.getPhysicalHeight(),
            current.getRefreshRate(),
            current.getAlternativeRefreshRates()
        );
        List<ModeSpec> specs = new ArrayList<>(supported.length);
        for (Display.Mode mode : supported) {
            if (mode == null) continue;
            specs.add(new ModeSpec(
                mode.getModeId(),
                mode.getPhysicalWidth(),
                mode.getPhysicalHeight(),
                mode.getRefreshRate(),
                mode.getAlternativeRefreshRates()
            ));
        }
        return selectPreferredMode(currentSpec, specs, readPeakRefreshRate(context));
    }

    private static void setViewRequestedFrameRate(@NonNull Window window, float rate) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return;
        View decor = window.peekDecorView();
        if (decor != null) {
            decor.setRequestedFrameRate(rate);
            View content = decor.findViewById(android.R.id.content);
            if (content != null && content != decor) {
                content.setRequestedFrameRate(rate);
            }
        }
    }

    private void ensureDisplayListener(@NonNull Activity activity) {
        if (displayListenerRegistered) return;
        DisplayManager dm = activity.getApplicationContext().getSystemService(DisplayManager.class);
        if (dm == null) return;
        dm.registerDisplayListener(displayListener, mainHandler);
        displayListenerRegistered = true;
    }

    @NonNull
    private ActivityState getOrCreateState(@NonNull Activity activity) {
        ActivityState existing = states.get(activity);
        if (existing != null) return existing;
        WeakReference<Activity> ref = new WeakReference<>(activity);
        ActivityState created = new ActivityState(() -> {
            Activity target = ref.get();
            if (target == null) return;
            ActivityState current = states.get(target);
            if (current != null) {
                releaseBoost(target, current);
            }
        });
        states.put(activity, created);
        return created;
    }

    private void installWindowCallback(@NonNull Activity activity) {
        Window window = activity.getWindow();
        if (window == null) return;
        Window.Callback current = window.getCallback();
        if (current == null || current instanceof InputBoostWindowCallback) return;
        window.setCallback(new InputBoostWindowCallback(current, activity));
    }

    private void applyBoost(@NonNull Activity activity, @NonNull ActivityState state) {
        if (state.destroyed || state.stopped || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (isPowerSaveMode(activity)) {
            releaseBoost(activity, state);
            return;
        }
        Window window = activity.getWindow();
        if (window == null) return;
        Display display = activity.getDisplay();
        if (display == null) return;
        ModeSpec target = findPreferredMode(activity, display);
        if (target == null) {
            releaseBoost(activity, state);
            return;
        }
        WindowManager.LayoutParams lp = window.getAttributes();
        if (lp == null) return;
        if (
            lp.preferredDisplayModeId != target.modeId
                || Math.abs(lp.preferredRefreshRate - target.refreshRate) >= RATE_TOLERANCE_HZ
        ) {
            lp.preferredDisplayModeId = target.modeId;
            lp.preferredRefreshRate = target.refreshRate;
            window.setAttributes(lp);
        }
        setViewRequestedFrameRate(window, target.refreshRate);
        state.boosted = true;
    }

    private void releaseBoost(@NonNull Activity activity, @NonNull ActivityState state) {
        mainHandler.removeCallbacks(state.idleReleaseRunnable);
        if (!state.boosted) return;
        state.boosted = false;
        if (activity.isDestroyed()) return;
        Window window = activity.getWindow();
        if (window == null) return;
        WindowManager.LayoutParams lp = window.getAttributes();
        if (lp != null && (lp.preferredDisplayModeId != 0 || lp.preferredRefreshRate != 0f)) {
            lp.preferredDisplayModeId = 0;
            lp.preferredRefreshRate = 0f;
            window.setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            setViewRequestedFrameRate(window, View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT);
        }
    }

    private void activate(@NonNull Activity activity) {
        if (activity instanceof UiRefreshRateExempt) return;
        ActivityState state = getOrCreateState(activity);
        if (state.destroyed || state.stopped) return;
        mainHandler.removeCallbacks(state.idleReleaseRunnable);
        applyBoost(activity, state);
        state.lastExtendUptimeMs = SystemClock.uptimeMillis();
        if (state.boosted) {
            mainHandler.postDelayed(state.idleReleaseRunnable, IDLE_TIMEOUT_MS);
        }
    }

    private void onInputEvent(@NonNull Activity activity, boolean isMove) {
        ActivityState state = states.get(activity);
        if (state == null || state.destroyed || state.stopped) return;
        long now = SystemClock.uptimeMillis();
        if (isMove && state.boosted && (now - state.lastExtendUptimeMs) < MOVE_RESCHEDULE_THROTTLE_MS) {
            return;
        }
        if (!state.boosted) {
            applyBoost(activity, state);
        }
        state.lastExtendUptimeMs = now;
        mainHandler.removeCallbacks(state.idleReleaseRunnable);
        if (state.boosted) {
            mainHandler.postDelayed(state.idleReleaseRunnable, IDLE_TIMEOUT_MS);
        }
    }

    @Override
    public void onActivityPostCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
        if (activity instanceof UiRefreshRateExempt) return;
        ensureDisplayListener(activity);
        ActivityState state = getOrCreateState(activity);
        state.stopped = false;
        installWindowCallback(activity);
        activate(activity);
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
    }

    @Override
    public void onActivityStarted(@NonNull Activity activity) {
        if (activity instanceof UiRefreshRateExempt) return;
        ActivityState state = getOrCreateState(activity);
        state.stopped = false;
        installWindowCallback(activity);
        activate(activity);
    }

    @Override
    public void onActivityResumed(@NonNull Activity activity) {
        if (activity instanceof UiRefreshRateExempt) return;
        ActivityState state = getOrCreateState(activity);
        state.stopped = false;
        activate(activity);
    }

    @Override
    public void onActivityPaused(@NonNull Activity activity) {
    }

    @Override
    public void onActivityStopped(@NonNull Activity activity) {
        if (activity instanceof UiRefreshRateExempt) return;
        ActivityState state = states.get(activity);
        if (state == null) return;
        state.stopped = true;
        releaseBoost(activity, state);
    }

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
    }

    @Override
    public void onActivityDestroyed(@NonNull Activity activity) {
        ActivityState state = states.remove(activity);
        if (state == null) return;
        state.destroyed = true;
        mainHandler.removeCallbacks(state.idleReleaseRunnable);
    }

    private final class InputBoostWindowCallback implements Window.Callback {
        @NonNull
        private final Window.Callback delegate;
        @NonNull
        private final WeakReference<Activity> activityRef;

        InputBoostWindowCallback(@NonNull Window.Callback delegate, @NonNull Activity activity) {
            this.delegate = delegate;
            this.activityRef = new WeakReference<>(activity);
        }

        private void notifyInput(boolean isMove) {
            Activity activity = activityRef.get();
            if (activity != null) {
                onInputEvent(activity, isMove);
            }
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            notifyInput(false);
            return delegate.dispatchKeyEvent(event);
        }

        @Override
        public boolean dispatchKeyShortcutEvent(KeyEvent event) {
            notifyInput(false);
            return delegate.dispatchKeyShortcutEvent(event);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            boolean isMove = event != null && event.getActionMasked() == MotionEvent.ACTION_MOVE;
            notifyInput(isMove);
            return delegate.dispatchTouchEvent(event);
        }

        @Override
        public boolean dispatchTrackballEvent(MotionEvent event) {
            boolean isMove = event != null && event.getActionMasked() == MotionEvent.ACTION_MOVE;
            notifyInput(isMove);
            return delegate.dispatchTrackballEvent(event);
        }

        @Override
        public boolean dispatchGenericMotionEvent(MotionEvent event) {
            boolean isMove = event != null && (
                event.getActionMasked() == MotionEvent.ACTION_HOVER_MOVE
                    || event.getActionMasked() == MotionEvent.ACTION_MOVE
            );
            notifyInput(isMove);
            return delegate.dispatchGenericMotionEvent(event);
        }

        @Override
        public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
            return delegate.dispatchPopulateAccessibilityEvent(event);
        }

        @Nullable
        @Override
        public View onCreatePanelView(int featureId) {
            return delegate.onCreatePanelView(featureId);
        }

        @Override
        public boolean onCreatePanelMenu(int featureId, @NonNull Menu menu) {
            return delegate.onCreatePanelMenu(featureId, menu);
        }

        @Override
        public boolean onPreparePanel(int featureId, @Nullable View view, @NonNull Menu menu) {
            return delegate.onPreparePanel(featureId, view, menu);
        }

        @Override
        public boolean onMenuOpened(int featureId, @NonNull Menu menu) {
            return delegate.onMenuOpened(featureId, menu);
        }

        @Override
        public boolean onMenuItemSelected(int featureId, @NonNull MenuItem item) {
            return delegate.onMenuItemSelected(featureId, item);
        }

        @Override
        public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) {
            delegate.onWindowAttributesChanged(attrs);
        }

        @Override
        public void onContentChanged() {
            delegate.onContentChanged();
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            if (hasFocus) {
                Activity activity = activityRef.get();
                if (activity != null) {
                    activate(activity);
                }
            }
            delegate.onWindowFocusChanged(hasFocus);
        }

        @Override
        public void onAttachedToWindow() {
            delegate.onAttachedToWindow();
        }

        @Override
        public void onDetachedFromWindow() {
            delegate.onDetachedFromWindow();
        }

        @Override
        public void onPanelClosed(int featureId, @NonNull Menu menu) {
            delegate.onPanelClosed(featureId, menu);
        }

        @Override
        public boolean onSearchRequested() {
            return delegate.onSearchRequested();
        }

        @Override
        public boolean onSearchRequested(SearchEvent searchEvent) {
            return delegate.onSearchRequested(searchEvent);
        }

        @Nullable
        @Override
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
            return delegate.onWindowStartingActionMode(callback);
        }

        @Nullable
        @Override
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
            return delegate.onWindowStartingActionMode(callback, type);
        }

        @Override
        public void onActionModeStarted(ActionMode mode) {
            delegate.onActionModeStarted(mode);
        }

        @Override
        public void onActionModeFinished(ActionMode mode) {
            delegate.onActionModeFinished(mode);
        }

        @Override
        public void onProvideKeyboardShortcuts(
            List<KeyboardShortcutGroup> data,
            @Nullable Menu menu,
            int deviceId
        ) {
            delegate.onProvideKeyboardShortcuts(data, menu, deviceId);
        }

        @Override
        public void onPointerCaptureChanged(boolean hasCapture) {
            delegate.onPointerCaptureChanged(hasCapture);
        }
    }
}
