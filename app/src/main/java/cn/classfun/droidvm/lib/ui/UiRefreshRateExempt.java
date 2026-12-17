// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

/**
 * Marker for activities that manage their own window refresh rate (e.g.
 * {@code VMNativeDisplayActivity}, which requests the guest-configured display
 * refresh rate rather than the panel's peak rate).
 *
 * <p>{@link UiRefreshRateApplier} skips any activity implementing this
 * interface.
 */
public interface UiRefreshRateExempt {
}
