// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm;

import static android.widget.Toast.LENGTH_LONG;
import static cn.classfun.droidvm.lib.store.enums.Enums.optEnum;
import static cn.classfun.droidvm.lib.utils.ImageUtils.hasInternalSnapshots;
import static cn.classfun.droidvm.lib.utils.StringUtils.basename;
import static cn.classfun.droidvm.lib.utils.StringUtils.dirname;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;
import static cn.classfun.droidvm.ui.main.settings.MainSettingsFragment.isAutoConsoleEnabled;
import static cn.classfun.droidvm.ui.main.settings.MainSettingsFragment.isClearLogsBeforeStartEnabled;
import static cn.classfun.droidvm.ui.main.settings.MainSettingsFragment.isHugepageAutoReserveEnabled;

import android.content.Context;
import android.content.Intent;
import android.os.CountDownTimer;
import android.os.Handler;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.DaemonConnection;
import cn.classfun.droidvm.lib.daemon.HostPreferencesClient;
import cn.classfun.droidvm.lib.daemon.VmConfigClient;
import cn.classfun.droidvm.lib.store.base.DataItem;
import cn.classfun.droidvm.lib.store.disk.DiskConfig;
import cn.classfun.droidvm.lib.store.disk.DiskStore;
import cn.classfun.droidvm.lib.store.vm.BootConfig;
import cn.classfun.droidvm.lib.utils.ImageUtils;
import cn.classfun.droidvm.ui.disk.action.BackingChainLinker;
import cn.classfun.droidvm.ui.disk.action.DiskDependencyUpdater;
import cn.classfun.droidvm.ui.disk.tree.DiskTree;
import cn.classfun.droidvm.lib.store.vm.LendMthpMode;
import cn.classfun.droidvm.lib.store.vm.VMBackend;
import cn.classfun.droidvm.lib.hugepage.PoolPreflight;
import cn.classfun.droidvm.lib.store.vm.ProtectedVM;
import cn.classfun.droidvm.ui.hugepage.HugePageActivity;
import cn.classfun.droidvm.ui.main.settings.KernelModuleDialog;
import cn.classfun.droidvm.lib.store.vm.VMConfig;
import cn.classfun.droidvm.lib.store.vm.VMStore;
import cn.classfun.droidvm.lib.store.vm.VpuConfig;
import cn.classfun.droidvm.lib.ui.DialogTouch;
import cn.classfun.droidvm.lib.ui.UIContext;
import cn.classfun.droidvm.ui.disk.create.DiskCompress;
import cn.classfun.droidvm.ui.disk.create.DiskFormat;
import cn.classfun.droidvm.ui.disk.operation.DiskOperationActivity;
import cn.classfun.droidvm.ui.vm.boot.BootMenuDialog;

public final class VMActions {
    private static final String TAG = "VMActions";

    private VMActions() {
    }

    /**
     * Launches a {@link DiskOperationActivity} convert and runs
     * {@code onConverted} when it returns {@code RESULT_OK}. The call site
     * owns an {@code ActivityResultLauncher}; this lets the static start flow
     * chain a pre-start disk convert without holding an Activity itself.
     */
    public interface ConvertLauncher {
        void launch(@NonNull Intent intent, @NonNull Runnable onConverted);
    }

    public static void createAndStart(
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull AtomicBoolean wantOpenConsole,
        @Nullable ConvertLauncher convertLauncher
    ) {
        runOnPool(() -> {
            try {
                var selected = new VMConfig(config.toJson());
                var client = new VmConfigClient(request -> DaemonConnection.getInstance().request(request));
                var startSession = VmStartSession.open(client, selected);
                mainHandler.post(() -> runStartGuards(startSession, selected, mainHandler, ui, wantOpenConsole, convertLauncher));
            } catch (Exception e) { showError(mainHandler, ui, e.getMessage()); }
        });
    }

    private static void runStartGuards(VmStartSession startSession, VMConfig config, Handler mainHandler,
        UIContext ui, AtomicBoolean wantOpenConsole, ConvertLauncher convertLauncher) {
        // Pre-start guards, in order: a disk file the registry has never seen (droidvmd starts
        // registered disks only), internal snapshots (crosvm refuses the disk), a base
        // image attached writable (writing would corrupt its overlays - any backend), a disk
        // another VM also attaches, compressed clusters (crosvm boots to I/O errors), a guest
        // that cannot work with its memory lent, a host kernel module this configuration needs
        // but nobody loaded, a LEND mode this kernel's resource manager will not accept, and a
        // huge-page reserve too small to back this VM. Each prompts with its fix and chains to
        // the next; everything else starts normally.
        //
        // Two of them may hand the rest of the chain a different config -- the shared-disk
        // guard a read-only session copy, the protected-guest guard a pseudo-unprotected one --
        // so everything downstream uses what it passes on rather than `config`. The
        // protected-guest guard comes before the module one deliberately: pseudo-unprotected
        // RAM needs gunyah_host_share, and choosing it here has to be checked for that.
        guardRegisteredDisks(config, mainHandler, ui,
            () -> guardSnapshotDisks(config, mainHandler, ui, convertLauncher,
                () -> guardLockedParents(startSession, config, mainHandler, ui,
                    () -> guardSharedDisks(config, mainHandler, ui,
                        started -> guardCompressedDisks(started, mainHandler, ui, convertLauncher,
                            () -> guardProtectedGuest(started, mainHandler, ui,
                                chosen -> guardKernelModules(chosen, mainHandler, ui,
                                    () -> guardLendMthp(startSession, chosen, mainHandler, ui,
                                        () -> guardHugePagePool(chosen, mainHandler, ui,
                                            () -> startAfterGuard(startSession, chosen, mainHandler, ui,
                                                wantOpenConsole))))))))));
    }

    /**
     * Pre-start check: droidvmd starts only disks registered in Disks with a valid backing chain
     * (validate_disk_start), while master attached any file path - so a VM carried over from it
     * can name an image the registry has never seen, and its start would be refused. Offer to
     * register those files in place, the way "Import existing file" does, and start; the
     * locked-parent guard further down links registered backing files from the images' headers.
     * Nobody to ask means the start goes ahead and the daemon refuses it, naming the path.
     */
    private static void guardRegisteredDisks(
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull Runnable proceed
    ) {
        if (!ui.isAlive()) {
            proceed.run();
            return;
        }
        var appContext = ui.getContext().getApplicationContext();
        runOnPool(() -> {
            var unregistered = new ArrayList<String>();
            try {
                var diskStore = DiskStore.loadForPlanning(appContext);
                for (var path : VmDiskSharing.attachedPaths(config, false))
                    if (diskStore.findByPath(path) == null) unregistered.add(path);
            } catch (Exception e) {
                Log.w(TAG, "disk registration check failed", e);
                showError(mainHandler, ui, e.getMessage());
                return;
            }
            if (unregistered.isEmpty()) {
                mainHandler.post(proceed);
                return;
            }
            mainHandler.post(() -> {
                if (!ui.isAlive()) return;
                var ctx = ui.getContext();
                var files = new StringBuilder();
                for (var p : unregistered) files.append("\n- ").append(p);
                new MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.vm_unregistered_disk_title)
                    .setMessage(ctx.getString(R.string.vm_unregistered_disk_message, files))
                    .setPositiveButton(R.string.vm_unregistered_disk_register_start, (d, w) ->
                        runOnPool(() -> {
                            try {
                                for (var path : unregistered) registerDiskFile(appContext, path);
                                mainHandler.post(proceed);
                            } catch (Exception e) {
                                Log.w(TAG, "disk registration failed", e);
                                showError(mainHandler, ui, e.getMessage());
                            }
                        }))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            });
        });
    }

    /** Registers an existing image file in Disks, as "Import existing file" does. */
    private static void registerDiskFile(@NonNull Context context, @NonNull String path) throws Exception {
        var disk = new DiskConfig();
        disk.setName(basename(path));
        disk.item.set("folder", dirname(path));
        DiskStore.register(context, disk);
    }

    /**
     * Pre-start check: will this kernel's Gunyah resource manager take the parcels this VM is
     * configured to lend? {@link LendMthpPreflight} answers that from the config and the running
     * kernel series; on 6.1 the 256 MB parcels of {@code chunked} are refused a few in, and the VM
     * dies at GH_VM_START naming nothing that would lead anyone to the setting.
     *
     * <p>Unlike the module guard there is something to repair from the dialog, and repairing it is
     * the point: the value is almost always inherited rather than chosen -- a VM package exported
     * from a 6.6 phone carries the mode that phone needed -- so the offer is to correct it and
     * keep the correction, in the store as well as in the config this start hands the daemon.</p>
     *
     * <p>Nobody to ask means the start proceeds untouched, as the other guards do. It will fail,
     * the way it does today; silently rewriting a VM's memory configuration for an unattended
     * start is a worse answer than the failure it would avoid.</p>
     */
    private static void guardLendMthp(
        VmStartSession startSession,
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull Runnable proceed
    ) {
        var appContext = ui.getContext().getApplicationContext();
        runOnPool(() -> {
            boolean refused;
            try {
                refused = LendMthpPreflight.check(config.item);
            } catch (Exception e) {
                Log.w(TAG, "LEND mode preflight failed", e);
                refused = false;
            }
            if (!refused) {
                mainHandler.post(proceed);
                return;
            }
            mainHandler.post(() -> promptLendMthp(startSession, config, appContext, mainHandler, ui, proceed));
        });
    }

    private static void promptLendMthp(
        VmStartSession startSession,
        @NonNull VMConfig config,
        @NonNull Context appContext,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull Runnable proceed
    ) {
        if (!ui.isAlive()) {
            proceed.run();
            return;
        }
        var ctx = ui.getContext();
        new MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vm_lend_mthp_refused_title)
            .setMessage(R.string.vm_lend_mthp_refused_message)
            .setPositiveButton(R.string.vm_lend_mthp_refused_fix, (d, w) ->
                runOnPool(() -> {
                    try {
                        applySingleLendMthp(appContext, config);
                        startSession.savedField(config, LendMthpMode.KEY);
                        mainHandler.post(proceed);
                    } catch (Exception e) { showError(mainHandler, ui, e.getMessage()); }
                }))
            .setNeutralButton(R.string.vm_lend_mthp_refused_start_anyway, (d, w) -> proceed.run())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /**
     * Writes single-parcel LEND to this VM, in both places it has to land.
     *
     * <p>The config the chain carries is what the daemon is given by vm_modify, and the store is
     * what the VM list reloads from -- the same pair, and the same reason, as
     * {@link #rememberChoice}: a change made only in memory starts this VM correctly and is gone by
     * the next one. Does file I/O; call it off the main thread.</p>
     */
    private static void applySingleLendMthp(
        @NonNull Context context,
        @NonNull VMConfig config
    ) throws Exception {
        VMStore.updatePersistedField(context, config, LendMthpMode.KEY,
            changed -> changed.item.set(LendMthpMode.KEY, LendMthpMode.SINGLE));
    }

    /**
     * Pre-start check: can this guest work with its memory lent to the hypervisor?
     * {@link ProtectedGuestPreflight} answers that from the image itself, whichever way this VM
     * boots -- a Linux kernel with no restricted DMA pool, or a Windows install with USB
     * passthrough pointing at it. An image it cannot read, or an OS it has no rule for, raises
     * nothing.
     *
     * <p>There is something to repair, and it is one setting: pseudo-unprotected shares the
     * guest's RAM rather than lending it, and both cases work. Unlike the LEND correction it is
     * <em>not</em> persisted -- protection is a choice the user made about this VM, and a start
     * that quietly downgraded it for good would be a worse surprise than the one it prevents.
     * The session copy this hands on is the whole of the change.</p>
     *
     * <p>Starting anyway stays the countdown's answer, as everywhere else: it costs the feature
     * that wanted the host's reach, and nothing that changes a user's configuration should
     * happen because nobody was looking.</p>
     */
    private static void guardProtectedGuest(
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull Consumer<VMConfig> proceed
    ) {
        // An image-booting VM with the menu ahead of it is asked there instead, per entry.
        var menuWillAsk = BootMenuDialog.wanted(config) && ui.isAlive();
        ProtectedGuestPreflight.check(config, menuWillAsk, reason -> mainHandler.post(() -> {
            if (reason == null || !ui.isAlive()) {
                // Nobody to ask: the start was requested, so honour it.
                proceed.accept(config);
                return;
            }
            promptProtectedGuest(config, ui, reason, proceed);
        }));
    }

    private static void promptProtectedGuest(
        @NonNull VMConfig config,
        @NonNull UIContext ui,
        @NonNull ProtectedGuestPreflight.Reason reason,
        @NonNull Consumer<VMConfig> proceed
    ) {
        var ctx = ui.getContext();
        var dma = reason == ProtectedGuestPreflight.Reason.DMA_POOL;
        var dialog = new MaterialAlertDialogBuilder(ctx)
            .setTitle(dma ? R.string.vm_protected_guest_dma_title
                : R.string.vm_protected_guest_usb_title)
            .setMessage(dma ? R.string.vm_protected_guest_dma_message
                : R.string.vm_protected_guest_usb_message)
            // Changing nothing is the neutral answer, the mode switch the positive one.
            .setNeutralButton(R.string.vm_protected_guest_start_anyway, (d, w) ->
                proceed.accept(config))
            .setPositiveButton(R.string.vm_protected_guest_pseudo, (d, w) ->
                proceed.accept(pseudoUnprotectedSession(config)))
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        dialog.show();
        if (!ProtectedVM.supportsPseudoUnprotected(config.item)) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setVisibility(android.view.View.GONE);
        }
        guardCountdown(ctx, dialog, R.string.vm_protected_guest_start_countdown,
            () -> proceed.accept(config));
    }

    /**
     * This VM as pseudo-unprotected, for one start: a copy, so the store and the editor keep
     * the mode the user chose.
     *
     * <p>Through JSON for the same reason {@link #readonlyForSession} is -- DataItem's copy
     * constructor shares the nested items, so a copy made any other way would write straight
     * back into the caller's config.</p>
     */
    @NonNull
    private static VMConfig pseudoUnprotectedSession(@NonNull VMConfig config) {
        try {
            var session = new VMConfig();
            session.item.set(config.toJson());
            session.item.set(ProtectedVM.KEY, ProtectedVM.PSEUDO_UNPROTECTED);
            return session;
        } catch (Exception e) {
            // The user asked for this start to be pseudo-unprotected; a live flip still starts
            // it that way, and nothing is saved either way.
            Log.w(TAG, "session config copy failed; flipping the live config instead", e);
            config.item.set(ProtectedVM.KEY, ProtectedVM.PSEUDO_UNPROTECTED);
            return config;
        }
    }

    /**
     * Puts the 5-second countdown on a guard dialog, ending in {@code onFinish}.
     *
     * <p>Every guard prompt lays its answers out the same way, by what pressing one means:
     *
     * <ul>
     *   <li><b>neutral</b> (bottom left) -- go ahead, changing nothing;</li>
     *   <li><b>positive</b> (bottom right) -- go ahead, with the change that fixes it;</li>
     *   <li><b>negative</b> -- do not go ahead.</li>
     * </ul>
     *
     * <p>The countdown lands on the neutral button, and only falls to the positive one when the
     * dialog has no neutral -- i.e. when going ahead unchanged was not on offer at all. That is
     * the whole rule: a start nobody is watching is never blocked, and never has a setting
     * changed under it.</p>
     *
     * <p>Touching the dialog anywhere but its buttons stops the countdown for good and puts the
     * button's own label back: someone is there, reading, and the answer is now theirs to give.
     * Pressing a button dismisses the dialog, which stops it too.</p>
     */
    private static void guardCountdown(
        @NonNull Context ctx,
        @NonNull AlertDialog dialog,
        @StringRes int countdownText,
        @NonNull Runnable onFinish
    ) {
        var neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        var button = neutral != null ? neutral : dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        // What the button said before the countdown took it over, to put back on a touch.
        var label = button == null ? null : button.getText();
        if (button != null)
            button.setText(ctx.getString(countdownText, 5));
        var timer = new CountDownTimer(5000, 1000) {
            @Override
            public void onTick(long ms) {
                if (button != null)
                    button.setText(ctx.getString(
                        countdownText, (int) Math.ceil(ms / 1000.0)));
            }

            @Override
            public void onFinish() {
                dialog.dismiss();
                onFinish.run();
            }
        };
        dialog.setOnDismissListener(d -> timer.cancel());
        DialogTouch.whenTouched(dialog, () -> {
            timer.cancel();
            if (button != null) button.setText(label);
        });
        timer.start();
    }

    /**
     * Pre-start check: does this VM's configuration reach for a host kernel module nobody has
     * loaded? {@link KernelModulePreflight} answers that from the config itself (pseudo-
     * unprotected RAM, GPU acceleration, a VM too big for the 6.1 Gunyah driver's page list),
     * counting only the modules the Kernel Module page would actually offer on this phone - a
     * module built for another kernel or another SoC is not something to warn about.
     *
     * <p>Unlike the disk guards there is nothing here to repair on the user's behalf: loading a
     * module is a decision of its own, made in the Kernel Module page, which is why the offer is
     * to go there rather than to fix it from this dialog. Starting anyway is a real answer too -
     * a missing module costs the feature that wanted it, and does not corrupt anything - so it
     * is what the countdown settles on for a start nobody is watching. The exception is a module
     * the start cannot get past at all ({@link KernelModulePreflight.Missing#blocksStart}): then
     * there is no countdown, because the answer it would give is a start that is certain to fail.
     */
    private static void guardKernelModules(
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull Runnable proceed
    ) {
        var appContext = ui.getContext().getApplicationContext();
        runOnPool(() -> {
            List<KernelModulePreflight.Missing> missing;
            try {
                missing = KernelModulePreflight.check(appContext, config.item);
            } catch (Exception e) {
                Log.w(TAG, "kernel-module preflight failed", e);
                missing = List.of();
            }
            if (missing.isEmpty()) {
                mainHandler.post(proceed);
                return;
            }
            var found = missing;
            mainHandler.post(() -> promptKernelModules(ui, found, proceed));
        });
    }

    private static void promptKernelModules(
        @NonNull UIContext ui,
        @NonNull List<KernelModulePreflight.Missing> missing,
        @NonNull Runnable proceed
    ) {
        if (!ui.isAlive()) {
            // Nobody to ask: the start was requested, so honour it.
            proceed.run();
            return;
        }
        var ctx = ui.getContext();
        var lines = new StringBuilder();
        boolean blocks = false;
        for (var m : missing) {
            lines.append("\n- ").append(m.display).append(": ").append(ctx.getString(m.reason));
            blocks |= m.blocksStart;
        }
        var message = ctx.getString(blocks ? R.string.vm_kernel_module_message_blocking
            : R.string.vm_kernel_module_message, lines.toString());
        var dialog = new MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vm_kernel_module_title)
            .setMessage(message)
            .setNeutralButton(R.string.vm_kernel_module_start_anyway, (d, w) -> proceed.run())
            .setPositiveButton(R.string.vm_kernel_module_manage, (d, w) -> showKernelModules(ctx))
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        dialog.show();
        if (!blocks)
            guardCountdown(ctx, dialog, R.string.vm_kernel_module_start_countdown, proceed);
    }

    /**
     * Opens the Kernel Module list (the same one Settings shows). This ends the start: loading a
     * module is not instant, and re-deciding from a page the user is still working in would be
     * guesswork - they start the VM again when they are done.
     */
    private static void showKernelModules(@NonNull Context ctx) {
        if (ctx instanceof FragmentActivity) {
            KernelModuleDialog.show(((FragmentActivity) ctx).getSupportFragmentManager());
            return;
        }
        Log.w(TAG, "no fragment host for the kernel module list");
        Toast.makeText(ctx, R.string.vm_kernel_module_manage_unavailable, LENGTH_LONG).show();
    }

    /**
     * Pre-start check: can the huge-page reserve back this VM right now?
     *
     * <p>When it cannot, the memory crosvm hands the hypervisor comes from ordinary movable
     * memory instead of the reserve's isolated folios, and handing that over means migrating it
     * out of CMA first -- which on a tight phone has stalled the whole host for minutes or reset
     * it outright. The pool refills a couple of seconds after a VM exits, so the usual cause is
     * simply starting again too soon, and the usual fix is to wait a moment and retry.
     *
     * <p>Resizable pools are prepared by the daemon after the start is committed. Checking
     * them here would warn on every start after the last VM released the target to zero.
     * Older modules still use this prompt; they cannot grow their target at runtime.
     */
    private static void guardHugePagePool(
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull Runnable proceed
    ) {
        runOnPool(() -> {
            // Only a VM drawing on the Gunyah pool has anything to check. For any other the
            // shared preferences are irrelevant, so they must not be able to block its start.
            if (!PoolPreflight.appliesTo(config.item)) {
                mainHandler.post(proceed);
                return;
            }
            // The preference only decides whether to warn about a short reserve; the daemon
            // reads its own copy at admission. So an unreadable or unconfirmed shared store falls
            // back to the local mirror instead of refusing the start over a warning.
            boolean autoReserve = isHugepageAutoReserveEnabled(ui.getContext());
            try {
                var preferences = HostPreferencesClient.getInstance().synchronizeLegacy();
                if (preferences.writable) autoReserve = preferences.value(HostPreferencesClient.AUTO_RESERVE);
                else Log.w(TAG, "shared host preferences unconfirmed; using the local auto-reserve setting");
            } catch (HostPreferencesClient.Blocked error) {
                if (!error.unsupported) Log.w(TAG, "shared host preferences blocked; using the local auto-reserve setting", error);
            } catch (Exception error) {
                Log.w(TAG, "cannot read shared host preferences; using the local auto-reserve setting", error);
            }
            // With automatic sizing off the daemon leaves the reserve alone: warn when it is short.
            if (autoReserve && PoolPreflight.canResize(config.item)) {
                mainHandler.post(proceed);
                return;
            }
            var status = PoolPreflight.check(config.item);
            if (status.isEnough()) {
                mainHandler.post(proceed);
                return;
            }
            mainHandler.post(() -> promptHugePageShort(config, ui, status, proceed));
        });
    }

    private static void promptHugePageShort(
        @NonNull VMConfig config,
        @NonNull UIContext ui,
        @NonNull PoolPreflight.Status status,
        @NonNull Runnable proceed
    ) {
        if (!ui.isAlive()) {
            // Nobody to ask: the start was requested, so honour it.
            proceed.run();
            return;
        }
        var ctx = ui.getContext();
        var message = new StringBuilder(ctx.getString(R.string.vm_hugepage_short_message,
            status.availMb(), status.neededMb(), status.shortMb()));
        // Name the media guest pool when it is part of what is being asked for. Everything else
        // in the figure is the VM's memory and its renderer pool, which the user set on purpose
        // and can see; the video pool is a side effect of a switch on another tab. The host pool
        // is deliberately not named: it is consume_system_mem and already inside the memory size.
        long mediaGuestMb = VpuConfig.bootMediaGuestMb(config.item);
        if (mediaGuestMb > 0)
            message.append("\n\n").append(
                ctx.getString(R.string.vm_hugepage_short_media_guest, mediaGuestMb));
        new MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vm_hugepage_short_title)
            .setMessage(message.toString())
            .setPositiveButton(R.string.vm_hugepage_short_settings, (d, w) ->
                ctx.startActivity(new Intent(ctx, HugePageActivity.class)))
            .setNeutralButton(R.string.vm_hugepage_short_start_anyway, (d, w) -> proceed.run())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private static void startAfterGuard(
        VmStartSession startSession,
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull AtomicBoolean wantOpenConsole
    ) {
        // manual GUI start of an image-booting VM goes through the
        // GRUB-style entry menu first (auto-start in the daemon does not)
        if (BootMenuDialog.wanted(config) && ui.isAlive()) {
            BootMenuDialog.show(
                ui.getContext(), config,
                (bootEntry, remember, selected, builtinCmdline, pseudoUnprotected) -> {
                    var appContext = ui.getContext().getApplicationContext();
                    runOnPool(() -> {
                        try {
                            var startEntry = remember
                                ? rememberChoice(appContext, config, bootEntry, selected, builtinCmdline)
                                : bootEntry;
                            if (remember) startSession.savedField(config, "boot");
                            mainHandler.post(() -> {
                                if (!pseudoUnprotected) {
                                    doCreateAndStart(startSession, config, mainHandler, ui, wantOpenConsole, startEntry);
                                    return;
                                }
                                // Recheck the module required by this session's protection mode.
                                var session = pseudoUnprotectedSession(config);
                                guardKernelModules(session, mainHandler, ui, () -> doCreateAndStart(
                                    startSession, session, mainHandler, ui, wantOpenConsole, startEntry));
                            });
                        } catch (Exception e) { showError(mainHandler, ui, e.getMessage()); }
                    });
                },
                () -> { /* cancelled: do not start */ }
            );
            return;
        }
        doCreateAndStart(startSession, config, mainHandler, ui, wantOpenConsole, null);
    }

    /**
     * Pre-start check: a disk attached writable while registered overlays build on it must not
     * be written - the overlays' copy-on-write base would shift under them - so offer to flip
     * those attachments to read-only (persisted) and start. Backend-independent, unlike the
     * crosvm-specific guards. The registry changes after this VM was configured (an overlay
     * created elsewhere), which is why the disk editor's forced-readonly alone isn't enough.
     */
    private static void guardLockedParents(
        VmStartSession startSession,
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull Runnable proceed
    ) {
        if (!ui.isAlive()) {
            proceed.run();
            return;
        }
        var appContext = ui.getContext().getApplicationContext();
        runOnPool(() -> {
            // Reconcile parent links from the images' own headers first, so registries predating
            // the overlay tree (or images rebased outside the app) lock correctly from here on.
            // Cheap and unambiguous at this point: a chain whose members are all present is
            // exactly the case where linking is right, and a broken one can't boot anyway.
            var lockedPaths = new ArrayList<String>();
            try {
                BackingChainLinker.repairAllBlocking(appContext, qcow2DiskPaths(config));
                var diskStore = DiskStore.loadForPlanning(appContext);
                // Every slot not flagged read-only, as droidvmd's start check counts them.
                for (var path : VmDiskSharing.unflaggedPaths(config)) {
                    var registered = diskStore.findByPath(path);
                    if (registered != null && diskStore.hasChildren(registered.getId()))
                        lockedPaths.add(path);
                }
            } catch (Exception e) {
                Log.w(TAG, "locked-parent check failed", e);
                showError(mainHandler, ui, e.getMessage());
                return;
            }
            if (lockedPaths.isEmpty()) {
                mainHandler.post(proceed);
                return;
            }
            mainHandler.post(() -> {
                if (!ui.isAlive()) return;
                var ctx = ui.getContext();
                var files = new StringBuilder();
                for (var p : lockedPaths) files.append("\n- ").append(basename(p));
                new MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.vm_locked_disk_title)
                    .setMessage(ctx.getString(R.string.vm_locked_disk_message, files))
                    .setPositiveButton(R.string.vm_locked_disk_readonly_start, (d, w) ->
                        runOnPool(() -> {
                            try {
                                applyReadonly(appContext, config, lockedPaths);
                                startSession.savedField(config, "disks");
                                mainHandler.post(proceed);
                            } catch (Exception e) { showError(mainHandler, ui, e.getMessage()); }
                        }))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            });
        });
    }

    /**
     * Pre-start check: another VM attaches the same disk file. Two writers corrupt the image and
     * a reader under a writer sees it change underneath, so droidvmd starts a disk that more than
     * one saved slot names only read-only - whatever the other VMs' run state, since it counts
     * the saved inventory (validate_disk_start). A writable start would just be refused; offer
     * this start read-only for those disks instead.
     *
     * <p>That flip lasts one boot: the copy handed to {@code proceed} is what the daemon is
     * given, and the stored config keeps its writable slots, so the next start decides again
     * from what the user saved.
     */
    private static void guardSharedDisks(
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull Consumer<VMConfig> proceed
    ) {
        var appContext = ui.getContext().getApplicationContext();
        runOnPool(() -> {
            final Map<String, List<String>> held;
            try {
                var vmStore = DiskDependencyUpdater.loadForPlanning(appContext);
                held = VmDiskSharing.sharersOf(vmStore, config.getId(), VmDiskSharing.unflaggedPaths(config));
            } catch (Exception e) {
                Log.w(TAG, "shared-disk check failed", e);
                showError(mainHandler, ui, e.getMessage());
                return;
            }
            if (held.isEmpty()) {
                mainHandler.post(() -> proceed.accept(config));
                return;
            }
            mainHandler.post(() -> promptSharedDisks(config, ui, held, proceed));
        });
    }

    private static void promptSharedDisks(
        @NonNull VMConfig config,
        @NonNull UIContext ui,
        @NonNull Map<String, List<String>> held,
        @NonNull Consumer<VMConfig> proceed
    ) {
        Runnable start = () -> proceed.accept(readonlyForSession(config, held.keySet()));
        // Nobody to ask: the start was requested and read-only is the answer that cannot corrupt
        // anything, which is the same one the countdown below settles on.
        if (!ui.isAlive()) {
            start.run();
            return;
        }
        var ctx = ui.getContext();
        var files = new StringBuilder();
        for (var entry : held.entrySet())
            files.append("\n- ").append(basename(entry.getKey()))
                .append(" (").append(String.join(", ", entry.getValue())).append(")");
        var dialog = new MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vm_shared_disk_title)
            .setMessage(ctx.getString(R.string.vm_shared_disk_message, files.toString()))
            .setPositiveButton(R.string.vm_shared_disk_readonly_start, (d, w) -> start.run())
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        dialog.show();
        // Starting unchanged is not on offer here -- writable is what would corrupt the other
        // VM's disk -- so this dialog has no neutral answer and the countdown falls to the
        // read-only start, the only safe one.
        guardCountdown(ctx, dialog, R.string.vm_shared_disk_readonly_countdown, start);
    }

    /**
     * A copy of {@code config} with {@code paths} attached read-only, for this start only. The
     * daemon is handed the copy (vm_create/vm_modify take whatever config the chain carries), so
     * neither the VM store nor the config the UI holds records the flip.
     */
    @NonNull
    private static VMConfig readonlyForSession(
        @NonNull VMConfig config,
        @NonNull Set<String> paths
    ) {
        var pathList = new ArrayList<>(paths);
        try {
            var session = new VMConfig();
            // Through JSON: DataItem's copy constructor shares the nested items, and setting
            // read-only on those would write straight back into the caller's config.
            session.item.set(config.toJson());
            setReadonlyOnDisks(session, pathList);
            return session;
        } catch (Exception e) {
            // Starting writable is what this guard exists to prevent, so flip the live config
            // instead and accept that the editor shows read-only until it reloads; nothing is
            // saved either way.
            Log.w(TAG, "session config copy failed; flipping the live config instead", e);
            setReadonlyOnDisks(config, pathList);
            return config;
        }
    }

    /** Flip the given attachments to read-only on the live config and the persisted VM store. */
    private static void applyReadonly(
        @NonNull Context context,
        @NonNull VMConfig config,
        @NonNull List<String> paths
    ) throws Exception {
        VMStore.updatePersistedField(context, config, "disks", changed -> setReadonlyOnDisks(changed, paths));
    }

    private static void setReadonlyOnDisks(@NonNull VMConfig config, @NonNull List<String> paths) {
        var disks = config.item.opt("disks", null);
        if (disks == null || !disks.is(DataItem.Type.ARRAY)) return;
        for (var disk : disks.asArray()) {
            if (paths.contains(disk.optString("path", "")))
                disk.set("readonly", true);
        }
    }

    /**
     * Pre-start check: crosvm refuses to open a qcow2 with internal snapshots for writing (it
     * has no snapshot support, and writing would corrupt them), so a writable disk carrying
     * snapshots means the VM cannot start at all. Offer to flatten it - the same convert the
     * compression guard uses, which keeps the active state and drops the snapshots - and say so
     * plainly, since that is destructive in a way the compression convert is not. There is no
     * "start anyway": crosvm would just fail to open the disk. Read-only disks are skipped;
     * crosvm accepts snapshots there.
     */
    private static void guardSnapshotDisks(
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @Nullable ConvertLauncher convertLauncher,
        @NonNull Runnable proceed
    ) {
        if (convertLauncher == null
            || optEnum(config.item, "backend", VMBackend.DEFAULT) != VMBackend.CROSVM) {
            proceed.run();
            return;
        }
        var qcow2 = qcow2DiskPaths(config, true);
        if (qcow2.isEmpty()) {
            proceed.run();
            return;
        }
        runOnPool(() -> {
            var snapshotted = new JSONArray();
            for (var p : qcow2)
                if (hasInternalSnapshots(p)) snapshotted.put(p);
            if (snapshotted.length() == 0)
                mainHandler.post(proceed);
            else
                mainHandler.post(() ->
                    promptFlattenSnapshots(ui, convertLauncher, snapshotted, proceed));
        });
    }

    private static void promptFlattenSnapshots(
        @NonNull UIContext ui,
        @NonNull ConvertLauncher convertLauncher,
        @NonNull JSONArray snapshotted,
        @NonNull Runnable proceed
    ) {
        if (!ui.isAlive()) return;
        var ctx = ui.getContext();
        var files = new StringBuilder();
        for (int i = 0; i < snapshotted.length(); i++) {
            var p = snapshotted.optString(i, "");
            if (!p.isEmpty()) files.append("\n- ").append(basename(p));
        }
        new MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vm_snapshot_disk_title)
            .setMessage(ctx.getString(R.string.vm_snapshot_disk_message, files.toString()))
            .setPositiveButton(R.string.vm_snapshot_disk_flatten,
                (d, w) -> convertNext(ctx, convertLauncher, snapshotted, 0, true, proceed))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /**
     * Pre-start check: for an Android AVF VM with qcow2 disks, detect each disk's compression via
     * qemu-img ({@link DiskCompress#detect}; ImageUtils runs it through the root run-context,
     * so daemon-owned paths read fine) and prompt to convert any whose compression isn't in
     * {@link DiskCompress#AVF_SUPPORTED} - the convert rewrites uncompressed, which AVF accepts -
     * then {@code proceed}; otherwise {@code proceed} straight away. Bundled crosvm and QEMU read
     * deflate and zstd compressed clusters directly, so they skip this guard. A detection failure
     * reads as uncompressed, so a check hiccup never blocks a start (a real boot would surface
     * the problem anyway).
     */
    private static void guardCompressedDisks(
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @Nullable ConvertLauncher convertLauncher,
        @NonNull Runnable proceed
    ) {
        if (convertLauncher == null
            || optEnum(config.item, "backend", VMBackend.DEFAULT) != VMBackend.AVF) {
            proceed.run();
            return;
        }
        var qcow2 = qcow2DiskPaths(config);
        if (qcow2.isEmpty()) {
            proceed.run();
            return;
        }
        runOnPool(() -> {
            // Walk each disk's whole backing chain: AVF reads base images too, so compressed
            // clusters anywhere in the chain are rejected at start.
            // The convert preserves an overlay's backing (appendConvert carries it), so
            // decompressing a chain member never flattens it.
            var unsupported = new JSONArray();
            var seen = new HashSet<String>();
            for (var top : qcow2)
                for (var p : backingChainOf(top))
                    if (seen.add(p) && !DiskCompress.detect(p).isAvfSupported())
                        unsupported.put(p);
            if (unsupported.length() == 0)
                mainHandler.post(proceed);
            else
                mainHandler.post(() ->
                    promptConvert(config, ui, convertLauncher, unsupported, proceed));
        });
    }

    /** {@code path} plus every backing file under it (header walk, cycle- and depth-guarded). */
    @NonNull
    private static List<String> backingChainOf(@NonNull String path) {
        var out = new ArrayList<String>();
        var seen = new HashSet<String>();
        var current = path;
        for (int i = 0; i < DiskTree.MAX_DEPTH && seen.add(current); i++) {
            out.add(current);
            try {
                var info = ImageUtils.getImageInfo(current);
                var backing = info.optString("full-backing-filename",
                    info.optString("backing-filename", ""));
                if (backing.isEmpty()) break;
                if (!backing.startsWith("/"))
                    backing = pathJoin(dirname(current), backing);
                current = backing;
            } catch (Exception e) {
                break; // unreadable member - the boot itself will surface it
            }
        }
        return out;
    }

    private static void promptConvert(
        @NonNull VMConfig config,
        @NonNull UIContext ui,
        @NonNull ConvertLauncher convertLauncher,
        @NonNull JSONArray compressed,
        @NonNull Runnable proceed
    ) {
        if (!ui.isAlive()) return;
        var ctx = ui.getContext();
        var files = new StringBuilder();
        for (int i = 0; i < compressed.length(); i++) {
            var p = compressed.optString(i, "");
            if (!p.isEmpty()) files.append("\n- ").append(basename(p));
        }
        var dialog = new MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vm_compressed_disk_title)
            .setMessage(ctx.getString(R.string.vm_compressed_disk_message, files.toString()))
            .setPositiveButton(R.string.vm_compressed_disk_convert,
                (d, w) -> convertNext(ctx, convertLauncher, compressed, 0, false, proceed))
            .setNeutralButton(R.string.vm_compressed_disk_start_anyway, (d, w) -> proceed.run())
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        dialog.show();
        guardCountdown(ctx, dialog, R.string.vm_compressed_disk_start_countdown, proceed);
    }

    /** Convert each compressed disk in turn, then {@code proceed} to start. */
    private static void convertNext(
        @NonNull Context ctx,
        @NonNull ConvertLauncher convertLauncher,
        @NonNull JSONArray compressed,
        int i,
        boolean dropSnapshots,
        @NonNull Runnable proceed
    ) {
        if (i >= compressed.length()) {
            proceed.run();
            return;
        }
        var path = compressed.optString(i, "");
        if (path.isEmpty()) {
            convertNext(ctx, convertLauncher, compressed, i + 1, dropSnapshots, proceed);
            return;
        }
        // The daemon rewrites registered disks under its file leases; there is no
        // path-only fallback, and an unregistered disk cannot start anyway.
        var main = new Handler(android.os.Looper.getMainLooper());
        runOnPool(() -> {
            var disk = DiskStore.loadForPlanning(ctx).findByPath(path);
            main.post(() -> {
                if (ctx instanceof android.app.Activity && ((android.app.Activity) ctx).isFinishing()) return;
                if (disk == null) {
                    Toast.makeText(ctx, ctx.getString(R.string.disk_operation_unregistered, basename(path)), LENGTH_LONG).show();
                    return;
                }
                final Intent intent;
                try {
                    // No compress: convert rewrites uncompressed and keeps an overlay's backing.
                    var task = new JSONObject().put("action", "convert");
                    if (dropSnapshots) task.put("drop_snapshots", true);
                    intent = DiskOperationActivity.createIntent(ctx, disk.getId(), task);
                } catch (Exception e) {
                    Log.e(TAG, "Failed to build convert task", e);
                    return;
                }
                intent.putExtra(DiskOperationActivity.EXTRA_AUTOFINISH, true);
                convertLauncher.launch(intent,
                    () -> convertNext(ctx, convertLauncher, compressed, i + 1, dropSnapshots, proceed));
            });
        });
    }

    /** Absolute paths of the VM's qcow2 disks (the ones crosvm reads as blocks). */
    @NonNull
    private static List<String> qcow2DiskPaths(@NonNull VMConfig config) {
        return qcow2DiskPaths(config, false);
    }

    /**
     * Absolute paths of the VM's qcow2 disks; with {@code writableOnly}, skips the ones attached
     * read-only ({@code ro=true}), which crosvm opens under rules of their own - notably it
     * accepts internal snapshots there, since reading never touches them.
     */
    @NonNull
    private static List<String> qcow2DiskPaths(@NonNull VMConfig config, boolean writableOnly) {
        var out = new ArrayList<String>();
        var disks = config.item.opt("disks", null);
        if (disks != null && disks.is(DataItem.Type.ARRAY)) {
            for (var disk : disks.asArray()) {
                var path = disk.optString("path", "");
                if (path.isEmpty() || DiskFormat.fromFilename(path) != DiskFormat.QCOW2)
                    continue;
                if (writableOnly && disk.optBoolean("readonly", false))
                    continue;
                out.add(path);
            }
        }
        return out;
    }

    /**
     * Persists a "remember this choice" boot-menu selection to the on-disk
     * VM store -- the source of truth the list reloads on resume, which is
     * why a one-shot start that only mutated the in-memory config never
     * stuck. The same change is mirrored onto {@code config} so the daemon
     * gets it via vm_modify. The built-in kernel is baked into a plain
     * manual source (so it persists without a one-shot override and the
     * menu stops appearing for that VM); image entries are pinned, with a
     * null selection clearing the pin to follow the bootloader default.
     *
     * @return the boot_entry to start with (null once the built-in choice
     *         has been baked into the config; the original key otherwise)
     */
    @Nullable
    private static String rememberChoice(
        @NonNull Context context,
        @NonNull VMConfig config,
        @Nullable String bootEntry,
        @Nullable BootConfig.ImageEntry selected,
        @Nullable String builtinCmdline
    ) throws Exception {
        boolean builtin = BootConfig.BUILTIN_ENTRY_KEY.equals(bootEntry);
        VMStore.updatePersistedField(context, config, "boot",
            changed -> applyChoice(BootConfig.of(changed), builtin, selected, builtinCmdline));
        // built-in now boots as a plain manual config -- no one-shot override
        return builtin ? null : bootEntry;
    }

    private static void applyChoice(
        @NonNull BootConfig boot,
        boolean builtin,
        @Nullable BootConfig.ImageEntry selected,
        @Nullable String builtinCmdline
    ) {
        if (!builtin) {
            boot.setImageEntry(selected);
            return;
        }
        boot.setLinuxSource(BootConfig.LinuxSource.MANUAL);
        boot.setKernel(cn.classfun.droidvm.lib.Constants.getBuiltinKernelPath());
        boot.setInitrd(cn.classfun.droidvm.lib.Constants.getBuiltinInitrdPath());
        boot.setCmdline(builtinCmdline != null && !builtinCmdline.isEmpty()
            ? builtinCmdline : BootConfig.DEFAULT_MANUAL_CMDLINE);
    }

    private static void doCreateAndStart(
        VmStartSession startSession,
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull AtomicBoolean wantOpenConsole,
        @Nullable String bootEntry
    ) {
        var appContext = ui.getContext().getApplicationContext();
        runOnPool(() -> {
            try {
                NicLeaseAllocator.resolveAndPersist(config, appContext);
                startSession.savedField(config, "networks");
                if (startSession.start(config, bootEntry, isClearLogsBeforeStartEnabled(appContext))) {
                    if (isAutoConsoleEnabled(appContext)) wantOpenConsole.set(true);
                    return;
                }
                final Boolean clearLogs = HostPreferencesClient.getInstance().supported()
                    ? null : isClearLogsBeforeStartEnabled(appContext);
                mainHandler.post(() -> pushAndStart(config, mainHandler, ui, wantOpenConsole, bootEntry, clearLogs));
            } catch (Exception e) { showError(mainHandler, ui, e.getMessage()); }
        });
    }

    private static void pushAndStart(
        @NonNull VMConfig config,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @NonNull AtomicBoolean wantOpenConsole,
        @Nullable String bootEntry,
        @Nullable Boolean clearLogs
    ) {
        var conn = DaemonConnection.getInstance();
        DaemonConnection.OnError err = e ->
            showDaemonError(mainHandler, ui, e);
        DaemonConnection.OnUnsuccessful f = resp ->
            showError(mainHandler, ui, resp.optString("message", "Unknown error"));
        DaemonConnection.OnResponse onStart = resp -> {
            if (isAutoConsoleEnabled(ui.getContext()))
                wantOpenConsole.set(true);
        };
        DaemonConnection.OnResponse onCreateModify = resp -> conn
            .buildRequest("vm_start")
            .copy(resp, "vm_id")
            .put("clear_logs_before_start", clearLogs)
            .put("boot_entry", bootEntry == null ? "" : bootEntry)
            .onResponse(onStart)
            .onUnsuccessful(f)
            .onError(err)
            .invoke();
        DaemonConnection.OnResponse onExists = resp -> {
            var exists = resp.optBoolean("exists", false);
            conn.buildRequest(exists ? "vm_modify" : "vm_create")
                .put("config", config)
                .onResponse(onCreateModify)
                .onUnsuccessful(f)
                .onError(err)
                .invoke();
        };
        conn.buildRequest("vm_exists")
            .put("vm_id", config.getId())
            .onResponse(onExists)
            .onUnsuccessful(f)
            .onError(err)
            .invoke();
    }

    public static void sendCommand(
        @NonNull String command,
        @NonNull UUID vmId,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui
    ) {
        sendCommand(command, vmId, mainHandler, ui, null);
    }

    public static void sendCommand(
        @NonNull String command,
        @NonNull UUID vmId,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui,
        @Nullable Runnable onSuccess
    ) {
        DaemonConnection.OnError err = e ->
            showDaemonError(mainHandler, ui, e);
        DaemonConnection.OnUnsuccessful f = resp ->
            showError(mainHandler, ui, resp.optString("message", "Unknown error"));
        DaemonConnection.getInstance().buildRequest(command)
            .put("vm_id", vmId.toString())
            .onResponse(resp -> {
                if (onSuccess != null) onSuccess.run();
            })
            .onUnsuccessful(f)
            .onError(err)
            .invoke();
    }

    public static void sendControlCommand(
        @NonNull String cmd,
        @NonNull UUID vmId,
        @NonNull Handler mainHandler,
        @NonNull UIContext ui
    ) {
        DaemonConnection.OnError err = e ->
            showDaemonError(mainHandler, ui, e);
        DaemonConnection.OnUnsuccessful f = resp ->
            showError(mainHandler, ui, "no_sleep_button".equals(resp.optString("code", ""))
                ? ui.getContext().getString(R.string.vm_info_sleepbtn_unsupported)
                : resp.optString("message", "Unknown error"));
        DaemonConnection.getInstance().buildRequest("vm_control")
            .put("vm_id", vmId.toString())
            .put("cmd", cmd)
            .onResponse(resp -> {
                // Windows only turns its display back on with the first press.
                if ("powerbtn".equals(cmd))
                    showError(mainHandler, ui, ui.getContext().getString(R.string.vm_info_powerbtn_pressed));
            })
            .onUnsuccessful(f)
            .onError(err)
            .invoke();
    }

    private static void showError(@NonNull Handler handler, UIContext ui, String msg) {
        handler.post(() -> {
            if (ui.isAlive())
                Toast.makeText(ui.getContext(), msg, LENGTH_LONG).show();
        });
    }

    private static void showDaemonError(@NonNull Handler handler, UIContext ui, Exception e) {
        Log.e(TAG, "Daemon request failed", e);
        handler.post(() -> {
            if (ui.isAlive())
                Toast.makeText(ui.getContext(), R.string.vm_daemon_error, LENGTH_LONG).show();
        });
    }
}
