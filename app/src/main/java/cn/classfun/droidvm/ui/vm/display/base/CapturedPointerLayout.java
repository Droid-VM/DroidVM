// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.base;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Intercept window-wide captured events before a focused IME child can consume them. */
public final class CapturedPointerLayout extends LinearLayout {
    public interface Handler {
        boolean onEvent(@NonNull MotionEvent event);

        void onCaptureChanged(boolean captured);
    }

    @Nullable
    private Handler handler;

    public CapturedPointerLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setFocusableInTouchMode(true);
    }

    public void setCaptureHandler(@Nullable Handler handler) {
        this.handler = handler;
    }

    @Override
    public boolean dispatchCapturedPointerEvent(@NonNull MotionEvent event) {
        return handler != null && handler.onEvent(event)
            || super.dispatchCapturedPointerEvent(event);
    }

    @Override
    public void onPointerCaptureChange(boolean captured) {
        super.onPointerCaptureChange(captured);
        if (handler != null) handler.onCaptureChanged(captured);
    }
}
