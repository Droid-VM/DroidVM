// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.lib.ui;

import static android.view.View.MeasureSpec.EXACTLY;
import static android.view.View.MeasureSpec.UNSPECIFIED;
import static android.view.View.MeasureSpec.makeMeasureSpec;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static org.junit.Assert.*;

import android.content.res.Configuration;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;

public final class AdaptivePairLayoutTest {
    @Test
    public void resizePreservesDraftAndRestoresStackAfterRtlSplit() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            var base = instrumentation.getTargetContext();
            var config = new Configuration(base.getResources().getConfiguration());
            config.orientation = Configuration.ORIENTATION_LANDSCAPE;
            config.fontScale = 1f;
            var context = base.createConfigurationContext(config);
            var pair = new AdaptivePairLayout(context, null);
            var draft = new EditText(context);
            var status = new TextView(context);
            draft.setText("unsaved");
            draft.setSelection(3);
            status.setText("status");
            pair.addView(draft, MATCH_PARENT, WRAP_CONTENT);
            pair.addView(status, MATCH_PARENT, WRAP_CONTENT);

            size(pair, 420);
            assertTrue(status.getTop() >= draft.getBottom());
            pair.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            size(pair, 1000);
            assertTrue(status.getRight() < draft.getLeft());
            assertTrue(Math.abs(draft.getWidth() - status.getWidth()) <= 1);

            status.setVisibility(View.GONE);
            size(pair, 1000);
            assertEquals(pair.getWidth(), draft.getWidth());
            status.setVisibility(View.VISIBLE);
            size(pair, 420);
            assertEquals(0, status.getLeft());
            assertEquals(pair.getWidth(), status.getWidth());
            assertTrue(status.getTop() >= draft.getBottom());
            assertEquals("unsaved", draft.getText().toString());
            assertEquals(3, draft.getSelectionStart());
        });
    }

    private static void size(View view, int widthDp) {
        int width = ReadableWidth.dp(view.getContext(), widthDp);
        view.measure(makeMeasureSpec(width, EXACTLY), makeMeasureSpec(0, UNSPECIFIED));
        view.layout(0, 0, width, view.getMeasuredHeight());
    }
}
