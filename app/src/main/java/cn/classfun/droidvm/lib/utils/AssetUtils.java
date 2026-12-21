// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.utils;

import static android.os.Build.SUPPORTED_ABIS;
import static cn.classfun.droidvm.lib.Constants.*;
import static cn.classfun.droidvm.lib.utils.FileUtils.*;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;
import org.tukaani.xz.XZInputStream;
import org.yaml.snakeyaml.Yaml;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import cn.classfun.droidvm.lib.archive.TarReader;
import cn.classfun.droidvm.lib.crypt.HashFile;
import cn.classfun.droidvm.lib.run.ExecutionMode;
import cn.classfun.droidvm.lib.run.shizuku.ShizukuManager;

public final class AssetUtils {
    private static final String TAG = "AssetsUtils";
    private static final String SOURCE_PREBUILT = "prebuilt";
    private static final String SOURCE_WINDOWS_DRIVERS = "prebuilt-windows-drivers";
    private static String prebuiltAbi = null;
    /** Hashes calculated from asset contents, which cannot change while the process lives. */
    private static final Map<String, String> computedAssetHashes = new ConcurrentHashMap<>();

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

    private AssetUtils() {
    }

    @NonNull
    private static String getPrebuiltAbi(@NonNull Context context) {
        if (prebuiltAbi != null) return prebuiltAbi;
        for (var abi : SUPPORTED_ABIS) {
            var archive = fmt("prebuilts/prebuilt-%s.tar.xz", abi);
            var manifest = fmt("prebuilts/prebuilt-%s.json", abi);
            if (checkAssetsExists(context, archive) && checkAssetsExists(context, manifest)) {
                prebuiltAbi = abi;
                return abi;
            }
        }
        throw new RuntimeException("No prebuilt asset found for supported ABIs");
    }

    @NonNull
    private static ArrayList<PrebuiltPack> getPrebuiltPacks(@NonNull Context context) {
        var abi = getPrebuiltAbi(context);
        var packs = new ArrayList<PrebuiltPack>(2);
        packs.add(new PrebuiltPack(
            fmt("prebuilts/prebuilt-%s.tar.xz", abi),
            fmt("prebuilts/prebuilt-%s.json", abi),
            SOURCE_PREBUILT
        ));
        var winArchive = fmt("prebuilts/prebuilt-windows-drivers-%s.tar.xz", abi);
        var winManifest = fmt("prebuilts/prebuilt-windows-drivers-%s.json", abi);
        if (checkAssetsExists(context, winArchive) && checkAssetsExists(context, winManifest)) {
            packs.add(new PrebuiltPack(winArchive, winManifest, SOURCE_WINDOWS_DRIVERS));
        }
        return packs;
    }

    @Nullable
    public static <T> T loadYAMLFromAssets(
        @NonNull Context context,
        @NonNull String assetName
    ) throws IOException {
        try (var is = context.getAssets().open(assetName)) {
            var yaml = new Yaml();
            return yaml.load(is);
        }
    }

    @NonNull
    public static JSONObject loadJSONFromAssets(
        @NonNull Context context,
        @NonNull String assetName
    ) throws IOException, JSONException {
        return new JSONObject(loadFromAssets(context, assetName));
    }

    @NonNull
    public static String loadFromAssets(
        @NonNull Context context,
        @NonNull String assetName
    ) throws IOException {
        try (var is = context.getAssets().open(assetName)) {
            return new String(is.readAllBytes());
        }
    }

    public static boolean checkAssetsExists(
        @NonNull Context context,
        @NonNull String assetName
    ) {
        try {
            context.getAssets().open(assetName).close();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    @NonNull
    private static String getAssetHash(
        @NonNull Context context,
        @NonNull String file,
        boolean hashFile
    ) {
        if (hashFile) try {
            var hash = new HashFile(loadJSONFromAssets(context, "hash.json"));
            return hash.lookupSHA256(file);
        } catch (Exception e) {
            Log.w(TAG, fmt("Failed to load assets hash.json for %s", file), e);
        }
        var cached = computedAssetHashes.get(file);
        if (cached != null) return cached;
        try {
            String hash = calcHashForAsset(context, file, "SHA-256");
            Log.i(TAG, fmt("Calculated hash for asset %s: %s", file, hash));
            computedAssetHashes.put(file, hash);
            return hash;
        } catch (Exception e) {
            Log.w(TAG, fmt("Failed to calculate hash for asset: %s", file), e);
        }
        throw new RuntimeException(fmt("Failed to get asset hash for %s", file));
    }

    private static boolean needsExtract(
        @NonNull Context context,
        @NonNull String from,
        @NonNull String to,
        boolean hashFile
    ) {
        var file = new File(context.getDataDir(), to);
        if (!file.exists()) return true;
        try {
            var expectedHash = getAssetHash(context, from, hashFile);
            var currentHash = getFileHash(context, to, false);
            return !currentHash.equalsIgnoreCase(expectedHash);
        } catch (Exception e) {
            return true;
        }
    }

    public static boolean needsExtract(
        @NonNull Context context,
        @NonNull String name,
        boolean hashFile,
        @NonNull String type
    ) {
        return needsExtract(
            context,
            pathJoin(type, SUPPORTED_ABIS[0], name),
            pathJoin(type, name),
            hashFile
        );
    }

    public static void extractAsset(
        @NonNull Context context,
        String type,
        String[] targets,
        boolean hashFile
    ) {
        final var tgtDir = new File(context.getDataDir(), type);
        if (!tgtDir.exists() && tgtDir.mkdirs())
            Log.d(TAG, fmt("Created %s directory for %s", type, tgtDir));
        final var localHashFile = new File(context.getDataDir(), "hash.json");
        final var localHash = HashFile.loadOrCreate(localHashFile);
        for (var name : targets) {
            if (!needsExtract(context, name, hashFile, type)) {
                Log.d(TAG, fmt("%s %s is up to date, skipping extraction", type, name));
                continue;
            }
            final var tgtAsset = pathJoin(type, SUPPORTED_ABIS[0], name);
            final var tgtFile = new File(context.getDataDir(), pathJoin(type, name));
            Log.i(TAG, fmt("Extracting %s %s from asset %s", name, type, tgtAsset));
            // A running binary (droidvmd) cannot be rewritten in place (ETXTBSY), and the
            // directory may be root-owned: stage a complete copy, then swap the entry so the
            // running process keeps its old inode.
            var staged = new File(context.getCacheDir(), fmt("%s-%s.extract", type, name));
            try (var in = context.getAssets().open(tgtAsset);
                var out = new FileOutputStream(staged)) {
                copyStream(in, out);
            } catch (IOException e) {
                Log.e(TAG, fmt("Failed to extract: %s", tgtAsset), e);
                if (!staged.delete()) Log.w(TAG, fmt("Failed to remove staged %s", staged));
                continue;
            }
            if (!staged.setExecutable(true, false))
                Log.w(TAG, fmt("Failed to set executable permission on %s", staged));
            if (!staged.renameTo(tgtFile)
                && !RunUtils.runList("mv", "-f", staged.getAbsolutePath(), tgtFile.getAbsolutePath()).isSuccess()) {
                Log.e(TAG, fmt("Failed to install extracted %s", tgtFile));
                if (!staged.delete()) Log.w(TAG, fmt("Failed to remove staged %s", staged));
                continue;
            }
            var hash = getAssetHash(context, tgtAsset, hashFile);
            localHash.put(pathJoin(type, name), hash);
        }
        try {
            localHash.save(localHashFile);
        } catch (Exception e) {
            Log.e(TAG, "Failed to save local hash.json", e);
        }
    }

    /**
     * Installs the binaries this APK bundles. Serialised with prebuilt extraction: SplashActivity
     * and DaemonHelper.startDaemon() can run it at once, sharing one staging file per binary,
     * and both extractions rewrite hash.json.
     */
    public static void extractBinaries(@NonNull Context context) {
        // Only CMake-built droidvm, daemon (launcher), and droidvmd ship as APK assets.
        // The third-party daemons and lbx now arrive via the prebuilt tar.xz
        // (extracted to DATA/bin/<name>), and 7za has been removed entirely.
        synchronized (EXTRACT_LOCK) {
            if (ExecutionMode.isAdbMode()) {
                var service = ShizukuManager.ensureService();
                if (service == null) {
                    Log.w(TAG, "Shizuku service unavailable; skipping ADB binary extraction");
                    return;
                }
                try {
                    var err = service.extractBinariesFromApk(
                        context.getApplicationContext().getPackageCodePath(),
                        ADB_DATA_DIR,
                        SUPPORTED_ABIS[0],
                        BINARIES_BUILT
                    );
                    if (err != null) Log.e(TAG, fmt("ADB extractBinaries failed: %s", err));
                } catch (Throwable t) {
                    Log.e(TAG, "ADB extractBinaries exception", t);
                }
                return;
            }
            extractAsset(context, "bin", BINARIES_BUILT, false);
        }
    }

    /** SHA-256 of the bin/ asset bundled for the primary ABI: what extractBinaries() installs. */
    @NonNull
    public static String getBundledBinaryHash(@NonNull Context context, @NonNull String name) {
        return getAssetHash(context, pathJoin("bin", SUPPORTED_ABIS[0], name), false);
    }

    @SuppressLint("SetWorldReadable")
    public static void extractLibraries(@NonNull Context context) {
        if (ExecutionMode.isAdbMode()) {
            var service = ShizukuManager.ensureService();
            if (service == null) {
                Log.w(TAG, "Shizuku service unavailable; skipping ADB library extraction");
                return;
            }
            try {
                var err = service.extractLibrariesFromDir(
                    context.getApplicationInfo().nativeLibraryDir,
                    ADB_DATA_DIR
                );
                if (err != null) Log.e(TAG, fmt("ADB extractLibraries failed: %s", err));
            } catch (Throwable t) {
                Log.e(TAG, "ADB extractLibraries exception", t);
            }
            return;
        }
        var srcDir = new File(context.getApplicationInfo().nativeLibraryDir);
        var srcFiles = srcDir.listFiles((dir, name) -> name.endsWith(".so"));
        if (srcFiles == null || srcFiles.length == 0) {
            Log.w(TAG, fmt("No installed native library in %s", srcDir));
            return;
        }
        var dstDir = new File(context.getDataDir(), "lib");
        if (!dstDir.exists() && !dstDir.mkdirs())
            Log.w(TAG, fmt("Failed to create native library dir: %s", dstDir));
        for (var src : srcFiles) {
            var dst = new File(dstDir, src.getName());
            try {
                if (dst.exists() && !dst.delete())
                    Log.w(TAG, fmt("Could not unlink old native library: %s", dst));
                try (var in = new FileInputStream(src); var out = new FileOutputStream(dst)) {
                    copyStream(in, out);
                }
                if (!dst.setReadable(true, false))
                    Log.w(TAG, "setReadable failed");
                Log.i(TAG, fmt("Extracted installed native library %s to %s", src, dst));
            } catch (Exception e) {
                Log.e(TAG, fmt("Failed to extract installed native library: %s", src), e);
            }
        }
    }

    private static boolean needsExtractPrebuiltPack(
        @NonNull Context context,
        @NonNull HashFile localHash,
        @NonNull PrebuiltPack pack
    ) {
        try {
            var storedHash = localHash.lookupSHA256(pack.archiveAsset);
            var assetHash = getAssetHash(context, pack.archiveAsset, true);
            if (!storedHash.equalsIgnoreCase(assetHash)) return true;
            var prebuiltHash = new HashFile(loadJSONFromAssets(context, pack.hashAsset));
            for (var item : prebuiltHash.values()) {
                var localFile = new File(context.getDataDir(), item.file);
                if (!localFile.exists()) return true;
                var localHashValue = getFileHash(context, item.file, false);
                if (!localHashValue.equalsIgnoreCase(item.sha256)) {
                    Log.i(TAG, fmt("File %s hash mismatch, needs extraction", item.file));
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            Log.d(TAG, fmt("Prebuilt pack %s hash check failed, extraction needed", pack.archiveAsset), e);
            return true;
        }
    }

    public static boolean needsExtractPrebuilt(@NonNull Context context) {
        if (ExecutionMode.isAdbMode()) {
            var service = ShizukuManager.ensureService();
            if (service == null) return true;
            try {
                return service.needsExtractPrebuiltFromApk(
                    context.getApplicationContext().getPackageCodePath(),
                    ADB_DATA_DIR,
                    SUPPORTED_ABIS
                );
            } catch (Throwable t) {
                Log.w(TAG, "ADB needsExtractPrebuilt failed", t);
                return true;
            }
        }
        var localHashFile = new File(context.getDataDir(), "hash.json");
        if (!localHashFile.exists()) return true;
        try {
            var localHash = new HashFile(localHashFile);
            for (var pack : getPrebuiltPacks(context)) {
                if (needsExtractPrebuiltPack(context, localHash, pack)) return true;
            }
        } catch (Exception e) {
            Log.d(TAG, "Prebuilt hash check failed, extraction needed", e);
            return true;
        }
        return false;
    }

    private static void cleanupPrebuiltSource(@NonNull Context context, @NonNull String source) {
        var localHashFile = new File(context.getDataDir(), "hash.json");
        if (!localHashFile.exists()) return;
        HashFile localHash = null;
        try {
            localHash = new HashFile(localHashFile);
        } catch (Exception e) {
            Log.d(TAG, "Prebuilt cleanup failed", e);
        }
        if (localHash == null) return;
        var cleanups = new ArrayList<String>();
        for (var item : localHash.values())
            try {
                if (!source.equals(item.source)) continue;
                var localFile = new File(context.getDataDir(), item.file);
                if (localFile.exists() && localFile.delete())
                    Log.d(TAG, fmt("Deleted prebuilt file: %s", localFile));
                else
                    Log.d(TAG, fmt("Skip delete prebuilt file: %s", localFile));
                cleanups.add(item.file);
            } catch (Exception e) {
                Log.d(TAG, fmt("Failed to delete prebuilt file: %s", item.file), e);
            }
        for (var file : cleanups)
            localHash.remove(file);
        try {
            localHash.save(localHashFile);
        } catch (Exception e) {
            Log.d(TAG, "Failed to save local hash.json after cleanup", e);
        }
    }

    public static void cleanupPrebuilt(@NonNull Context context) {
        cleanupPrebuiltSource(context, SOURCE_PREBUILT);
        cleanupPrebuiltSource(context, SOURCE_WINDOWS_DRIVERS);
    }

    /**
     * Serialises extraction. This writes into the data dir, so two callers at once are two
     * writers interleaving mkdir and file creation on the same tree -- observed as one thread
     * failing on "Failed to mkdir .../usr/bin" while the other completed, two milliseconds
     * apart. The up-to-date check inside the lock is what makes the second caller cheap: by the
     * time it gets in, the work is done and it returns immediately.
     *
     * <p>Held here rather than at each call site because "only one extraction at a time" is a
     * property of the operation, not something every caller should have to remember.
     */
    private static final Object EXTRACT_LOCK = new Object();

    public static void extractPrebuilt(
        @NonNull Context context
    ) throws IOException, JSONException {
        synchronized (EXTRACT_LOCK) {
            extractPrebuiltLocked(context);
        }
    }

    private static void extractPrebuiltLocked(
        @NonNull Context context
    ) throws IOException, JSONException {
        if (ExecutionMode.isAdbMode()) {
            var service = ShizukuManager.ensureService();
            if (service == null) {
                throw new IOException("Shizuku service is not connected");
            }
            try {
                var err = service.extractPrebuiltFromApk(
                    context.getApplicationContext().getPackageCodePath(),
                    ADB_DATA_DIR,
                    SUPPORTED_ABIS
                );
                if (err != null) throw new IOException(err);
                return;
            } catch (IOException e) {
                throw e;
            } catch (Throwable t) {
                throw new IOException(fmt("ADB prebuilt extraction failed: %s", t.getMessage()), t);
            }
        }
        var dataDir = context.getDataDir();
        var localHashFile = new File(dataDir, "hash.json");
        var existingHash = localHashFile.exists() ? HashFile.loadOrCreate(localHashFile) : null;
        var packs = getPrebuiltPacks(context);
        var extractedAny = false;
        for (var pack : packs) {
            if (existingHash != null && !needsExtractPrebuiltPack(context, existingHash, pack)) {
                Log.d(TAG, fmt("Prebuilt archive %s is up to date, skipping extraction", pack.archiveAsset));
                continue;
            }
            cleanupPrebuiltSource(context, pack.source);
            var prebuiltHash = new HashFile(loadJSONFromAssets(context, pack.hashAsset));
            Log.i(TAG, fmt("Extracting %s to %s", pack.archiveAsset, dataDir.getAbsolutePath()));
            // Decompress the runtime payload in-process: XZ (org.tukaani:xz) + a
            // minimal USTAR reader -- no 7za binary, no temp copy. Files are written
            // by this (app-uid) process so they need no chown; bin/ and usr/bin/
            // entries are made executable for the root daemon to run.
            try (var in = context.getAssets().open(pack.archiveAsset)) {
                extractTarXz(in, dataDir);
            }
            extractedAny = true;
            var localHash = HashFile.loadOrCreate(localHashFile);
            try {
                for (var item : prebuiltHash.values())
                    localHash.put(item.file, pack.source, item.sha256);
                var assetHash = getAssetHash(context, pack.archiveAsset, true);
                localHash.put(pack.archiveAsset, assetHash);
                localHash.save(localHashFile);
                existingHash = localHash;
            } catch (Exception e) {
                Log.w(TAG, fmt("Failed to update local hash after extracting %s", pack.archiveAsset), e);
            }
        }
        if (extractedAny) {
            Log.i(TAG, "Prebuilt extraction completed successfully");
        }
    }

    @SuppressLint("SetWorldReadable")
    @SuppressWarnings({"ResultOfMethodCallIgnored", "OctalInteger"})
    private static void extractTarXz(@NonNull InputStream rawIn, @NonNull File destRoot)
        throws IOException {
        try (
            var xz = new XZInputStream(new BufferedInputStream(rawIn));
            var tar = new TarReader(xz)
        ) {
            tar.forEach((name, mode, size, content) -> {
                var outFile = new File(destRoot, name);
                var parent = outFile.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs())
                    throw new IOException(fmt("Failed to mkdir %s", parent));
                if (outFile.exists() && !outFile.delete())
                    Log.w(TAG, fmt("Could not unlink existing %s before extract", outFile));
                try (var os = new FileOutputStream(outFile)) {
                    copyStream(content, os);
                }
                outFile.setReadable(true, false);
                if ((mode & 0111) != 0 || name.startsWith("bin/") || name.startsWith("usr/bin/"))
                    outFile.setExecutable(true, false);
            });
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Failed to extract tar.xz", e);
        }
    }

    public static boolean isAssetFileExists(@NonNull Context context, @NonNull String assetName) {
        try {
            context.getAssets().open(assetName).close();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @NonNull
    public static String getAssetBinaryPath(@NonNull String name) {
        return pathJoin(getDataDir(), "bin", name);
    }

    @NonNull
    public static String getPrebuiltBinaryPath(@NonNull String name) {
        return pathJoin(getDataDir(), "usr", "bin", name);
    }
}
