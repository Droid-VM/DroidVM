// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.resolveUriPath;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.CollapsingToolbarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.DaemonConnection;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;
import cn.classfun.droidvm.lib.store.disk.DiskConfig;
import cn.classfun.droidvm.lib.store.disk.DiskStore;
import cn.classfun.droidvm.ui.widgets.row.DropdownRowWidget;
import cn.classfun.droidvm.ui.widgets.row.TextInputRowWidget;

/**
 * Standalone BCD Editor activity supporting both standalone BCD hive files
 * (e.g. {@code \EFI\Microsoft\Boot\BCD} copied to storage) and managed DroidVM Windows disks.
 */
public final class WindowsBcdEditorActivity extends AppCompatActivity {
    private static final String TAG = "WindowsBcdEditor";
    public static final String EXTRA_BCD_PATH = "bcd_path";
    public static final String EXTRA_DISK_ID = "disk_id";

    private final WindowsOperationClient client =
        new WindowsOperationClient(DaemonConnection.getInstance()::request);
    private final DaemonConnection.EventListener daemonListener = new DaemonConnection.EventListener() {
        @Override
        public void onDaemonEvent(JSONObject data) {}

        @Override
        public void onDaemonConnected() {
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) refreshAvailabilityAndDisks();
            });
        }

        @Override
        public void onDaemonDisconnected() {
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) refreshAvailabilityAndDisks();
            });
        }
    };

    private com.google.android.material.appbar.AppBarLayout appBar;
    private CollapsingToolbarLayout collapsingToolbar;
    private cn.classfun.droidvm.lib.ui.ReadableScrollView scrollView;
    private View cardStatus;
    private TextView tvStatus;
    private LinearProgressIndicator progressOperation;
    private MaterialButton btnRefreshStatus;
    private MaterialButton btnCancelTask;

    private DropdownRowWidget ddSourceMode;
    private TextInputRowWidget inputBcdFilePath;
    private DropdownRowWidget ddSourceDisk;
    private MaterialButton btnLoadBcd;

    private WindowsBcdEditorController bcdController;

    private boolean sourceIsDisk = false;
    private List<DiskConfig> disks = new ArrayList<>();
    @Nullable
    private String selectedDiskId;
    private boolean toolAvailable = false;
    private boolean busy = false;
    private boolean autoLoadedOnce = false;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable
    private Runnable pendingBusyBar;
    @Nullable
    private volatile WindowsOperationClient.Task runningTask;

    private ActivityResultLauncher<String[]> bcdFilePicker;
    private ActivityResultLauncher<String[]> hostFilePicker;
    private ActivityResultLauncher<Uri> hostFolderPicker;
    @Nullable
    private Consumer<String> pendingHostPickCallback;

    @NonNull
    public static Intent createIntent(@NonNull Context context) {
        return new Intent(context, WindowsBcdEditorActivity.class);
    }

    @NonNull
    public static Intent createIntentForFile(@NonNull Context context, @NonNull String bcdPath) {
        return new Intent(context, WindowsBcdEditorActivity.class)
            .putExtra(EXTRA_BCD_PATH, bcdPath);
    }

    @NonNull
    public static Intent createIntentForDisk(@NonNull Context context, @NonNull UUID diskId) {
        return new Intent(context, WindowsBcdEditorActivity.class)
            .putExtra(EXTRA_DISK_ID, diskId.toString());
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_windows_bcd_editor);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        appBar = findViewById(R.id.app_bar);
        collapsingToolbar = findViewById(R.id.collapsing_toolbar);
        collapsingToolbar.setTitle(getString(R.string.windows_bcd_editor_title));
        scrollView = findViewById(R.id.scroll_bcd_editor);
        if (scrollView != null) {
            scrollView.setMaxContentWidth(getResources().getDimensionPixelSize(R.dimen.wide_form_width));
        }

        cardStatus = findViewById(R.id.card_status);
        tvStatus = findViewById(R.id.tv_status);
        progressOperation = findViewById(R.id.progress_operation);
        btnRefreshStatus = findViewById(R.id.btn_refresh_status);
        btnCancelTask = findViewById(R.id.btn_cancel_task);

        ddSourceMode = findViewById(R.id.dd_bcd_source_mode);
        inputBcdFilePath = findViewById(R.id.input_bcd_file_path);
        ddSourceDisk = findViewById(R.id.dd_bcd_source_disk);
        btnLoadBcd = findViewById(R.id.btn_load_bcd);

        bcdFilePicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            this::onBcdFilePicked
        );
        hostFilePicker = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            Consumer<String> cb = pendingHostPickCallback;
            pendingHostPickCallback = null;
            if (uri == null || cb == null) return;
            String path = resolveUriPath(this, uri);
            if (path == null || path.isEmpty()) toast(getString(R.string.windows_tools_path_unresolved));
            else cb.accept(path);
        });
        hostFolderPicker = registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            Consumer<String> cb = pendingHostPickCallback;
            pendingHostPickCallback = null;
            if (uri == null || cb == null) return;
            String path = resolveUriPath(this, uri);
            if (path == null || path.isEmpty()) toast(getString(R.string.windows_tools_path_unresolved));
            else cb.accept(path);
        });

        View editorRoot = findViewById(R.id.panel_bcd_editor_root);
        bcdController = new WindowsBcdEditorController(this, editorRoot, new WindowsBcdEditorController.Host() {
            @Nullable
            @Override
            public WindowsOperationClient.BcdTarget getBcdTarget() {
                return currentTarget();
            }

            @Override
            public void runOperation(
                @NonNull JSONObject op,
                @NonNull Consumer<WindowsOperationClient.Status> onSuccess
            ) {
                WindowsBcdEditorActivity.this.runOperation(op, onSuccess);
            }

            @Override
            public void runOperations(@NonNull List<JSONObject> ops, @NonNull Runnable onAllDone) {
                WindowsBcdEditorActivity.this.runOperations(ops, onAllDone);
            }

            @Override
            public void onReloadRequested() {
                onLoadBcd();
            }

            @Override
            public void onBrowseDiskFile(
                boolean directoriesOnly,
                @Nullable String initialPath,
                @NonNull Consumer<String> onSelected
            ) {
                if (sourceIsDisk && selectedDiskId != null && !selectedDiskId.isEmpty()) {
                    WindowsDiskFilePickerDialog.show(
                        WindowsBcdEditorActivity.this,
                        client,
                        selectedDiskId,
                        directoriesOnly,
                        initialPath,
                        onSelected
                    );
                }
            }

            @Override
            public void onPickHostFile(@NonNull Consumer<String> onSelected) {
                pendingHostPickCallback = onSelected;
                hostFilePicker.launch(new String[]{"*/*"});
            }

            @Override
            public void onPickHostFolder(@NonNull Consumer<String> onSelected) {
                pendingHostPickCallback = onSelected;
                hostFolderPicker.launch(null);
            }

            @Override
            public void showToast(@Nullable String message) {
                toast(message);
            }
        });

        String extraPath = getIntent().getStringExtra(EXTRA_BCD_PATH);
        String extraDisk = getIntent().getStringExtra(EXTRA_DISK_ID);
        if (extraDisk != null && !extraDisk.isEmpty()) {
            sourceIsDisk = true;
            selectedDiskId = extraDisk;
        } else if (extraPath != null && !extraPath.isEmpty()) {
            sourceIsDisk = false;
            inputBcdFilePath.setText(extraPath);
        }

        String[] modes = {
            getString(R.string.windows_bcd_source_file),
            getString(R.string.windows_bcd_source_disk),
        };
        ddSourceMode.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, modes));
        ddSourceMode.setText(modes[sourceIsDisk ? 1 : 0]);
        ddSourceMode.setOnItemClickListener((parent, view, pos, id) -> {
            sourceIsDisk = pos == 1;
            applySourceModeUi();
            bcdController.clear();
        });
        applySourceModeUi();

        inputBcdFilePath.setIconButtonOnClickListener(() -> bcdFilePicker.launch(new String[]{"*/*"}));
        btnLoadBcd.setOnClickListener(v -> onLoadBcd());
        btnRefreshStatus.setOnClickListener(v -> refreshAvailabilityAndDisks());
        btnCancelTask.setOnClickListener(v -> cancelRunningTask());

        applyResponsiveLayout();
    }

    @Override
    protected void onStart() {
        super.onStart();
        DaemonConnection.getInstance().addListener(daemonListener);
        DaemonConnection.getInstance().connect();
    }

    @Override
    protected void onStop() {
        DaemonConnection.getInstance().removeListener(daemonListener);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAvailabilityAndDisks();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyResponsiveLayout();
    }

    private void applyResponsiveLayout() {
        Configuration cfg = getResources().getConfiguration();
        if (appBar != null) {
            appBar.setExpanded(cfg.orientation != Configuration.ORIENTATION_LANDSCAPE, false);
        }
        bcdController.applyResponsiveLayout(cfg.screenWidthDp);
    }

    private void applySourceModeUi() {
        inputBcdFilePath.setVisibility(sourceIsDisk ? GONE : VISIBLE);
        ddSourceDisk.setVisibility(sourceIsDisk ? VISIBLE : GONE);
    }

    private void onBcdFilePicked(@Nullable Uri uri) {
        if (uri == null) return;
        String resolved = resolveUriPath(this, uri);
        if (resolved != null && !resolved.isEmpty()) {
            inputBcdFilePath.setText(resolved);
            onLoadBcd();
        }
    }

    @Nullable
    private WindowsOperationClient.BcdTarget currentTarget() {
        if (sourceIsDisk) {
            if (selectedDiskId == null || selectedDiskId.isEmpty()) return null;
            return WindowsOperationClient.BcdTarget.forDisk(selectedDiskId);
        }
        String path = inputBcdFilePath.getText().trim();
        if (path.isEmpty()) return null;
        return WindowsOperationClient.BcdTarget.forFile(path);
    }

    private void refreshAvailabilityAndDisks() {
        runOnPool(() -> {
            boolean available = false;
            String error = null;
            try {
                available = client.isAvailable();
            } catch (Exception e) {
                Log.w(TAG, "Failed to query wintool availability", e);
                error = e.getMessage();
            }
            List<DiskConfig> loadedDisks = new ArrayList<>();
            try {
                DiskStore store = new DiskStore();
                store.load(this);
                for (int i = 0; i < store.size(); i++) {
                    loadedDisks.add(store.get(i));
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to load disk list", e);
            }
            boolean finalAvail = available;
            String finalErr = error;
            List<DiskConfig> finalDisks = loadedDisks;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                toolAvailable = finalAvail;
                disks = finalDisks;
                bindDiskDropdown();
                if (!busy) {
                    if (!finalAvail) {
                        setStatus(finalErr != null && !finalErr.isEmpty()
                            ? getString(R.string.windows_tools_unavailable_detail, finalErr)
                            : getString(R.string.windows_tools_unavailable), true);
                    } else {
                        setStatus("", false);
                    }
                }
                updateEnabledState();
                if (finalAvail && !autoLoadedOnce && currentTarget() != null) {
                    autoLoadedOnce = true;
                    onLoadBcd();
                }
            });
        });
    }

    private void bindDiskDropdown() {
        if (disks.isEmpty()) {
            ddSourceDisk.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line,
                new String[]{getString(R.string.windows_tools_no_disks)}));
            ddSourceDisk.setText(getString(R.string.windows_tools_no_disks));
            selectedDiskId = null;
            return;
        }
        String[] labels = new String[disks.size()];
        int selIdx = 0;
        for (int i = 0; i < disks.size(); i++) {
            DiskConfig d = disks.get(i);
            labels[i] = d.getName();
            if (selectedDiskId != null && selectedDiskId.equals(d.getId().toString())) {
                selIdx = i;
            }
        }
        selectedDiskId = disks.get(selIdx).getId().toString();
        ddSourceDisk.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, labels));
        ddSourceDisk.setText(labels[selIdx]);
        ddSourceDisk.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos >= 0 && pos < disks.size()) {
                selectedDiskId = disks.get(pos).getId().toString();
                onLoadBcd();
            }
        });
    }

    private void onLoadBcd() {
        WindowsOperationClient.BcdTarget target = currentTarget();
        if (target == null) {
            toast(getString(R.string.windows_tools_invalid_params));
            return;
        }
        try {
            runOperation(WindowsOperationClient.inspectBcdOp(target), status -> {
                List<WindowsOperationClient.BcdObject> objs = status.bcdObjects();
                bcdController.setBcdObjects(objs, target.isDisk());
                if (target.isFile()) {
                    String name = target.bcdPath;
                    int slash = name.lastIndexOf('/');
                    if (slash >= 0 && slash + 1 < name.length()) name = name.substring(slash + 1);
                    collapsingToolbar.setTitle(fmt("%s \u00b7 %s", getString(R.string.windows_bcd_editor_title), name));
                } else {
                    for (DiskConfig d : disks) {
                        if (d.getId().toString().equals(target.diskId)) {
                            collapsingToolbar.setTitle(fmt("%s \u00b7 %s", getString(R.string.windows_bcd_editor_title), d.getName()));
                            break;
                        }
                    }
                }
            });
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void runOperation(
        @NonNull JSONObject op,
        @NonNull Consumer<WindowsOperationClient.Status> onSuccess
    ) {
        if (busy || !toolAvailable) return;
        setBusy(true);
        scheduleBusyStatusBar();
        runOnPool(() -> {
            try {
                WindowsOperationClient.Task task = client.start(op);
                runningTask = task;
                WindowsOperationClient.Status finalStatus = client.await(task, null);
                runningTask = null;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    cancelBusyStatusBar();
                    setBusy(false);
                    if (finalStatus.succeeded()) {
                        setStatus("", false);
                        onSuccess.accept(finalStatus);
                    } else {
                        String msg = finalStatus.message != null && !finalStatus.message.isEmpty()
                            ? finalStatus.message
                            : (finalStatus.errorCode != null ? finalStatus.errorCode : "ERROR");
                        String formatted = getString(R.string.windows_tools_failed, msg);
                        setStatus(formatted, true);
                        toast(formatted);
                    }
                });
            } catch (Exception e) {
                runningTask = null;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    cancelBusyStatusBar();
                    setBusy(false);
                    String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    String formatted = getString(R.string.windows_tools_failed, msg);
                    setStatus(formatted, true);
                    toast(formatted);
                });
            }
        });
    }

    private void runOperations(@NonNull List<JSONObject> ops, @NonNull Runnable onAllDone) {
        if (ops.isEmpty()) {
            toast(getString(R.string.windows_bcd_no_changes));
            return;
        }
        if (busy || !toolAvailable) return;
        setBusy(true);
        scheduleBusyStatusBar();
        runOnPool(() -> {
            try {
                for (JSONObject op : ops) {
                    WindowsOperationClient.Task task = client.start(op);
                    runningTask = task;
                    WindowsOperationClient.Status status = client.await(task, null);
                    runningTask = null;
                    if (!status.succeeded()) {
                        String msg = status.message != null && !status.message.isEmpty()
                            ? status.message
                            : (status.errorCode != null ? status.errorCode : "ERROR");
                        String formatted = getString(R.string.windows_tools_failed, msg);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            cancelBusyStatusBar();
                            setBusy(false);
                            setStatus(formatted, true);
                            toast(formatted);
                        });
                        return;
                    }
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    cancelBusyStatusBar();
                    setBusy(false);
                    setStatus("", false);
                    onAllDone.run();
                });
            } catch (Exception e) {
                runningTask = null;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    cancelBusyStatusBar();
                    setBusy(false);
                    String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    String formatted = getString(R.string.windows_tools_failed, msg);
                    setStatus(formatted, true);
                    toast(formatted);
                });
            }
        });
    }

    private void scheduleBusyStatusBar() {
        cancelBusyStatusBar();
        pendingBusyBar = () -> {
            if (!busy || isFinishing() || isDestroyed()) return;
            setStatus(getString(R.string.windows_tools_running), true);
            progressOperation.setVisibility(VISIBLE);
            btnCancelTask.setVisibility(VISIBLE);
        };
        mainHandler.postDelayed(pendingBusyBar, 700L);
    }

    private void cancelBusyStatusBar() {
        if (pendingBusyBar != null) {
            mainHandler.removeCallbacks(pendingBusyBar);
            pendingBusyBar = null;
        }
        progressOperation.setVisibility(GONE);
        btnCancelTask.setVisibility(GONE);
    }

    private void cancelRunningTask() {
        WindowsOperationClient.Task task = runningTask;
        if (task == null) return;
        runOnPool(() -> {
            try {
                client.cancel(task);
            } catch (Exception e) {
                Log.w(TAG, "Cancel failed", e);
            }
        });
    }

    private void setBusy(boolean value) {
        busy = value;
        if (!value) {
            progressOperation.setVisibility(GONE);
            btnCancelTask.setVisibility(GONE);
        }
        updateEnabledState();
    }

    private void updateEnabledState() {
        boolean enabled = toolAvailable && !busy;
        btnLoadBcd.setEnabled(enabled);
        bcdController.setButtonsEnabled(enabled);
    }

    private void setStatus(@NonNull String text, boolean show) {
        tvStatus.setText(text);
        cardStatus.setVisibility(show && !text.isEmpty() ? VISIBLE : GONE);
    }

    private void toast(@Nullable String msg) {
        if (msg == null || msg.isEmpty()) return;
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
