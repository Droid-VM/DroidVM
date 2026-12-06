// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib;

import android.annotation.SuppressLint;
import android.content.Context;

import androidx.annotation.NonNull;

/**
 * Resolves the app's private data directory for the user this install belongs to.
 *
 * <p>{@link Constants#DATA_DIR} used to be the literal {@code /data/data/<pkg>},
 * which is only correct for the owner user. In a work profile (user 10 and up)
 * the directory is {@code /data/user/<userId>/<pkg>}, so the literals built from
 * it pointed at a directory that does not exist: the daemon binary could not be
 * executed, and the port/token files were read from the wrong place. DroidVM
 * then reported {@code IOException: Not connected to daemon} forever.
 *
 * <p>Keeping the resolution in one place means every consumer of
 * {@link Constants#DATA_DIR} (bin/, usr/, run/, cache/) is correct without
 * touching each call site.
 */
public final class DataDir {
    private static volatile boolean resolved = false;
    private static volatile String path = null;

    private DataDir() {
    }

    /**
     * Resolve the data directory from {@code context} and publish it before the
     * {@link Constants} statics are first touched. Call from
     * {@code Application.attachBaseContext()}.
     */
    @SuppressLint("SdCardPath")
    public static synchronized void init(@NonNull Context context) {
        if (resolved) return;
        resolved = true;
        var dir = context.getDataDir();
        if (dir != null)
            path = dir.getAbsolutePath();
    }

    /**
     * The resolved data directory, or {@code null} before {@link #init(Context)}.
     * Only for callers that must build a path earlier than the Application runs.
     */
    public static String peek() {
        return path;
    }
}
