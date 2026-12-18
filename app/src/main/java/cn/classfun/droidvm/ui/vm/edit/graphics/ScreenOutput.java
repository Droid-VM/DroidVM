// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.edit.graphics;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.store.enums.StringEnum;
import cn.classfun.droidvm.lib.store.vm.DisplayExporter;

/**
 * What the local and network output pickers list. Not {@link DisplayExporter} itself: its NONE is
 * labelled "Sink (discard)", which reads as a destination, while here "None" means this kind of
 * output is simply not used. The pickers list subsets -- NONE/NATIVE/KMS locally, NONE/VNC/WEBRTC
 * over the network -- and every constant maps to the exporter it stores as.
 */
enum ScreenOutput implements StringEnum {
    NONE(DisplayExporter.NONE, R.string.create_vm_output_none),
    NATIVE(DisplayExporter.NATIVE, R.string.create_vm_screen_exporter_native),
    KMS(DisplayExporter.KMS, R.string.create_vm_screen_exporter_kms),
    VNC(DisplayExporter.VNC, R.string.create_vm_screen_exporter_vnc),
    WEBRTC(DisplayExporter.WEBRTC, R.string.create_vm_screen_exporter_webrtc);

    static final ScreenOutput[] LOCAL_GPU = {NONE, NATIVE, KMS};
    static final ScreenOutput[] LOCAL_FB = {NONE, NATIVE};
    static final ScreenOutput[] NETWORK = {NONE, VNC, WEBRTC};

    final DisplayExporter exporter;
    private final @StringRes int stringId;

    ScreenOutput(@NonNull DisplayExporter exporter, @StringRes int stringId) {
        this.exporter = exporter;
        this.stringId = stringId;
    }

    @Override
    @StringRes
    public int getStringId() {
        return stringId;
    }

    @NonNull
    static ScreenOutput of(@NonNull DisplayExporter exporter) {
        for (var value : values())
            if (value.exporter == exporter) return value;
        return NONE;
    }
}
