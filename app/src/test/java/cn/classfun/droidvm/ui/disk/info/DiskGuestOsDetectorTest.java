// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.disk.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public final class DiskGuestOsDetectorTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void detectsRawExt4AsLinuxOnly() throws Exception {
        File f = tmp.newFile("linux.raw");
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
            raf.setLength(1024L * 1024L);
            raf.seek(1080L);
            raf.write(0x53);
            raf.write(0xEF);
        }
        DiskGuestOsDetector.Result r = DiskGuestOsDetector.detect(f.getAbsolutePath());
        assertTrue(r.isLinuxOnly());
        assertFalse(r.isWindowsOnly());
    }

    @Test
    public void detectsRawNtfsAsWindowsOnly() throws Exception {
        File f = tmp.newFile("win.raw");
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
            raf.setLength(1024L * 1024L);
            raf.seek(3L);
            raf.write("NTFS    ".getBytes(StandardCharsets.US_ASCII));
        }
        DiskGuestOsDetector.Result r = DiskGuestOsDetector.detect(f.getAbsolutePath());
        assertTrue(r.isWindowsOnly());
        assertFalse(r.isLinuxOnly());
    }

    @Test
    public void detectsDualBootGptAsBoth() throws Exception {
        File f = tmp.newFile("dual.raw");
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
            raf.setLength(4L * 1024L * 1024L);
            // GPT header at LBA 1 (offset 512)
            byte[] hdr = new byte[92];
            System.arraycopy("EFI PART".getBytes(StandardCharsets.US_ASCII), 0, hdr, 0, 8);
            ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
            bb.putLong(72, 2L);   // partition entries LBA 2
            bb.putInt(80, 4);     // 4 entries
            bb.putInt(84, 128);   // 128 bytes each
            raf.seek(512L);
            raf.write(hdr);

            // Entry 0: NTFS at LBA 2048..3071
            byte[] e0 = new byte[128];
            e0[0] = 0x01; // non-zero GUID
            ByteBuffer eb0 = ByteBuffer.wrap(e0).order(ByteOrder.LITTLE_ENDIAN);
            eb0.putLong(32, 2048L);
            eb0.putLong(40, 3071L);
            raf.seek(1024L);
            raf.write(e0);

            // Entry 1: ext4 at LBA 4096..5119
            byte[] e1 = new byte[128];
            e1[0] = 0x02;
            ByteBuffer eb1 = ByteBuffer.wrap(e1).order(ByteOrder.LITTLE_ENDIAN);
            eb1.putLong(32, 4096L);
            eb1.putLong(40, 5119L);
            raf.seek(1024L + 128L);
            raf.write(e1);

            // Write NTFS magic in partition 0
            raf.seek(2048L * 512L + 3L);
            raf.write("NTFS    ".getBytes(StandardCharsets.US_ASCII));
            // Write ext4 magic in partition 1
            raf.seek(4096L * 512L + 1080L);
            raf.write(0x53);
            raf.write(0xEF);
        }
        DiskGuestOsDetector.Result r = DiskGuestOsDetector.detect(f.getAbsolutePath());
        assertTrue(r.hasLinux);
        assertTrue(r.hasWindows);
        assertFalse(r.isLinuxOnly());
        assertFalse(r.isWindowsOnly());
    }

    @Test
    public void detectsOverlayQcow2WithRelativeBackingFile() throws Exception {
        File base = tmp.newFile("win-base.raw");
        try (RandomAccessFile raf = new RandomAccessFile(base, "rw")) {
            raf.setLength(1024L * 1024L);
            raf.seek(3L);
            raf.write("NTFS    ".getBytes(StandardCharsets.US_ASCII));
        }

        // Minimal QCOW2 v3 overlay pointing to relative backing file "win-base.raw"
        File overlay = tmp.newFile("win-overlay.qcow2");
        byte[] backingName = base.getName().getBytes(StandardCharsets.UTF_8);
        try (RandomAccessFile raf = new RandomAccessFile(overlay, "rw")) {
            int clusterSize = 65536;
            raf.setLength(clusterSize * 2L);
            ByteBuffer hdr = ByteBuffer.allocate(104).order(ByteOrder.BIG_ENDIAN);
            hdr.putInt(0, 0x514649fb); // QFI\xfb
            hdr.putInt(4, 3);          // version 3
            hdr.putLong(8, 128L);      // backing_file_offset
            hdr.putInt(16, backingName.length);
            hdr.putInt(20, 16);        // cluster_bits (64 KiB)
            hdr.putLong(24, 1024L * 1024L);
            hdr.putInt(32, 0);         // crypt_method = none
            hdr.putInt(36, 1);         // l1_size = 1
            hdr.putLong(40, clusterSize); // l1_table_offset
            hdr.putInt(96, 4);         // refcount_order = 16-bit
            hdr.putInt(100, 104);      // header_length
            raf.seek(0L);
            raf.write(hdr.array());
            raf.seek(128L);
            raf.write(backingName);
        }

        DiskGuestOsDetector.Result r = DiskGuestOsDetector.detect(overlay.getAbsolutePath());
        assertTrue(r.isWindowsOnly());
        assertFalse(r.isLinuxOnly());
    }

    @Test
    public void returnsUnknownForEmptyOrMissingFile() throws Exception {
        File f = tmp.newFile("empty.raw");
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
            raf.setLength(1024L * 1024L);
        }
        assertEquals(DiskGuestOsDetector.Result.UNKNOWN, DiskGuestOsDetector.detect(f.getAbsolutePath()));
        assertEquals(DiskGuestOsDetector.Result.UNKNOWN, DiskGuestOsDetector.detect("/nonexistent/disk.qcow2"));
    }
}
