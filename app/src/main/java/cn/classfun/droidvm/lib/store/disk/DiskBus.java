// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.disk;

import androidx.annotation.NonNull;

import cn.classfun.droidvm.lib.store.enums.StringEnum;

public enum DiskBus implements StringEnum {
    VIRTIO,
    SCSI,
    PMEM,
    PFLASH,
    CDROM,
    /**
     * An optical drive on the first xHCI controller, for a guest without VirtIO drivers: the
     * {@link #CDROM} one is on a VirtIO SCSI controller, which the Windows installer cannot see.
     */
    USB_CDROM;

    /** Whether it is an optical drive, whose disc nothing writes to, on whichever controller. */
    public boolean isCdrom() {
        return this == CDROM || this == USB_CDROM;
    }

    @NonNull
    @Override
    public String getString() {
        return this == USB_CDROM ? "USB CDROM" : name();
    }
}
