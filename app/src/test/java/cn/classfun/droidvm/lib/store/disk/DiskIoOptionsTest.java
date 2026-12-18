// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.lib.store.disk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class DiskIoOptionsTest {
    @Test public void readsTheControlsFromTheOptions() {
        var options = "lock=false, async_executor=uring,Multiple-Workers,direct=true,direct-write=false";
        assertTrue(DiskIoOptions.uring(options));
        assertTrue(DiskIoOptions.multipleWorkers(options));
        assertEquals(DiskDirectIo.READS, DiskIoOptions.directIo(options));
        assertEquals(DiskDirectIo.ALL, DiskIoOptions.directIo("o_direct=true"));
        assertEquals(DiskDirectIo.OFF, DiskIoOptions.directIo("direct=false,direct-write=false"));
        assertFalse(DiskIoOptions.uring("async-executor=epoll"));
        assertFalse(DiskIoOptions.multipleWorkers(""));
    }

    @Test public void writesKeepEverythingElseInPlace() {
        var options = "block-size=4096,async-executor=epoll,id=abc";
        assertEquals("block-size=4096,async-executor=uring,id=abc", DiskIoOptions.withUring(options, true));
        assertEquals("block-size=4096,id=abc", DiskIoOptions.withUring(options, false));
        assertEquals("id=abc,multiple-workers=true", DiskIoOptions.withMultipleWorkers("id=abc", true));
        assertEquals("id=abc,direct=true,direct-write=false",
            DiskIoOptions.withDirectIo("id=abc", DiskDirectIo.READS));
        assertEquals("id=abc,direct=true",
            DiskIoOptions.withDirectIo("id=abc,direct=true,direct-write=false", DiskDirectIo.ALL));
        assertEquals("id=abc", DiskIoOptions.withDirectIo("o_direct=true,id=abc,direct_write=false", DiskDirectIo.OFF));
    }

    @Test public void directIoIsNotForQcow2() {
        assertFalse(DiskIoOptions.directIoAllowed("/data/media/0/DroidVM/win.QCOW2"));
        assertTrue(DiskIoOptions.directIoAllowed("/data/media/0/DroidVM/winf2fs/bootdisk.img"));
    }
}
