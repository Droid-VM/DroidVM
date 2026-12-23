// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.nativedisplay.display;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import android.crosvm.DisplayConfig;
import android.crosvm.ICrosvmAndroidDisplayService;
import android.os.Build;
import android.os.DeadObjectException;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Hands crosvm the main display {@link Surface} for one VM. MVP: main surface only (no cursor
 * overlay). gfxstream/virtio-gpu renders the guest framebuffer straight into this Surface.
 *
 * Invariants (mirrored from the reference DisplayProvider):
 *  - Binder fetch on a background thread; the main thread never blocks.
 *  - setSurface is called AT MOST ONCE per surface lifetime (surfaceCreated -> surfaceDestroyed).
 *    Layout-driven surfaceChanged must NOT re-call it (crosvm throws if called twice).
 *  - surfaceDestroyed -> save frame + removeSurface; the next surfaceCreated starts a new session.
 */
final class DisplayProvider {
    private static final String TAG = "NativeDisplayProvider";
    // Keep looking for the display binder for as long as this console is open, backing off from
    // BINDER_RETRY_MIN_MS to BINDER_RETRY_MAX_MS between rounds.
    //
    // There used to be a cap of 30 rounds, because each round could cost the daemon a leaked,
    // permanently-blocked thread (see NativeDisplayBinder) and spinning was genuinely expensive.
    // It no longer is -- a round is one cheap ServiceManager lookup, answered instantly when the
    // VM is not running -- and a cap is the wrong shape anyway: the thing being waited for is a
    // guest booting, which has no upper bound. A guest that took longer than the cap left the
    // console blank for the rest of its life with nothing left to retry it.
    //
    // Two things end the wait instead of a counter: the binder turning up, and the console
    // closing (shutdown() interrupts this thread). A VM that exits while the console is open
    // closes the console itself, so "the VM is never coming back" ends it too.
    private static final long BINDER_RETRY_MIN_MS = 1000;
    private static final long BINDER_RETRY_MAX_MS = 5000;
    // Interval for re-reading the guest display size. crosvm's binder is pull-only (no resize
    // push callback, and SELinux blocks crosvm from calling back into an untrusted_app), so the
    // receiver polls the single source of truth -- getDisplayConfig() reflects the current scanout
    // size, updated by C++ configure() on EVERY resolution change (UEFI modeset, Linux boot, and
    // Linux runtime xrandr all flow through it). This is what lets the aspect ratio follow a guest
    // resolution change mid-session. A resize is rare and user-driven, so 1s lag is fine.
    private static final long CONFIG_POLL_MS = 1000;
    /** virtio-gpu's cursor plane size; a smaller cursor image lands in its top-left. */
    static final int CURSOR_PLANE_PX = 64;

    private final SurfaceView mainView;
    private int width;
    private int height;
    private final Supplier<IBinder> binderProvider;
    private final Consumer<Boolean> onConnected;
    private final Consumer<DisplayConfig> onDisplayConfig;
    private int rotation;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor =
        Executors.newSingleThreadExecutor(r -> new Thread(r, "NativeDisplayProvider-bg"));

    // All fields below touched only on the main thread.
    private ICrosvmAndroidDisplayService displayService;
    private boolean needsSend = false;
    private boolean hasSavedFrame = false;
    private boolean hasSavedCursorFrame = false;
    private CursorPositionStream cursorStream;
    private CursorPositionStream.Listener cursorListener;
    private SurfaceView cursorView;
    private boolean cursorSurfaceSent = false;
    // Quarter turns clockwise the guest's picture is shown at (setQuarterTurns), and whether this
    // crosvm can turn it at all (an older display backend has no setSurfaceTransform).
    private int quarterTurns = 0;
    private boolean transformSupported = true;
    private Consumer<Integer> onQuarterTurnsRejected;

    private final IBinder.DeathRecipient deathRecipient;

    /**
     * Per display service (one per VM), the provider whose Surfaces crosvm has: index 0 the
     * scanout, 1 the cursor.
     *
     * A console coming back is a new activity created before the one it replaces stops (the
     * orientation flip on entry, a relaunch with CLEAR_TASK), so the old provider's
     * surfaceDestroyed runs after the new one's setSurface. removeSurface names no Surface: from
     * the old provider it took the new one away, and the screen kept its last frame while the
     * guest ran on, until something re-created the Surface. Only the provider that sent the
     * Surface crosvm holds may save its frame or remove it. Main thread only.
     */
    private static final Map<IBinder, DisplayProvider[]> surfaceOwners = new WeakHashMap<>();

    private void ownSurface(@NonNull ICrosvmAndroidDisplayService svc, boolean forCursor) {
        DisplayProvider[] owners = surfaceOwners.get(svc.asBinder());
        if (owners == null) {
            owners = new DisplayProvider[2];
            surfaceOwners.put(svc.asBinder(), owners);
        }
        owners[forCursor ? 1 : 0] = this;
    }

    /** Whether this provider's Surface is the one crosvm holds; it stops being so either way. */
    private boolean releaseSurface(@NonNull ICrosvmAndroidDisplayService svc, boolean forCursor) {
        DisplayProvider[] owners = surfaceOwners.get(svc.asBinder());
        if (owners == null || owners[forCursor ? 1 : 0] != this) return false;
        owners[forCursor ? 1 : 0] = null;
        return true;
    }
    /**
     * Whether this console's picture is shown somewhere else -- an external display's provider
     * holds crosvm's slots ({@code ExternalOutputService}). A held provider hands crosvm neither
     * Surface and reads no cursor positions, and gives back what it held when it became so; its
     * views stay laid out as the picture would be, a reference the user aims at. Main thread.
     */
    private boolean held;

    /** One binder hunt at a time: both the death path and surfaceCreated ask for one. */
    private final AtomicBoolean fetching = new AtomicBoolean();

    DisplayProvider(@NonNull SurfaceView mainView, int width, int height,
                    @NonNull Supplier<IBinder> binderProvider,
                    @NonNull Consumer<Boolean> onConnected,
                    @NonNull Consumer<DisplayConfig> onDisplayConfig) {
        this.mainView = mainView;
        this.width = width;
        this.height = height;
        this.binderProvider = binderProvider;
        this.onConnected = onConnected;
        this.onDisplayConfig = onDisplayConfig;
        this.deathRecipient = () -> mainHandler.post(() -> {
            Log.w(TAG, "display service died - connection lost");
            onConnected.accept(false);
            displayService = null;
            // The display service lives in crosvm. When the guest reboots (or crosvm otherwise
            // restarts) the daemon relaunches crosvm, which registers a NEW display service under
            // the same name -- but nothing re-fetches it, so the activity sat on "waiting for the
            // VM screen" until the user closed and reopened it (seen on every provisioning reboot).
            // Re-arm: the surface we hold is still valid, so mark it for re-delivery and poll for
            // the new binder the same way the first attach did. shutdown() has already stopped
            // the executor when the activity is going away, so a real teardown does not re-poll.
            if (executor.isShutdown()) {
                needsSend = false;
                return;
            }
            needsSend = false;
            cursorSurfaceSent = false;
            hasSavedFrame = false;
            hasSavedCursorFrame = false;
            if (cursorStream != null) {
                cursorStream.close();
                cursorStream = null;
            }
            // Do NOT hand the old Surface to the new crosvm. Its BufferQueue still carries the
            // state the dead producer left behind (buffers dequeued and never returned): the CPU
            // console path can still post to it, but the GPU-blit scanout path silently stops --
            // observed as the early-boot console frozen on screen with a live cursor. Closing and
            // reopening the activity fixed it because that creates fresh surfaces, so do exactly
            // that here: bounce both SurfaceViews so surfaceDestroyed/surfaceCreated run and the
            // usual send-once-per-surface path delivers brand-new surfaces once the binder is back.
            recreateSurface(mainView);
            if (cursorView != null) recreateSurface(cursorView);
            Log.i(TAG, "re-fetching the display binder for the restarted VM (fresh surfaces)");
            fetchBinder();
        });

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mainView.setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT);
        }
        mainView.getHolder().addCallback(new Callback());

        var surface = mainView.getHolder().getSurface();
        if (surface != null && surface.isValid()) {
            applyFixedSize(mainView.getHolder());
            needsSend = true;
        }
        fetchBinder();
    }

    /* Tear down and re-create a SurfaceView's surface (fresh BufferQueue). On Android 14+ the main
     * view uses SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT, so visibility does not govern the surface (a
     * GONE/VISIBLE bounce was seen to do nothing, or to destroy the surface tens of seconds later
     * and never bring it back). Android 13 keeps the platform's default lifecycle, but detaching is
     * still the reliable way to force surfaceDestroyed. Re-adding then creates a brand-new surface
     * and the usual send-once-per-surface path delivers it once the binder is back. */
    private void recreateSurface(@NonNull SurfaceView view) {
        var parent = view.getParent();
        if (!(parent instanceof android.view.ViewGroup)) {
            Log.w(TAG, "recreateSurface: view has no ViewGroup parent");
            return;
        }
        var group = (android.view.ViewGroup) parent;
        int idx = group.indexOfChild(view);
        var lp = view.getLayoutParams();
        Log.i(TAG, fmt("recreateSurface: detaching and re-attaching %s",
            view.getClass().getSimpleName()));
        group.removeView(view);
        group.addView(view, idx, lp);
    }

    private void fetchBinder() {
        if (!fetching.compareAndSet(false, true)) return;
        executor.submit(() -> {
            try {
                long backoff = BINDER_RETRY_MIN_MS;
                int rounds = 0;
                while (!Thread.currentThread().isInterrupted()) {
                    IBinder binder;
                    try {
                        binder = binderProvider.get();
                    } catch (Exception e) {
                        Log.e(TAG, "binderProvider threw", e);
                        binder = null;
                    }
                    if (binder != null) {
                        final IBinder got = binder;
                        mainHandler.post(() -> onBinderReady(got));
                        return;
                    }
                    // One line early and then one a minute: a slow guest is normal and must not
                    // be the reason a log is unreadable.
                    if (rounds == 0 || rounds % 60 == 0)
                        Log.i(TAG, fmt("display binder not there yet (round %d)", rounds + 1));
                    rounds++;
                    try {
                        Thread.sleep(backoff);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    backoff = Math.min(backoff * 2, BINDER_RETRY_MAX_MS);
                }
            } finally {
                fetching.set(false);
            }
        });
    }

    private void onBinderReady(@NonNull IBinder binder) {
        Log.i(TAG, "got crosvm display binder");
        displayService = ICrosvmAndroidDisplayService.Stub.asInterface(binder);
        try {
            binder.linkToDeath(deathRecipient, 0);
        } catch (RemoteException e) {
            Log.w(TAG, "linkToDeath failed", e);
        }
        try {
            DisplayConfig config = displayService.getDisplayConfig();
            if (config != null && config.width > 0 && config.height > 0) {
                width = config.width;
                height = config.height;
                rotation = config.rotation;
                applyFixedSize(mainView.getHolder());
                onDisplayConfig.accept(config);
            }
        } catch (Exception e) {
            Log.w(TAG, fmt("getDisplayConfig unavailable, using default %dx%d", width, height));
        }
        // Attach the cursor position pipe, if anybody wants it. crosvm has always written guest
        // cursor moves to this fd; nothing ever read it, so the backend dropped them all.
        attachCursorStream();
        sendTransform(displayService);
        if (cursorView != null) {
            trySendCursorSurface(cursorView.getHolder());
        }

        onConnected.accept(true);
        applyPendingSurface();
        startConfigPoll(displayService);
    }

    // Watches for guest resolution changes: crosvm has no push channel, so re-read the current
    // scanout size on the bg thread and, when it changes, re-lay-out the surface. Runs on the
    // single background executor; a getDisplayConfig() failure (dead service) ends the loop.
    private void startConfigPoll(@NonNull ICrosvmAndroidDisplayService svc) {
        executor.submit(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(CONFIG_POLL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                DisplayConfig config;
                try {
                    config = svc.getDisplayConfig();
                } catch (Exception e) {
                    return; // service gone; deathRecipient handles teardown
                }
                if (config == null || config.width <= 0 || config.height <= 0) continue;
                mainHandler.post(() -> applyConfigIfChanged(config));
            }
        });
    }

    // Main thread: apply a newly observed guest size. width/height stay main-thread-only.
    private void applyConfigIfChanged(@NonNull DisplayConfig config) {
        if (config.width == width && config.height == height && config.rotation == rotation) return;
        Log.i(TAG, fmt("guest display %dx%d rotation %d -> %dx%d rotation %d",
            width, height, rotation, config.width, config.height, config.rotation));
        width = config.width;
        height = config.height;
        // Keep the app-side buffer size in step with crosvm's setBuffersGeometry; guarded by
        // needsSend, so the layout-driven surfaceChanged this triggers won't re-send the surface.
        rotation = config.rotation;
        applyFixedSize(mainView.getHolder());
        onDisplayConfig.accept(config);
    }

    /**
     * Show the guest's picture turned this many quarter turns clockwise (0-3). crosvm keeps queueing
     * buffers of the guest's size and SurfaceFlinger turns them (setSurfaceTransform), so the guest
     * sees nothing of it. A quarter or three-quarter turn makes the picture as wide as the guest is
     * tall, and the Surface's requested size follows: BLASTBufferQueue drops a buffer whose turned
     * size differs from it. Main thread. A crosvm without the call gets 0 back, and the listener set
     * with {@link #setOnQuarterTurnsRejected} hears of it.
     */
    public boolean setQuarterTurns(int turns) {
        int normalized = turns & 3;
        if (normalized == quarterTurns) return true;
        if (!transformSupported) {
            if (onQuarterTurnsRejected != null) onQuarterTurnsRejected.accept(normalized);
            return false;
        }
        quarterTurns = normalized;
        applyFixedSize(mainView.getHolder());
        if (displayService != null) sendTransform(displayService);
        return quarterTurns == normalized;
    }

    public int getQuarterTurns() {
        return quarterTurns;
    }

    public void setOnQuarterTurnsRejected(@Nullable Consumer<Integer> listener) {
        onQuarterTurnsRejected = listener;
    }

    // The requested buffer size of the main Surface: the guest's, turned with the picture.
    private void applyFixedSize(@NonNull SurfaceHolder holder) {
        boolean sideways = DisplayTurns.sideways(DisplayTurns.combined(rotation, quarterTurns));
        holder.setFixedSize(sideways ? height : width, sideways ? width : height);
    }

    // ANativeWindow's transform for a number of clockwise quarter turns.
    private static int transformFor(int turns) {
        switch (turns & 3) {
            case 1: return 4;  // ANATIVEWINDOW_TRANSFORM_ROTATE_90
            case 2: return 3;  // ANATIVEWINDOW_TRANSFORM_ROTATE_180
            case 3: return 7;  // ANATIVEWINDOW_TRANSFORM_ROTATE_270
            default: return 0; // ANATIVEWINDOW_TRANSFORM_IDENTITY
        }
    }

    private void sendTransform(@NonNull ICrosvmAndroidDisplayService svc) {
        int transform = transformFor(quarterTurns);
        try {
            svc.setSurfaceTransform(transform, false);
            svc.setSurfaceTransform(transform, true);
        } catch (Exception e) {
            // An older crosvm: its binder has no such transaction ("Method ... is unimplemented").
            Log.w(TAG, "setSurfaceTransform unavailable; the picture stays unturned", e);
            transformSupported = false;
            int rejected = quarterTurns;
            quarterTurns = 0;
            applyFixedSize(mainView.getHolder());
            if (onQuarterTurnsRejected != null && rejected != 0) onQuarterTurnsRejected.accept(rejected);
        }
    }

    private void applyPendingSurface() {
        if (displayService == null || !needsSend || held) return;
        trySendSurface(mainView.getHolder());
    }

    private void trySendSurface(@NonNull SurfaceHolder holder) {
        var svc = displayService;
        if (svc == null) return;
        Surface surface = holder.getSurface();
        if (surface == null || !surface.isValid()) {
            Log.w(TAG, "main surface not valid - skipping");
            return;
        }
        try {
            svc.setSurface(surface, false);
            ownSurface(svc, false);
            markSent();
        } catch (IllegalArgumentException e) {
            // KNOWN/BENIGN: the reference TerminalApp DisplayProvider documents that setSurface
            // throws IllegalArgumentException from the binder reply path even though crosvm DID
            // receive and configure the surface. Treat as delivered.
            Log.w(TAG, "setSurface: IllegalArgumentException (known/benign) - treating as delivered");
            ownSurface(svc, false);
            markSent();
        } catch (Exception e) {
            Log.e(TAG, "setSurface failed", e);
        }
    }

    private void markSent() {
        needsSend = false;
        Log.i(TAG, "main surface sent");
        if (hasSavedFrame && displayService != null) {
            // The surface was recreated (e.g. rotation/fullscreen). Repaint the captured frame so
            // a lazy-redraw guest compositor doesn't leave it black.
            try {
                displayService.drawSavedFrameForSurface(false);
            } catch (Exception e) {
                Log.w(TAG, "drawSavedFrameForSurface failed", e);
            }
        }
    }

    private final class Callback implements SurfaceHolder.Callback {
        @Override
        public void surfaceCreated(@NonNull SurfaceHolder holder) {
            applyFixedSize(holder);
            needsSend = true; // fresh surface - send on next surfaceChanged
        }

        @Override
        public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int w, int h) {
            if (displayService == null || !needsSend || held) return;
            trySendSurface(holder);
        }

        @Override
        public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
            needsSend = false;
            var svc = displayService;
            if (svc == null) return;
            if (!releaseSurface(svc, false)) {
                Log.i(TAG, "main surface destroyed after a newer console took the display; leaving it");
                return;
            }
            try {
                svc.saveFrameForSurface(false);
                hasSavedFrame = true;
            } catch (Exception e) {
                Log.w(TAG, "saveFrameForSurface failed", e);
            }
            try {
                svc.removeSurface(false);
            } catch (DeadObjectException e) {
                Log.w(TAG, "display service already dead on surfaceDestroyed");
            } catch (RemoteException e) {
                Log.e(TAG, "removeSurface failed", e);
            }
        }
    }

    /**
     * Ask for guest cursor positions. Safe to call before or after the display binder arrives:
     * whichever happens second does the attaching, so a caller does not have to know which.
     */
    void setCursorListener(CursorPositionStream.Listener listener) {
        cursorListener = listener;
        attachCursorStream();
    }

    private void attachCursorStream() {
        if (cursorListener == null || displayService == null || cursorStream != null || held) {
            return;
        }
        cursorStream = CursorPositionStream.attach(displayService, cursorListener);
    }

    /**
     * Give crosvm a Surface for the guest's HARDWARE cursor.
     *
     * Until something calls setSurface(_, forCursor=true), the native backend's cursor surface has
     * no native window: lock() hands crosvm a sink buffer whose own comment says it "is never
     * displayed on the physical screen", and unlockAndPost() returns without posting. The pointer
     * is rendered perfectly and thrown away.
     *
     * Linux guests can be told to draw the pointer into the framebuffer instead, which is why this
     * went unnoticed; Windows' virtio-gpu driver and UEFI have no equivalent and use the cursor
     * plane unconditionally, so without this they have no visible pointer at all.
     */
    void setCursorView(SurfaceView view) {
        cursorView = view;
        if (view == null) {
            return;
        }
        // Above the scanout SurfaceView. Both are surfaces in their own layers, so ordinary view
        // z-order does not apply -- without this the cursor is composited BEHIND the display.
        view.setZOrderMediaOverlay(true);
        // Same rule as the scanout: this Surface must outlive a visibility change. The guest hides
        // and re-shows its pointer constantly -- KDE drops to a software cursor whenever the
        // hardware plane cannot keep up with a fast move and hands the plane straight back -- and
        // the image comes back in ONE UPDATE_CURSOR, whose pixels are flushed microseconds after
        // the position that tells the app to show the overlay again. Re-creating a destroyed
        // Surface takes a frame plus a binder round trip, so those pixels land in the backend's
        // sink buffer and are dropped, and every later MOVE_CURSOR carries a position and no image
        // -- the pointer stays blank until the guest happens to change its shape. The activity
        // therefore parks the overlay off-screen rather than setting it GONE; on Android 14+ this
        // makes the Surface immune to visibility for good measure.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            view.setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT);
        }
        view.getHolder().setFormat(android.graphics.PixelFormat.TRANSLUCENT);
        view.getHolder().setFixedSize(CURSOR_PLANE_PX, CURSOR_PLANE_PX);
        view.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(@NonNull SurfaceHolder h) {
                cursorSurfaceSent = false;
                trySendCursorSurface(h);
            }
            @Override public void surfaceChanged(@NonNull SurfaceHolder h, int f, int w, int hh) {
                // Same rule as the main surface: setSurface at most once per surface lifetime.
                trySendCursorSurface(h);
            }
            @Override public void surfaceDestroyed(@NonNull SurfaceHolder h) {
                cursorSurfaceSent = false;
                var svc = displayService;
                if (svc == null) return;
                if (!releaseSurface(svc, true)) return; // a newer console has the cursor plane
                // Keep the last pointer image the same way the scanout keeps its last frame. A
                // cursor surface that really did die (the activity left the foreground, or the
                // death path bounced it) comes back empty otherwise, and nothing repaints it: only
                // UPDATE_CURSOR carries pixels, and a pointer that merely moves sends MOVE_CURSOR.
                try {
                    svc.saveFrameForSurface(true);
                    hasSavedCursorFrame = true;
                } catch (Exception e) {
                    Log.w(TAG, "saveFrameForSurface(cursor) failed", e);
                }
                try {
                    svc.removeSurface(true);
                } catch (Exception e) {
                    Log.w(TAG, "removeSurface(cursor) failed", e);
                }
            }
        });
        trySendCursorSurface(view.getHolder());
    }

    private void trySendCursorSurface(@NonNull SurfaceHolder holder) {
        var svc = displayService;
        if (svc == null || cursorSurfaceSent || held) return;
        Surface surface = holder.getSurface();
        if (surface == null || !surface.isValid()) return;
        try {
            svc.setSurface(surface, true);
            cursorSurfaceSent = true;
            ownSurface(svc, true);
            Log.i(TAG, "cursor surface delivered");
        } catch (IllegalArgumentException e) {
            // Same known/benign binder reply behaviour as the main surface.
            cursorSurfaceSent = true;
            ownSurface(svc, true);
        } catch (Exception e) {
            Log.w(TAG, "setSurface(cursor) failed", e);
            return;
        }
        if (hasSavedCursorFrame) {
            try {
                svc.drawSavedFrameForSurface(true);
            } catch (Exception e) {
                Log.w(TAG, "drawSavedFrameForSurface(cursor) failed", e);
            }
        }
    }

    /**
     * Show this console's picture here (false) or let another provider show it (true). Becoming
     * held gives crosvm's slots back if this provider has them -- the scanout's frame saved first,
     * so whoever takes the slot next starts from it -- and closes the cursor positions; ceasing to
     * be held hands this provider's Surfaces over again, as a fresh session would.
     */
    void setHeld(boolean value) {
        if (held == value) return;
        held = value;
        var svc = displayService;
        if (held) {
            if (svc != null && releaseSurface(svc, false)) {
                try {
                    svc.saveFrameForSurface(false);
                    svc.removeSurface(false);
                } catch (RemoteException e) {
                    Log.w(TAG, "giving the scanout back failed", e);
                }
            }
            if (svc != null && cursorSurfaceSent && releaseSurface(svc, true)) {
                try {
                    svc.removeSurface(true);
                } catch (RemoteException e) {
                    Log.w(TAG, "giving the cursor plane back failed", e);
                }
            }
            cursorSurfaceSent = false;
            if (cursorStream != null) {
                cursorStream.close();
                cursorStream = null;
            }
            var surface = mainView.getHolder().getSurface();
            needsSend = surface != null && surface.isValid();
            Log.i(TAG, "picture shown elsewhere; this console's surfaces held back");
            return;
        }
        Log.i(TAG, "picture back on this console");
        var surface = mainView.getHolder().getSurface();
        if (surface != null && surface.isValid()) needsSend = true;
        applyPendingSurface();
        if (cursorView != null) trySendCursorSurface(cursorView.getHolder());
        attachCursorStream();
    }

    void shutdown() {
        if (displayService != null) {
            try {
                displayService.asBinder().unlinkToDeath(deathRecipient, 0);
            } catch (Exception ignored) {
            }
        }
        if (cursorStream != null) {
            cursorStream.close();
            cursorStream = null;
        }
        executor.shutdownNow();
        displayService = null;
        needsSend = false;
    }
}
