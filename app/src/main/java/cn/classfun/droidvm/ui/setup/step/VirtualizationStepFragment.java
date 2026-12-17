// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.setup.step;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.threadSleep;
import static cn.classfun.droidvm.ui.setup.SetupActivity.CHECK_DELAY;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;

import java.util.Objects;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.data.KvmSupports;
import cn.classfun.droidvm.lib.data.QcomChipName;
import cn.classfun.droidvm.lib.data.SocIdentity;
import cn.classfun.droidvm.lib.store.vm.VMHypervisor;
import cn.classfun.droidvm.ui.main.settings.KernelModuleMatch;
import cn.classfun.droidvm.ui.setup.SetupActivity;
import cn.classfun.droidvm.ui.setup.base.BaseCheckStepFragment;

public final class VirtualizationStepFragment extends BaseCheckStepFragment {
    private static final String TAG = "VirtualizationStepFragment";
    /**
     * Xiaomi's XRING O1: the hypervisor there is the vendor's XHEE, and what a VM uses of it is
     * the {@code /dev/kvm} that the Xhee2KVM kernel module provides. The check is the one made
     * everywhere else, for that same node; what differs is what the step calls itself, where
     * it stands (after the page that loads the module, see {@link SetupActivity}), and what it
     * says when the node is missing: that the module is not loaded, or that there is none.
     */
    private final boolean xhee = SocIdentity.isXringO1();
    @StringRes
    private final int title = xhee ? R.string.setup_virt_xhee_title : R.string.setup_virt_title;

    public VirtualizationStepFragment(SetupActivity activity) {
        this.activity = activity;
    }

    @Nullable
    @Override
    public View onCreateView(
        @NonNull LayoutInflater inflater,
        @Nullable ViewGroup container,
        @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.fragment_setup_step_virt, container, false);
    }

    @Override
    protected void runCheck() {
        showLoading(title, xhee ? R.string.setup_virt_xhee_desc : R.string.setup_virt_desc);
        runOnPool(this::operationThread);
    }

    private void operationThread() {
        threadSleep(CHECK_DELAY);
        boolean success = false;
        var ctx = requireContext();
        // Per-hypervisor line with an inline check/cross icon (not an emoji) for
        // its supported state; a Spannable carries the ImageSpans into the detail
        // TextView. Built off the UI thread -- ImageSpan only holds a Drawable, it
        // touches no view -- then handed to showDetail() on the UI thread.
        var detail = new SpannableStringBuilder();
        var kvmOverride = new KvmSupports(ctx).getKvmOverride(QcomChipName.getCurrentSoC());
        for (var hyp : VMHypervisor.values()) {
            if (hyp.getDevicePath() == null) continue;
            if (xhee && hyp != VMHypervisor.KVM) continue; // the one node XHEE is reached by
            var supported = hyp == VMHypervisor.KVM && Boolean.FALSE.equals(kvmOverride)
                ? false : hyp.isSupported();
            if (detail.length() > 0) detail.append('\n');
            detail.append(xhee ? ctx.getString(R.string.setup_virt_xhee_row)
                : hyp.getDisplayString(ctx)).append(": ");
            appendStatusIcon(detail, ctx, supported);
            Log.i(TAG, fmt(
                "%s: %s",
                hyp.name().toLowerCase(),
                supported
            ));
            if (supported) success = true;
        }
        var finalSuccess = success;
        // Why not, on the XRING O1: the module is there and not loaded, or it is not there.
        @StringRes int missing = !xhee ? R.string.setup_virt_fail
            : success || KernelModuleMatch.anyForThisSoc(ctx.getApplicationContext())
            ? R.string.setup_virt_xhee_fail : R.string.setup_virt_xhee_fail_nomodule;
        requireActivity().runOnUiThread(() -> {
            if (!isAdded()) return;
            if (finalSuccess) {
                showSuccess(title,
                    xhee ? R.string.setup_virt_xhee_success : R.string.setup_virt_success);
            } else {
                showError(title, missing);
            }
            showDetail(detail);
        });
    }

    /** Appends a tinted check (supported) or cross (unsupported) icon inline. */
    private static void appendStatusIcon(
        @NonNull SpannableStringBuilder sb, @NonNull Context ctx, boolean supported
    ) {
        @DrawableRes int icon = supported ? R.drawable.ic_check : R.drawable.ic_close;
        @ColorRes int tint = supported ? R.color.status_supported : R.color.status_unsupported;
        Drawable d = Objects.requireNonNull(ContextCompat.getDrawable(ctx, icon)).mutate();
        int size = Math.round(ctx.getResources().getDisplayMetrics().density * 16);
        d.setBounds(0, 0, size, size);
        d.setTint(ContextCompat.getColor(ctx, tint));
        int start = sb.length();
        sb.append(' '); // placeholder glyph the span draws over
        sb.setSpan(new ImageSpan(d, ImageSpan.ALIGN_CENTER),
            start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    @Override
    public boolean isHiddenStep() {
        return !optBoolean("isRoot", false);
    }
}
