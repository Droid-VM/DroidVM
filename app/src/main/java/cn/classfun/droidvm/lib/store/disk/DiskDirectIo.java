// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.disk;

import androidx.annotation.StringRes;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.store.enums.StringEnum;

/**
 * Whether crosvm bypasses the host page cache (O_DIRECT) for a disk image: the crosvm disk
 * parameters {@code direct} and {@code direct-write}, kept in the disk's options (see
 * {@link DiskIoOptions}). Raw images only: crosvm's qcow2 reader does unaligned I/O.
 */
public enum DiskDirectIo implements StringEnum {
    /** Everything through the page cache (crosvm's default). */
    OFF(R.string.edit_vm_disk_direct_off),
    /**
     * Reads bypass the page cache, writes go through it and reach the medium when the guest
     * flushes, as with QEMU cache=writeback: reads lose the double caching, writes keep their speed.
     */
    READS(R.string.edit_vm_disk_direct_reads),
    /** Reads and writes bypass the page cache: writes wait for the medium. */
    ALL(R.string.edit_vm_disk_direct_all);

    private final @StringRes int stringId;

    DiskDirectIo(@StringRes int stringId) {
        this.stringId = stringId;
    }

    @Override
    @StringRes
    public int getStringId() {
        return stringId;
    }
}
