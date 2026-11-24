// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.function.BooleanSupplier;

import cn.classfun.droidvm.R;

/**
 * Asks before leaving an editor. With a {@code hasChanges} check the question is only asked when
 * there is something to lose; without one (or when the check says yes) it is always asked.
 */
public class BackAskHelper {
    private final AppCompatActivity activity;
    private final OnBackPressedCallback callback;
    @Nullable
    private final BooleanSupplier hasChanges;

    public BackAskHelper(@NonNull AppCompatActivity activity) {
        this(activity, null);
    }

    public BackAskHelper(@NonNull AppCompatActivity activity, @Nullable BooleanSupplier hasChanges) {
        this.activity = activity;
        this.hasChanges = hasChanges;
        this.callback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (BackAskHelper.this.hasChanges == null || BackAskHelper.this.hasChanges.getAsBoolean())
                    showConfirmDialog();
                else
                    leave();
            }
        };
        activity.getOnBackPressedDispatcher().addCallback(activity, callback);
        try {
            MaterialToolbar toolbar = activity.findViewById(R.id.toolbar);
            toolbar.setNavigationOnClickListener(v ->
                activity.getOnBackPressedDispatcher().onBackPressed());
        } catch (Exception ignored) {
        }
    }

    private void showConfirmDialog() {
        new MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.back_ask_title)
            .setMessage(R.string.back_ask_message)
            .setPositiveButton(R.string.back_ask_discard, (d, w) -> leave())
            .setNegativeButton(R.string.back_ask_keep_editing, null)
            .show();
    }

    private void leave() {
        callback.setEnabled(false);
        activity.getOnBackPressedDispatcher().onBackPressed();
    }

    public void setEnabled(boolean enabled) {
        callback.setEnabled(enabled);
    }

    public void finish() {
        callback.setEnabled(false);
        activity.finish();
    }
}
