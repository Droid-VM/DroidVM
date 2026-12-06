// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm;

import android.app.Application;
import android.content.Context;
import android.util.Log;

import com.google.android.material.color.DynamicColors;

import cn.classfun.droidvm.lib.DataDir;
import cn.classfun.droidvm.lib.daemon.DaemonConnection;
import cn.classfun.droidvm.lib.daemon.VMEventHandler;
import cn.classfun.droidvm.lib.store.base.DataStore;
import cn.classfun.droidvm.lib.store.disk.DiskStore;
import cn.classfun.droidvm.lib.store.network.NetworkStore;
import cn.classfun.droidvm.lib.store.vm.VMStore;
import cn.classfun.droidvm.lib.ui.ImeInsetsApplier;
import cn.classfun.droidvm.lib.utils.ThreadUtils;
import cn.classfun.droidvm.ui.main.settings.KernelModuleManager;

public final class DroidVMApp extends Application {
    private static final String TAG = "DroidVMApp";
    private VMEventHandler vmEventHandler;

    /**
     * Pin {@link Constants#DATA_DIR} to the directory the framework assigned to
     * this install before any other code in this process runs.
     *
     * <p>{@code attachBaseContext()} is the earliest Application callback, so it
     * precedes every static initialiser and every activity. Resolving here rather
     * than lazily means the firmware paths derived from DATA_DIR in
     * {@link Constants} are computed from the real path too.
     */
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        DataDir.init(base);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        cn.classfun.droidvm.lib.daemon.HugePageOperationClient.initialize(this);
        cn.classfun.droidvm.lib.daemon.HostPreferencesClient.initialize(this);
        cn.classfun.droidvm.lib.daemon.UsbAcmClient.initialize(this);
        cn.classfun.droidvm.lib.daemon.DiskDefaultsClient.initialize(this);
        DynamicColors.applyToActivitiesIfAvailable(this);
        registerActivityLifecycleCallbacks(new ImeInsetsApplier());
        vmEventHandler = new VMEventHandler(this);
        registerActivityLifecycleCallbacks(vmEventHandler);
        DaemonConnection.getInstance().addListener(vmEventHandler);
        ThreadUtils.runOnPool(() -> {
            initializeStore(new VMStore());
            initializeStore(new DiskStore());
            initializeStore(new NetworkStore());
            try {
                KernelModuleManager.applyAutostart(this);
            } catch (Exception e) {
                Log.w(TAG, "kernel module autostart failed", e);
            }
        });
    }

    private void initializeStore(DataStore<?> store) {
        try {
            if (!store.getStoreFile(this).exists())
                store.save(this);
        } catch (Exception e) {
            Log.w(TAG, String.format(
                "Failed to initialize store: %s",
                store.getClass().getSimpleName()
            ), e);
        }
    }

    public VMEventHandler getVMEventHandler() {
        return vmEventHandler;
    }

    @Override
    public void onTerminate() {
        DaemonConnection.getInstance().removeListener(vmEventHandler);
        unregisterActivityLifecycleCallbacks(vmEventHandler);
        DaemonConnection.getInstance().shutdown();
        super.onTerminate();
    }
}
