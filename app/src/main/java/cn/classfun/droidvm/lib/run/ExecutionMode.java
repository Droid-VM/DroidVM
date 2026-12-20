// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.run;

import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import cn.classfun.droidvm.lib.Constants;

/**
 * Execution privilege mode for DroidVM: Root (su, app-private data dir) or ADB/Shizuku
 * (uid 2000 shell user, /data/local/tmp/droidvm data dir).
 */
public enum ExecutionMode {
    ROOT("root"),
    ADB("adb");

    public static final String PREFS_NAME = "droidvm_prefs";
    public static final String KEY_EXECUTION_MODE = "execution_mode";

    private static volatile ExecutionMode cached = ROOT;

    private final String key;

    ExecutionMode(@NonNull String key) {
        this.key = key;
    }

    @NonNull
    public String key() {
        return key;
    }

    @NonNull
    public static ExecutionMode fromKey(@Nullable String value) {
        if (ADB.key.equalsIgnoreCase(value)) return ADB;
        return ROOT;
    }

    public static void initialize(@NonNull Context context) {
        var prefs = context.getApplicationContext()
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        cached = fromKey(prefs.getString(KEY_EXECUTION_MODE, ROOT.key));
    }

    @NonNull
    public static ExecutionMode current() {
        return cached;
    }

    public static boolean isAdbMode() {
        return cached == ADB;
    }

    @NonNull
    public static ExecutionMode get(@NonNull Context context) {
        initialize(context);
        return cached;
    }

    public static void set(@NonNull Context context, @NonNull ExecutionMode mode) {
        cached = mode;
        context.getApplicationContext()
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_EXECUTION_MODE, mode.key)
            .apply();
    }

    /** Test-only override for JVM unit tests without an Android Context. */
    public static void setCurrentForTest(@NonNull ExecutionMode mode) {
        cached = mode;
    }

    @NonNull
    public static String dataDirFor(@NonNull ExecutionMode mode) {
        return mode == ADB ? Constants.ADB_DATA_DIR : Constants.DATA_DIR;
    }

    @NonNull
    public static String filesDirFor(@NonNull ExecutionMode mode) {
        return pathJoin(dataDirFor(mode), "files");
    }
}
