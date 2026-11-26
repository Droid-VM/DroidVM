// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.main.settings;

import android.content.Context;
import android.util.AttributeSet;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.WebView;

/** Resize an open module explanation with its window, leaving space for the dialog actions. */
public final class ModuleDescriptionWebView extends WebView {
    public ModuleDescriptionWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    static int availableHeight(Context context) {
        var metrics = context.getSystemService(WindowManager.class).getCurrentWindowMetrics();
        var insets = metrics.getWindowInsets().getInsets(
            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        return Math.max(0, metrics.getBounds().height() - insets.top - insets.bottom);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int height = Math.round(availableHeight(getContext()) * 0.62f);
        if (MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED)
            height = Math.min(height, MeasureSpec.getSize(heightSpec));
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }
}
