// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.setup.step;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static cn.classfun.droidvm.lib.utils.RunUtils.runList;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.threadSleep;
import static cn.classfun.droidvm.ui.setup.SetupActivity.CHECK_DELAY;

import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.topjohnwu.superuser.Shell;
import com.topjohnwu.superuser.internal.MainShell;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.run.ExecutionMode;
import cn.classfun.droidvm.lib.run.shizuku.ShizukuManager;
import cn.classfun.droidvm.ui.setup.SetupActivity;
import cn.classfun.droidvm.ui.setup.base.BaseCheckStepFragment;
import rikka.shizuku.Shizuku;

public final class RootStepFragment extends BaseCheckStepFragment {
    private static final String TAG = "RootStepFragment";
    private RadioGroup rgExecMode;
    private MaterialButton btnShizukuAuthorize;
    private volatile ExecutionMode selectedMode = ExecutionMode.ROOT;
    private boolean listenerRegistered = false;

    private final Shizuku.OnRequestPermissionResultListener shizukuListener = (requestCode, grantResult) -> {
        if (requestCode != ShizukuManager.REQUEST_CODE_PERMISSION_SETUP) return;
        if (!isAdded()) return;
        activity.runOnUiThread(() -> {
            if (!isAdded()) return;
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                runCheck();
            } else {
                showError(R.string.setup_adb_title, R.string.setup_adb_permission_denied);
                if (btnShizukuAuthorize != null) btnShizukuAuthorize.setVisibility(VISIBLE);
            }
        });
    };

    public RootStepFragment(SetupActivity activity) {
        this.activity = activity;
    }

    @Nullable
    @Override
    public View onCreateView(
        @NonNull LayoutInflater inflater,
        @Nullable ViewGroup container,
        @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.fragment_setup_step_root, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        rgExecMode = view.findViewById(R.id.rg_exec_mode);
        btnShizukuAuthorize = view.findViewById(R.id.btn_shizuku_authorize);
        selectedMode = ExecutionMode.get(requireContext());
        rgExecMode.check(selectedMode == ExecutionMode.ADB ? R.id.rb_mode_adb : R.id.rb_mode_root);
        rgExecMode.setOnCheckedChangeListener((group, checkedId) -> {
            var next = checkedId == R.id.rb_mode_adb ? ExecutionMode.ADB : ExecutionMode.ROOT;
            if (next != selectedMode) {
                selectedMode = next;
                ExecutionMode.set(requireContext(), selectedMode);
                runCheck();
            }
        });
        btnShizukuAuthorize.setOnClickListener(v -> {
            if (ShizukuManager.isAvailable()) {
                ShizukuManager.requestPermission(ShizukuManager.REQUEST_CODE_PERMISSION_SETUP);
            } else {
                runCheck();
            }
        });
        try {
            Shizuku.addRequestPermissionResultListener(shizukuListener);
            listenerRegistered = true;
        } catch (Throwable ignored) {
        }
        super.onViewCreated(view, savedInstanceState);
    }

    @Override
    public void onDestroyView() {
        if (listenerRegistered) {
            try {
                Shizuku.removeRequestPermissionResultListener(shizukuListener);
            } catch (Throwable ignored) {
            }
            listenerRegistered = false;
        }
        super.onDestroyView();
    }

    @Override
    protected void runCheck() {
        if (btnShizukuAuthorize != null) btnShizukuAuthorize.setVisibility(GONE);
        if (selectedMode == ExecutionMode.ADB) {
            showLoading(R.string.setup_adb_title, R.string.setup_adb_desc);
            runOnPool(this::adbOperationThread);
        } else {
            showLoading(R.string.setup_root_title, R.string.setup_root_desc);
            runOnPool(this::rootOperationThread);
        }
    }

    private void resetCachedShell() {
        try {
            var field = MainShell.class.getDeclaredField("mainShell");
            field.setAccessible(true);
            var arr = (Shell[]) field.get(null);
            if (arr != null) arr[0] = null;
        } catch (Exception e) {
            Log.w(TAG, "Failed to reset MainShell via reflection", e);
        }
    }

    private void rootOperationThread() {
        threadSleep(CHECK_DELAY);
        var ctx = activity.getApplicationContext();
        ExecutionMode.set(ctx, ExecutionMode.ROOT);
        resetCachedShell();
        var shell = Shell.getShell();
        if (!shell.isRoot()) try {
            shell.close();
            shell = Shell.getShell();
        } catch (Exception e) {
            Log.w(TAG, "Failed to get root shell", e);
        }
        var isRoot = shell.isRoot();
        var kernel = runList("uname", "-r").getOutString();
        var secontext = runList("id", "-Z").getOutString();
        Log.i(TAG, fmt("Root: %s kernel: %s selinux: %s", isRoot, kernel, secontext));
        putData("isRoot", isRoot);
        putData("isAdbMode", false);
        triggerEvent("rootCheckDone");
        activity.runOnUiThread(() -> {
            if (!isAdded() || selectedMode != ExecutionMode.ROOT) return;
            if (isRoot) {
                showSuccess(R.string.setup_root_title, R.string.setup_root_success);
            } else {
                showError(R.string.setup_root_title, R.string.setup_root_fail);
            }
            showDetail(getString(R.string.setup_root_detail, kernel, secontext));
        });
    }

    private void adbOperationThread() {
        threadSleep(CHECK_DELAY);
        var ctx = activity.getApplicationContext();
        ExecutionMode.set(ctx, ExecutionMode.ADB);
        boolean available = ShizukuManager.isAvailable();
        if (!available) {
            putData("isRoot", false);
            putData("isAdbMode", false);
            triggerEvent("rootCheckDone");
            activity.runOnUiThread(() -> {
                if (!isAdded() || selectedMode != ExecutionMode.ADB) return;
                showError(R.string.setup_adb_title, R.string.setup_adb_not_running);
                if (btnShizukuAuthorize != null) btnShizukuAuthorize.setVisibility(GONE);
            });
            return;
        }
        boolean granted = ShizukuManager.isGranted();
        if (!granted) {
            putData("isRoot", false);
            putData("isAdbMode", false);
            triggerEvent("rootCheckDone");
            activity.runOnUiThread(() -> {
                if (!isAdded() || selectedMode != ExecutionMode.ADB) return;
                showError(R.string.setup_adb_title, R.string.setup_adb_need_permission);
                if (btnShizukuAuthorize != null) btnShizukuAuthorize.setVisibility(VISIBLE);
            });
            return;
        }
        var service = ShizukuManager.ensureService();
        boolean ready = service != null;
        var kernel = ready ? runList("uname", "-r").getOutString() : "";
        var secontext = ready ? runList("id", "-Z").getOutString() : "";
        Log.i(TAG, fmt("ADB/Shizuku ready: %s uid: %d kernel: %s selinux: %s",
            ready, ShizukuManager.getUid(), kernel, secontext));
        putData("isRoot", false);
        putData("isAdbMode", ready);
        triggerEvent("rootCheckDone");
        activity.runOnUiThread(() -> {
            if (!isAdded() || selectedMode != ExecutionMode.ADB) return;
            if (btnShizukuAuthorize != null) btnShizukuAuthorize.setVisibility(GONE);
            if (ready) {
                showSuccess(R.string.setup_adb_title, R.string.setup_adb_success);
                showDetail(getString(R.string.setup_root_detail, kernel, secontext));
            } else {
                showError(R.string.setup_adb_title, R.string.setup_adb_bind_fail);
            }
        });
    }
}
