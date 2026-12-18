// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.info;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static android.widget.Toast.LENGTH_LONG;
import static android.widget.Toast.LENGTH_SHORT;
import static cn.classfun.droidvm.lib.store.enums.Enums.applyText;
import static cn.classfun.droidvm.lib.store.enums.Enums.optEnum;
import static cn.classfun.droidvm.lib.utils.StringUtils.basename;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;
import static cn.classfun.droidvm.ui.vm.VMActions.sendCommand;
import static cn.classfun.droidvm.ui.vm.VMActions.sendControlCommand;

import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.compose.ui.platform.ComposeView;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.CollapsingToolbarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import cn.classfun.droidvm.DroidVMApp;
import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.DaemonConnection;
import cn.classfun.droidvm.lib.daemon.ForegroundCallback;
import cn.classfun.droidvm.lib.daemon.VMEventHandler;
import cn.classfun.droidvm.lib.daemon.VmConfigClient;
import cn.classfun.droidvm.lib.store.base.DataItem;
import cn.classfun.droidvm.lib.store.network.NetworkStore;
import cn.classfun.droidvm.lib.store.vm.BootConfig;
import cn.classfun.droidvm.lib.store.vm.ProtectedVM;
import cn.classfun.droidvm.lib.store.vm.VMConfig;
import cn.classfun.droidvm.lib.store.vm.VMState;
import cn.classfun.droidvm.lib.store.vm.VMStore;
import cn.classfun.droidvm.lib.ui.UIContext;
import cn.classfun.droidvm.ui.vm.VMActions;
import cn.classfun.droidvm.ui.vm.VMDeletion;
import cn.classfun.droidvm.ui.vm.edit.VMEditActivity;
import cn.classfun.droidvm.ui.markdown.MarkdownRender;
import cn.classfun.droidvm.ui.widgets.container.CollapsibleContainer;
import cn.classfun.droidvm.ui.widgets.row.TextRowWidget;

public final class VMInfoActivity extends AppCompatActivity
    implements ForegroundCallback, DaemonConnection.EventListener {
    private static final String TAG = "VMInfoActivity";
    private final UIContext ui = UIContext.fromActivity(this);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean wantOpenConsole = new AtomicBoolean(false);
    // Pre-start convert (decompress a crosvm-unreadable qcow2): run this once
    // the convert Activity returns RESULT_OK.
    @Nullable
    private Runnable pendingAfterConvert;
    private final ActivityResultLauncher<Intent> convertResultLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            var cb = pendingAfterConvert;
            pendingAfterConvert = null;
            if (result.getResultCode() == RESULT_OK && cb != null) cb.run();
        });
    private final VMActions.ConvertLauncher convertLauncher = (intent, onConverted) -> {
        pendingAfterConvert = onConverted;
        convertResultLauncher.launch(intent);
    };
    private final ConsoleButton toolConsole = new ConsoleButton(this);
    private VMState oldState = VMState.STOPPED;
    private CollapsingToolbarLayout collapsingToolbar;
    private TextView tvState;
    private TextView tvStateDetail;
    private MaterialButton btnStartStop;
    private MaterialButton btnRestart;
    private MaterialButton btnSuspendResume;
    private MaterialButton btnConsole;
    private MaterialButton btnEdit;
    private MaterialButton btnDelete;
    private MaterialButton btnPowerBtn;
    private MaterialButton btnSleepBtn;
    private MaterialToolbar toolbar;
    private TextRowWidget rowCpu;
    private TextRowWidget rowMemory;
    private TextRowWidget rowKernel;
    private TextRowWidget rowProtected;
    private TextRowWidget rowDisks;
    private TextRowWidget rowOptions;
    private TextRowWidget rowCreated;
    private CollapsibleContainer ccNotes;
    private ComposeView notesPreview;
    private CollapsibleContainer ccPortForwards;
    private LinearLayout containerPortForwards;
    private TextView tvPfEmpty;
    public VMState currentState = VMState.STOPPED;
    /**
     * Whether currentState came from the daemon. Until it has (and again while the daemon is
     * unreachable), the page says it is loading and offers no actions: STOPPED is only the
     * field's default, and showing it as fact is how a running VM came to read "Stopped".
     */
    private boolean stateKnown = false;
    /** Retry of a vm_list that failed; reposted, never stacked. */
    private final Runnable retrySync = this::syncState;
    private boolean resumed = false;
    private static final long SYNC_RETRY_MS = 1000;
    public UUID vmId;
    public VMConfig config;
    public VMStore store;
    private final VmConfigClient configClient = new VmConfigClient(
        request -> DaemonConnection.getInstance().request(request));

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vm_info);
        collapsingToolbar = findViewById(R.id.collapsing_toolbar);
        tvState = findViewById(R.id.tv_state);
        tvStateDetail = findViewById(R.id.tv_state_detail);
        btnStartStop = findViewById(R.id.btn_start_stop);
        btnRestart = findViewById(R.id.btn_restart);
        btnSuspendResume = findViewById(R.id.btn_suspend_resume);
        btnConsole = findViewById(R.id.btn_console);
        btnEdit = findViewById(R.id.btn_edit);
        btnDelete = findViewById(R.id.btn_delete);
        btnPowerBtn = findViewById(R.id.btn_powerbtn);
        btnSleepBtn = findViewById(R.id.btn_sleepbtn);
        rowCpu = findViewById(R.id.row_cpu);
        rowMemory = findViewById(R.id.row_memory);
        rowKernel = findViewById(R.id.row_kernel);
        rowProtected = findViewById(R.id.row_protected);
        rowDisks = findViewById(R.id.row_disks);
        rowOptions = findViewById(R.id.row_options);
        rowCreated = findViewById(R.id.row_created);
        ccNotes = findViewById(R.id.cc_notes);
        notesPreview = findViewById(R.id.notes_preview);
        ccPortForwards = findViewById(R.id.cc_port_forwards);
        containerPortForwards = findViewById(R.id.container_port_forwards);
        tvPfEmpty = findViewById(R.id.tv_pf_empty);
        toolbar = findViewById(R.id.toolbar);
        initialize();
        // Loading until the first answer: no action offered on a state nobody has read yet.
        updateStateUI();
    }

    private void initialize() {
        var id = getIntent().getStringExtra("target_id");
        if (id == null) {
            finish();
            return;
        }
        vmId = UUID.fromString(id);
        store = new VMStore();
        runOnPool(() -> store.load(this));
        toolbar.setNavigationOnClickListener(v -> finish());
        btnStartStop.setOnClickListener(v -> onStartStopClicked());
        btnRestart.setOnClickListener(v -> doRestart());
        btnSuspendResume.setOnClickListener(v -> onSuspendResumeClicked());
        btnConsole.setOnClickListener(v -> toolConsole.showConsoleChooser());
        btnEdit.setOnClickListener(v -> openEdit());
        btnDelete.setOnClickListener(v -> doDelete());
        btnPowerBtn.setOnClickListener(v ->
            sendControlCommand("powerbtn", vmId, mainHandler, ui));
        btnSleepBtn.setOnClickListener(v ->
            sendControlCommand("sleepbtn", vmId, mainHandler, ui));
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        reloadConfig();
        syncState();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        mainHandler.removeCallbacks(retrySync);
    }

    @Override
    protected void onStart() {
        super.onStart();
        var app = (DroidVMApp) getApplication();
        var handler = app.getVMEventHandler();
        if (handler != null) handler.addForegroundCallback(TAG, this);
        DaemonConnection.getInstance().addListener(this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        var app = (DroidVMApp) getApplication();
        var handler = app.getVMEventHandler();
        if (handler != null) handler.removeForegroundCallback(TAG);
        DaemonConnection.getInstance().removeListener(this);
    }

    @Override
    public void onDaemonEvent(JSONObject data) {
        // VM state events reach this page through VMEventHandler's foreground callback.
    }

    /** A new connection may follow a daemon restart: what the page showed may be stale. */
    @Override
    public void onDaemonConnected() {
        mainHandler.post(() -> {
            if (isFinishing()) return;
            reloadConfig();
            syncState();
        });
    }

    @Override
    public void onDaemonDisconnected() {
        mainHandler.post(() -> {
            if (isFinishing()) return;
            stateKnown = false;
            updateStateUI();
        });
    }

    @Override
    @SuppressWarnings("unused")
    public void onVMStateChanged(UUID id, VMState state) {
        if (vmId.equals(id)) mainHandler.post(() -> {
            boolean changed = currentState != state;
            currentState = state;
            stateKnown = true;
            updateStateUI();
            // A start from this page can rewrite the config on its way (the boot menu's
            // "remember this choice", a one-time fix the user chose to keep); without a reload
            // the rows above go on describing the config from before the start.
            if (changed && !isFinishing()) reloadConfig();
        });
    }

    @Override
    @SuppressWarnings("unused")
    public void onVMExited(UUID id, String vmName, int exitCode, JSONObject data) {
        if (!vmId.equals(id)) return;
        mainHandler.post(() -> {
            if (isFinishing()) return;
            currentState = VMState.STOPPED;
            stateKnown = true;
            updateStateUI();
            if (exitCode == 0) {
                Toast.makeText(
                    this,
                    getString(R.string.vm_exited_success, vmName),
                    LENGTH_SHORT
                ).show();
            } else {
                Toast.makeText(this,
                    getString(VMEventHandler.exitMessageRes(exitCode), vmName, exitCode),
                    LENGTH_LONG
                ).show();
            }
        });
    }

    private void reloadConfig() {
        runOnPool(() -> {
            // The daemon's own copy when it owns the configuration. The local mirror trails it:
            // a start that just saved (the boot menu's "remember this choice") reports the VM
            // running before the mirror has caught up, and the page would show the old config.
            boolean fresh = false;
            try {
                if (configClient.supported()) fresh = store.load(configClient.read().document());
            } catch (Exception error) {
                Log.w(TAG, "Cannot read the VM configuration from the daemon; using the local copy", error);
            }
            if (!fresh) store.load(this);
            config = store.findById(vmId);
            runOnUiThread(config == null ? this::finish : this::populateInfo);
        });
    }

    @NonNull
    private String bootSummary() {
        var boot = BootConfig.of(config);
        if (boot.getProtocol() == BootConfig.Protocol.UEFI)
            return getString(R.string.edit_vm_boot_protocol_uefi);
        if (boot.getLinuxSource() == BootConfig.LinuxSource.IMAGE) {
            var pinned = boot.getImageEntry();
            var label = getString(R.string.edit_vm_kernel_source_image);
            if (pinned != null && pinned.title != null)
                return fmt("%s | %s", label, pinned.title);
            return label;
        }
        return basename(boot.getKernel());
    }

    /** The VM's own Markdown, rendered, or nothing at all when it has none. */
    private void showNotes() {
        var notes = config.getNotes();
        if (notes.trim().isEmpty()) {
            ccNotes.setVisibility(View.GONE);
            return;
        }
        ccNotes.setVisibility(View.VISIBLE);
        MarkdownRender.bind(notesPreview, notes);
    }

    private void populateInfo() {
        var item = config.item;
        collapsingToolbar.setTitle(config.getName());
        showNotes();
        rowCpu.setValue(getString(R.string.vm_info_cpu_value, item.optLong("cpu_count", 0)));
        rowMemory.setValue(getString(R.string.vm_info_memory_value, item.optLong("memory_mb", 0)));
        rowKernel.setValue(bootSummary());
        var protectedVm = optEnum(item, "protected_vm", ProtectedVM.PROTECTED_WITHOUT_FIRMWARE);
        rowProtected.setValue(protectedVm.getDisplayString(this));
        var disks = item.opt("disks", DataItem.newArray());
        int diskCount = disks.size();
        if (diskCount > 0) {
            rowDisks.setValue(getResources().getQuantityString(
                R.plurals.vm_info_disks_value, diskCount, diskCount
            ));
        } else {
            rowDisks.setValue(R.string.vm_info_disks_none);
        }
        var opts = new ArrayList<String>();
        if (item.optBoolean("balloon", false)) opts.add("Balloon");
        if (item.optBoolean("sandbox", false)) opts.add("Sandbox");
        rowOptions.setValue(opts.isEmpty() ? "-" : String.join(", ", opts));
        var df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        rowCreated.setValue(df.format(new Date(item.optLong("created_at", 0))));
    }

    private void syncState() {
        DaemonConnection.OnResponse res = resp -> {
            var arr = resp.optJSONArray("data");
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                var vm = arr.optJSONObject(i);
                if (vm == null) continue;
                if (vmId.equals(UUID.fromString(vm.optString("id", "")))) {
                    var s = VMState.valueOf(vm.optString("state", "stopped").toUpperCase());
                    mainHandler.post(() -> {
                        currentState = s;
                        stateKnown = true;
                        updateStateUI();
                    });
                    return;
                }
            }
            mainHandler.post(() -> {
                currentState = VMState.STOPPED;
                stateKnown = true;
                updateStateUI();
            });
        };
        mainHandler.removeCallbacks(retrySync);
        DaemonConnection.getInstance().buildRequest("vm_list")
            .onResponse(res)
            .onUnsuccessful(r -> {
                Log.w(TAG, fmt("Failed to sync state: %s", r.optString("message")));
                scheduleSyncRetry();
            })
            .onError(e -> {
                Log.w(TAG, "Failed to sync state", e);
                scheduleSyncRetry();
            })
            .invoke();
    }

    /** A failed read leaves the page loading, not guessing; ask again while it is shown. */
    private void scheduleSyncRetry() {
        mainHandler.post(() -> {
            if (!resumed || isFinishing()) return;
            mainHandler.removeCallbacks(retrySync);
            mainHandler.postDelayed(retrySync, SYNC_RETRY_MS);
        });
    }

    private void updateStateUI() {
        if (!stateKnown) {
            tvState.setText(R.string.vm_info_state_loading);
            tvStateDetail.setText("");
            for (var button : new View[]{btnStartStop, btnRestart, btnSuspendResume, btnEdit,
                btnDelete, btnPowerBtn, btnSleepBtn})
                button.setEnabled(false);
            return;
        }
        if (currentState != oldState) {
            if (currentState == VMState.RUNNING &&
                wantOpenConsole.compareAndSet(true, false))
                toolConsole.openDefaultConsole();
            oldState = currentState;
        }
        applyText(tvState, currentState);
        var isStopped = currentState == VMState.STOPPED;
        var isRunning = currentState == VMState.RUNNING;
        var isSuspended = currentState == VMState.SUSPENDED;
        var isActive = isRunning || isSuspended;
        if (isActive) {
            btnStartStop.setText(R.string.vm_info_stop);
            btnStartStop.setIconResource(R.drawable.ic_vm_stop);
            btnStartStop.setEnabled(true);
        } else {
            btnStartStop.setText(R.string.vm_info_start);
            btnStartStop.setIconResource(R.drawable.ic_vm_start);
            btnStartStop.setEnabled(isStopped);
        }
        if (isSuspended) {
            btnSuspendResume.setText(R.string.vm_info_resume);
            btnSuspendResume.setIconResource(R.drawable.ic_resume);
            btnSuspendResume.setEnabled(true);
        } else {
            btnSuspendResume.setText(R.string.vm_info_suspend);
            btnSuspendResume.setIconResource(R.drawable.ic_pause);
            btnSuspendResume.setEnabled(isRunning);
        }
        btnRestart.setEnabled(isRunning);
        if (isStopped) {
            btnConsole.setText(R.string.vm_info_logs);
            btnConsole.setIconResource(R.drawable.ic_logs);
        } else {
            btnConsole.setText(R.string.vm_info_console);
            btnConsole.setIconResource(R.drawable.ic_monitor);
        }
        btnEdit.setEnabled(isStopped);
        btnDelete.setEnabled(isStopped);
        btnPowerBtn.setEnabled(isActive);
        btnSleepBtn.setEnabled(isActive);
        if (isRunning) {
            tvStateDetail.setText(R.string.vm_info_state_active);
        } else if (isSuspended) {
            tvStateDetail.setText(R.string.vm_info_state_suspended);
        } else {
            tvStateDetail.setText("");
        }
        refreshPortForwards();
        if (isRunning)
            mainHandler.postDelayed(this::refreshPortForwards, 2000);
    }

    /** Renders the per-NIC port forwards configured in the VM's NIC settings. */
    private void refreshPortForwards() {
        if (config == null) {
            ccPortForwards.setVisibility(View.GONE);
            return;
        }
        var lines = new ArrayList<String>();
        var networks = new NetworkStore();
        networks.load(this);
        config.forEachNic(nic -> {
            var netId = nic.getNetworkId();
            var network = netId != null ? networks.findById(netId) : null;
            var vlan = network != null ? nic.resolveDhcpVlan(network) : null;
            if (vlan == null) return;
            if (nic.isDhcp4LeaseEnabled() && vlan.isDhcp4Enabled()) {
                var net4 = vlan.getIpv4Network();
                for (var fwd : nic.getDhcp4Forwards()) {
                    String guest;
                    try {
                        guest = net4 != null
                            ? net4.addressAtOffset(nic.getDhcp4Offset()).toString()
                            : "?";
                    } catch (Exception e) {
                        guest = "?";
                    }
                    lines.add(fmt("%s  *:%s -> %s:%s", fwd.proto.toUpperCase(), fwd.host, guest, fwd.guest));
                }
            }
            if (nic.isDhcp6LeaseEnabled() && vlan.isDhcp6Enabled()) {
                var net6 = vlan.getIpv6Network();
                for (var fwd : nic.getDhcp6Forwards()) {
                    String guest;
                    try {
                        guest = net6 != null
                            ? net6.addressAtOffset(nic.getDhcp6Offset()).toString()
                            : "?";
                    } catch (Exception e) {
                        guest = "?";
                    }
                    lines.add(fmt("%s  *:%s -> [%s]:%s", fwd.proto.toUpperCase(), fwd.host, guest, fwd.guest));
                }
            }
        });
        if (lines.isEmpty()) {
            ccPortForwards.setVisibility(View.GONE);
            return;
        }
        ccPortForwards.setVisibility(View.VISIBLE);
        containerPortForwards.removeAllViews();
        tvPfEmpty.setVisibility(View.GONE);
        var inflater = LayoutInflater.from(this);
        for (var line : lines) {
            var row = inflater.inflate(
                R.layout.item_port_forward_active, containerPortForwards, false);
            ((TextView) row.findViewById(R.id.tv_pf_line)).setText(line);
            containerPortForwards.addView(row);
        }
    }

    private void onStartStopClicked() {
        var isActive = currentState == VMState.RUNNING
            || currentState == VMState.SUSPENDED;
        if (isActive) {
            doStop();
        } else {
            doStart();
        }
    }

    private void onSuspendResumeClicked() {
        if (currentState == VMState.SUSPENDED) {
            sendCommand("vm_resume", vmId, mainHandler, ui);
        } else if (currentState == VMState.RUNNING) {
            sendCommand("vm_suspend", vmId, mainHandler, ui);
        }
    }

    private void doStart() {
        if (config == null) return;
        VMActions.createAndStart(config, mainHandler, ui, wantOpenConsole, convertLauncher);
    }

    private void doStop() {
        sendCommand("vm_stop", vmId, mainHandler, ui);
    }

    private void doRestart() {
        // crosvm reboot: daemon stops crosvm and relaunches it (no client-side
        // stop+delay+start); a guest-initiated reboot takes the same daemon path.
        DialogInterface.OnClickListener cb = (d, w) ->
            sendCommand("vm_reboot", vmId, mainHandler, ui);
        new MaterialAlertDialogBuilder(this)
            .setTitle(config.getName())
            .setMessage(R.string.vm_info_restart_confirm)
            .setPositiveButton(R.string.vm_info_restart, cb)
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void openEdit() {
        var intent = new Intent(this, VMEditActivity.class);
        intent.putExtra(VMEditActivity.EXTRA_VM_ID, vmId.toString());
        startActivity(intent);
    }

    private void doDelete() {
        VMDeletion.confirm(this, config, () -> {
            if (isFinishing() || isDestroyed()) return;
            Toast.makeText(this, R.string.vm_info_delete_success, LENGTH_SHORT).show();
            setResult(RESULT_OK);
            finish();
        });
    }
}
