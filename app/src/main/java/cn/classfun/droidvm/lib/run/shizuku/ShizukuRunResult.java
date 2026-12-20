// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.run.shizuku;

import androidx.annotation.NonNull;

import java.util.Collections;
import java.util.List;

import cn.classfun.droidvm.lib.run.RunResult;

public final class ShizukuRunResult extends RunResult {
    private final int code;
    private final List<String> out;
    private final List<String> err;

    public ShizukuRunResult(int code, @NonNull List<String> out, @NonNull List<String> err) {
        this.code = code;
        this.out = out;
        this.err = err;
    }

    @NonNull
    public static ShizukuRunResult failure(@NonNull String message) {
        return new ShizukuRunResult(-1, Collections.emptyList(), Collections.singletonList(message));
    }

    @Override
    public int getCode() {
        return code;
    }

    @Override
    public Iterable<String> getOut() {
        return out;
    }

    @Override
    public Iterable<String> getErr() {
        return err;
    }
}
