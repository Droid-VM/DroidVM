// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.lib.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.util.AttributeSet;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.appbar.MaterialToolbar;

/** A single-line action bar leaves more of a short landscape window for its content. */
public final class WindowToolbar extends MaterialToolbar {
    public WindowToolbar(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateHeight();
    }

    @Override
    protected void onConfigurationChanged(@NonNull Configuration config) {
        super.onConfigurationChanged(config);
        updateHeight();
    }

    @Override
    public void setSubtitle(@Nullable CharSequence subtitle) {
        super.setSubtitle(subtitle);
        if (isAttachedToWindow()) updateHeight();
    }

    private void updateHeight() {
        ViewGroup.LayoutParams params = getLayoutParams();
        if (params == null) return;
        var config = getResources().getConfiguration();
        int normal;
        try (var a = getContext().obtainStyledAttributes(new int[]{androidx.appcompat.R.attr.actionBarSize})) {
            normal = a.getDimensionPixelSize(0, ReadableWidth.dp(getContext(), 56));
        }
        boolean shortLandscape = config.screenWidthDp > config.screenHeightDp && config.screenHeightDp < 500;
        CharSequence subtitle = getSubtitle();
        int height = shortLandscape && config.fontScale <= 1.15f && (subtitle == null || subtitle.length() == 0)
            ? ReadableWidth.dp(getContext(), 48) : normal;
        if (params.height == height) return;
        params.height = height;
        setLayoutParams(params);
    }
}
