// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.run.shizuku;

import android.util.Log;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.Collections;

import cn.classfun.droidvm.lib.run.RunContext;
import cn.classfun.droidvm.lib.run.RunResult;

public final class ShizukuRunContext extends RunContext {
    private static final String TAG = "ShizukuRunContext";
    private static ShizukuRunContext instance = null;

    private ShizukuRunContext() {
    }

    @NonNull
    public static RunContext getContext() {
        synchronized (ShizukuRunContext.class) {
            if (instance == null) {
                instance = new ShizukuRunContext();
            }
        }
        return instance;
    }

    @NonNull
    @Override
    protected RunResult runInternal(@NonNull String command) {
        var service = ShizukuManager.ensureService();
        if (service == null) {
            return ShizukuRunResult.failure("Shizuku service is not connected");
        }
        try {
            var bundle = service.exec(command);
            if (bundle == null) {
                return ShizukuRunResult.failure("Shizuku service returned empty result");
            }
            int code = bundle.getInt(ShizukuShellService.KEY_EXIT_CODE, -1);
            var outArr = bundle.getStringArray(ShizukuShellService.KEY_OUT);
            var errArr = bundle.getStringArray(ShizukuShellService.KEY_ERR);
            return new ShizukuRunResult(
                code,
                outArr != null ? Arrays.asList(outArr) : Collections.emptyList(),
                errArr != null ? Arrays.asList(errArr) : Collections.emptyList()
            );
        } catch (Throwable t) {
            Log.e(TAG, "Shizuku exec failed", t);
            return ShizukuRunResult.failure(t.getMessage() != null ? t.getMessage() : t.toString());
        }
    }
}
