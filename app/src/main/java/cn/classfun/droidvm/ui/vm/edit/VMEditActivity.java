// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.edit;

import static java.util.Objects.requireNonNull;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;

import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.appbar.CollapsingToolbarLayout;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.tabs.TabLayout;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.ui.SectionRail;
import cn.classfun.droidvm.lib.daemon.DaemonConnection;
import cn.classfun.droidvm.lib.daemon.VmConfigClient;
import cn.classfun.droidvm.lib.ui.BackAskHelper;
import cn.classfun.droidvm.lib.ui.CameraPermission;
import cn.classfun.droidvm.lib.ui.LocationPermission;
import cn.classfun.droidvm.lib.ui.RecordAudioPermission;
import cn.classfun.droidvm.lib.ui.ReadableScrollView;
import cn.classfun.droidvm.lib.ui.ReadableWidth;
import cn.classfun.droidvm.lib.ui.SwipeableTabActivity;
import cn.classfun.droidvm.lib.store.vm.VMConfig;
import cn.classfun.droidvm.lib.store.vm.VMStore;
import cn.classfun.droidvm.ui.vm.edit.base.VMEditBaseTab;
import cn.classfun.droidvm.ui.vm.edit.base.VMEditTab;
import cn.classfun.droidvm.ui.vm.edit.peripheral.VMEditPeripheralTab;

public final class VMEditActivity extends SwipeableTabActivity {
    private static final String TAG = "VMEditActivity";
    public static final String EXTRA_VM_ID = "vm_id";
    private FloatingActionButton fab;
    private CollapsingToolbarLayout collapsingToolbar;
    private TabLayout tabLayout;
    private ReadableScrollView scrollView;
    private VMEditTab currentTab = VMEditTab.DEFAULT;
    private List<VMEditBaseTab> tabs;
    public ActivityResultLauncher<String[]> filePickerLauncher;
    public ActivityResultLauncher<Uri> folderPickerLauncher;
    public Consumer<Uri> currentPicker = null;
    public boolean editMode = false;
    public UUID editVMId = null;
    private RecordAudioPermission recordAudioPermission;
    private CameraPermission cameraPermission;
    private LocationPermission locationPermission;
    /** A microphone permission choice has already been offered during this edit session. */
    private boolean micPermissionHandled = false;
    private boolean saving = false;
    private AlertDialog savingDialog;
    private final VmConfigClient configClient = new VmConfigClient(
        request -> DaemonConnection.getInstance().request(request));
    private VmConfigClient.EditSession configSession;
    private final Map<String, Object> sharedData = new HashMap<>();
    /** The config the tabs were loaded from, as JSON, so a snapshot can start from it again. */
    @Nullable
    private String editorBase;
    /** What the tabs wrote into {@link #editorBase} right after loading; null until loaded. */
    @Nullable
    private String editorBaseline;


    public <T> void put(@NonNull String key, T value) {
        sharedData.put(key, value);
    }

    @SuppressWarnings("unchecked")
    public <T> T get(@NonNull String key, T def) {
        return (T) sharedData.getOrDefault(key, def);
    }

    /** Host mic permission gate, shared with the peripheral tab. */
    @NonNull
    public RecordAudioPermission getRecordAudioPermission() {
        return recordAudioPermission;
    }

    /** Shares one microphone permission prompt between adding a device and saving the VM. */
    public void ensureRecordAudioThen(@NonNull Runnable action) {
        micPermissionHandled = true;
        recordAudioPermission.ensureThen(action);
    }

    /** Host camera permission gate, shared with the peripheral tab. Unlike the mic one, a
     *  refusal here stops the peripheral being added -- see {@link CameraPermission}. */
    @NonNull
    public CameraPermission getCameraPermission() {
        return cameraPermission;
    }

    /** Host location permission gate, shared with the peripheral tab; refuses like the camera's. */
    @NonNull
    public LocationPermission getLocationPermission() {
        return locationPermission;
    }

    private void pickerResult(Uri uri) {
        if (currentPicker != null && uri != null)
            currentPicker.accept(uri);
        currentPicker = null;
    }

    private void folderPickerResult(Uri uri) {
        if (currentPicker != null && uri != null)
            currentPicker.accept(uri);
        currentPicker = null;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vm_edit);
        // Registered here, ahead of the tabs: an ActivityResultLauncher can only be created
        // before the activity reaches STARTED.
        recordAudioPermission = new RecordAudioPermission(this);
        cameraPermission = new CameraPermission(this);
        locationPermission = new LocationPermission(this);
        tabs = createTabInstances();
        collapsingToolbar = findViewById(R.id.collapsing_toolbar);
        tabLayout = findViewById(R.id.tab_layout);
        scrollView = findViewById(R.id.scroll_view);
        fab = findViewById(R.id.fab_create);
        initSwipeHelper();
        tabs.forEach(VMEditBaseTab::initView);
        initialize();
    }

    @Override
    public int getTabCount() {
        return VMEditTab.values().length;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (tabs != null) for (var tab : tabs)
            if (tab instanceof VMEditPeripheralTab) ((VMEditPeripheralTab) tab).refreshUsbAcm();
    }

    @Override
    public int getCurrentTabIndex() {
        return currentTab.ordinal();
    }

    @NonNull
    @Override
    public View getTabView(int index) {
        return requireNonNull(findViewById(VMEditTab.values()[index].getLayoutId()));
    }

    @Override
    public void onTabSwitchedByDrag(int newIndex) {
        currentTab = VMEditTab.fromIndex(newIndex);
        tabLayout.selectTab(tabLayout.getTabAt(newIndex));
        resizeTabContent();
        scrollView.scrollTo(0, 0);
        tabs.get(newIndex).onTabShown();
    }

    /** The live tab instance, e.g. to read another tab's unsaved state. */
    @NonNull
    public VMEditBaseTab getTab(@NonNull VMEditTab tab) {
        return tabs.get(tab.ordinal());
    }

    private void resizeTabContent() {
        int limit = currentTab == VMEditTab.TAB_NETWORK
            ? ReadableWidth.dp(this, ReadableWidth.DEFAULT_MAX_DP)
            : getResources().getDimensionPixelSize(R.dimen.wide_form_width);
        scrollView.setMaxContentWidth(limit);
    }

    private void setupTabs() {
        resizeTabContent();
        for (var tab : VMEditTab.values())
            tabLayout.addTab(tabLayout.newTab().setText(tab.getTitleId()));
        swipeHelper.setTabImmediate(currentTab.ordinal());
        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                int newPos = tab.getPosition();
                if (swipeHelper.isSettling()) return;
                int direction = Integer.compare(newPos, currentTab.ordinal());
                currentTab = VMEditTab.fromIndex(newPos);
                swipeHelper.animateToTab(newPos, direction);
                resizeTabContent();
                scrollView.scrollTo(0, 0);
                tabs.get(newPos).onTabShown();
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {}

            @Override
            public void onTabReselected(TabLayout.Tab tab) {}
        });
        this.<SectionRail>findViewById(R.id.section_rail).bind(tabLayout);
    }

    private void switchToTab(@NonNull VMEditTab tabIndex) {
        var tab = tabLayout.getTabAt(tabIndex.ordinal());
        if (tab != null) tabLayout.selectTab(tab);
    }

    private void initialize() {
        var intent = getIntent();
        var doc = new ActivityResultContracts.OpenDocument();
        filePickerLauncher = registerForActivityResult(doc, this::pickerResult);
        var tree = new ActivityResultContracts.OpenDocumentTree();
        folderPickerLauncher = registerForActivityResult(tree, this::folderPickerResult);
        var editVMId = intent.getStringExtra(EXTRA_VM_ID);
        if (editVMId != null)
            this.editVMId = UUID.fromString(editVMId);
        editMode = editVMId != null;
        new BackAskHelper(this, this::hasUnsavedChanges);
        if (editMode) collapsingToolbar.setTitle(getString(R.string.edit_vm_title));
        fab.setOnClickListener(v -> doSave());
        setupTabs();
        tabs.forEach(VMEditBaseTab::initValue);
        // Both paths load a config. Without this a new VM showed whatever android:text the
        // layout happened to carry, so every numeric field had two defaults -- the XML one the
        // user actually got, and the optLong fallback that only applied when editing an older
        // VM missing that key. They had already drifted: the DRM pool offered 1024 in the form
        // while the code said 8, and nothing could notice, because each is only reachable from
        // a path the other never takes.
        loadEditor();
    }

    private void loadEditor() {
        beginSaving();
        var appContext = getApplicationContext();
        runOnPool(() -> {
            try {
                // An unavailable capability response is not permission to write a local file.
                var session = configClient.supported() ? configClient.edit() : null;
                var store = session == null ? new VMStore() : new VMStore(session.document());
                if (session == null && !store.load(appContext)) throw new IOException("Cannot read VM configuration");
                var config = editMode ? store.findById(editVMId) : null;
                if (editMode && config == null) throw new IOException("VM no longer exists");
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    configSession = session;
                    var displayed = config != null ? config : VMConfig.createWithCustomizeDefaults(this);
                    tabs.forEach(tab -> tab.loadConfig(displayed));
                    // After the tabs' views have settled, so values filled in on layout count
                    // as loaded rather than as edits.
                    scrollView.post(() -> captureBaseline(displayed));
                    endSaving();
                });
            } catch (Exception error) {
                Log.w(TAG, "Failed to open VM editor", error);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    endSaving();
                    Toast.makeText(this, R.string.vm_daemon_error, Toast.LENGTH_LONG).show();
                    finish();
                });
            }
        });
    }

    private void captureBaseline(@NonNull VMConfig displayed) {
        try {
            editorBase = displayed.toJson().toString();
            editorBaseline = snapshot();
        } catch (Exception error) {
            Log.w(TAG, "Cannot take the editor baseline; leaving will always ask", error);
            editorBase = null;
            editorBaseline = null;
        }
    }

    /** What Save would write right now, starting from the loaded config. */
    @NonNull
    private String snapshot() throws Exception {
        var copy = new VMConfig(new JSONObject(requireNonNull(editorBase)));
        for (var tab : tabs) tab.saveConfig(copy);
        return copy.toJson().toString();
    }

    /**
     * Whether leaving now would lose anything. Errs towards yes: anything that cannot be
     * compared (still loading, a tab that cannot produce its values) asks.
     */
    private boolean hasUnsavedChanges() {
        if (saving || editorBase == null || editorBaseline == null) return true;
        var peripheralTab = getTab(VMEditTab.TAB_PERIPHERAL);
        if (peripheralTab instanceof VMEditPeripheralTab
            && ((VMEditPeripheralTab) peripheralTab).hasPendingUsbRules()) return true;
        var focused = getCurrentFocus();
        if (focused != null) focused.clearFocus();
        try {
            return !editorBaseline.equals(snapshot());
        } catch (Exception error) {
            Log.w(TAG, "Cannot compare the editor with what it loaded", error);
            return true;
        }
    }

    @NonNull
    public List<VMEditBaseTab> createTabInstances() {
        var list = new ArrayList<VMEditBaseTab>();
        for (var tab : VMEditTab.values())
            list.add(tab.createTabInstance(this));
        return list;
    }

    private void doSave() {
        if (saving) return;
        if (configSession != null && configSession.requiresReload()) {
            showReloadRequired();
            return;
        }
        var peripheralTab = getTab(VMEditTab.TAB_PERIPHERAL);
        if (!micPermissionHandled
            && peripheralTab instanceof VMEditPeripheralTab
            && ((VMEditPeripheralTab) peripheralTab).hasMicrophone()) {
            ensureRecordAudioThen(this::doSave);
            return;
        }
        // Commit any field still being edited: NIC MAC/offset/forward inputs
        // write back to the model on focus loss, so flush the focused view
        // before reading the tabs' config.
        var focused = getCurrentFocus();
        if (focused != null) focused.clearFocus();
        var store = new VMStore();
        try {
            boolean loaded = configSession != null ? store.load(configSession.document()) : store.load(this);
            if (!loaded) throw new IOException("Cannot read editor baseline");
        } catch (Exception error) {
            Log.w(TAG, "Failed to read editor baseline", error);
            Toast.makeText(this, R.string.create_vm_error_save, Toast.LENGTH_SHORT).show();
            return;
        }
        boolean valid = true;
        VMEditTab firstErrorTab = null;
        for (var tab : tabs) {
            boolean success;
            try {
                success = tab.validateInput(store);
            } catch (Exception e) {
                Log.w(TAG, fmt(
                    "Failed to validate input from tab %s",
                    tab.getClass().getSimpleName()
                ), e);
                success = false;
            }
            if (!success) {
                if (firstErrorTab == null)
                    firstErrorTab = VMEditTab.fromTabClass(tab.getClass());
                valid = false;
            }
        }
        if (!valid) {
            switchToTab(firstErrorTab);
            return;
        }
        VMConfig config;
        if (editMode) {
            config = store.findById(editVMId);
            if (config == null) {
                Toast.makeText(this, R.string.create_vm_error_save, Toast.LENGTH_SHORT).show();
                return;
            }
        } else {
            config = VMConfig.createWithCustomizeDefaults(this);
        }
        for (var tab : tabs) {
            try {
                tab.saveConfig(config);
            } catch (Exception e) {
                Log.w(TAG, fmt(
                    "Failed to save config from tab %s",
                    tab.getClass().getSimpleName()
                ), e);
                switchToTab(VMEditTab.fromTabClass(tab.getClass()));
                Toast.makeText(this, R.string.create_vm_error_save, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        if (editMode) {
            store.update(config);
        } else {
            store.add(config);
        }
        boolean creating = !editMode;
        beginSaving();
        var appContext = getApplicationContext();
        runOnPool(() -> {
            try {
                if (configSession != null) configSession.saveVm(config.toJson(), creating);
                else {
                    // Refuse a legacy save if this daemon now advertises configuration ownership.
                    // DataStore also locks/checks the persistent gate across the actual file write.
                    if (configClient.supported()) throw new IOException("Configuration ownership changed; reopen editor");
                    if (!store.save(appContext)) throw new IOException("Cannot save VM configuration");
                }
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) onConfigSaved(config, peripheralTab);
                });
            } catch (Exception error) {
                Log.w(TAG, "Failed to save VM configuration", error);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    endSaving();
                    if (error instanceof VmConfigClient.Rejected) showSaveRejected(((VmConfigClient.Rejected) error).reason);
                    else if (configSession != null && configSession.requiresReload()) showReloadRequired();
                    else Toast.makeText(this, R.string.create_vm_error_save, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    /**
     * What the daemon says when a disk row points at an image it does not know, or at one that
     * may only be attached read-only (services/configuration.cpp). It is the refusal a user
     * meets most, so it gets an explanation in their language instead of the daemon's text.
     */
    private static final String DISK_UNRESOLVED_REASON = "VM disk reference is unresolved";

    /** The daemon refused the edit itself (e.g. the VM is running, a disk needs registering). */
    private void showSaveRejected(@NonNull String reason) {
        var message = reason.startsWith(DISK_UNRESOLVED_REASON)
            ? getString(R.string.vm_config_save_disk_unresolved)
            : getString(R.string.vm_config_save_rejected, reason);
        new MaterialAlertDialogBuilder(this)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show();
    }

    /**
     * Disk operations started from this editor (creating a disk, registering an imported image,
     * creating/deleting/merging/flattening branches) commit their own VM and disk transaction,
     * which advances the revision this editor's session was opened at. The rows here already
     * follow those results, so the next Save would be refused for nothing and every edit lost.
     * Re-open the session at the new revision, but only when the edited VM changed in nothing
     * except its disks: any other change came from elsewhere and must still force a reload.
     */
    public void refreshSessionAfterDiskOperation() {
        var session = configSession;
        if (session == null || session.requiresReload()) return;
        var vmId = editMode && editVMId != null ? editVMId.toString() : null;
        beginSaving();
        runOnPool(() -> {
            VmConfigClient.EditSession fresh = null;
            try {
                var next = configClient.edit();
                if (VMEditSessionRebase.onlyDisksChanged(session.document(), next.document(), vmId))
                    fresh = next;
                else Log.i(TAG, "VM changed elsewhere during a disk operation; keeping the old session");
            } catch (Exception error) {
                Log.w(TAG, "Cannot refresh the configuration session after a disk operation", error);
            }
            var result = fresh;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result != null && configSession == session) configSession = result;
                endSaving();
            });
        });
    }

    private void showReloadRequired() {
        new MaterialAlertDialogBuilder(this)
            .setMessage(R.string.vm_config_reload_required)
            .setPositiveButton(R.string.vm_config_close_editor, (dialog, which) -> finish())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void beginSaving() {
        saving = true;
        fab.setEnabled(false);
        savingDialog = new MaterialAlertDialogBuilder(this)
            .setMessage(R.string.home_card_loading)
            .setCancelable(false)
            .show();
    }

    private void onConfigSaved(@NonNull VMConfig config, @NonNull VMEditBaseTab peripheralTab) {
        // Only a successful save turns creation into editing. A failed USB-rule submission
        // leaves this session open; retrying must update this VM rather than create another.
        editVMId = config.getId();
        editMode = true;
        setResult(RESULT_OK);
        // The VM config first, the USB rules second: a rule names the VM and the controller it
        // attaches to, and the daemon refuses one whose target it cannot find -- which a VM
        // being created is until the config it was just given has landed. A failure here leaves
        // the editor open, because the bindings only exist in this page until they are pushed.
        if (peripheralTab instanceof VMEditPeripheralTab
            && ((VMEditPeripheralTab) peripheralTab).hasPendingUsbRules()) {
            ((VMEditPeripheralTab) peripheralTab)
                .pushUsbRules(config, () -> {
                    endSaving();
                    finish();
                }, message -> {
                    endSaving();
                    if (!isFinishing() && !isDestroyed()) showUsbRulesError(message);
                });
            return;
        }
        endSaving();
        finish();
    }

    private void endSaving() {
        saving = false;
        fab.setEnabled(true);
        if (savingDialog != null) {
            savingDialog.dismiss();
            savingDialog = null;
        }
    }

    @Override
    protected void onDestroy() {
        if (savingDialog != null) {
            savingDialog.dismiss();
            savingDialog = null;
        }
        super.onDestroy();
    }

    /** The VM was saved and its USB bindings were not; the editor stays open so they are not
     *  lost, and the message is the daemon's own. */
    private void showUsbRulesError(@NonNull String message) {
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.usb_rules_save_failed_title)
            .setMessage(getString(R.string.edit_vm_xhci_rules_save_failed, message))
            .setPositiveButton(android.R.string.ok, null)
            .show();
    }
}
