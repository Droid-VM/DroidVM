// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.disk.create;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.EnumSet;

import cn.classfun.droidvm.lib.store.vm.VMBackend;

public final class DiskCompressTest {
    @Test
    public void crosvmSupportsDeflateAndZstdWhileAvfAndOptimizeRequireUncompressed() {
        assertEquals(
            EnumSet.of(DiskCompress.NONE, DiskCompress.DEFLATE, DiskCompress.ZSTD),
            DiskCompress.CROSVM_SUPPORTED
        );
        assertEquals(EnumSet.of(DiskCompress.NONE), DiskCompress.AVF_SUPPORTED);
        assertEquals(EnumSet.of(DiskCompress.NONE), DiskCompress.OPTIMIZE_SUPPORTED);

        assertTrue(DiskCompress.NONE.isCrosvmSupported());
        assertTrue(DiskCompress.DEFLATE.isCrosvmSupported());
        assertTrue(DiskCompress.ZSTD.isCrosvmSupported());

        assertTrue(DiskCompress.NONE.isAvfSupported());
        assertFalse(DiskCompress.DEFLATE.isAvfSupported());
        assertFalse(DiskCompress.ZSTD.isAvfSupported());

        // host.disk-defaults.v1 strictly allows "ask" | "none" for optimizeCompression.
        assertTrue(DiskCompress.NONE.isOptimizeSupported());
        assertFalse(DiskCompress.DEFLATE.isOptimizeSupported());
        assertFalse(DiskCompress.ZSTD.isOptimizeSupported());
    }

    @Test
    public void backendSupportMatchesCrosvmQemuAndAvf() {
        assertTrue(DiskCompress.DEFLATE.isSupportedBy(VMBackend.CROSVM));
        assertTrue(DiskCompress.ZSTD.isSupportedBy(VMBackend.CROSVM));
        assertTrue(DiskCompress.DEFLATE.isSupportedBy(VMBackend.QEMU));
        assertTrue(DiskCompress.ZSTD.isSupportedBy(VMBackend.QEMU));
        assertTrue(DiskCompress.NONE.isSupportedBy(VMBackend.AVF));
        assertFalse(DiskCompress.DEFLATE.isSupportedBy(VMBackend.AVF));
        assertFalse(DiskCompress.ZSTD.isSupportedBy(VMBackend.AVF));
    }

    @Test
    public void mapsQemuAndWireCompressionNames() {
        assertEquals(DiskCompress.NONE, DiskCompress.fromQemuType(null));
        assertEquals(DiskCompress.NONE, DiskCompress.fromQemuType("none"));
        assertEquals(DiskCompress.DEFLATE, DiskCompress.fromQemuType("zlib"));
        assertEquals(DiskCompress.ZSTD, DiskCompress.fromQemuType("zstd"));
        assertEquals(DiskCompress.NONE, DiskCompress.fromValue("none"));
        assertEquals(DiskCompress.DEFLATE, DiskCompress.fromValue("deflate"));
        assertEquals(DiskCompress.ZSTD, DiskCompress.fromValue("zstd"));
        assertNull(DiskCompress.fromValue("ask"));
    }
}
