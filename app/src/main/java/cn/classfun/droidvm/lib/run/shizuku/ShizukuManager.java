// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.run.shizuku;

import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import cn.classfun.droidvm.BuildConfig;
import rikka.shizuku.Shizuku;

/**
 * Coordinates Shizuku binder availability, permission checks, and the bound
 * {@link ShizukuShellService} UserService running as uid 2000 (shell).
 */
public final class ShizukuManager {
    private static final String TAG = "ShizukuManager";
    public static final int REQUEST_CODE_PERMISSION = 4201;
    public static final int REQUEST_CODE_PERMISSION_SETUP = 4201;
    public static final int REQUEST_CODE_PERMISSION_MAIN = 4202;
    public static final int REQUEST_CODE_PERMISSION_SETTINGS = 4203;
    private static final long BIND_TIMEOUT_SECONDS = 8L;

    private static final Object LOCK = new Object();
    private static volatile IShizukuShellService boundService;
    private static CountDownLatch pendingLatch;

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            synchronized (LOCK) {
                boundService = IShizukuShellService.Stub.asInterface(service);
                if (pendingLatch != null) pendingLatch.countDown();
            }
            Log.i(TAG, "ShizukuShellService connected");
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            synchronized (LOCK) {
                boundService = null;
            }
            Log.w(TAG, "ShizukuShellService disconnected");
        }
    };

    private ShizukuManager() {
    }

    public static boolean isAvailable() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Waits briefly for {@code ShizukuProvider} to deliver the Shizuku binder after cold app
     * start. Returns immediately if the binder is already live.
     */
    public static boolean waitForBinder(long timeoutMs) {
        if (isAvailable()) return true;
        if (timeoutMs <= 0L) return false;
        var latch = new CountDownLatch(1);
        Shizuku.OnBinderReceivedListener listener = latch::countDown;
        try {
            Shizuku.addBinderReceivedListenerSticky(listener);
            if (!isAvailable()) {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            Log.w(TAG, "waitForBinder failed", t);
        } finally {
            try {
                Shizuku.removeBinderReceivedListener(listener);
            } catch (Throwable ignored) {
            }
        }
        return isAvailable();
    }

    public static boolean isGranted() {
        try {
            if (!Shizuku.pingBinder()) return false;
            if (Shizuku.isPreV11()) return false;
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int getUid() {
        try {
            if (!Shizuku.pingBinder()) return -1;
            return Shizuku.getUid();
        } catch (Throwable t) {
            return -1;
        }
    }

    public static void requestPermission(int requestCode) {
        try {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                Shizuku.requestPermission(requestCode);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Failed to request Shizuku permission", t);
        }
    }

    @Nullable
    public static IShizukuShellService ensureService() {
        synchronized (LOCK) {
            if (boundService != null && boundService.asBinder().pingBinder()) {
                return boundService;
            }
            boundService = null;
            if (!isGranted()) return null;
            pendingLatch = new CountDownLatch(1);
            var args = new Shizuku.UserServiceArgs(
                new ComponentName(BuildConfig.APPLICATION_ID, ShizukuShellService.class.getName())
            )
                .daemon(false)
                .processNameSuffix("shizuku_shell")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE);
            try {
                Shizuku.bindUserService(args, CONNECTION);
            } catch (Throwable t) {
                Log.e(TAG, "bindUserService failed", t);
                pendingLatch = null;
                return null;
            }
        }
        try {
            var latch = pendingLatch;
            if (latch != null) {
                latch.await(BIND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (LOCK) {
            return boundService;
        }
    }

    public static void unbindService() {
        synchronized (LOCK) {
            if (boundService == null) return;
            var args = new Shizuku.UserServiceArgs(
                new ComponentName(BuildConfig.APPLICATION_ID, ShizukuShellService.class.getName())
            )
                .daemon(false)
                .processNameSuffix("shizuku_shell")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE);
            try {
                Shizuku.unbindUserService(args, CONNECTION, true);
            } catch (Throwable ignored) {
            }
            boundService = null;
        }
    }
}
