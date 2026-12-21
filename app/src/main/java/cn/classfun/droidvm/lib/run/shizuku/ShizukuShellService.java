// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.run.shizuku;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.system.Os;
import android.util.Log;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.tukaani.xz.XZInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import cn.classfun.droidvm.lib.Constants;
import cn.classfun.droidvm.lib.archive.TarReader;
import cn.classfun.droidvm.lib.crypt.HashFile;

/**
 * Shizuku UserService running in the adb shell (uid 2000) process.
 *
 * <p>Provides shell execution, file access under /data/local/tmp/droidvm,
 * and direct APK asset/prebuilt extraction without staging on /sdcard.
 */
@Keep
public final class ShizukuShellService extends IShizukuShellService.Stub {
    private static final String TAG = "ShizukuShellService";
    public static final String KEY_EXIT_CODE = "exitCode";
    public static final String KEY_OUT = "out";
    public static final String KEY_ERR = "err";
    public static final String KEY_BRIDGE_PORT = "port";
    public static final String KEY_BRIDGE_TOKEN = "token";

    private final Map<String, Integer> bridgeExitCodes = Collections.synchronizedMap(
        new LinkedHashMap<String, Integer>(32, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                return size() > 32;
            }
        }
    );

    @Keep
    public ShizukuShellService() {
    }

    @Keep
    public ShizukuShellService(@Nullable Context context) {
    }

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public Bundle exec(String command) {
        var bundle = new Bundle();
        var outLines = new ArrayList<String>();
        var errLines = new ArrayList<String>();
        int exitCode = -1;
        try {
            var proc = new ProcessBuilder("/system/bin/sh", "-c", command == null ? "" : command)
                .start();
            var outThread = new Thread(() -> readLines(proc.getInputStream(), outLines));
            var errThread = new Thread(() -> readLines(proc.getErrorStream(), errLines));
            outThread.start();
            errThread.start();
            exitCode = proc.waitFor();
            outThread.join(5000);
            errThread.join(5000);
        } catch (Throwable t) {
            errLines.add(t.getMessage() != null ? t.getMessage() : t.toString());
        }
        bundle.putInt(KEY_EXIT_CODE, exitCode);
        bundle.putStringArray(KEY_OUT, outLines.toArray(new String[0]));
        bundle.putStringArray(KEY_ERR, errLines.toArray(new String[0]));
        return bundle;
    }

    private static void readLines(@NonNull InputStream in, @NonNull List<String> dest) {
        try (var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                dest.add(line);
            }
        } catch (IOException ignored) {
        }
    }

    @Override
    public boolean writeFile(String path, byte[] data, int mode) {
        if (path == null || data == null) return false;
        try {
            var target = new File(path);
            var parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
            var tmp = new File(parent, fmt("%s.tmp", target.getName()));
            try (var os = new FileOutputStream(tmp)) {
                os.write(data);
                os.getFD().sync();
            }
            if (mode > 0) {
                try {
                    Os.chmod(tmp.getAbsolutePath(), mode);
                } catch (Throwable ignored) {
                }
            }
            return tmp.renameTo(target);
        } catch (Throwable t) {
            Log.e(TAG, fmt("writeFile failed: %s", path), t);
            return false;
        }
    }

    @Override
    public byte[] readFile(String path) {
        if (path == null) return null;
        var file = new File(path);
        if (!file.isFile()) return null;
        try (var in = new FileInputStream(file);
             var out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Throwable t) {
            Log.w(TAG, fmt("readFile failed: %s", path), t);
            return null;
        }
    }

    @Override
    public String[] listFiles(String dirPath) {
        if (dirPath == null) return new String[0];
        var dir = new File(dirPath);
        var names = dir.list();
        return names != null ? names : new String[0];
    }

    @Override
    public boolean fileExists(String path) {
        return path != null && new File(path).exists();
    }

    @Override
    public long fileLength(String path) {
        if (path == null) return 0L;
        var f = new File(path);
        return f.isFile() ? f.length() : 0L;
    }

    @Override
    public byte[] readFileRange(String path, long offset, int maxLen) {
        if (path == null || offset < 0 || maxLen <= 0) return new byte[0];
        var f = new File(path);
        if (!f.isFile()) return new byte[0];
        int capped = Math.min(maxLen, 65536);
        try (var raf = new RandomAccessFile(f, "r")) {
            long len = raf.length();
            if (offset >= len) return new byte[0];
            raf.seek(offset);
            int toRead = (int) Math.min(capped, len - offset);
            byte[] buf = new byte[toRead];
            int n = raf.read(buf);
            if (n <= 0) return new byte[0];
            if (n == buf.length) return buf;
            byte[] slice = new byte[n];
            System.arraycopy(buf, 0, slice, 0, n);
            return slice;
        } catch (Throwable t) {
            Log.w(TAG, fmt("readFileRange failed: %s", path), t);
            return new byte[0];
        }
    }

    @Override
    @SuppressLint("SetWorldReadable")
    public String extractBinariesFromApk(String apkPath, String destRoot, String abi, String[] names) {
        if (apkPath == null || destRoot == null || abi == null || names == null) {
            return "Invalid arguments";
        }
        try (var zip = new ZipFile(apkPath)) {
            var root = new File(destRoot);
            var binDir = new File(root, "bin");
            if (!binDir.isDirectory() && !binDir.mkdirs()) {
                return fmt("Failed to mkdir %s", binDir);
            }
            var localHashFile = new File(root, "hash.json");
            var localHash = HashFile.loadOrCreate(localHashFile);
            for (var name : names) {
                var entryPath = pathJoin("assets", "bin", abi, name);
                ZipEntry entry = zip.getEntry(entryPath);
                if (entry == null) continue;
                var expectedHash = sha256(zip.getInputStream(entry));
                var tgtFile = new File(binDir, name);
                if (tgtFile.isFile()) {
                    var currentHash = sha256File(tgtFile);
                    if (expectedHash.equalsIgnoreCase(currentHash)) continue;
                }
                var staged = new File(binDir, fmt("%s.extract", name));
                try (var in = zip.getInputStream(entry); var out = new FileOutputStream(staged)) {
                    copyStream(in, out);
                }
                staged.setReadable(true, false);
                staged.setExecutable(true, false);
                if (!staged.renameTo(tgtFile)) {
                    staged.delete();
                    return fmt("Failed to install %s", tgtFile);
                }
                localHash.put(pathJoin("bin", name), expectedHash);
            }
            localHash.save(localHashFile);
            return null;
        } catch (Throwable t) {
            Log.e(TAG, "extractBinariesFromApk failed", t);
            return t.getMessage() != null ? t.getMessage() : t.toString();
        }
    }

    @Override
    @SuppressLint("SetWorldReadable")
    public String extractLibrariesFromDir(String nativeLibDir, String destRoot) {
        if (nativeLibDir == null || destRoot == null) return "Invalid arguments";
        try {
            var srcDir = new File(nativeLibDir);
            var srcFiles = srcDir.listFiles((dir, name) -> name.endsWith(".so"));
            if (srcFiles == null || srcFiles.length == 0) return null;
            var dstDir = new File(destRoot, "lib");
            if (!dstDir.isDirectory() && !dstDir.mkdirs()) {
                return fmt("Failed to mkdir %s", dstDir);
            }
            for (var src : srcFiles) {
                var dst = new File(dstDir, src.getName());
                if (dst.isFile() && dst.length() == src.length()) {
                    if (sha256File(src).equalsIgnoreCase(sha256File(dst))) continue;
                }
                var staged = new File(dstDir, fmt("%s.extract", src.getName()));
                try (var in = new FileInputStream(src); var out = new FileOutputStream(staged)) {
                    copyStream(in, out);
                }
                staged.setReadable(true, false);
                if (!staged.renameTo(dst)) {
                    staged.delete();
                    return fmt("Failed to install %s", dst);
                }
            }
            return null;
        } catch (Throwable t) {
            Log.e(TAG, "extractLibrariesFromDir failed", t);
            return t.getMessage() != null ? t.getMessage() : t.toString();
        }
    }

    private static final class PrebuiltPack {
        @NonNull final String archiveAsset;
        @NonNull final String hashAsset;
        @NonNull final String source;

        PrebuiltPack(
            @NonNull String archiveAsset,
            @NonNull String hashAsset,
            @NonNull String source
        ) {
            this.archiveAsset = archiveAsset;
            this.hashAsset = hashAsset;
            this.source = source;
        }
    }

    @NonNull
    private static ArrayList<PrebuiltPack> getPrebuiltPacks(@NonNull ZipFile zip, @NonNull String abi) {
        var packs = new ArrayList<PrebuiltPack>(2);
        packs.add(new PrebuiltPack(
            fmt("prebuilts/prebuilt-%s.tar.xz", abi),
            fmt("prebuilts/prebuilt-%s.json", abi),
            "prebuilt"
        ));
        var winArchive = fmt("prebuilts/prebuilt-windows-drivers-%s.tar.xz", abi);
        var winManifest = fmt("prebuilts/prebuilt-windows-drivers-%s.json", abi);
        if (zip.getEntry(pathJoin("assets", winArchive)) != null
            && zip.getEntry(pathJoin("assets", winManifest)) != null) {
            packs.add(new PrebuiltPack(winArchive, winManifest, "prebuilt-windows-drivers"));
        }
        return packs;
    }

    private static boolean needsExtractPrebuiltPack(
        @NonNull ZipFile zip,
        @NonNull File root,
        @NonNull HashFile localHash,
        @NonNull PrebuiltPack pack
    ) {
        try {
            var storedHash = localHash.lookupSHA256(pack.archiveAsset);
            var assetHash = lookupAssetHash(zip, pack.archiveAsset);
            if (!storedHash.equalsIgnoreCase(assetHash)) return true;
            var prebuiltHash = new HashFile(loadJsonFromZip(zip, pathJoin("assets", pack.hashAsset)));
            for (var item : prebuiltHash.values()) {
                var localFile = new File(root, item.file);
                if (!localFile.isFile()) return true;
                if (!sha256File(localFile).equalsIgnoreCase(item.sha256)) return true;
            }
            return false;
        } catch (Throwable t) {
            Log.d(TAG, fmt("needsExtractPrebuiltPack(%s) -> true", pack.archiveAsset), t);
            return true;
        }
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    private static void cleanupPrebuiltSource(@NonNull File root, @NonNull HashFile localHash, @NonNull String source) {
        var cleanups = new ArrayList<String>();
        for (var item : localHash.values()) {
            if (!source.equals(item.source)) continue;
            var localFile = new File(root, item.file);
            if (localFile.exists()) localFile.delete();
            cleanups.add(item.file);
        }
        for (var file : cleanups) {
            localHash.remove(file);
        }
    }

    @Override
    public boolean needsExtractPrebuiltFromApk(String apkPath, String destRoot, String[] supportedAbis) {
        if (apkPath == null || destRoot == null || supportedAbis == null) return true;
        var root = new File(destRoot);
        var localHashFile = new File(root, "hash.json");
        if (!localHashFile.isFile()) return true;
        try (var zip = new ZipFile(apkPath)) {
            var abi = findPrebuiltAbi(zip, supportedAbis);
            if (abi == null) return true;
            var localHash = new HashFile(localHashFile);
            for (var pack : getPrebuiltPacks(zip, abi)) {
                if (needsExtractPrebuiltPack(zip, root, localHash, pack)) return true;
            }
            return false;
        } catch (Throwable t) {
            Log.d(TAG, "needsExtractPrebuiltFromApk -> true", t);
            return true;
        }
    }

    @Override
    @SuppressLint("SetWorldReadable")
    @SuppressWarnings({"ResultOfMethodCallIgnored", "OctalInteger"})
    public String extractPrebuiltFromApk(String apkPath, String destRoot, String[] supportedAbis) {
        if (apkPath == null || destRoot == null || supportedAbis == null) {
            return "Invalid arguments";
        }
        try (var zip = new ZipFile(apkPath)) {
            var abi = findPrebuiltAbi(zip, supportedAbis);
            if (abi == null) return "No prebuilt archive in APK for supported ABIs";
            var root = new File(destRoot);
            if (!root.isDirectory() && !root.mkdirs()) {
                return fmt("Failed to mkdir %s", root);
            }
            var localHashFile = new File(root, "hash.json");
            var existingHash = localHashFile.isFile() ? HashFile.loadOrCreate(localHashFile) : null;
            var localHash = HashFile.loadOrCreate(localHashFile);
            for (var pack : getPrebuiltPacks(zip, abi)) {
                if (existingHash != null && !needsExtractPrebuiltPack(zip, root, existingHash, pack)) {
                    continue;
                }
                cleanupPrebuiltSource(root, localHash, pack.source);
                var prebuiltHash = new HashFile(loadJsonFromZip(zip, pathJoin("assets", pack.hashAsset)));
                var entry = zip.getEntry(pathJoin("assets", pack.archiveAsset));
                if (entry == null) return fmt("Missing %s in APK", pack.archiveAsset);
                try (var raw = zip.getInputStream(entry);
                     var xz = new XZInputStream(new BufferedInputStream(raw));
                     var tar = new TarReader(xz)) {
                    tar.forEach((name, mode, size, content) -> {
                        var outFile = new File(root, name);
                        var parent = outFile.getParentFile();
                        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                            throw new IOException(fmt("Failed to mkdir %s", parent));
                        }
                        if (outFile.exists()) outFile.delete();
                        try (var os = new FileOutputStream(outFile)) {
                            copyStream(content, os);
                        }
                        outFile.setReadable(true, false);
                        if ((mode & 0111) != 0 || name.startsWith("bin/") || name.startsWith("usr/bin/")) {
                            outFile.setExecutable(true, false);
                        }
                    });
                }
                for (var item : prebuiltHash.values()) {
                    localHash.put(item.file, pack.source, item.sha256);
                }
                localHash.put(pack.archiveAsset, lookupAssetHash(zip, pack.archiveAsset));
                localHash.save(localHashFile);
            }
            return null;
        } catch (Throwable t) {
            Log.e(TAG, "extractPrebuiltFromApk failed", t);
            return t.getMessage() != null ? t.getMessage() : t.toString();
        }
    }

    @Override
    public Bundle openTerminalBridge(String command) {
        var result = new Bundle();
        try {
            var loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
            var server = new ServerSocket(0, 1, loopback);
            server.setSoTimeout(15000);
            int port = server.getLocalPort();
            byte[] raw = new byte[16];
            new SecureRandom().nextBytes(raw);
            var sb = new StringBuilder(32);
            for (byte b : raw) sb.append(fmt("%02x", b));
            final var token = sb.toString();
            final var cmd = command == null ? "" : command;

            var worker = new Thread(() -> runTerminalBridge(server, token, cmd), "shizuku-term-bridge");
            worker.setDaemon(true);
            worker.start();

            result.putInt(KEY_BRIDGE_PORT, port);
            result.putString(KEY_BRIDGE_TOKEN, token);
        } catch (Throwable t) {
            Log.e(TAG, "openTerminalBridge failed", t);
            result.putInt(KEY_BRIDGE_PORT, -1);
            result.putString(KEY_BRIDGE_TOKEN, "");
        }
        return result;
    }

    @Override
    public int getTerminalBridgeExitCode(String token) {
        if (token == null) return -1;
        Integer code = bridgeExitCodes.get(token);
        return code != null ? code : -1;
    }

    private void runTerminalBridge(
        @NonNull ServerSocket server,
        @NonNull String expectedToken,
        @NonNull String command
    ) {
        int exitCode = -1;
        Socket client = null;
        Process proc = null;
        try {
            client = server.accept();
            server.close();
            var in = client.getInputStream();
            var out = client.getOutputStream();
            var lineBuf = new ByteArrayOutputStream(64);
            int b;
            while ((b = in.read()) != -1 && b != '\n') {
                if (b != '\r' && lineBuf.size() < 128) lineBuf.write(b);
            }
            var received = lineBuf.toString(StandardCharsets.UTF_8.name()).trim();
            if (!expectedToken.equals(received)) {
                Log.w(TAG, "Terminal bridge rejected mismatched token");
                return;
            }
            var pb = new ProcessBuilder("/system/bin/sh", "-c", command);
            pb.redirectErrorStream(true);
            var env = pb.environment();
            env.put("TERM", "xterm-256color");
            env.put("PATH", "/system/bin");
            env.put("DROIDVM_DATA_DIR", Constants.ADB_DATA_DIR);
            env.put("HOME", Constants.ADB_DATA_DIR);
            proc = pb.start();

            final Process p = proc;
            final Socket s = client;
            var pumpIn = new Thread(() -> {
                try (var procIn = p.getOutputStream()) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        procIn.write(buf, 0, n);
                        procIn.flush();
                    }
                } catch (Throwable ignored) {
                }
            }, "shizuku-term-in");
            pumpIn.setDaemon(true);
            pumpIn.start();

            try (var procOut = p.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = procOut.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    out.flush();
                }
            } catch (Throwable ignored) {
            }
            exitCode = p.waitFor();
            try {
                s.shutdownOutput();
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            Log.w(TAG, fmt("Terminal bridge ended: %s", t.getMessage()));
        } finally {
            bridgeExitCodes.put(expectedToken, exitCode);
            if (proc != null) proc.destroy();
            try {
                server.close();
            } catch (Throwable ignored) {
            }
            if (client != null) {
                try {
                    client.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Nullable
    private static String findPrebuiltAbi(@NonNull ZipFile zip, @NonNull String[] abis) {
        for (var abi : abis) {
            if (zip.getEntry(fmt("assets/prebuilts/prebuilt-%s.tar.xz", abi)) != null) return abi;
        }
        return null;
    }

    @NonNull
    private static JSONObject loadJsonFromZip(@NonNull ZipFile zip, @NonNull String entryName)
        throws Exception {
        var entry = zip.getEntry(entryName);
        if (entry == null) throw new IOException(fmt("Missing zip entry: %s", entryName));
        try (var in = zip.getInputStream(entry); var out = new ByteArrayOutputStream()) {
            copyStream(in, out);
            return new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
        }
    }

    @NonNull
    private static String lookupAssetHash(@NonNull ZipFile zip, @NonNull String asset) throws Exception {
        var hashEntry = zip.getEntry("assets/hash.json");
        if (hashEntry != null) {
            try {
                var hf = new HashFile(loadJsonFromZip(zip, "assets/hash.json"));
                return hf.lookupSHA256(asset);
            } catch (Throwable ignored) {
            }
        }
        var entry = zip.getEntry(pathJoin("assets", asset));
        if (entry == null) throw new IOException(fmt("Missing asset: %s", asset));
        return sha256(zip.getInputStream(entry));
    }

    @NonNull
    private static String sha256File(@NonNull File file) throws Exception {
        try (var in = new FileInputStream(file)) {
            return sha256(in);
        }
    }

    @NonNull
    private static String sha256(@NonNull InputStream in) throws Exception {
        try (in) {
            var md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            var sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        }
    }

    private static void copyStream(@NonNull InputStream in, @NonNull OutputStream out)
        throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
