// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.nativedisplay.input;

import static cn.classfun.droidvm.lib.store.vm.NativeDisplay.CHANNEL_COUNT;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.function.Supplier;

import cn.classfun.droidvm.display.INativeDisplayRootService;

/**
 * {@link InputForwarder.InputSink} that hands pre-encoded evdev straight to the daemon via its
 * binder ({@link INativeDisplayRootService#writeInput}), which writes it to the crosvm input socket
 * it owns - bypassing the slow vm_input JSON-RPC round-trip. An untrusted_app can neither
 * {@code connectto} that su-domain socket nor receive its fd over binder, but it can hand the bytes
 * across binder. Falls back to {@code fallback} on any failure so the feature degrades to the
 * original IPC path instead of dropping input.
 *
 * <p>Every write carries the screen the owning console is showing, because the absolute devices
 * are per screen. The screen is read from the console rather than copied in at construction: a
 * VNC console opened without one named learns which screen it got only when the daemon answers
 * {@code vm_vnc_info}, and that answer can arrive after the broker binder does.</p>
 */
public final class DirectInputSink implements InputForwarder.InputSink {
    private static final String TAG = "DirectInputSink";

    private final String vmId;
    private final Supplier<String> screenId;
    private final INativeDisplayRootService rootService;
    private final InputForwarder.InputSink fallback;
    private volatile boolean closed = false;
    // Whether the most recent write() went out the daemon-binder path (vs. the IPC fallback). For
    // latency diagnostics only; the worker thread is single-threaded so a plain volatile is enough.
    private volatile boolean lastWriteDirect = false;

    /**
     * @param vmId        the VM id, used by the daemon to find the running VM's input channel.
     * @param screenId    the screen this console is currently showing; picks between two screens'
     *                    absolute devices and their keyboards, and is ignored by the VM-wide
     *                    relative pointer alone. Sent on every channel, so which channels are per
     *                    screen stays {@link cn.classfun.droidvm.lib.store.vm.NativeDisplay}'s
     *                    decision rather than something this side has to be taught.
     * @param rootService daemon broker binder that writes the bytes; null disables the direct path.
     * @param fallback    sink used when the direct path is unavailable or errors.
     */
    public DirectInputSink(@NonNull String vmId, @NonNull Supplier<String> screenId,
                           @Nullable INativeDisplayRootService rootService,
                           @Nullable InputForwarder.InputSink fallback) {
        this.vmId = vmId;
        this.screenId = screenId;
        this.rootService = rootService;
        this.fallback = fallback;
    }

    @Override
    public boolean write(int channel, @NonNull byte[] data) {
        if (closed || channel < 0 || channel >= CHANNEL_COUNT) return false;
        if (rootService != null) {
            try {
                var screen = screenId.get();
                if (rootService.writeInput(vmId, screen == null ? "" : screen, channel, data)) {
                    lastWriteDirect = true;
                    return true;
                }
            } catch (Exception e) {
                Log.w(TAG, fmt("channel %d root forward failed: %s - falling back",
                    channel, e.getMessage()));
            }
        }
        lastWriteDirect = false;
        return fallback != null && fallback.write(channel, data);
    }

    /** True iff the most recent {@link #write} went out the daemon-binder path. Diagnostics only. */
    public boolean wasLastWriteDirect() {
        return lastWriteDirect;
    }

    /** True after {@link #close()} has been called. */
    public boolean isClosed() {
        return closed;
    }

    /** Rejects further writes. Owners must drain pending input before calling this. */
    public void close() {
        closed = true;
    }
}
