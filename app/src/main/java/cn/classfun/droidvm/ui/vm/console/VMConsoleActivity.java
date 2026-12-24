// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.console;

import static android.widget.Toast.LENGTH_SHORT;
import static java.util.Objects.requireNonNull;
import static cn.classfun.droidvm.lib.ui.MaterialMenu.setupToolbarMenu;
import static cn.classfun.droidvm.lib.utils.AssetUtils.getAssetBinaryPath;
import static cn.classfun.droidvm.lib.utils.FileUtils.findExecute;
import static cn.classfun.droidvm.lib.utils.ProcessUtils.SIGHUP;
import static cn.classfun.droidvm.lib.utils.ProcessUtils.shellKillProcess;
import static cn.classfun.droidvm.lib.utils.RunUtils.escapedString;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.getEditText;
import static cn.classfun.droidvm.lib.utils.StringUtils.urlDecodeBytesAll;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.MenuItem;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.DaemonConnection;
import cn.classfun.droidvm.lib.ui.termux.SimpleTerminalSessionClient;
import cn.classfun.droidvm.lib.ui.termux.TerminalSessionHelper;
import cn.classfun.droidvm.lib.ui.termux.TerminalPanelView;
import cn.classfun.droidvm.lib.utils.ShareUtils;
import cn.classfun.droidvm.ui.vm.display.DisplayViewerLease;

public final class VMConsoleActivity extends AppCompatActivity {
    private static final String TAG = "VMConsoleActivity";
    public static final String EXTRA_VM_ID = "vm_id";
    public static final String EXTRA_VM_NAME = "vm_name";
    public static final String EXTRA_STREAM = "stream";
    public static final String EXTRA_LOGS = "logs";
    /** Initial value of the filter; empty or absent opens the page unfiltered. */
    public static final String EXTRA_FILTER = "filter";
    // Every backend registers stdio; "uart" only exists on the QEMU backend these days, and
    // the crosvm serial streams are named per port (serialN/sbsaN/vconN) so none is a safe
    // universal fallback.
    private static final String DEFAULT_STREAM = "stdio";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ActivityResultLauncher<String> saveLogLauncher;
    private MaterialToolbar toolbar;
    private TerminalPanelView terminalPanel;
    private TerminalSession terminalSession;
    /** True for the history dump, false for the live console. Decides the command either way. */
    private boolean logsMode = false;
    /** The text every shown line must contain; empty is no filter. Never null. */
    private String filter = "";
    public String vmId;
    public String vmName;
    public String streamName;
    /** Typing here is using the VM: the idle suspend must not take it away. */
    private final DisplayViewerLease viewerLease = new DisplayViewerLease();

    private final TerminalSessionClient sessionClient = new SimpleTerminalSessionClient(this) {
        @Override
        public void onTextChanged(@NonNull TerminalSession s) {
            mainHandler.post(() -> {
                if (terminalPanel != null) terminalPanel.refresh();
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vm_console);
        var contract = new ActivityResultContracts.CreateDocument("text/plain");
        saveLogLauncher = registerForActivityResult(contract, this::onSaveLogResult);
        var intent = getIntent();
        vmId = intent.getStringExtra(EXTRA_VM_ID);
        vmName = intent.getStringExtra(EXTRA_VM_NAME);
        streamName = intent.getStringExtra(EXTRA_STREAM);
        logsMode = intent.getBooleanExtra(EXTRA_LOGS, false);
        filter = intent.getStringExtra(EXTRA_FILTER);
        if (vmId == null) vmId = "";
        if (vmName == null) vmName = "";
        if (filter == null) filter = "";
        if (streamName == null || streamName.isEmpty()) streamName = DEFAULT_STREAM;
        toolbar = findViewById(R.id.toolbar);
        updateTitle();
        toolbar.setNavigationOnClickListener(v -> finish());
        var item = setupToolbarMenu(toolbar, R.menu.menu_vm_console, this::onMenuItemClicked);
        item.setIconTintList(ColorStateList.valueOf(Color.WHITE));
        item.setIconTintMode(PorterDuff.Mode.SRC_IN);
        terminalPanel = findViewById(R.id.terminal_panel);
        terminalPanel.setInteractive(true);
        startSession();
    }

    /**
     * The shell line the terminal runs, for the current mode and filter.
     *
     * <p>Filtering is a pipe because the page has nothing else to filter: what is on screen is a
     * pty a subprocess writes to, not a buffer this activity holds. {@code grep -F} is toybox's,
     * and {@code --} keeps a filter that starts with a dash from being read as an option.</p>
     *
     * <p>No {@code --line-buffered} on the live path. toybox 0.8.12-android does accept the
     * option, but its grep already flushes each matching line as it produces it -- measured on
     * device, a matching line was in a redirected file two seconds into a producer that had not
     * exited, with and without the option -- so it would buy nothing here while breaking the page
     * outright on any toybox whose grep lacks it, since an unknown long option is exit 2 rather
     * than a warning.</p>
     */
    @NonNull
    private String buildCommand() {
        var base = fmt(
            logsMode ? "%s logs %s %s" : "%s console --raw %s %s",
            escapedString(getAssetBinaryPath("droidvm")),
            escapedString(vmId),
            escapedString(streamName)
        );
        if (!filter.isEmpty())
            base = fmt("%s | grep -F -- %s", base, escapedString(filter));
        // The dump's `sleep 2` keeps the last lines on screen after the command ends. The live
        // path replaces the shell instead, which it can only do while there is no pipeline for
        // the shell to wait on.
        if (logsMode) return fmt("%s; sleep 2", base);
        return filter.isEmpty() ? fmt("exec %s", base) : base;
    }

    private void startSession() {
        stopSession();
        var handle = TerminalSessionHelper.createSession(this, buildCommand(), !logsMode, sessionClient);
        terminalSession = handle.session;
        terminalPanel.attachSession(handle.session);
    }

    private void stopSession() {
        if (terminalSession == null) return;
        try {
            if (terminalSession.isRunning())
                shellKillProcess(terminalSession.getPid(), SIGHUP);
        } catch (Exception ignored) {
        }
        terminalSession.finishIfRunning();
        terminalPanel.clearSession(terminalSession);
        terminalSession = null;
    }

    private void updateTitle() {
        toolbar.setTitle(filter.isEmpty()
            ? fmt("%s - %s", vmName, streamName)
            : getString(R.string.logs_title_filtered, vmName, streamName, filter));
    }

    /**
     * Applies a new filter, which means running the command again -- for the dump that re-reads
     * the same history, for the live console it is a reconnect and the backlog it had on screen
     * is not read again.
     */
    private void applyFilter(@NonNull String value) {
        if (value.equals(filter)) return;
        filter = value;
        updateTitle();
        startSession();
    }

    private void showFilterDialog() {
        var view = getLayoutInflater().inflate(R.layout.dialog_console_filter, null);
        TextInputEditText etFilter = view.findViewById(R.id.et_console_filter);
        etFilter.setText(filter);
        etFilter.setSelection(filter.length());
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.logs_filter_title)
            .setMessage(R.string.logs_filter_message)
            .setView(view)
            .setPositiveButton(android.R.string.ok, (d, w) -> applyFilter(getEditText(etFilter)))
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.logs_filter_show_all, (d, w) -> applyFilter(""))
            .show();
    }

    private boolean onMenuItemClicked(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_filter) {
            showFilterDialog();
            return true;
        } else if (id == R.id.action_save_log) {
            saveLogToFile();
            return true;
        } else if (id == R.id.action_share_log) {
            shareLog();
            return true;
        } else if (id == R.id.action_clear_log) {
            clearLog();
            return true;
        }
        return false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!logsMode) viewerLease.setActive(vmId, true);
    }

    @Override
    protected void onPause() {
        if (!logsMode) viewerLease.setActive(vmId, false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopSession();
    }

    private void saveLogToFile() {
        var sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault());
        saveLogLauncher.launch(fmt(
            "droidvm_console_%s_%s_%s.txt",
            vmName, streamName, sdf.format(new Date())
        ));
    }

    /**
     * Streams the full console log via paged IPC into {@code sink}, one page at a time. The
     * persistent log keeps every byte of the run with no cap, so it must never be held in memory
     * whole; the raw bytes are written unchanged (no decode/re-encode round trip).
     */
    private void writeConsoleLog(@NonNull OutputStream sink) throws IOException, JSONException {
        // The persistent log keeps the whole run; the ring only the last 1 MiB.
        if (!readConsoleLog(sink)) readConsoleHistory(sink);
    }

    @NonNull
    private JSONObject consoleRequest(@NonNull String command) throws JSONException {
        return new JSONObject()
            .put("command", command)
            .put("vm_id", vmId)
            .put("stream", streamName);
    }

    private static void appendEncoded(@NonNull OutputStream out, @NonNull String encoded) throws IOException {
        var bytes = urlDecodeBytesAll(encoded);
        out.write(bytes, 0, bytes.length);
    }

    /** Pages the persistent log; false when the daemon keeps no copy of this stream. */
    private boolean readConsoleLog(@NonNull OutputStream out) throws IOException, JSONException {
        var conn = DaemonConnection.getInstance();
        var req = consoleRequest("vm_console_log").put("offset", 0L);
        long target = -1;
        for (;;) {
            var resp = conn.request(req);
            if (!resp.optBoolean("success", false)) {
                if (target < 0) return false;
                throw new IOException(resp.optString("message", "Unknown error"));
            }
            var data = resp.getJSONObject("data");
            // Cleared or restarted mid-read: keep what was already collected.
            if (target >= 0 && data.optBoolean("reset")) return true;
            appendEncoded(out, data.optString("bytes", ""));
            long next = data.getLong("next");
            if (target < 0) target = data.getLong("size");
            if (next >= target || next == data.getLong("offset")) return true;
            req.put("offset", next);
        }
    }

    /** Pages the in-memory history (last 1 MiB) up to the end seen first. */
    private void readConsoleHistory(@NonNull OutputStream out) throws IOException, JSONException {
        var conn = DaemonConnection.getInstance();
        var req = consoleRequest("vm_console_history").put("paged", true);
        long target = -1;
        for (;;) {
            var resp = conn.request(req);
            if (!resp.optBoolean("success", false))
                throw new IOException(resp.optString("message", "Unknown error"));
            var data = resp.optJSONObject("data");
            if (data == null) {
                // Older daemon without paging: the whole history in one field.
                appendEncoded(out, resp.optString(streamName, ""));
                return;
            }
            appendEncoded(out, data.optString("bytes", ""));
            long next = data.getLong("next"), end = data.getLong("end");
            if (target < 0) target = end;
            if (next >= end || next >= target) return;
            req.put("generation", data.getString("generation")).put("offset", next);
        }
    }

    private void onSaveLogResult(@Nullable Uri uri) {
        if (uri == null) return;
        Consumer<Integer> showToast = resId -> runOnUiThread(() ->
            Toast.makeText(this, resId, LENGTH_SHORT).show());
        runOnPool(() -> {
            try (var os = new BufferedOutputStream(requireNonNull(getContentResolver().openOutputStream(uri)))) {
                writeConsoleLog(os);
                os.flush();
                showToast.accept(R.string.logs_save_success);
            } catch (Exception e) {
                Log.e(TAG, fmt("Failed to save log for %s stream %s", vmName, streamName), e);
                showToast.accept(R.string.vm_info_logs_save_failed);
            }
        });
    }

    private void shareLog() {
        var sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault());
        var filename = fmt(
            "droidvm_console_%s_%s_%s.txt",
            vmName, streamName, sdf.format(new Date())
        );
        ShareUtils.shareStreamAsFile(
            this,
            filename,
            this::writeConsoleLog,
            getString(R.string.logs_share_title),
            msg -> runOnUiThread(() -> Toast.makeText(
                this,
                fmt(getString(R.string.logs_share_failed), msg),
                Toast.LENGTH_LONG
            ).show())
        );
    }

    private void clearLog() {
        runOnPool(() -> DaemonConnection.getInstance().buildRequest("vm_console_clear")
            .put("vm_id", vmId)
            .put("stream", streamName)
            .invoke());
        if (terminalSession != null) {
            var emulator = terminalSession.getEmulator();
            var reset = "\033c\033]104\07\033[!p\033[?3;4l\033[4l\033>\033[?69l\r";
            var resetBytes = reset.getBytes(StandardCharsets.UTF_8);
            emulator.append(resetBytes, resetBytes.length);
        }
    }
}
