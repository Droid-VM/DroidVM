// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.vm;

import androidx.annotation.StringRes;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.store.enums.StringEnum;

/**
 * Who consumes one screen's frames -- the export side of a {@link VMScreenConfig} binding.
 * <p>
 * A screen has one exporter, its primary output. A network viewer beside the native display is
 * not a second exporter but the screen's {@code mirror} ({@link VMScreenConfig#getMirror}), so
 * every reader of this value keeps finding the output that paces the guest. crosvm refuses two
 * presenters or two network viewers on one screen, so the editor never writes either.
 * <p>
 * The names are persisted, so they are the stable part; they say nothing about which screen
 * the binding is on, because that is the key the binding is stored under.
 */
public enum DisplayExporter implements StringEnum {
    // Declaration order is the picker's row order: EnumPicker.autoItems() walks
    // getEnumConstants() and appends, with no comparator anywhere. So the two exporters lead and
    // the sink comes last. Reordering is safe because nothing here is ordinal-shaped -- the
    // stored value is name().toLowerCase(), nothing in the tree reads ordinal() or getValue() on
    // this enum, and the picker's initial selection is set by configure(cls, value) rather than
    // by which constant happens to be first.
    NATIVE(1, "native", R.string.create_vm_screen_exporter_native),
    VNC(2, "vnc", R.string.create_vm_screen_exporter_vnc),
    // crosvm's own WebRTC endpoint: a viewer page plus hardware-encoded H.264/H.265 for browsers.
    // crosvm only; input rides the page's DataChannel into crosvm's per-binding devices.
    WEBRTC(4, "webrtc", R.string.create_vm_screen_exporter_webrtc),
    // The panel itself: crosvm scans the guest out over DRM/KMS while the daemon holds the
    // Android display stack stopped. Only gpu-0, crosvm only, and no other exporter beside it
    // (crosvm swaps its whole backend list for KMS). There is no console for it in this app --
    // the phone screen is the console -- so the console chooser skips it.
    KMS(3, "kms", R.string.create_vm_screen_exporter_kms),
    // Unlike the NONE sentinels of the other persisted enums, this one is a real, selectable
    // choice: a screen nobody is watching is a state, not a fault -- crosvm accepts it too. So
    // it carries a label instead of R.string.nullptr; a nullptr entry reports isDisplay() ==
    // false and EnumPicker.autoItems() would drop it from the picker. The label says sink rather
    // than none because the screen still exists and still produces frames; they go nowhere.
    NONE(0, "none", R.string.create_vm_screen_exporter_none);

    private final int value;
    private final String name;
    private final @StringRes int stringId;

    DisplayExporter(int value, String name, @StringRes int stringId) {
        this.value = value;
        this.name = name;
        this.stringId = stringId;
    }

    @SuppressWarnings("unused")
    public int getValue() {
        return value;
    }

    @SuppressWarnings("unused")
    public String getName() {
        return name;
    }

    @Override
    @StringRes
    public int getStringId() {
        return stringId;
    }

    @Override
    public boolean isDisplay() {
        return stringId != R.string.nullptr;
    }
}
