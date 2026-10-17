// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.disk.action;

import static cn.classfun.droidvm.lib.utils.StringUtils.basename;
import static cn.classfun.droidvm.lib.utils.StringUtils.dirname;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.DaemonConnection;
import cn.classfun.droidvm.lib.daemon.DiskConfigClient;
import cn.classfun.droidvm.lib.store.base.DiskConfigOwnership;
import cn.classfun.droidvm.lib.store.disk.DiskConfig;
import cn.classfun.droidvm.lib.store.disk.DiskStore;
import cn.classfun.droidvm.lib.utils.ImageUtils;
import cn.classfun.droidvm.ui.disk.tree.DiskTree;

/**
 * Post-import chain resolution for a just-registered qcow2. The whole backing chain is walked
 * FIRST (headers only, fast), then at most one dialog asks about everything found:
 * <ul>
 *   <li>relative backing paths are rewritten absolute in the header ({@code qemu-img rebase -u},
 *       instant, header-only) - qemu resolves them against the overlay's directory but crosvm
 *       does not, and the registry requires absolute paths anyway;</li>
 *   <li>parents already registered are linked ({@code parent} field);</li>
 *   <li>parents that exist on disk but aren't registered are listed in one dialog and, on
 *       confirmation, registered and linked in chain order;</li>
 *   <li>a missing parent file stops the walk with a warning - the overlay is registered but
 *       unusable until the file returns.</li>
 * </ul>
 */
public final class BackingChainLinker {
    private static final String TAG = "BackingChainLinker";

    private BackingChainLinker() {
    }

    /** One hop of the walked chain, child-first order. */
    static final class Hop {
        final String childPath;
        final String parentPath;
        @Nullable
        final UUID registeredParent;

        Hop(String childPath, String parentPath, @Nullable UUID registeredParent) {
            this.childPath = childPath;
            this.parentPath = parentPath;
            this.registeredParent = registeredParent;
        }
    }

    /**
     * Lazily reconcile one disk's {@code parent} links with its qcow2 headers, walking upward
     * from the disk itself. Registers parents that exist but aren't in the registry and fills in
     * missing links for ones that are - silently, with no dialog, because this runs on paths
     * where the answer is never in doubt: an image whose backing files are all present is
     * exactly the case where linking is correct, and one with a missing backing file cannot be
     * used at all (the VM start guard reports that separately).
     *
     * <p>Registries predating the overlay tree, and images rebased outside the app, converge the
     * first time they're started or opened in branch management. {@code onDone} always runs on
     * the main thread after successful repair; failures are reported without continuing.
     */
    public static void repair(
        @NonNull Context context, @NonNull UUID diskId, @Nullable Runnable onDone) {
        var main = new Handler(Looper.getMainLooper());
        runOnPool(() -> {
            try {
                editRegistry(context, (store, images) -> {
                    var config = store.findById(diskId);
                    if (config == null) throw new IOException("Disk disappeared before chain repair");
                    var hops = new ArrayList<Hop>();
                    walkChain(store, config.getFullPath(), hops, images);
                    if (hops.isEmpty()) return false;
                    registerParents(store, hops);
                    return true;
                });
            } catch (Exception e) {
                Log.w(TAG, "chain repair failed", e);
                main.post(() -> Toast.makeText(context,
                    R.string.disk_info_load_failed, Toast.LENGTH_LONG).show());
                return;
            }
            if (onDone != null) main.post(onDone);
        });
    }

    private static DiskStore loadRegistry(Context context) throws IOException {
        var store = new DiskStore();
        if (!store.load(context)) throw new IOException("Cannot read disk registry");
        return store;
    }

    private static void saveRegistry(Context context, DiskStore store) throws IOException {
        if (!store.save(context)) throw new IOException("Cannot save disk registry");
    }

    /** {@code onUpdate} runs on the main thread on every outcome, so callers can chain on it. */
    public static void link(
        @NonNull Context context, @NonNull UUID diskId, @Nullable Runnable onUpdate) {
        Runnable done = () -> {
            if (onUpdate != null)
                new Handler(Looper.getMainLooper()).post(onUpdate);
        };
        runOnPool(() -> {
            try {
                var hops = new ArrayList<Hop>();
                var missingParent = new String[1];
                var found = new boolean[1];
                // Links needing no confirmation (parent already registered) are saved first.
                editRegistry(context, (store, images) -> {
                    var config = store.findById(diskId);
                    if (config == null) return false;
                    found[0] = true;
                    missingParent[0] = walkChain(store, config.getFullPath(), hops, images);
                    boolean changed = false;
                    for (var hop : hops) {
                        if (hop.registeredParent == null) continue;
                        var child = store.findByPath(hop.childPath);
                        if (child != null
                            && !hop.registeredParent.equals(child.getParentId())) {
                            child.setParentId(hop.registeredParent);
                            changed = true;
                        }
                    }
                    return changed;
                });
                if (!found[0] || (hops.isEmpty() && missingParent[0] == null)) {
                    done.run();
                    return;
                }
                {
                    var toImport = new ArrayList<Hop>();
                    for (var hop : hops)
                        if (hop.registeredParent == null) toImport.add(hop);

                    final var missing = missingParent[0];
                    new Handler(Looper.getMainLooper()).post(() -> {
                        if (missing != null) {
                            new MaterialAlertDialogBuilder(context)
                                .setTitle(R.string.disk_tree_broken_parent)
                                .setMessage(context.getString(
                                    R.string.disk_chain_missing_parent, missing))
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                        }
                        if (toImport.isEmpty()) {
                            if (onUpdate != null) onUpdate.run();
                            return;
                        }
                        var names = new StringBuilder();
                        for (var hop : toImport)
                            names.append("\n- ").append(basename(hop.parentPath));
                        new MaterialAlertDialogBuilder(context)
                            .setTitle(R.string.disk_chain_import_title)
                            .setMessage(context.getString(
                                R.string.disk_chain_import_message, names.toString()))
                            .setPositiveButton(R.string.disk_chain_import_confirm, (d, w) ->
                                runOnPool(() -> registerParents(context, hops, onUpdate)))
                            .setNegativeButton(android.R.string.cancel, (d, w) -> {
                                if (onUpdate != null) onUpdate.run();
                            })
                            .show();
                    });
                }
            } catch (Exception e) {
                Log.w(TAG, "backing chain link failed", e);
                new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(context,
                    R.string.disk_info_load_failed, Toast.LENGTH_LONG).show());
                done.run();
            }
        });
    }

    /**
     * Walk the chain upward from {@code startPath}, absolutizing headers as it goes. Fills
     * {@code hops} child-first; returns the path of a missing parent file, or null.
     */
    private static final Images LEGACY_IMAGES = new Images() {
        public Header inspect(String path) throws Exception {
            var info = ImageUtils.getImageInfo(path);
            var raw = info.optString("backing-filename", "");
            return new Header(raw, info.optString("full-backing-filename", raw));
        }
        public boolean exists(String path) { return new File(path).exists(); }
        public void rebase(String path, String backing) throws Exception { ImageUtils.rebaseBacking(path, backing); }
    };

    /**
     * The native daemon owns registered images: it resolves relative header names against the
     * image's own path and pins every parent by lease, so the client never rewrites headers.
     */
    private static final Images NATIVE_IMAGES = new Images() {
        public Header inspect(String path) throws Exception { return LEGACY_IMAGES.inspect(path); }
        public boolean exists(String path) { return LEGACY_IMAGES.exists(path); }
        public void rebase(String path, String backing) { }
    };

    interface RegistryWork {
        /** True when the registry changed and must be saved. */
        boolean run(DiskStore store, Images images) throws Exception;
    }

    /**
     * One registry edit: a revisioned native session when the daemon owns disks, otherwise the
     * legacy file under its ownership gate. Untouched rows and root extensions stay exact.
     */
    private static void editRegistry(@NonNull Context context, @NonNull RegistryWork work) throws Exception {
        var client = new DiskConfigClient(request -> DaemonConnection.getInstance().request(request));
        if (client.readSupported()) {
            var session = client.edit();
            var document = session.document();
            var store = new DiskStore();
            if (!store.load(document)) throw new IOException("Cannot read disk registry");
            if (work.run(store, NATIVE_IMAGES)) {
                document.put("disks", store.toJson().getJSONArray("disks"));
                session.save(document);
            }
            return;
        }
        DiskConfigOwnership.legacyWrite(context.getFilesDir(), () -> {
            var store = loadRegistry(context);
            if (work.run(store, LEGACY_IMAGES)) saveRegistry(context, store);
        });
    }

    static final class Header {
        final String raw, full;
        Header(String raw, String full) { this.raw = raw; this.full = full; }
    }

    interface Images {
        Header inspect(String path) throws Exception;
        boolean exists(String path);
        void rebase(String path, String backing) throws Exception;
    }

    @Nullable
    static String walkChain(DiskStore store, String startPath, List<Hop> hops, Images images) throws Exception {
        var current = startPath;
        var seen = new HashSet<String>();
        for (int depth = 0; depth < DiskTree.MAX_DEPTH && seen.add(current); depth++) {
            String backing;
            String backingRaw;
            try {
                var info = images.inspect(current);
                backingRaw = info.raw;
                if (backingRaw.isEmpty()) return null;
                backing = info.full;
            } catch (Exception e) {
                throw new IOException(fmt("Cannot inspect backing chain: %s", current), e);
            }
            if (!backing.startsWith("/"))
                backing = pathJoin(dirname(current), backing);
            if (!images.exists(backing))
                return backing;
            if (!backingRaw.equals(backing))
                images.rebase(current, backing);
            var parent = store.findByPath(backing);
            hops.add(new Hop(current, backing,
                parent == null ? null : parent.getId()));
            current = backing;
        }
        throw new IOException(fmt("Backing chain is cyclic or exceeds the depth limit: %s", startPath));
    }

    /**
     * Repair every registered disk's chain links, for a whole-VM pre-start pass. Blocking; call
     * off the main thread.
     */
    public static void repairAllBlocking(
        @NonNull Context context, @NonNull List<String> paths) throws Exception {
        if (paths.isEmpty()) return;
        editRegistry(context, (store, images) -> {
            var hops = new ArrayList<Hop>();
            for (var path : paths) {
                var config = store.findByPath(path);
                if (config != null) {
                    var missing = walkChain(store, config.getFullPath(), hops, images);
                    if (missing != null) throw new IOException(fmt("Missing backing image: %s", missing));
                }
            }
            if (hops.isEmpty()) return false;
            registerParents(store, hops);
            return true;
        });
    }

    /** Register the unregistered parents (root-first so links resolve) and connect the chain. */
    private static void registerParents(
        @NonNull Context context, @NonNull List<Hop> toImport, @Nullable Runnable onUpdate) {
        try {
            editRegistry(context, (store, images) -> {
                registerParents(store, toImport);
                return true;
            });
        } catch (Exception e) {
            Log.w(TAG, "parent registration failed", e);
            new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(context,
                R.string.disk_info_load_failed, Toast.LENGTH_LONG).show());
        }
        if (onUpdate != null)
            new Handler(Looper.getMainLooper()).post(onUpdate);
    }

    private static void registerParents(DiskStore store, List<Hop> toImport) {
        for (int i = toImport.size() - 1; i >= 0; i--) {
            var hop = toImport.get(i);
            var parent = store.findByPath(hop.parentPath);
            if (parent == null) {
                parent = new DiskConfig();
                parent.setName(basename(hop.parentPath));
                parent.item.set("folder", dirname(hop.parentPath));
                // The parent may itself be an overlay whose own parent was walked later
                // in the chain (i.e. earlier in this loop, since we go root-first).
                var grand = store.findByPath(grandparentOf(toImport, hop.parentPath));
                if (grand != null) parent.setParentId(grand.getId());
                store.add(parent);
            }
            var child = store.findByPath(hop.childPath);
            if (child != null) child.setParentId(parent.getId());
        }
    }

    @NonNull
    private static String grandparentOf(List<Hop> hops, @NonNull String path) {
        for (var hop : hops) if (path.equals(hop.childPath)) return hop.parentPath;
        return "";
    }
}
