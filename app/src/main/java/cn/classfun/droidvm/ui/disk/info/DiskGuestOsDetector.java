// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.disk.info;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.Inflater;

/**
 * Fast, read-only, zero-dependency detector that identifies whether a raw or QCOW2 v2/v3
 * disk image contains a Linux guest, a Windows guest, both, or neither/unknown.
 */
public final class DiskGuestOsDetector {

    public static final class Result {
        public static final Result UNKNOWN = new Result(false, false);

        public final boolean hasLinux;
        public final boolean hasWindows;

        public Result(boolean hasLinux, boolean hasWindows) {
            this.hasLinux = hasLinux;
            this.hasWindows = hasWindows;
        }

        public boolean isLinuxOnly() {
            return hasLinux && !hasWindows;
        }

        public boolean isWindowsOnly() {
            return hasWindows && !hasLinux;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Result)) return false;
            Result r = (Result) o;
            return hasLinux == r.hasLinux && hasWindows == r.hasWindows;
        }

        @Override
        public int hashCode() {
            return (hasLinux ? 1 : 0) | (hasWindows ? 2 : 0);
        }
    }

    // Well-known GPT Partition Type GUIDs (stored in standard mixed-endian GPT layout as hex strings)
    private static final Set<String> LINUX_GPT_GUIDS = new HashSet<>(Arrays.asList(
        "0fc63daf-8483-4772-8e79-3d69d8477de4", // Linux filesystem data
        "b921b045-1df0-41c3-af44-4c6f280d3fae", // Linux root (ARM64)
        "4f68bce3-e8cd-4db1-96e7-fbcaf984b709", // Linux root (x86-64)
        "69dad710-2ce4-4e3c-b16c-21a1d49abed3", // Linux root (ARM)
        "44479540-f297-41b2-9af7-d131d5f0458a", // Linux root (x86)
        "72ec70a6-cf74-40e6-bd49-4bda08e8f224", // Linux root (RISC-V 64)
        "0657fd6d-a4ab-43c4-84e5-0933c84b4f4f", // Linux swap
        "e6d6d379-f507-44c2-a23c-238f2a3df928", // Linux LVM
        "a19d880f-05fc-4d3b-a006-743f0f84911e", // Linux RAID
        "933ac7e1-2eb4-4f13-b844-0e14e2aef915", // Linux /home
        "4d21b016-b534-45c2-a9fb-5c16e091fd2d", // Linux /var
        "8484680c-9521-48c6-9c11-b0720656f69e"  // Linux /usr (ARM64)
    ));

    private static final String GPT_MICROSOFT_RESERVED = "e3c9e316-0b5c-4db8-817d-f92df00215ae";

    private DiskGuestOsDetector() {}

    @NonNull
    public static Result detect(@Nullable String path) {
        if (path == null || path.isEmpty()) return Result.UNKNOWN;
        File file = new File(path);
        if (!file.isFile() || !file.canRead() || file.length() < 512L) {
            return Result.UNKNOWN;
        }
        try (VirtualDiskReader disk = new VirtualDiskReader(file)) {
            return detect(disk);
        } catch (Exception ignored) {
            return Result.UNKNOWN;
        }
    }

    @NonNull
    private static Result detect(@NonNull VirtualDiskReader disk) {
        boolean hasLinux = false;
        boolean hasWindows = false;

        // 1. Try GPT (512-byte and 4096-byte sectors)
        boolean parsedGpt = false;
        for (long sectorSize : new long[]{512L, 4096L}) {
            if (disk.virtualSize < sectorSize * 4L) continue;
            byte[] hdr = disk.readSlice(sectorSize, 92);
            if (hdr == null || !matchesAscii(hdr, 0, "EFI PART")) continue;
            ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
            long partLba = bb.getLong(72);
            int numParts = bb.getInt(80);
            int entrySize = bb.getInt(84);
            if (numParts <= 0 || numParts > 256 || entrySize < 128 || entrySize > 1024) continue;
            long tableBytes = (long) numParts * entrySize;
            if (tableBytes > 256L * 1024L) continue;
            byte[] table = disk.readSlice(partLba * sectorSize, (int) tableBytes);
            if (table == null) continue;

            parsedGpt = true;
            ByteBuffer tableBb = ByteBuffer.wrap(table).order(ByteOrder.LITTLE_ENDIAN);
            boolean hasMsr = false;
            boolean hasNtfs = false;
            for (int i = 0; i < numParts; i++) {
                int off = i * entrySize;
                if (isAllZero(table, off, 16)) continue;
                String typeGuid = formatGptGuid(table, off);
                long firstLba = tableBb.getLong(off + 32);
                long lastLba = tableBb.getLong(off + 40);
                if (lastLba < firstLba) continue;
                long partOffset = firstLba * sectorSize;
                long partLen = (lastLba - firstLba + 1L) * sectorSize;

                if (GPT_MICROSOFT_RESERVED.equals(typeGuid)) {
                    hasMsr = true;
                }
                if (LINUX_GPT_GUIDS.contains(typeGuid)) {
                    hasLinux = true;
                }
                FsKind kind = probeFilesystem(disk, partOffset, partLen);
                if (kind == FsKind.LINUX) {
                    hasLinux = true;
                } else if (kind == FsKind.NTFS) {
                    hasNtfs = true;
                    hasWindows = true;
                }
            }
            if (hasMsr && hasNtfs) {
                hasWindows = true;
            }
            break;
        }

        // 2. Fallback to MBR partitions if not GPT
        boolean parsedMbr = false;
        if (!parsedGpt && disk.virtualSize >= 512L) {
            byte[] mbr = disk.readSlice(0L, 512);
            if (mbr != null && (mbr[510] & 0xFF) == 0x55 && (mbr[511] & 0xFF) == 0xAA) {
                for (int i = 0; i < 4; i++) {
                    int off = 446 + i * 16;
                    int type = mbr[off + 4] & 0xFF;
                    if (type == 0 || type == 0xEE) continue;
                    long startLba = u32le(mbr, off + 8);
                    long sectors = u32le(mbr, off + 12);
                    if (startLba == 0 || sectors == 0) continue;
                    parsedMbr = true;
                    long partOffset = startLba * 512L;
                    long partLen = sectors * 512L;
                    if (type == 0x82 || type == 0x83 || type == 0x8E || type == 0xFD) {
                        hasLinux = true;
                    }
                    FsKind kind = probeFilesystem(disk, partOffset, partLen);
                    if (kind == FsKind.LINUX) {
                        hasLinux = true;
                    } else if (kind == FsKind.NTFS) {
                        hasWindows = true;
                    }
                }
            }
        }

        // 3. Fallback to unpartitioned filesystem image (e.g. raw ext4 / btrfs / xfs / ntfs)
        if (!parsedGpt && !parsedMbr) {
            FsKind kind = probeFilesystem(disk, 0L, disk.virtualSize);
            if (kind == FsKind.LINUX) {
                hasLinux = true;
            } else if (kind == FsKind.NTFS) {
                hasWindows = true;
            }
        }

        return new Result(hasLinux, hasWindows);
    }

    private enum FsKind {
        NONE,
        LINUX,
        NTFS
    }

    @NonNull
    private static FsKind probeFilesystem(@NonNull VirtualDiskReader disk, long offset, long length) {
        if (length < 512L || offset < 0 || offset >= disk.virtualSize) return FsKind.NONE;

        byte[] head = disk.readSlice(offset, (int) Math.min(2048L, length));
        if (head != null) {
            // NTFS boot sector
            if (head.length >= 11 && matchesAscii(head, 3, "NTFS    ")) {
                return FsKind.NTFS;
            }
            // XFS
            if (head.length >= 4 && matchesAscii(head, 0, "XFSB")) {
                return FsKind.LINUX;
            }
            // SquashFS
            if (head.length >= 4 && (matchesAscii(head, 0, "hsqs") || matchesAscii(head, 0, "sqsh"))) {
                return FsKind.LINUX;
            }
            // LUKS
            if (head.length >= 6
                && head[0] == 'L' && head[1] == 'U' && head[2] == 'K' && head[3] == 'S'
                && (head[4] & 0xFF) == 0xBA && (head[5] & 0xFF) == 0xBE) {
                return FsKind.LINUX;
            }
            // LVM2 PV
            if (head.length >= 520 && matchesAscii(head, 512, "LABELONE")) {
                return FsKind.LINUX;
            }
            // ext2 / ext3 / ext4 superblock magic 0xEF53 at +1080
            if (head.length >= 1082
                && (head[1080] & 0xFF) == 0x53 && (head[1081] & 0xFF) == 0xEF) {
                return FsKind.LINUX;
            }
            // F2FS magic 0xF2F52010 at +1024
            if (head.length >= 1028
                && (head[1024] & 0xFF) == 0x10 && (head[1025] & 0xFF) == 0x20
                && (head[1026] & 0xFF) == 0xF5 && (head[1027] & 0xFF) == 0xF2) {
                return FsKind.LINUX;
            }
            // EROFS magic 0xE0F5E1E2 at +1024
            if (head.length >= 1028
                && (head[1024] & 0xFF) == 0xE2 && (head[1025] & 0xFF) == 0xE1
                && (head[1026] & 0xFF) == 0xF5 && (head[1027] & 0xFF) == 0xE0) {
                return FsKind.LINUX;
            }
        }

        // Linux swap (4K page)
        if (length >= 4096L) {
            byte[] swap4k = disk.readSlice(offset + 4086L, 10);
            if (swap4k != null && (matchesAscii(swap4k, 0, "SWAPSPACE2") || matchesAscii(swap4k, 0, "SWAP-SPACE"))) {
                return FsKind.LINUX;
            }
        }

        // Btrfs superblock magic "_BHRfS_M" at +65600
        if (length >= 65608L) {
            byte[] btrfs = disk.readSlice(offset + 65600L, 8);
            if (btrfs != null && matchesAscii(btrfs, 0, "_BHRfS_M")) {
                return FsKind.LINUX;
            }
        }

        return FsKind.NONE;
    }

    private static boolean matchesAscii(@NonNull byte[] buf, int offset, @NonNull String expected) {
        if (offset < 0 || offset + expected.length() > buf.length) return false;
        for (int i = 0; i < expected.length(); i++) {
            if ((buf[offset + i] & 0xFF) != expected.charAt(i)) return false;
        }
        return true;
    }

    private static boolean isAllZero(@NonNull byte[] buf, int offset, int len) {
        for (int i = 0; i < len; i++) {
            if (buf[offset + i] != 0) return false;
        }
        return true;
    }

    private static long u32le(@NonNull byte[] buf, int offset) {
        return ((long) (buf[offset] & 0xFF))
            | (((long) (buf[offset + 1] & 0xFF)) << 8)
            | (((long) (buf[offset + 2] & 0xFF)) << 16)
            | (((long) (buf[offset + 3] & 0xFF)) << 24);
    }

    @NonNull
    private static String formatGptGuid(@NonNull byte[] buf, int off) {
        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        int d1 = bb.getInt(off);
        short d2 = bb.getShort(off + 4);
        short d3 = bb.getShort(off + 6);
        return String.format(
            java.util.Locale.ROOT,
            "%08x-%04x-%04x-%02x%02x-%02x%02x%02x%02x%02x%02x",
            d1, d2 & 0xFFFF, d3 & 0xFFFF,
            buf[off + 8] & 0xFF, buf[off + 9] & 0xFF,
            buf[off + 10] & 0xFF, buf[off + 11] & 0xFF,
            buf[off + 12] & 0xFF, buf[off + 13] & 0xFF,
            buf[off + 14] & 0xFF, buf[off + 15] & 0xFF
        );
    }

    /**
     * Minimal read-only virtual block reader supporting raw files and QCOW2 v2/v3
     * images (standalone or backing-file overlays, uncompressed and deflate-compressed clusters).
     */
    private static final class VirtualDiskReader implements Closeable {
        private static final int MAX_BACKING_DEPTH = 32;
        private final RandomAccessFile raf;
        private final long fileLength;
        final long virtualSize;
        private final boolean qcow2;
        private final int clusterBits;
        private final int clusterSize;
        private final int l2Entries;
        private final long[] l1;
        @Nullable
        private final VirtualDiskReader backing;
        private final Map<Long, long[]> l2Cache = new HashMap<>();

        VirtualDiskReader(@NonNull File file) throws IOException {
            this(file, 0);
        }

        private VirtualDiskReader(@NonNull File file, int depth) throws IOException {
            if (depth >= MAX_BACKING_DEPTH) {
                throw new IOException("QCOW2 backing chain too deep");
            }
            raf = new RandomAccessFile(file, "r");
            VirtualDiskReader parentReader = null;
            try {
                fileLength = raf.length();
                byte[] hdr = new byte[(int) Math.min(104L, fileLength)];
                raf.seek(0L);
                raf.readFully(hdr);

                if (hdr.length >= 72
                    && hdr[0] == 'Q' && hdr[1] == 'F' && hdr[2] == 'I' && (hdr[3] & 0xFF) == 0xFB) {
                    ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN);
                    int version = bb.getInt(4);
                    long backingOffset = bb.getLong(8);
                    int backingSize = bb.getInt(16);
                    int cBits = bb.getInt(20);
                    long vSize = bb.getLong(24);
                    int crypt = bb.getInt(32);
                    int l1Size = bb.getInt(36);
                    long l1Offset = bb.getLong(40);
                    if ((version != 2 && version != 3) || crypt != 0
                        || cBits < 9 || cBits > 21 || l1Size <= 0 || l1Size > 1_048_576) {
                        throw new IOException("Unsupported QCOW2 configuration");
                    }
                    qcow2 = true;
                    clusterBits = cBits;
                    clusterSize = 1 << cBits;
                    l2Entries = clusterSize / 8;
                    virtualSize = vSize;
                    if (backingOffset != 0L || backingSize != 0) {
                        if (backingOffset < 72L || backingSize <= 0 || backingSize > 1023
                            || backingOffset + backingSize > clusterSize) {
                            throw new IOException("Invalid QCOW2 backing file header");
                        }
                        byte[] rawBacking = new byte[backingSize];
                        if (!readExact(backingOffset, rawBacking, 0, backingSize)) {
                            throw new IOException("Failed to read QCOW2 backing file path");
                        }
                        String backingPath = new String(rawBacking, StandardCharsets.UTF_8);
                        File backingFile = backingPath.startsWith("/")
                            ? new File(backingPath)
                            : new File(file.getParentFile(), backingPath);
                        parentReader = new VirtualDiskReader(backingFile, depth + 1);
                    }
                    backing = parentReader;
                    byte[] l1Raw = new byte[l1Size * 8];
                    if (!readExact(l1Offset, l1Raw, 0, l1Raw.length)) {
                        throw new IOException("Failed to read QCOW2 L1 table");
                    }
                    l1 = new long[l1Size];
                    ByteBuffer l1bb = ByteBuffer.wrap(l1Raw).order(ByteOrder.BIG_ENDIAN);
                    for (int i = 0; i < l1Size; i++) {
                        l1[i] = l1bb.getLong(i * 8);
                    }
                } else {
                    qcow2 = false;
                    clusterBits = 0;
                    clusterSize = 0;
                    l2Entries = 0;
                    l1 = null;
                    backing = null;
                    virtualSize = fileLength;
                }
            } catch (IOException | RuntimeException e) {
                if (parentReader != null) {
                    try {
                        parentReader.close();
                    } catch (IOException ignored) {
                    }
                }
                try {
                    raf.close();
                } catch (IOException ignored) {
                }
                throw e;
            }
        }

        @Nullable
        byte[] readSlice(long offset, int length) {
            if (length <= 0 || offset < 0 || offset >= virtualSize) return null;
            int toRead = (int) Math.min(length, virtualSize - offset);
            byte[] out = new byte[toRead];
            return readInto(offset, out, 0, toRead) ? out : null;
        }

        private boolean readInto(long offset, byte[] out, int dstOff, int length) {
            if (length <= 0 || offset < 0 || offset >= virtualSize) return true;
            int toRead = (int) Math.min(length, virtualSize - offset);
            if (!qcow2) {
                return readExact(offset, out, dstOff, toRead);
            }
            int done = 0;
            while (done < toRead) {
                long cur = offset + done;
                long clusterIdx = cur >>> clusterBits;
                int inCluster = (int) (cur & (clusterSize - 1));
                int chunk = Math.min(toRead - done, clusterSize - inCluster);

                long l1Idx = clusterIdx / l2Entries;
                int l2Idx = (int) (clusterIdx % l2Entries);
                if (l1Idx < 0 || l1Idx >= l1.length) {
                    if (backing != null && !backing.readInto(cur, out, dstOff + done, chunk)) return false;
                    done += chunk;
                    continue;
                }
                long l2Off = l1[(int) l1Idx] & 0x00fffffffffffe00L;
                if (l2Off == 0) {
                    if (backing != null && !backing.readInto(cur, out, dstOff + done, chunk)) return false;
                    done += chunk;
                    continue;
                }
                long[] l2 = loadL2(l2Off);
                if (l2 == null) return false;
                long entry = l2[l2Idx];
                if ((entry & (1L << 62)) != 0) {
                    byte[] inflated = readCompressedCluster(entry);
                    if (inflated == null) return false;
                    System.arraycopy(inflated, inCluster, out, dstOff + done, chunk);
                    done += chunk;
                    continue;
                }
                if ((entry & 1L) != 0) {
                    done += chunk;
                    continue;
                }
                long hostCluster = entry & 0x00fffffffffffe00L;
                if (hostCluster == 0) {
                    if (backing != null && !backing.readInto(cur, out, dstOff + done, chunk)) return false;
                } else if (!readExact(hostCluster + inCluster, out, dstOff + done, chunk)) {
                    return false;
                }
                done += chunk;
            }
            return true;
        }

        @Nullable
        private byte[] readCompressedCluster(long entry) {
            int x = 62 - (clusterBits - 8);
            long csizeMask = (1L << (clusterBits - 8)) - 1L;
            long hostOff = entry & ((1L << x) - 1L);
            long nbSectors = ((entry >>> x) & csizeMask) + 1L;
            long rawLenLong = nbSectors * 512L - (hostOff & 511L);
            if (rawLenLong <= 0 || rawLenLong > clusterSize * 2L || hostOff >= fileLength) {
                return null;
            }
            int rawLen = (int) Math.min(rawLenLong, fileLength - hostOff);
            byte[] compressed = new byte[rawLen];
            if (!readExact(hostOff, compressed, 0, rawLen)) return null;
            byte[] out = new byte[clusterSize];
            Inflater inflater = new Inflater(true);
            try {
                inflater.setInput(compressed);
                int total = 0;
                while (total < out.length && !inflater.finished()) {
                    int n = inflater.inflate(out, total, out.length - total);
                    if (n == 0) break;
                    total += n;
                }
                return out;
            } catch (Exception e) {
                return null;
            } finally {
                inflater.end();
            }
        }

        @Nullable
        private long[] loadL2(long l2Off) {
            long[] cached = l2Cache.get(l2Off);
            if (cached != null) return cached;
            if (l2Cache.size() >= 32) l2Cache.clear();
            byte[] raw = new byte[clusterSize];
            if (!readExact(l2Off, raw, 0, raw.length)) return null;
            long[] entries = new long[l2Entries];
            ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
            for (int i = 0; i < l2Entries; i++) {
                entries[i] = bb.getLong(i * 8);
            }
            l2Cache.put(l2Off, entries);
            return entries;
        }

        private boolean readExact(long offset, byte[] buf, int dstOff, int len) {
            if (offset < 0 || offset + len > fileLength) return false;
            try {
                raf.seek(offset);
                raf.readFully(buf, dstOff, len);
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        @Override
        public void close() throws IOException {
            try {
                if (backing != null) backing.close();
            } finally {
                raf.close();
            }
        }
    }
}
