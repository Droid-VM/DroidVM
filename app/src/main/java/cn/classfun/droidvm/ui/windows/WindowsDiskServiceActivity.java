// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.resolveUriPath;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.CollapsingToolbarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.DaemonConnection;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;
import cn.classfun.droidvm.lib.store.disk.DiskConfig;
import cn.classfun.droidvm.lib.store.disk.DiskStore;
import cn.classfun.droidvm.lib.ui.ReadableScrollView;
import cn.classfun.droidvm.lib.ui.SectionRail;
import cn.classfun.droidvm.lib.ui.SimpleTextWatcher;
import cn.classfun.droidvm.lib.ui.SwipeableTabActivity;
import cn.classfun.droidvm.ui.widgets.row.DropdownRowWidget;
import cn.classfun.droidvm.ui.widgets.row.SwitchRowWidget;
import cn.classfun.droidvm.ui.widgets.row.TextInputRowWidget;
import cn.classfun.droidvm.ui.widgets.row.TextRowWidget;

public final class WindowsDiskServiceActivity extends SwipeableTabActivity {
    private static final String TAG = "WindowsDiskService";
    public static final String EXTRA_DISK_ID = "disk_id";
    public static final String EXTRA_INITIAL_TAB = "initial_tab";

    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_BCD = 1;
    private static final int TAB_DRIVERS = 2;
    private static final int TAB_WUC = 3;
    private static final int TAB_FEATURES_PACKAGES = 4;
    private static final int TAB_APPX = 5;
    private static final int TAB_CAPABILITIES = 6;
    private static final int TAB_MAINTENANCE = 7;
    private static final int TAB_REGISTRY = 8;
    private static final int TAB_FILES = 9;
    private static final int TAB_SETUP = 10;

    private static final Set<String> LONG_RUNNING_ACTIONS = Set.of(
        "build-disk", "uup-build", "verify-disk",
        "add-driver", "remove-driver", "export-driver",
        "add-package", "remove-package",
        "add-capability", "remove-capability",
        "add-appx", "remove-appx", "optimize-appx",
        "catalog-download", "catalog-install-driver", "catalog-install-package",
        "component-maintenance", "uup-servicing-plan",
        "set-edition", "apply-unattend",
        "disk-fs-extract", "disk-fs-write"
    );

    private static final String[] CERT_STORES = {
        "ROOT", "TrustedPublisher", "CA", "TrustedPeople", "Disallowed"
    };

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

    private AppBarLayout appBar;
    private CollapsingToolbarLayout collapsingToolbar;
    private TabLayout tabLayout;
    private SectionRail sectionRail;
    private View railDivider;
    private FrameLayout tabContainer;
    private FloatingActionButton fabAction;
    private final List<ReadableScrollView> tabScrollViews = new ArrayList<>();
    private int currentTabIndex = 0;

    @Nullable
    private AlertDialog progressDialog;
    @Nullable
    private TextView tvProgressDialogPhase;
    @Nullable
    private LinearProgressIndicator barProgressDialog;

    // Tab 0: Overview
    private TextRowWidget rowTargetDisk;
    private MaterialButton btnVerifyDisk;
    private MaterialButton btnInspectDisk;
    private TextView tvVerifyResult;
    private TextRowWidget rowOsProduct;
    private TextRowWidget rowOsVersion;
    private TextRowWidget rowOsEdition;
    private TextRowWidget rowOsCounts;
    private TextView tvPartitionsSummary;
    private LinearLayout boxPartitionsList;

    // Tab 1: BCD Editor (shared controller)
    private WindowsBcdEditorController bcdController;

    // Tab 2: Drivers (Dism++)
    private LinearLayout barDriverControls;
    private TextInputLayout tilDriverSearch;
    private TextInputEditText inputDriverSearch;
    private LinearLayout barDriverActions;
    private MaterialSwitch swShowInboxDrivers;
    private MaterialButton btnDriverSelectAll;
    private MaterialButton btnDriverRemove;
    private MaterialButton btnDriverAdd;
    private MaterialButton btnDriverInstallBuiltin;
    private MaterialButton btnDriverExport;
    private MaterialButton btnDriverRootDevice;
    @Nullable
    private WindowsOperationClient.BuiltinDriversInfo builtinDriversInfo;
    private View cardDriverEmpty;
    private TextView tvDriverEmpty;
    private LinearLayout panelDriverContent;
    private View cardDriverTree;
    private View cardDriverDetail;
    private LinearLayout boxDriverTree;
    private TextView tvDriverDetailTitle;
    private Chip chipDriverType;
    private LinearLayout boxDriverDetailRows;
    private TextView tvDriverDetailPlaceholder;

    // Tab 3: Microsoft Update Catalog (WUC)
    private TextInputRowWidget inputWucQuery;
    private TextView tvWucSystemHint;
    private TextView tvWucPage;
    private MaterialButton btnWucPrev;
    private MaterialButton btnWucNext;
    private MaterialButton btnWucSystemUpdates;
    private MaterialButton btnWucSearch;
    private View cardWucEmpty;
    private TextView tvWucEmpty;
    private LinearLayout boxWucResults;

    // Tab 4: Features & Packages
    private WindowsFeaturesPackagesController featuresPackagesController;

    // Tab 5: Provisioned AppX Apps
    private WindowsAppxController appxController;

    // Tab 6: Capabilities (Dism++)
    private MaterialButton btnCapLoad;
    private MaterialButton btnCapAdd;
    private TextView tvCapSummary;
    private MaterialSwitch swCapShowAll;
    private View cardCapEmpty;
    private TextView tvCapEmpty;
    private LinearLayout boxCapabilities;

    // Tab 7: System & Maintenance
    private WindowsSystemMaintenanceController maintenanceController;

    // Tab 8: Registry Editor
    private WindowsRegistryEditorController registryController;

    // Tab 9: File Manager
    private WindowsDiskFileManagerController fileManagerController;

    // Tab 10: Certificates, Setup & Associations
    private TextInputRowWidget inputCertPath;
    private DropdownRowWidget ddCertStore;
    private MaterialButton btnAddCert;
    private TextInputRowWidget inputUnattendPath;
    private MaterialButton btnApplyUnattend;
    private MaterialButton btnSetUnattend;
    private MaterialButton btnResetSpecialize;
    private TextView tvAssocSummary;
    private MaterialButton btnAssocLoad;
    private MaterialButton btnAssocImport;
    private MaterialButton btnAssocRemove;
    private LinearLayout boxAssocList;

    private List<MaterialButton> actionButtons;
    private List<DiskConfig> disks = new ArrayList<>();
    @Nullable
    private String selectedDiskId;
    @Nullable
    private WindowsOperationClient.DiskInspection currentInspection;
    private boolean includeInboxDrivers = false;
    private boolean suppressingInboxSwitch = false;
    private boolean autoInspectedOnce = false;

    // Driver state
    private final Set<String> expandedClasses = new LinkedHashSet<>();
    private final Set<String> expandedProviders = new LinkedHashSet<>();
    private final Set<String> selectedOemDrivers = new LinkedHashSet<>();
    private final Map<String, WindowsOperationClient.DriverDetail> driverDetailCache = new LinkedHashMap<>();
    private final AtomicInteger driverDetailSeq = new AtomicInteger(0);
    @Nullable
    private WindowsOperationClient.DriverInfo selectedDriverDetail;
    private String driverSearchQuery = "";

    // WUC state
    @Nullable
    private WindowsOperationClient.CatalogSearch currentWucSearch;
    private String lastWucQuery = "";
    private int currentWucPage = 1;

    // Capability state
    private final List<WindowsOperationClient.CapabilityInfo> capabilities = new ArrayList<>();
    private boolean capabilitiesLoaded = false;
    private boolean showAllCapabilities = false;

    // Setup state
    private String certStore = "ROOT";
    @Nullable
    private TextInputRowWidget activeDialogDriverPathInput;
    @Nullable
    private Consumer<String> pendingHostPickCallback;

    private boolean toolAvailable = false;
    private boolean busy = false;
    private boolean warnedUnavailable = false;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable
    private volatile WindowsOperationClient.Task runningTask;

    private enum PickTarget {
        DRIVER_FILE,
        DRIVER_FOLDER,
        CERT_FILE,
        UNATTEND_FILE,
        CALLBACK_FILE,
        CALLBACK_FOLDER
    }

    @Nullable
    private PickTarget activePickTarget;
    private ActivityResultLauncher<String[]> filePickerLauncher;
    private ActivityResultLauncher<Uri> folderPickerLauncher;

    @NonNull
    public static Intent createIntent(@NonNull Context context, @Nullable UUID diskId) {
        Intent intent = new Intent(context, WindowsDiskServiceActivity.class);
        if (diskId != null) {
            intent.putExtra(EXTRA_DISK_ID, diskId.toString());
        }
        return intent;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_windows_disk_service);

        appBar = findViewById(R.id.app_bar);
        collapsingToolbar = findViewById(R.id.collapsing_toolbar);
        collapsingToolbar.setTitle(getString(R.string.windows_service_title));
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        tabLayout = findViewById(R.id.tab_layout);
        sectionRail = findViewById(R.id.section_rail);
        railDivider = findViewById(R.id.rail_divider);
        tabContainer = findViewById(R.id.tab_container);
        fabAction = findViewById(R.id.fab_action);
        fabAction.setVisibility(GONE);

        selectedDiskId = getIntent().getStringExtra(EXTRA_DISK_ID);
        initSwipeHelper();
        initPickers();
        setupTabs();
        initDefaultsAndListeners();

        int initialTab = getIntent().getIntExtra(EXTRA_INITIAL_TAB, TAB_OVERVIEW);
        if (initialTab >= 0 && initialTab < tabScrollViews.size() && initialTab != 0) {
            currentTabIndex = initialTab;
            swipeHelper.setTabImmediate(initialTab);
            TabLayout.Tab t = tabLayout.getTabAt(initialTab);
            if (t != null) t.select();
        }
        applyResponsiveLayout(getResources().getConfiguration());
        updateControls();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyResponsiveLayout(newConfig);
    }

    private void applyResponsiveLayout(@NonNull Configuration config) {
        boolean landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE;
        int widthDp = config.screenWidthDp;
        if (appBar != null) {
            appBar.setExpanded(!landscape, false);
            appBar.post(() -> appBar.setExpanded(!landscape, false));
        }
        if (railDivider != null && sectionRail != null) {
            railDivider.setVisibility(sectionRail.getVisibility());
            railDivider.post(() -> railDivider.setVisibility(sectionRail.getVisibility()));
        }

        if (tabLayout != null) {
            tabLayout.setTabMode(TabLayout.MODE_SCROLLABLE);
        }
        boolean wideTwoPane = landscape && widthDp >= 720;
        if (bcdController != null) {
            bcdController.applyResponsiveLayout(widthDp);
        }
        if (registryController != null) {
            registryController.applyResponsiveLayout(widthDp);
        }
        applyWeightedSplit(panelDriverContent, cardDriverTree, cardDriverDetail, wideTwoPane, 55f, 45f);

        if (barDriverControls != null && tilDriverSearch != null
            && swShowInboxDrivers != null && barDriverActions != null) {
            boolean singleRowBar = landscape && widthDp >= 840;
            barDriverControls.setOrientation(singleRowBar ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

            LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                singleRowBar ? 0 : MATCH_PARENT,
                WRAP_CONTENT,
                singleRowBar ? 1f : 0f
            );
            tilDriverSearch.setLayoutParams(searchLp);

            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                singleRowBar ? WRAP_CONTENT : MATCH_PARENT,
                WRAP_CONTENT
            );
            swLp.setMarginStart(singleRowBar ? dp(14) : 0);
            swLp.topMargin = singleRowBar ? 0 : dp(6);
            swShowInboxDrivers.setLayoutParams(swLp);

            LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                singleRowBar ? WRAP_CONTENT : MATCH_PARENT,
                WRAP_CONTENT
            );
            actionsLp.setMarginStart(singleRowBar ? dp(12) : 0);
            actionsLp.topMargin = singleRowBar ? 0 : dp(6);
            barDriverActions.setLayoutParams(actionsLp);

            for (int i = 0; i < barDriverActions.getChildCount(); i++) {
                View child = barDriverActions.getChildAt(i);
                LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                    singleRowBar ? WRAP_CONTENT : 0,
                    WRAP_CONTENT,
                    singleRowBar ? 0f : 1f
                );
                if (i > 0) btnLp.setMarginStart(dp(8));
                child.setLayoutParams(btnLp);
            }
        }
    }

    private void applyWeightedSplit(
        @Nullable LinearLayout container,
        @Nullable View first,
        @Nullable View second,
        boolean sideBySide,
        float firstWeight,
        float secondWeight
    ) {
        if (container == null || first == null || second == null) return;
        container.setOrientation(sideBySide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
            sideBySide ? 0 : MATCH_PARENT,
            WRAP_CONTENT,
            sideBySide ? firstWeight : 0f
        );
        lp1.bottomMargin = sideBySide ? 0 : dp(14);
        first.setLayoutParams(lp1);

        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
            sideBySide ? 0 : MATCH_PARENT,
            WRAP_CONTENT,
            sideBySide ? secondWeight : 0f
        );
        lp2.setMarginStart(sideBySide ? dp(16) : 0);
        second.setLayoutParams(lp2);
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
        dismissProgressDialog();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAvailabilityAndDisks();
    }

    private void setupTabs() {
        int[] titles = {
            R.string.windows_service_tab_overview,
            R.string.windows_service_tab_bcd,
            R.string.windows_service_tab_drivers,
            R.string.windows_service_tab_wuc,
            R.string.windows_service_tab_features_packages,
            R.string.windows_service_tab_appx,
            R.string.windows_service_tab_capabilities,
            R.string.windows_service_tab_maintenance,
            R.string.windows_service_tab_registry,
            R.string.windows_service_tab_files,
            R.string.windows_service_tab_setup
        };
        int[] layouts = {
            R.layout.tab_windows_service_overview,
            R.layout.tab_windows_service_bcd,
            R.layout.tab_windows_service_drivers,
            R.layout.tab_windows_service_wuc,
            R.layout.tab_windows_service_features_packages,
            R.layout.tab_windows_service_appx,
            R.layout.tab_windows_service_capabilities,
            R.layout.tab_windows_service_maintenance,
            R.layout.tab_windows_service_registry,
            R.layout.tab_windows_service_files,
            R.layout.tab_windows_service_setup
        };

        tabContainer.removeAllViews();
        tabLayout.clearOnTabSelectedListeners();
        tabLayout.removeAllTabs();
        tabScrollViews.clear();

        LayoutInflater inflater = LayoutInflater.from(this);
        int maxWidth = getResources().getDimensionPixelSize(R.dimen.wide_form_width);

        for (int i = 0; i < titles.length; i++) {
            ReadableScrollView scroll = new ReadableScrollView(this);
            scroll.setMaxContentWidth(maxWidth);
            scroll.setLayoutParams(new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
            scroll.setFillViewport(true);
            View content = inflater.inflate(layouts[i], scroll, false);
            scroll.addView(content);
            tabContainer.addView(scroll);
            tabScrollViews.add(scroll);
            tabLayout.addTab(tabLayout.newTab().setText(titles[i]));
            bindTabViews(i, content);
        }

        currentTabIndex = 0;
        swipeHelper.setTabImmediate(0);
        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                int newPos = tab.getPosition();
                if (swipeHelper.isSettling()) return;
                int oldPos = currentTabIndex;
                int direction = Integer.compare(newPos, oldPos);
                currentTabIndex = newPos;
                swipeHelper.animateToTab(newPos, direction);
                onTabChanged(newPos);
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {}

            @Override
            public void onTabReselected(TabLayout.Tab tab) {}
        });
        sectionRail.bind(tabLayout);
        railDivider.setVisibility(sectionRail.getVisibility());
        railDivider.post(() -> railDivider.setVisibility(sectionRail.getVisibility()));
    }

    private void bindTabViews(int index, @NonNull View v) {
        switch (index) {
            case TAB_OVERVIEW:
                rowTargetDisk = v.findViewById(R.id.row_target_disk);
                btnVerifyDisk = v.findViewById(R.id.btn_verify_disk);
                btnInspectDisk = v.findViewById(R.id.btn_inspect_disk);
                tvVerifyResult = v.findViewById(R.id.tv_verify_result);
                rowOsProduct = v.findViewById(R.id.row_os_product);
                rowOsVersion = v.findViewById(R.id.row_os_version);
                rowOsEdition = v.findViewById(R.id.row_os_edition);
                rowOsCounts = v.findViewById(R.id.row_os_counts);
                tvPartitionsSummary = v.findViewById(R.id.tv_partitions_summary);
                boxPartitionsList = v.findViewById(R.id.box_partitions_list);
                break;
            case TAB_BCD:
                bcdController = new WindowsBcdEditorController(this, v, new WindowsBcdEditorController.Host() {
                    @Nullable
                    @Override
                    public WindowsOperationClient.BcdTarget getBcdTarget() {
                        return selectedDiskId != null && !selectedDiskId.isEmpty()
                            ? WindowsOperationClient.BcdTarget.forDisk(selectedDiskId)
                            : null;
                    }

                    @Override
                    public void runOperation(
                        @NonNull JSONObject op,
                        @NonNull Consumer<WindowsOperationClient.Status> onSuccess
                    ) {
                        WindowsDiskServiceActivity.this.runOperation(op, onSuccess);
                    }

                    @Override
                    public void runOperations(@NonNull List<JSONObject> ops, @NonNull Runnable onAllDone) {
                        WindowsDiskServiceActivity.this.runOperations(ops, onAllDone);
                    }

                    @Override
                    public void onReloadRequested() {
                        onInspectDisk();
                    }

                    @Override
                    public void onBrowseDiskFile(
                        boolean directoriesOnly,
                        @Nullable String initialPath,
                        @NonNull Consumer<String> onSelected
                    ) {
                        if (requireDiskSelected()) {
                            WindowsDiskFilePickerDialog.show(
                                WindowsDiskServiceActivity.this,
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
                        pickHostFile(onSelected);
                    }

                    @Override
                    public void onPickHostFolder(@NonNull Consumer<String> onSelected) {
                        pickHostFolder(onSelected);
                    }

                    @Override
                    public void showToast(@Nullable String message) {
                        toast(message);
                    }
                });
                break;
            case TAB_DRIVERS:
                barDriverControls = v.findViewById(R.id.bar_driver_controls);
                tilDriverSearch = v.findViewById(R.id.til_driver_search);
                inputDriverSearch = v.findViewById(R.id.input_driver_search);
                barDriverActions = v.findViewById(R.id.bar_driver_actions);
                swShowInboxDrivers = v.findViewById(R.id.sw_show_inbox_drivers);
                btnDriverSelectAll = v.findViewById(R.id.btn_driver_select_all);
                btnDriverRemove = v.findViewById(R.id.btn_driver_remove);
                btnDriverAdd = v.findViewById(R.id.btn_driver_add);
                btnDriverInstallBuiltin = v.findViewById(R.id.btn_driver_install_builtin);
                btnDriverExport = v.findViewById(R.id.btn_driver_export);
                btnDriverRootDevice = v.findViewById(R.id.btn_driver_root_device);
                cardDriverEmpty = v.findViewById(R.id.card_driver_empty);
                tvDriverEmpty = v.findViewById(R.id.tv_driver_empty);
                panelDriverContent = v.findViewById(R.id.panel_driver_content);
                cardDriverTree = v.findViewById(R.id.card_driver_tree);
                cardDriverDetail = v.findViewById(R.id.card_driver_detail);
                boxDriverTree = v.findViewById(R.id.box_driver_tree);
                tvDriverDetailTitle = v.findViewById(R.id.tv_driver_detail_title);
                chipDriverType = v.findViewById(R.id.chip_driver_type);
                boxDriverDetailRows = v.findViewById(R.id.box_driver_detail_rows);
                tvDriverDetailPlaceholder = v.findViewById(R.id.tv_driver_detail_placeholder);
                break;
            case TAB_WUC:
                inputWucQuery = v.findViewById(R.id.input_wuc_query);
                tvWucSystemHint = v.findViewById(R.id.tv_wuc_system_hint);
                tvWucPage = v.findViewById(R.id.tv_wuc_page);
                btnWucPrev = v.findViewById(R.id.btn_wuc_prev);
                btnWucNext = v.findViewById(R.id.btn_wuc_next);
                btnWucSystemUpdates = v.findViewById(R.id.btn_wuc_system_updates);
                btnWucSearch = v.findViewById(R.id.btn_wuc_search);
                cardWucEmpty = v.findViewById(R.id.card_wuc_empty);
                tvWucEmpty = v.findViewById(R.id.tv_wuc_empty);
                boxWucResults = v.findViewById(R.id.box_wuc_results);
                break;
            case TAB_FEATURES_PACKAGES:
                featuresPackagesController = new WindowsFeaturesPackagesController(
                    this, v, new WindowsFeaturesPackagesController.Host() {
                        @Nullable
                        @Override
                        public String getSelectedDiskId() {
                            return selectedDiskId;
                        }

                        @Override
                        public void runOperation(
                            @NonNull JSONObject op,
                            @NonNull Consumer<WindowsOperationClient.Status> onSuccess
                        ) {
                            WindowsDiskServiceActivity.this.runOperation(op, onSuccess);
                        }

                        @Override
                        public void onPickHostFile(@NonNull Consumer<String> onSelected) {
                            pickHostFile(onSelected);
                        }

                        @Override
                        public void showToast(@Nullable String message) {
                            toast(message);
                        }
                    });
                break;
            case TAB_APPX:
                appxController = new WindowsAppxController(this, v, new WindowsAppxController.Host() {
                    @Nullable
                    @Override
                    public String getSelectedDiskId() {
                        return selectedDiskId;
                    }

                    @Override
                    public void runOperation(
                        @NonNull JSONObject op,
                        @NonNull Consumer<WindowsOperationClient.Status> onSuccess
                    ) {
                        WindowsDiskServiceActivity.this.runOperation(op, onSuccess);
                    }

                    @Override
                    public void onPickHostFile(@NonNull Consumer<String> onSelected) {
                        pickHostFile(onSelected);
                    }

                    @Override
                    public void showToast(@Nullable String message) {
                        toast(message);
                    }
                });
                break;
            case TAB_CAPABILITIES:
                btnCapLoad = v.findViewById(R.id.btn_cap_load);
                btnCapAdd = v.findViewById(R.id.btn_cap_add);
                tvCapSummary = v.findViewById(R.id.tv_cap_summary);
                swCapShowAll = v.findViewById(R.id.sw_cap_show_all);
                cardCapEmpty = v.findViewById(R.id.card_cap_empty);
                tvCapEmpty = v.findViewById(R.id.tv_cap_empty);
                boxCapabilities = v.findViewById(R.id.box_capabilities);
                break;
            case TAB_MAINTENANCE:
                maintenanceController = new WindowsSystemMaintenanceController(
                    this, v, new WindowsSystemMaintenanceController.Host() {
                        @Nullable
                        @Override
                        public String getSelectedDiskId() {
                            return selectedDiskId;
                        }

                        @Override
                        public void runOperation(
                            @NonNull JSONObject op,
                            @NonNull Consumer<WindowsOperationClient.Status> onSuccess
                        ) {
                            WindowsDiskServiceActivity.this.runOperation(op, onSuccess);
                        }

                        @Override
                        public void showToast(@Nullable String message) {
                            toast(message);
                        }
                    });
                break;
            case TAB_REGISTRY:
                registryController = new WindowsRegistryEditorController(
                    this, v, new WindowsRegistryEditorController.Host() {
                        @Nullable
                        @Override
                        public String getSelectedDiskId() {
                            return selectedDiskId;
                        }

                        @Override
                        public void runOperation(
                            @NonNull JSONObject op,
                            @NonNull Consumer<WindowsOperationClient.Status> onSuccess
                        ) {
                            WindowsDiskServiceActivity.this.runOperation(op, onSuccess);
                        }

                        @Override
                        public void runOperation(
                            @NonNull JSONObject op,
                            @NonNull Consumer<WindowsOperationClient.Status> onSuccess,
                            @Nullable Runnable onFailure
                        ) {
                            WindowsDiskServiceActivity.this.runOperation(op, onSuccess, onFailure);
                        }

                        @Override
                        public void showToast(@Nullable String message) {
                            toast(message);
                        }
                    });
                break;
            case TAB_FILES:
                fileManagerController = new WindowsDiskFileManagerController(
                    this, v, new WindowsDiskFileManagerController.Host() {
                        @Nullable
                        @Override
                        public String getSelectedDiskId() {
                            return selectedDiskId;
                        }

                        @Override
                        public void runOperation(
                            @NonNull JSONObject op,
                            @NonNull Consumer<WindowsOperationClient.Status> onSuccess
                        ) {
                            WindowsDiskServiceActivity.this.runOperation(op, onSuccess);
                        }

                        @Override
                        public void onPickHostFile(@NonNull Consumer<String> onSelected) {
                            pickHostFile(onSelected);
                        }

                        @Override
                        public void onPickHostFolder(@NonNull Consumer<String> onSelected) {
                            pickHostFolder(onSelected);
                        }

                        @Override
                        public void showToast(@Nullable String message) {
                            toast(message);
                        }
                    });
                break;
            case TAB_SETUP:
                inputCertPath = v.findViewById(R.id.input_cert_path);
                ddCertStore = v.findViewById(R.id.dd_cert_store);
                btnAddCert = v.findViewById(R.id.btn_add_cert);
                inputUnattendPath = v.findViewById(R.id.input_unattend_path);
                btnApplyUnattend = v.findViewById(R.id.btn_apply_unattend);
                btnSetUnattend = v.findViewById(R.id.btn_set_unattend);
                btnResetSpecialize = v.findViewById(R.id.btn_reset_specialize);
                tvAssocSummary = v.findViewById(R.id.tv_assoc_summary);
                btnAssocLoad = v.findViewById(R.id.btn_assoc_load);
                btnAssocImport = v.findViewById(R.id.btn_assoc_import);
                btnAssocRemove = v.findViewById(R.id.btn_assoc_remove);
                boxAssocList = v.findViewById(R.id.box_assoc_list);
                break;
            default:
                break;
        }
    }

    @Override
    public int getTabCount() {
        return tabScrollViews.size();
    }

    @Override
    public int getCurrentTabIndex() {
        return currentTabIndex;
    }

    @NonNull
    @Override
    public View getTabView(int index) {
        return tabScrollViews.get(index);
    }

    @Override
    public void onTabSwitchedByDrag(int newIndex) {
        currentTabIndex = newIndex;
        TabLayout.Tab tab = tabLayout.getTabAt(newIndex);
        if (tab != null) tabLayout.selectTab(tab);
        onTabChanged(newIndex);
    }

    private void onTabChanged(int newTab) {
        updateFabForTab();
        if (selectedDiskId == null || selectedDiskId.isEmpty() || !toolAvailable || busy) return;
        if (newTab == TAB_CAPABILITIES && !capabilitiesLoaded) {
            onLoadCapabilities();
        } else if (newTab == TAB_FEATURES_PACKAGES && featuresPackagesController != null) {
            featuresPackagesController.loadIfNeeded();
        } else if (newTab == TAB_APPX && appxController != null) {
            appxController.loadIfNeeded();
        } else if (newTab == TAB_MAINTENANCE && maintenanceController != null) {
            maintenanceController.loadIfNeeded();
        } else if (newTab == TAB_REGISTRY && registryController != null) {
            registryController.loadIfNeeded();
        } else if (newTab == TAB_FILES && fileManagerController != null) {
            fileManagerController.loadIfNeeded();
        }
    }

    private void updateFabForTab() {
        fabAction.setVisibility(GONE);
    }

    private void initPickers() {
        filePickerLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            this::onFilePicked
        );
        folderPickerLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(),
            this::onFolderPicked
        );
    }

    private void initDefaultsAndListeners() {
        actionButtons = List.of(
            btnVerifyDisk,
            btnInspectDisk,
            btnDriverRemove,
            btnDriverAdd,
            btnDriverInstallBuiltin,
            btnDriverExport,
            btnDriverRootDevice,
            btnWucSystemUpdates,
            btnWucSearch,
            btnWucPrev,
            btnWucNext,
            btnCapLoad,
            btnCapAdd,
            btnAddCert,
            btnApplyUnattend,
            btnSetUnattend,
            btnResetSpecialize,
            btnAssocLoad,
            btnAssocImport,
            btnAssocRemove
        );

        // Overview
        rowTargetDisk.setOnClickListener(v -> chooseTargetDisk());
        btnVerifyDisk.setOnClickListener(v -> onVerifyDisk());
        btnInspectDisk.setOnClickListener(v -> onInspectDisk());

        // Drivers
        inputDriverSearch.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                driverSearchQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                renderDriversTab();
            }
        });
        swShowInboxDrivers.setOnCheckedChangeListener((btn, checked) -> {
            if (suppressingInboxSwitch) return;
            includeInboxDrivers = checked;
            if (selectedDiskId != null && !selectedDiskId.isEmpty() && toolAvailable && !busy) {
                onInspectDisk();
            }
        });
        btnDriverSelectAll.setOnClickListener(v -> onToggleSelectAllDrivers());
        btnDriverRemove.setOnClickListener(v -> onRemoveSelectedDrivers());
        btnDriverAdd.setOnClickListener(v -> showAddDriverDialog());
        btnDriverInstallBuiltin.setOnClickListener(v -> showInstallBuiltinDriversDialog());
        btnDriverExport.setOnClickListener(v -> onExportDrivers());
        btnDriverRootDevice.setOnClickListener(v -> onAddRootDevice());

        // Microsoft Update Catalog (WUC)
        btnWucSystemUpdates.setOnClickListener(v -> onWucSearchSystemUpdates());
        btnWucSearch.setOnClickListener(v -> {
            if (tvWucSystemHint != null) tvWucSystemHint.setVisibility(GONE);
            onWucSearch(1);
        });
        btnWucPrev.setOnClickListener(v -> {
            if (currentWucPage > 1) onWucSearch(currentWucPage - 1);
        });
        btnWucNext.setOnClickListener(v -> {
            if (currentWucSearch != null && currentWucPage < currentWucSearch.pages) {
                onWucSearch(currentWucPage + 1);
            }
        });

        // Capabilities
        btnCapLoad.setOnClickListener(v -> onLoadCapabilities());
        btnCapAdd.setOnClickListener(v -> onAddCapability(null));
        swCapShowAll.setOnCheckedChangeListener((btn, checked) -> {
            showAllCapabilities = checked;
            renderCapabilitiesTab();
        });

        // Certificates, Setup & Associations
        String[] certStoreLabels = new String[CERT_STORES.length];
        for (int i = 0; i < CERT_STORES.length; i++) {
            certStoreLabels[i] = WindowsLocaleHelper.formatCertStore(this, CERT_STORES[i]);
        }
        bindDropdown(ddCertStore, certStoreLabels, 0, pos -> certStore = CERT_STORES[pos]);
        inputCertPath.setIconButtonOnClickListener(() -> launchFilePicker(PickTarget.CERT_FILE));
        inputUnattendPath.setIconButtonOnClickListener(() -> launchFilePicker(PickTarget.UNATTEND_FILE));
        btnAddCert.setOnClickListener(v -> onAddCert());
        btnApplyUnattend.setOnClickListener(v -> onApplyUnattend());
        btnSetUnattend.setOnClickListener(v -> onSetUnattend());
        btnResetSpecialize.setOnClickListener(v -> onResetSpecialize());
        btnAssocLoad.setOnClickListener(v -> onLoadAssociations());
        btnAssocImport.setOnClickListener(v -> onImportAssociations());
        btnAssocRemove.setOnClickListener(v -> onRemoveAssociations());
    }

    private void bindDropdown(
        @NonNull DropdownRowWidget dropdown,
        @NonNull String[] labels,
        int selectedIndex,
        @NonNull java.util.function.IntConsumer onSelected
    ) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
            this,
            android.R.layout.simple_list_item_1,
            labels
        );
        dropdown.setAdapter(adapter);
        if (labels.length > 0 && selectedIndex >= 0 && selectedIndex < labels.length) {
            dropdown.setText(labels[selectedIndex]);
        }
        dropdown.setOnItemClickListener((parent, view, position, id) -> onSelected.accept(position));
    }

    private void launchFilePicker(@NonNull PickTarget target) {
        activePickTarget = target;
        filePickerLauncher.launch(new String[]{"*/*"});
    }

    private void launchFolderPicker(@NonNull PickTarget target) {
        activePickTarget = target;
        folderPickerLauncher.launch(null);
    }

    private void chooseDriverSourceKind() {
        String[] choices = {
            getString(R.string.windows_tools_pick_file),
            getString(R.string.windows_tools_pick_folder)
        };
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_tools_driver_heading)
            .setItems(choices, (dialog, which) -> {
                if (which == 0) launchFilePicker(PickTarget.DRIVER_FILE);
                else launchFolderPicker(PickTarget.DRIVER_FOLDER);
            })
            .show();
    }

    private void pickHostFile(@NonNull Consumer<String> onSelected) {
        pendingHostPickCallback = onSelected;
        launchFilePicker(PickTarget.CALLBACK_FILE);
    }

    private void pickHostFolder(@NonNull Consumer<String> onSelected) {
        pendingHostPickCallback = onSelected;
        launchFolderPicker(PickTarget.CALLBACK_FOLDER);
    }

    private void onFilePicked(@Nullable Uri uri) {
        if (uri == null || activePickTarget == null) return;
        String path = resolveUriPath(this, uri);
        if (path == null || path.isEmpty()) {
            toast(getString(R.string.windows_tools_path_unresolved));
            return;
        }
        switch (activePickTarget) {
            case DRIVER_FILE:
                if (activeDialogDriverPathInput != null) {
                    activeDialogDriverPathInput.setText(path);
                }
                break;
            case CERT_FILE:
                inputCertPath.setText(path);
                break;
            case UNATTEND_FILE:
                inputUnattendPath.setText(path);
                break;
            case CALLBACK_FILE: {
                Consumer<String> cb = pendingHostPickCallback;
                pendingHostPickCallback = null;
                if (cb != null) cb.accept(path);
                break;
            }
            default:
                break;
        }
    }

    private void onFolderPicked(@Nullable Uri uri) {
        if (uri == null || activePickTarget == null) return;
        String path = resolveUriPath(this, uri);
        if (path == null || path.isEmpty()) {
            toast(getString(R.string.windows_tools_path_unresolved));
            return;
        }
        if (activePickTarget == PickTarget.DRIVER_FOLDER && activeDialogDriverPathInput != null) {
            activeDialogDriverPathInput.setText(path);
        } else if (activePickTarget == PickTarget.CALLBACK_FOLDER) {
            Consumer<String> cb = pendingHostPickCallback;
            pendingHostPickCallback = null;
            if (cb != null) cb.accept(path);
        }
    }

    private void chooseTargetDisk() {
        if (disks.isEmpty()) {
            toast(getString(R.string.windows_tools_no_disks));
            return;
        }
        String[] labels = new String[disks.size()];
        for (int i = 0; i < disks.size(); i++) {
            DiskConfig d = disks.get(i);
            labels[i] = fmt("%s (%s)", d.getName(), d.getFormat().name().toLowerCase(Locale.ROOT));
        }
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_tools_target_disk)
            .setItems(labels, (dialog, which) -> {
                DiskConfig chosen = disks.get(which);
                selectedDiskId = chosen.getId().toString();
                currentInspection = null;
                capabilities.clear();
                capabilitiesLoaded = false;
                selectedOemDrivers.clear();
                selectedDriverDetail = null;
                driverDetailCache.clear();
                if (bcdController != null) bcdController.clear();
                if (featuresPackagesController != null) featuresPackagesController.clear();
                if (appxController != null) appxController.clear();
                if (maintenanceController != null) maintenanceController.clear();
                if (registryController != null) registryController.clear();
                if (fileManagerController != null) fileManagerController.clear();
                if (tvWucSystemHint != null) tvWucSystemHint.setVisibility(GONE);
                if (tvVerifyResult != null) tvVerifyResult.setVisibility(GONE);
                if (boxAssocList != null) boxAssocList.removeAllViews();
                if (tvAssocSummary != null) tvAssocSummary.setText(R.string.windows_assoc_idle);
                updateTargetDiskRow();
                renderAllDataTabs();
                if (toolAvailable && !busy) {
                    onInspectDisk();
                }
            })
            .show();
    }

    private void updateTargetDiskRow() {
        if (selectedDiskId == null || selectedDiskId.isEmpty()) {
            rowTargetDisk.setSubtitle(getString(R.string.windows_tools_select_disk_hint));
            collapsingToolbar.setTitle(getString(R.string.windows_service_title));
            return;
        }
        for (DiskConfig d : disks) {
            if (d.getId().toString().equals(selectedDiskId)) {
                rowTargetDisk.setSubtitle(fmt("%s \u00b7 %s", d.getName(), d.getFullPath()));
                collapsingToolbar.setTitle(d.getName());
                return;
            }
        }
        rowTargetDisk.setSubtitle(selectedDiskId);
    }

    private void refreshAvailabilityAndDisks() {
        runOnPool(() -> {
            boolean available = false;
            String error = null;
            try {
                available = client.isAvailable();
            } catch (Exception e) {
                Log.w(TAG, "Failed to query Windows tools capability", e);
                error = e.getMessage();
            }
            List<DiskConfig> loaded = new ArrayList<>();
            try {
                DiskStore store = new DiskStore();
                store.load(this);
                for (int i = 0; i < store.size(); i++) {
                    loaded.add(store.get(i));
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to load disks", e);
            }
            boolean finalAvailable = available;
            String finalError = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                toolAvailable = finalAvailable;
                disks = loaded;
                updateTargetDiskRow();
                if (finalAvailable) {
                    warnedUnavailable = false;
                } else if (!warnedUnavailable) {
                    warnedUnavailable = true;
                    toast(finalError != null && !finalError.isEmpty()
                        ? getString(R.string.windows_tools_unavailable_detail, finalError)
                        : getString(R.string.windows_tools_unavailable));
                }
                updateControls();
                if (finalAvailable && builtinDriversInfo == null) {
                    loadBuiltinDriversInfo();
                }
                if (finalAvailable && !autoInspectedOnce
                    && selectedDiskId != null && !selectedDiskId.isEmpty() && !busy) {
                    autoInspectedOnce = true;
                    onInspectDisk();
                }
            });
        });
    }

    private void loadBuiltinDriversInfo() {
        runOnPool(() -> {
            WindowsOperationClient.BuiltinDriversInfo info = null;
            try {
                WindowsOperationClient.Task task = client.start(WindowsOperationClient.listBuiltinDriversOp());
                WindowsOperationClient.Status status = client.await(task, s -> {});
                if (status.succeeded()) {
                    info = status.builtinDrivers();
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to load built-in Windows drivers info", e);
            }
            WindowsOperationClient.BuiltinDriversInfo finalInfo = info;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                builtinDriversInfo = finalInfo;
                updateControls();
            });
        });
    }

    private void updateControls() {
        boolean enabled = toolAvailable && !busy;
        for (MaterialButton button : actionButtons) {
            button.setEnabled(enabled);
        }
        if (bcdController != null) {
            bcdController.setButtonsEnabled(enabled);
        }
        if (featuresPackagesController != null) {
            featuresPackagesController.setButtonsEnabled(enabled);
        }
        if (appxController != null) {
            appxController.setButtonsEnabled(enabled);
        }
        if (maintenanceController != null) {
            maintenanceController.setButtonsEnabled(enabled);
        }
        if (registryController != null) {
            registryController.setButtonsEnabled(enabled);
        }
        if (fileManagerController != null) {
            fileManagerController.setButtonsEnabled(enabled);
        }
        fabAction.setEnabled(enabled);
        fabAction.setAlpha(enabled ? 1.0f : 0.45f);
        btnDriverRemove.setEnabled(enabled && !selectedOemDrivers.isEmpty());
        if (btnDriverInstallBuiltin != null && builtinDriversInfo != null && !builtinDriversInfo.available) {
            btnDriverInstallBuiltin.setEnabled(false);
        }
    }

    private void cancelCurrentTask() {
        WindowsOperationClient.Task task = runningTask;
        if (task == null) return;
        runOnPool(() -> {
            try {
                client.cancel(task);
            } catch (Exception e) {
                Log.w(TAG, "Failed to cancel task", e);
            }
        });
    }

    private void showProgressDialog(@NonNull String initialPhase) {
        dismissProgressDialog();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(18), dp(24), dp(8));

        TextView tv = new TextView(this);
        tv.setText(initialPhase);
        tv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        box.addView(tv);

        LinearProgressIndicator bar = new LinearProgressIndicator(this);
        bar.setIndeterminate(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = dp(14);
        box.addView(bar, lp);

        tvProgressDialogPhase = tv;
        barProgressDialog = bar;
        progressDialog = new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_service_title)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel, (d, w) -> cancelCurrentTask())
            .show();
    }

    private void dismissProgressDialog() {
        if (progressDialog != null) {
            try {
                progressDialog.dismiss();
            } catch (Exception ignored) {
            }
            progressDialog = null;
        }
        tvProgressDialogPhase = null;
        barProgressDialog = null;
    }

    private void runOperation(
        @NonNull JSONObject operation,
        @NonNull java.util.function.Consumer<WindowsOperationClient.Status> onSuccess
    ) {
        runOperation(operation, onSuccess, null);
    }

    private void runOperation(
        @NonNull JSONObject operation,
        @NonNull java.util.function.Consumer<WindowsOperationClient.Status> onSuccess,
        @Nullable Runnable onFailure
    ) {
        if (!toolAvailable || busy) {
            if (onFailure != null) onFailure.run();
            return;
        }
        busy = true;
        runningTask = null;

        String action = operation.optString("action", "");
        boolean longRunning = LONG_RUNNING_ACTIONS.contains(action);
        if (longRunning) {
            showProgressDialog(WindowsLocaleHelper.formatOperationPhase(this, action));
        }
        updateControls();

        runOnPool(() -> {
            try {
                WindowsOperationClient.Task task = client.start(operation);
                runningTask = task;
                WindowsOperationClient.Status terminal = client.await(task, progress ->
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (progressDialog != null) {
                            renderProgress(progress);
                        }
                    })
                );
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    busy = false;
                    runningTask = null;
                    dismissProgressDialog();
                    if (terminal.succeeded()) {
                        onSuccess.accept(terminal);
                    } else if ("cancelled".equals(terminal.state)) {
                        toast(getString(R.string.windows_tools_cancelled));
                        if (onFailure != null) onFailure.run();
                    } else {
                        String payloadCode = terminal.payloadErrorCode();
                        String diskId = operation.optString("diskId", "");
                        if (diskId.isEmpty() && selectedDiskId != null) {
                            diskId = selectedDiskId;
                        }
                        if (("ntfs_hibernated".equals(payloadCode)
                                || "ntfs_journal_open".equals(payloadCode))
                            && !diskId.isEmpty()
                            && !"disk-fs-clear-dirty".equals(action)
                        ) {
                            showNtfsDirtyDialog(
                                "ntfs_hibernated".equals(payloadCode),
                                operation,
                                diskId,
                                onSuccess,
                                onFailure
                            );
                        } else {
                            String err = formatTerminalError(terminal);
                            toast(getString(R.string.windows_tools_failed, err));
                            if (onFailure != null) onFailure.run();
                        }
                    }
                    updateControls();
                });
            } catch (Exception e) {
                Log.w(TAG, "Windows disk servicing failed", e);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    busy = false;
                    runningTask = null;
                    dismissProgressDialog();
                    toast(getString(R.string.windows_tools_failed,
                        e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
                    if (onFailure != null) onFailure.run();
                    updateControls();
                });
            }
        });
    }

    @NonNull
    private String formatTerminalError(@NonNull WindowsOperationClient.Status terminal) {
        String code = terminal.payloadErrorCode();
        if ("ntfs_hibernated".equals(code)) {
            return getString(R.string.windows_tools_err_ntfs_hibernated);
        }
        if ("ntfs_journal_open".equals(code)) {
            return getString(R.string.windows_tools_err_ntfs_journal_open);
        }
        if (terminal.message != null && !terminal.message.isEmpty()) {
            return terminal.message;
        }
        return terminal.errorCode != null ? terminal.errorCode : "ERROR";
    }

    private void showNtfsDirtyDialog(
        boolean hibernated,
        @NonNull JSONObject retryOperation,
        @NonNull String diskId,
        @NonNull java.util.function.Consumer<WindowsOperationClient.Status> onSuccess,
        @Nullable Runnable onFailure
    ) {
        int titleRes = hibernated
            ? R.string.windows_tools_ntfs_hibernated_title
            : R.string.windows_tools_ntfs_journal_title;
        int msgRes = hibernated
            ? R.string.windows_tools_ntfs_hibernated_message
            : R.string.windows_tools_ntfs_journal_message;
        Runnable cancelAction = () -> {
            if (onFailure != null) onFailure.run();
        };
        new MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setMessage(msgRes)
            .setPositiveButton(R.string.windows_tools_ntfs_clear_and_retry, (d, w) -> {
                try {
                    String part = retryOperation.optString("partition", "windows");
                    if (part.isEmpty()) part = "windows";
                    JSONObject clearOp = WindowsOperationClient.diskFsClearDirtyOp(diskId, part);
                    runOperation(clearOp,
                        clearStatus -> runOperation(retryOperation, onSuccess, onFailure),
                        cancelAction);
                } catch (Exception e) {
                    toast(getString(R.string.windows_tools_failed, String.valueOf(e.getMessage())));
                    cancelAction.run();
                }
            })
            .setNegativeButton(android.R.string.cancel, (d, w) -> cancelAction.run())
            .setOnCancelListener(d -> cancelAction.run())
            .show();
    }

    private void runOperations(
        @NonNull List<JSONObject> operations,
        @NonNull Runnable onAllSucceeded
    ) {
        if (operations.isEmpty()) {
            toast(getString(R.string.windows_bcd_no_changes));
            return;
        }
        runOperationStep(operations, 0, onAllSucceeded);
    }

    private void runOperationStep(
        @NonNull List<JSONObject> operations,
        int index,
        @NonNull Runnable onAllSucceeded
    ) {
        runOperation(operations.get(index), status -> {
            if (index + 1 < operations.size()) {
                runOperationStep(operations, index + 1, onAllSucceeded);
            } else {
                onAllSucceeded.run();
            }
        });
    }

    private void renderProgress(@NonNull WindowsOperationClient.Status status) {
        if (tvProgressDialogPhase == null || barProgressDialog == null) return;
        String phaseText = WindowsLocaleHelper.formatOperationPhase(this, status.phase);
        Double pct = status.percent();
        if (pct != null) {
            barProgressDialog.setIndeterminate(false);
            barProgressDialog.setProgress((int) Math.round(pct));
            tvProgressDialogPhase.setText(getString(
                R.string.windows_tools_progress_percent,
                phaseText,
                (int) Math.round(pct)
            ));
        } else {
            barProgressDialog.setIndeterminate(true);
            tvProgressDialogPhase.setText(phaseText);
        }
    }

    // ==================== Tab 0: Overview ====================

    private void onInspectDisk() {
        if (!requireDiskSelected()) return;
        try {
            runOperation(
                WindowsOperationClient.inspectDiskOp(selectedDiskId, includeInboxDrivers),
                status -> {
                    currentInspection = status.diskInspection();
                    selectedOemDrivers.clear();
                    selectedDriverDetail = null;
                    driverDetailCache.clear();
                    renderAllDataTabs();
                    updateFabForTab();
                }
            );
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void renderAllDataTabs() {
        renderOverviewTab();
        renderBcdTab();
        renderDriversTab();
        renderCapabilitiesTab();
        updateControls();
    }

    private void renderOverviewTab() {
        if (currentInspection == null) {
            rowOsProduct.setSubtitle(getString(R.string.windows_service_not_inspected));
            rowOsVersion.setSubtitle("-");
            rowOsEdition.setSubtitle("-");
            rowOsCounts.setSubtitle("-");
            renderPartitionTable(null);
            return;
        }
        String product = currentInspection.productName;
        if (!currentInspection.displayVersion.isEmpty()) {
            product = fmt("%s %s", product, currentInspection.displayVersion);
        }
        rowOsProduct.setSubtitle(product.isEmpty() ? "-" : product);
        rowOsVersion.setSubtitle(currentInspection.version.isEmpty() ? "-" : currentInspection.version);
        String editionText = currentInspection.editionId.isEmpty()
            ? "-"
            : WindowsLocaleHelper.formatEdition(this, currentInspection.editionId, currentInspection.editionId);
        rowOsEdition.setSubtitle(editionText);
        rowOsCounts.setSubtitle(fmt(
            "%s \u00b7 %s",
            getString(R.string.windows_tools_drivers_count, currentInspection.drivers.size()),
            getString(R.string.windows_tools_bcd_count, currentInspection.bcdObjects.size())
        ));
        renderPartitionTable(currentInspection.partitionTable);
    }

    private void renderPartitionTable(@Nullable WindowsOperationClient.PartitionTable pt) {
        if (tvPartitionsSummary == null || boxPartitionsList == null) return;
        boxPartitionsList.removeAllViews();
        if (pt == null || pt.partitions.isEmpty()) {
            tvPartitionsSummary.setText(getString(R.string.windows_service_partitions_empty));
            return;
        }
        String schemeLabel = pt.scheme.toUpperCase(Locale.ROOT);
        tvPartitionsSummary.setText(getString(
            R.string.windows_service_partitions_summary,
            schemeLabel,
            pt.sectorSize,
            pt.partitions.size()
        ));

        PartitionCardPalette palette = resolvePartitionCardPalette();

        int count = pt.partitions.size();
        for (int i = 0; i < count; i += 2) {
            View firstCard = buildPartitionCard(pt.partitions.get(i), palette);
            if (i + 1 < count) {
                View secondCard = buildPartitionCard(pt.partitions.get(i + 1), palette);
                cn.classfun.droidvm.lib.ui.AdaptivePairLayout pair =
                    new cn.classfun.droidvm.lib.ui.AdaptivePairLayout(this, null);
                LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
                lp1.bottomMargin = dp(8);
                LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
                lp2.bottomMargin = dp(8);
                pair.addView(firstCard, lp1);
                pair.addView(secondCard, lp2);
                boxPartitionsList.addView(pair, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            } else {
                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
                cardLp.bottomMargin = dp(8);
                boxPartitionsList.addView(firstCard, cardLp);
            }
        }
    }

    private static final class PartitionCardPalette {
        int surfaceHigh;
        int outlineColor;
        int primaryContainer;
        int onPrimaryContainer;
        int secondaryContainer;
        int onSecondaryContainer;
        int secondaryText;
    }

    @NonNull
    private PartitionCardPalette resolvePartitionCardPalette() {
        PartitionCardPalette p = new PartitionCardPalette();
        p.surfaceHigh = resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainerHigh);
        p.outlineColor = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
        p.primaryContainer = resolveAttrColor(com.google.android.material.R.attr.colorPrimaryContainer);
        p.onPrimaryContainer = resolveAttrColor(com.google.android.material.R.attr.colorOnPrimaryContainer);
        p.secondaryContainer = resolveAttrColor(com.google.android.material.R.attr.colorSecondaryContainer);
        p.onSecondaryContainer = resolveAttrColor(com.google.android.material.R.attr.colorOnSecondaryContainer);
        p.secondaryText = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        return p;
    }

    @NonNull
    private MaterialCardView buildPartitionCard(
        @NonNull WindowsOperationClient.DiskPartition p,
        @NonNull PartitionCardPalette palette
    ) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(12));
        card.setCardElevation(0);
        card.setStrokeWidth(dp(1));
        card.setStrokeColor(palette.outlineColor);
        card.setCardBackgroundColor(palette.surfaceHigh);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(10), dp(14), dp(10));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(this);
        String name = p.name.isEmpty() ? p.typeName : p.name;
        tvTitle.setText(fmt("#%d  %s", p.index, name));
        tvTitle.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall);
        tvTitle.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
        topRow.addView(tvTitle);

        if (!p.filesystem.isEmpty()) {
            topRow.addView(makePartitionBadge(p.filesystem, palette.secondaryContainer, palette.onSecondaryContainer));
        }
        if (p.bootable) {
            View bootBadge = makePartitionBadge(
                getString(R.string.windows_service_partition_boot),
                palette.primaryContainer,
                palette.onPrimaryContainer
            );
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
            bLp.setMarginStart(dp(6));
            topRow.addView(bootBadge, bLp);
        }
        col.addView(topRow);

        TextView tvMeta = new TextView(this);
        StringBuilder meta = new StringBuilder();
        meta.append(formatByteSize(p.sizeBytes));
        if (!p.typeName.isEmpty() && !p.typeName.equalsIgnoreCase(name)) {
            meta.append(" \u00b7 ").append(p.typeName);
        }
        meta.append(" \u00b7 ").append(getString(R.string.windows_service_partition_offset, formatByteSize(p.startBytes)));
        tvMeta.setText(meta.toString());
        tvMeta.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        tvMeta.setTextColor(palette.secondaryText);
        tvMeta.setPadding(0, dp(3), 0, 0);
        col.addView(tvMeta);

        if (!p.uniqueGuid.isEmpty()) {
            TextView tvGuid = new TextView(this);
            tvGuid.setText(p.uniqueGuid);
            tvGuid.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall);
            tvGuid.setTextColor(palette.secondaryText);
            tvGuid.setPadding(0, dp(2), 0, 0);
            col.addView(tvGuid);
        }

        card.addView(col);
        return card;
    }

    private TextView makePartitionBadge(@NonNull String text, int bgColor, int textColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall);
        tv.setTextColor(textColor);
        tv.setPadding(dp(8), dp(2), dp(8), dp(2));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(99));
        bg.setColor(bgColor);
        tv.setBackground(bg);
        return tv;
    }

    @NonNull
    private static String formatByteSize(long bytes) {
        if (bytes < 1024L) return fmt("%d B", bytes);
        double kib = bytes / 1024.0;
        if (kib < 1024.0) return String.format(Locale.US, "%.1f KiB", kib);
        double mib = kib / 1024.0;
        if (mib < 1024.0) return String.format(Locale.US, "%.1f MiB", mib);
        double gib = mib / 1024.0;
        return String.format(Locale.US, "%.2f GiB", gib);
    }

    // ==================== Tab 1: BCD Editor (Shared Controller) ====================

    private void renderBcdTab() {
        if (bcdController == null) return;
        if (currentInspection == null || currentInspection.bcdObjects.isEmpty()) {
            bcdController.clear();
            return;
        }
        bcdController.setPartitionTable(currentInspection.partitionTable);
        bcdController.setBcdObjects(currentInspection.bcdObjects, true);
    }

    // ==================== Tab 2: Driver Management (Dism++) ====================

    private void renderDriversTab() {
        boxDriverTree.removeAllViews();
        if (currentInspection == null || currentInspection.drivers.isEmpty()) {
            tvDriverEmpty.setText(R.string.windows_driver_empty_hint);
            cardDriverEmpty.setVisibility(VISIBLE);
            panelDriverContent.setVisibility(GONE);
            updateDriverButtons();
            return;
        }

        // Filter & group: Class Name -> Provider -> List<DriverInfo>
        Map<String, Map<String, List<WindowsOperationClient.DriverInfo>>> tree = new TreeMap<>();
        int matchedCount = 0;
        for (WindowsOperationClient.DriverInfo drv : currentInspection.drivers) {
            String className = WindowsDriverClasses.classDisplayName(this, drv.classGuid);
            String provider = drv.provider.isEmpty() ? getString(R.string.windows_driver_unknown_provider) : drv.provider;
            if (!driverSearchQuery.isEmpty()) {
                String hay = fmt("%s %s %s %s %s %s",
                    className, provider, drv.originalFileName, drv.publishedName, drv.version, drv.classGuid)
                    .toLowerCase(Locale.ROOT);
                if (!hay.contains(driverSearchQuery)) continue;
            }
            tree.computeIfAbsent(className, k -> new TreeMap<>())
                .computeIfAbsent(provider, k -> new ArrayList<>())
                .add(drv);
            matchedCount++;
        }

        if (matchedCount == 0) {
            tvDriverEmpty.setText(R.string.windows_tools_empty_result);
            cardDriverEmpty.setVisibility(VISIBLE);
            panelDriverContent.setVisibility(GONE);
            updateDriverButtons();
            return;
        }

        cardDriverEmpty.setVisibility(GONE);
        panelDriverContent.setVisibility(VISIBLE);

        // Expand first class by default so tree looks alive like Dism++
        if (expandedClasses.isEmpty() && !tree.isEmpty()) {
            String firstClass = tree.keySet().iterator().next();
            expandedClasses.add(firstClass);
            Map<String, List<WindowsOperationClient.DriverInfo>> firstProviders = tree.get(firstClass);
            if (firstProviders != null && !firstProviders.isEmpty()) {
                String firstProv = firstProviders.keySet().iterator().next();
                expandedProviders.add(fmt("%s|%s", firstClass, firstProv));
                List<WindowsOperationClient.DriverInfo> firstList = firstProviders.get(firstProv);
                if (selectedDriverDetail == null && firstList != null && !firstList.isEmpty()) {
                    selectedDriverDetail = firstList.get(0);
                }
            }
        }

        int selBg = resolveAttrColor(com.google.android.material.R.attr.colorSecondaryContainer);
        int selFg = resolveAttrColor(com.google.android.material.R.attr.colorOnSecondaryContainer);

        for (Map.Entry<String, Map<String, List<WindowsOperationClient.DriverInfo>>> classEntry : tree.entrySet()) {
            String className = classEntry.getKey();
            Map<String, List<WindowsOperationClient.DriverInfo>> providers = classEntry.getValue();
            int classCount = 0;
            for (List<WindowsOperationClient.DriverInfo> list : providers.values()) classCount += list.size();
            boolean classExpanded = !driverSearchQuery.isEmpty() || expandedClasses.contains(className);

            LinearLayout classRow = new LinearLayout(this);
            classRow.setOrientation(LinearLayout.HORIZONTAL);
            classRow.setGravity(Gravity.CENTER_VERTICAL);
            classRow.setPadding(dp(6), dp(8), dp(8), dp(8));
            classRow.setBackgroundResource(resolveSelectableBg());

            TextView tvClass = new TextView(this);
            tvClass.setText(fmt("%s  %s (%d)", classExpanded ? "\u25be" : "\u25b8", className, classCount));
            tvClass.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall);
            classRow.addView(tvClass);
            classRow.setOnClickListener(v -> {
                if (expandedClasses.contains(className)) expandedClasses.remove(className);
                else expandedClasses.add(className);
                renderDriversTab();
            });
            boxDriverTree.addView(classRow);

            if (!classExpanded) continue;

            for (Map.Entry<String, List<WindowsOperationClient.DriverInfo>> provEntry : providers.entrySet()) {
                String provName = provEntry.getKey();
                String provKey = fmt("%s|%s", className, provName);
                List<WindowsOperationClient.DriverInfo> list = provEntry.getValue();
                list.sort(Comparator.comparing(d -> d.originalFileName));
                boolean provExpanded = !driverSearchQuery.isEmpty() || expandedProviders.contains(provKey);

                TextView tvProv = new TextView(this);
                tvProv.setText(fmt("%s  %s (%d)", provExpanded ? "\u25be" : "\u25b8", provName, list.size()));
                tvProv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
                tvProv.setTypeface(null, Typeface.BOLD);
                tvProv.setPadding(dp(24), dp(6), dp(8), dp(6));
                tvProv.setBackgroundResource(resolveSelectableBg());
                tvProv.setOnClickListener(v -> {
                    if (expandedProviders.contains(provKey)) expandedProviders.remove(provKey);
                    else expandedProviders.add(provKey);
                    renderDriversTab();
                });
                boxDriverTree.addView(tvProv);

                if (!provExpanded) continue;

                for (WindowsOperationClient.DriverInfo drv : list) {
                    LinearLayout drvRow = new LinearLayout(this);
                    drvRow.setOrientation(LinearLayout.HORIZONTAL);
                    drvRow.setGravity(Gravity.CENTER_VERTICAL);
                    drvRow.setPadding(dp(36), dp(4), dp(8), dp(4));

                    boolean isSelectedDetail = selectedDriverDetail != null
                        && selectedDriverDetail.publishedName.equals(drv.publishedName)
                        && selectedDriverDetail.originalFileName.equals(drv.originalFileName);
                    if (isSelectedDetail) {
                        drvRow.setBackground(roundedFill(selBg, 10));
                    } else {
                        drvRow.setBackgroundResource(resolveSelectableBg());
                    }

                    CheckBox cb = new CheckBox(this);
                    cb.setEnabled(!drv.inbox && !drv.publishedName.isEmpty());
                    cb.setChecked(!drv.inbox && selectedOemDrivers.contains(drv.publishedName));
                    cb.setOnCheckedChangeListener((buttonView, isChecked) -> {
                        if (isChecked) selectedOemDrivers.add(drv.publishedName);
                        else selectedOemDrivers.remove(drv.publishedName);
                        updateDriverButtons();
                    });
                    drvRow.addView(cb);

                    TextView tvDrv = new TextView(this);
                    tvDrv.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
                    StringBuilder title = new StringBuilder(
                        drv.originalFileName.isEmpty() ? drv.publishedName : drv.originalFileName);
                    if (!drv.version.isEmpty()) title.append(" - ").append(drv.version);
                    if (drv.inbox) title.append(" [").append(getString(R.string.windows_driver_inbox_tag)).append(']');
                    tvDrv.setText(title.toString());
                    tvDrv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                    if (isSelectedDetail) tvDrv.setTextColor(selFg);
                    drvRow.addView(tvDrv);

                    drvRow.setOnClickListener(v -> {
                        selectedDriverDetail = drv;
                        renderDriverDetail();
                        renderDriversTab();
                    });
                    boxDriverTree.addView(drvRow);
                }
            }
        }

        renderDriverDetail();
        updateDriverButtons();
    }

    private void renderDriverDetail() {
        boxDriverDetailRows.removeAllViews();
        if (selectedDriverDetail == null) {
            tvDriverDetailTitle.setText(R.string.windows_driver_detail_heading);
            chipDriverType.setVisibility(GONE);
            tvDriverDetailPlaceholder.setVisibility(VISIBLE);
            return;
        }
        tvDriverDetailPlaceholder.setVisibility(GONE);
        WindowsOperationClient.DriverInfo d = selectedDriverDetail;
        tvDriverDetailTitle.setText(d.originalFileName.isEmpty() ? d.publishedName : d.originalFileName);
        chipDriverType.setVisibility(VISIBLE);
        chipDriverType.setText(d.inbox
            ? getString(R.string.windows_driver_type_inbox)
            : getString(R.string.windows_driver_type_oem));

        String driverKey = !d.publishedName.isEmpty() ? d.publishedName : d.originalFileName;
        String cacheKey = fmt("%s|%s", selectedDiskId != null ? selectedDiskId : "", driverKey);
        WindowsOperationClient.DriverDetail rich = driverDetailCache.get(cacheKey);

        if (rich != null) {
            addDetailRow(
                R.string.windows_driver_field_boot_critical,
                getString(rich.bootCritical
                    ? R.string.windows_driver_boot_critical_yes
                    : R.string.windows_driver_boot_critical_no)
            );
            if (!rich.architectures.isEmpty()) {
                addDetailRow(
                    R.string.windows_driver_field_arch,
                    String.join(", ", rich.architectures).toUpperCase(Locale.ROOT)
                );
            }
        }

        String clsDisplay = WindowsDriverClasses.classDisplayName(this, d.classGuid);
        if (rich != null && !rich.className.isEmpty()
            && !clsDisplay.toLowerCase(Locale.ROOT).contains(rich.className.toLowerCase(Locale.ROOT))) {
            clsDisplay = fmt("%s (%s)", clsDisplay, rich.className);
        }
        addDetailRow(R.string.windows_driver_field_class, clsDisplay);
        addDetailRow(R.string.windows_driver_field_provider, d.provider.isEmpty() ? "-" : d.provider);

        if (rich != null) {
            Set<String> services = new LinkedHashSet<>();
            Set<String> manufacturers = new LinkedHashSet<>();
            for (WindowsOperationClient.DriverDeviceInfo dev : rich.devices) {
                if (!dev.serviceName.isEmpty()) services.add(dev.serviceName);
                if (!dev.manufacturer.isEmpty()) manufacturers.add(dev.manufacturer);
            }
            if (!manufacturers.isEmpty()) {
                addDetailRow(R.string.windows_driver_field_manufacturer, String.join(", ", manufacturers));
            }
            if (!services.isEmpty()) {
                addDetailRow(R.string.windows_driver_field_service, String.join(", ", services));
            }
        }

        addDetailRow(R.string.windows_driver_field_version,
            rich != null && !rich.version.isEmpty() ? rich.version : (d.version.isEmpty() ? "-" : d.version));
        addDetailRow(R.string.windows_driver_field_date,
            rich != null && !rich.date.isEmpty() ? rich.date : WindowsDriverClasses.formatDate(d.dateUnix));
        addDetailRow(R.string.windows_driver_field_oem, d.publishedName.isEmpty() ? "-" : d.publishedName);
        addDetailRow(R.string.windows_driver_field_guid,
            rich != null && !rich.classGuid.isEmpty() ? rich.classGuid : (d.classGuid.isEmpty() ? "-" : d.classGuid));

        String storePath = rich != null && !rich.driverStorePath.isEmpty()
            ? rich.driverStorePath
            : (d.driverStoreName.isEmpty()
                ? "-"
                : fmt("C:\\Windows\\System32\\DriverStore\\FileRepository\\%s", d.driverStoreName));
        addDetailRow(R.string.windows_driver_field_store_path, storePath);

        if (rich != null) {
            if (!rich.devices.isEmpty()) {
                renderDriverDevicesSection(rich);
            }
        } else if (selectedDiskId != null && !selectedDiskId.isEmpty() && !driverKey.isEmpty() && toolAvailable) {
            TextView loadingView = new TextView(this);
            loadingView.setText(R.string.windows_driver_detail_loading);
            loadingView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            loadingView.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
            loadingView.setPadding(0, dp(10), 0, dp(4));
            boxDriverDetailRows.addView(loadingView);
            fetchDriverDetailAsync(selectedDiskId, driverKey, cacheKey);
        }
    }

    private void renderDriverDevicesSection(@NonNull WindowsOperationClient.DriverDetail rich) {
        int total = rich.devices.size();
        TextView header = new TextView(this);
        header.setText(getString(R.string.windows_driver_field_devices, total));
        header.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        header.setTypeface(null, Typeface.BOLD);
        header.setPadding(0, dp(12), 0, dp(6));
        boxDriverDetailRows.addView(header);

        int bg = resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainer);
        int secondary = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        int maxShown = Math.min(total, 12);
        for (int i = 0; i < maxShown; i++) {
            WindowsOperationClient.DriverDeviceInfo dev = rich.devices.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundedFill(bg, 10));
            card.setPadding(dp(12), dp(8), dp(12), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            card.setLayoutParams(lp);

            TextView tvDesc = new TextView(this);
            tvDesc.setText(dev.description.isEmpty() ? dev.hardwareId : dev.description);
            tvDesc.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            tvDesc.setTypeface(null, Typeface.BOLD);
            tvDesc.setTextIsSelectable(true);
            card.addView(tvDesc);

            StringBuilder meta = new StringBuilder();
            if (!dev.hardwareId.isEmpty()) meta.append(dev.hardwareId);
            if (!dev.serviceName.isEmpty()) {
                if (meta.length() > 0) meta.append(" \u00b7 ");
                meta.append(dev.serviceName);
            }
            if (!dev.compatibleIds.isEmpty()) {
                if (meta.length() > 0) meta.append("\n");
                meta.append(String.join(", ", dev.compatibleIds));
            }
            if (meta.length() > 0) {
                TextView tvMeta = new TextView(this);
                tvMeta.setText(meta.toString());
                tvMeta.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                tvMeta.setTypeface(Typeface.MONOSPACE);
                tvMeta.setTextColor(secondary);
                tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                tvMeta.setTextIsSelectable(true);
                tvMeta.setPadding(0, dp(2), 0, 0);
                card.addView(tvMeta);
            }
            boxDriverDetailRows.addView(card);
        }
        if (total > maxShown) {
            TextView more = new TextView(this);
            more.setText(getString(R.string.windows_driver_devices_more, total - maxShown));
            more.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            more.setTextColor(secondary);
            more.setPadding(dp(4), dp(2), 0, dp(4));
            boxDriverDetailRows.addView(more);
        }
    }

    private void fetchDriverDetailAsync(
        @NonNull String diskId,
        @NonNull String publishedName,
        @NonNull String cacheKey
    ) {
        final int seq = driverDetailSeq.incrementAndGet();
        runOnPool(() -> {
            try {
                WindowsOperationClient.Task task = client.start(
                    WindowsOperationClient.driverInfoOp(diskId, publishedName)
                );
                WindowsOperationClient.Status status = client.await(task, null);
                WindowsOperationClient.DriverDetail detail = status.succeeded() ? status.driverDetail() : null;
                if (detail == null) return;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    driverDetailCache.put(cacheKey, detail);
                    String curKey = selectedDriverDetail == null ? "" :
                        (!selectedDriverDetail.publishedName.isEmpty()
                            ? selectedDriverDetail.publishedName
                            : selectedDriverDetail.originalFileName);
                    if (driverDetailSeq.get() == seq && publishedName.equals(curKey)) {
                        renderDriverDetail();
                    }
                });
            } catch (Exception e) {
                Log.w(TAG, fmt("Failed to fetch driver-info for %s", publishedName), e);
            }
        });
    }

    private void addDetailRow(int labelRes, @NonNull String value) {
        int dividerColor = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, dp(8));

        TextView tvLabel = new TextView(this);
        tvLabel.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 32f));
        tvLabel.setText(labelRes);
        tvLabel.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);

        TextView tvValue = new TextView(this);
        tvValue.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 68f));
        tvValue.setText(value);
        tvValue.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        tvValue.setTextIsSelectable(true);
        tvValue.setPadding(dp(10), 0, 0, 0);

        row.addView(tvLabel);
        row.addView(tvValue);
        boxDriverDetailRows.addView(row);

        View div = new View(this);
        div.setLayoutParams(new LinearLayout.LayoutParams(MATCH_PARENT, 1));
        div.setBackgroundColor(dividerColor);
        boxDriverDetailRows.addView(div);
    }

    private void updateDriverButtons() {
        boolean enabled = toolAvailable && !busy;
        btnDriverRemove.setEnabled(enabled && !selectedOemDrivers.isEmpty());
        if (btnDriverInstallBuiltin != null && builtinDriversInfo != null && !builtinDriversInfo.available) {
            btnDriverInstallBuiltin.setEnabled(false);
        }
        if (selectedOemDrivers.isEmpty()) {
            btnDriverRemove.setText(R.string.windows_driver_remove_selected);
        } else {
            btnDriverRemove.setText(getString(R.string.windows_driver_remove_count, selectedOemDrivers.size()));
        }
    }

    private void onToggleSelectAllDrivers() {
        if (currentInspection == null) return;
        List<String> allOem = new ArrayList<>();
        for (WindowsOperationClient.DriverInfo d : currentInspection.drivers) {
            if (!d.inbox && !d.publishedName.isEmpty()) {
                allOem.add(d.publishedName);
            }
        }
        if (allOem.isEmpty()) {
            toast(getString(R.string.windows_driver_no_removable));
            return;
        }
        if (selectedOemDrivers.size() >= allOem.size()) {
            selectedOemDrivers.clear();
        } else {
            selectedOemDrivers.addAll(allOem);
        }
        renderDriversTab();
    }

    private void onRemoveSelectedDrivers() {
        if (!requireDiskSelected() || selectedOemDrivers.isEmpty()) return;
        List<String> targets = new ArrayList<>(selectedOemDrivers);
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_driver_remove_selected)
            .setMessage(getString(R.string.windows_driver_remove_confirm, targets.size(), String.join(", ", targets)))
            .setPositiveButton(R.string.windows_driver_remove_selected, (d, w) -> {
                try {
                    runOperation(WindowsOperationClient.removeDriverOp(selectedDiskId, targets), s -> {
                        selectedOemDrivers.clear();
                        toast(getString(R.string.windows_tools_done));
                        onInspectDisk();
                    });
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void showAddDriverDialog() {
        if (!requireDiskSelected()) return;
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_windows_add_driver, null);
        TextInputRowWidget inputPath = dialogView.findViewById(R.id.input_dialog_driver_path);
        SwitchRowWidget swRecurse = dialogView.findViewById(R.id.sw_dialog_driver_recurse);
        SwitchRowWidget swStageOnly = dialogView.findViewById(R.id.sw_dialog_driver_stage_only);
        activeDialogDriverPathInput = inputPath;
        inputPath.setIconButtonOnClickListener(this::chooseDriverSourceKind);

        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_tools_add_driver)
            .setView(dialogView)
            .setPositiveButton(R.string.windows_tools_add_driver, (d, w) -> {
                String path = trimText(inputPath);
                activeDialogDriverPathInput = null;
                if (!path.startsWith("/")) {
                    toast(getString(R.string.windows_tools_invalid_path));
                    return;
                }
                try {
                    runOperation(
                        WindowsOperationClient.addDriverOp(
                            selectedDiskId, path, swRecurse.isChecked(), swStageOnly.isChecked()
                        ),
                        s -> {
                            toast(getString(R.string.windows_tools_done));
                            onInspectDisk();
                        }
                    );
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, (d, w) -> activeDialogDriverPathInput = null)
            .setOnDismissListener(d -> activeDialogDriverPathInput = null)
            .show();
    }

    // ==================== Tab 3: Optional Capabilities (Dism++) ====================

    private void onLoadCapabilities() {
        if (!requireDiskSelected()) return;
        try {
            runOperation(WindowsOperationClient.listCapabilitiesOp(selectedDiskId), status -> {
                capabilities.clear();
                capabilities.addAll(status.capabilities());
                capabilitiesLoaded = true;
                renderCapabilitiesTab();
            });
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void renderCapabilitiesTab() {
        boxCapabilities.removeAllViews();
        if (!capabilitiesLoaded) {
            tvCapSummary.setText("");
            tvCapEmpty.setText(R.string.windows_cap_empty_hint);
            cardCapEmpty.setVisibility(VISIBLE);
            return;
        }
        List<WindowsOperationClient.CapabilityInfo> visible = new ArrayList<>();
        int installedCount = 0;
        for (WindowsOperationClient.CapabilityInfo cap : capabilities) {
            if (cap.installed()) installedCount++;
            if (showAllCapabilities || cap.installed()) {
                visible.add(cap);
            }
        }
        tvCapSummary.setText(getString(R.string.windows_cap_summary_fmt, installedCount, capabilities.size()));
        if (visible.isEmpty()) {
            tvCapEmpty.setText(R.string.windows_tools_empty_result);
            cardCapEmpty.setVisibility(VISIBLE);
            return;
        }
        cardCapEmpty.setVisibility(GONE);

        int surface = resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainerLow);
        int outline = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
        int subColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);

        List<View> cards = new ArrayList<>(visible.size());
        for (WindowsOperationClient.CapabilityInfo cap : visible) {
            String stateLabel = WindowsLocaleHelper.formatCbsState(this, cap.state);
            MaterialCardView card = new MaterialCardView(this);
            card.setRadius(dp(14));
            card.setCardElevation(0);
            card.setStrokeWidth(dp(1));
            card.setStrokeColor(outline);
            card.setCardBackgroundColor(surface);
            card.setClickable(true);
            card.setFocusable(true);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(10), dp(14), dp(10));

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(0, 0, dp(12), 0);
            texts.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

            TextView tvTitle = new TextView(this);
            tvTitle.setText(friendlyCapabilityName(cap.name));
            tvTitle.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            tvTitle.setTypeface(null, Typeface.BOLD);
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(tvTitle);

            TextView tvSub = new TextView(this);
            tvSub.setText(cap.name);
            tvSub.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            tvSub.setTextColor(subColor);
            tvSub.setMaxLines(1);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(tvSub);

            row.addView(texts);

            Chip chip = new Chip(this);
            chip.setText(stateLabel);
            chip.setClickable(false);
            chip.setCheckable(false);
            chip.setEnsureMinTouchTargetSize(false);
            row.addView(chip);

            card.addView(row);
            card.setOnClickListener(v -> onShowCapabilityInfo(cap));
            cards.add(card);
        }
        WindowsDetailDialog.populateTwoColumnGrid(this, boxCapabilities, cards, 8);
    }

    private void onShowCapabilityInfo(@NonNull WindowsOperationClient.CapabilityInfo cap) {
        if (!requireDiskSelected()) return;
        try {
            runOperation(WindowsOperationClient.capabilityInfoOp(selectedDiskId, cap.name, null), status -> {
                JSONObject p = status.payload();
                String title = friendlyCapabilityName(cap.name);
                List<WindowsDetailDialog.Field> fields = new ArrayList<>();
                String rawState = p == null ? cap.state : p.optString("state", cap.state);
                if (p != null) {
                    String dn = p.optString("display_name", "");
                    if (!dn.isEmpty()) title = dn;
                    fields.add(new WindowsDetailDialog.Field(
                        getString(R.string.windows_fp_field_name), p.optString("capability", cap.name)));
                    fields.add(new WindowsDetailDialog.Field(
                        getString(R.string.windows_fp_field_state),
                        WindowsLocaleHelper.formatCbsState(this, rawState)));
                    fields.add(new WindowsDetailDialog.Field(
                        getString(R.string.windows_fp_field_description), p.optString("description", "")));
                    fields.add(new WindowsDetailDialog.Field(
                        getString(R.string.windows_cap_download_size), p.optString("download_size_text", "")));
                    fields.add(new WindowsDetailDialog.Field(
                        getString(R.string.windows_cap_install_size), p.optString("install_size_text", "")));
                } else {
                    fields.add(new WindowsDetailDialog.Field(getString(R.string.windows_fp_field_name), cap.name));
                    fields.add(new WindowsDetailDialog.Field(
                        getString(R.string.windows_fp_field_state),
                        WindowsLocaleHelper.formatCbsState(this, rawState)));
                }
                List<WindowsDetailDialog.Action> actions = new ArrayList<>();
                if (cap.installed()) {
                    actions.add(new WindowsDetailDialog.Action(
                        getString(R.string.windows_cap_uninstall), true,
                        () -> onRemoveCapability(cap)));
                } else {
                    actions.add(new WindowsDetailDialog.Action(
                        getString(R.string.windows_cap_add), true,
                        () -> onAddCapability(cap.name)));
                }
                WindowsDetailDialog.show(this, title, null, fields, actions);
            });
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void onAddCapability(@Nullable String prefillName) {
        if (!requireDiskSelected()) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));

        TextInputRowWidget inputName = new TextInputRowWidget(this);
        inputName.setHint(getString(R.string.windows_cap_add_name_hint));
        if (prefillName != null && !prefillName.isEmpty()) {
            inputName.setText(prefillName);
        }
        box.addView(inputName);

        TextInputRowWidget inputSource = new TextInputRowWidget(this);
        inputSource.setHint(getString(R.string.windows_cap_add_source_hint));
        box.addView(inputSource);

        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_cap_add)
            .setView(box)
            .setNeutralButton(R.string.windows_tools_pick_folder, (d, w) -> pickHostFolder(folder -> {
                String name = trimText(inputName);
                if (name.isEmpty()) {
                    toast(getString(R.string.windows_tools_invalid_params));
                    return;
                }
                submitAddCapability(name, folder);
            }))
            .setPositiveButton(R.string.windows_cap_add, (d, w) -> {
                String name = trimText(inputName);
                String src = trimText(inputSource);
                if (name.isEmpty() || !src.startsWith("/")) {
                    toast(getString(R.string.windows_tools_invalid_params));
                    return;
                }
                submitAddCapability(name, src);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void submitAddCapability(@NonNull String name, @NonNull String sourceDir) {
        try {
            runOperation(WindowsOperationClient.addCapabilityOp(selectedDiskId, name, sourceDir), s -> {
                toast(getString(R.string.windows_tools_done));
                onLoadCapabilities();
            });
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void onVerifyDisk() {
        if (!requireDiskSelected()) return;
        String[] choices = {
            getString(R.string.windows_verify_mode_full),
            getString(R.string.windows_verify_mode_data_only),
        };
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_verify_disk)
            .setItems(choices, (d, which) -> {
                boolean dataOnly = which == 1;
                try {
                    runOperation(WindowsOperationClient.verifyDiskOp(selectedDiskId, dataOnly), status -> {
                        JSONObject p = status.payload();
                        if (p == null) {
                            tvVerifyResult.setText(R.string.windows_verify_ok);
                        } else {
                            StringBuilder sb = new StringBuilder();
                            sb.append("GPT: ").append(p.optString("gpt", "OK"));
                            sb.append(" \u00b7 NTFS: ").append(String.format(
                                Locale.ROOT, "%.1f GiB", p.optLong("ntfs_bytes", 0L) / (1024.0 * 1024.0 * 1024.0)));
                            if (p.optBoolean("boot_files_verified", false)) {
                                sb.append(" \u00b7 EFI/BCD: ").append(p.optString("arch", "OK"));
                                JSONObject bcd = p.optJSONObject("bcd");
                                if (bcd != null) {
                                    sb.append(" (").append(bcd.optString("loader_description", "")).append(')');
                                }
                            } else {
                                sb.append(" \u00b7 ").append(getString(R.string.windows_create_data_only));
                            }
                            tvVerifyResult.setText(sb.toString());
                        }
                        tvVerifyResult.setVisibility(VISIBLE);
                        toast(getString(R.string.windows_verify_ok));
                    });
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void showInstallBuiltinDriversDialog() {
        if (!requireDiskSelected()) return;
        if (builtinDriversInfo == null || !builtinDriversInfo.available || builtinDriversInfo.drivers.isEmpty()) {
            toast(getString(R.string.windows_create_builtin_drivers_unavailable));
            return;
        }
        WindowsOperationClient.BuiltinDriversInfo info = builtinDriversInfo;
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(8));

        TextView tvDesc = new TextView(this);
        tvDesc.setText(getString(
            R.string.windows_driver_install_builtin_desc,
            info.arch.toUpperCase(Locale.ROOT)
        ));
        tvDesc.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        tvDesc.setPadding(0, 0, 0, dp(8));
        content.addView(tvDesc);

        com.google.android.material.checkbox.MaterialCheckBox cbCert =
            new com.google.android.material.checkbox.MaterialCheckBox(this);
        cbCert.setText(R.string.windows_driver_install_builtin_cert);
        cbCert.setChecked(info.hasCert);
        cbCert.setVisibility(info.hasCert ? VISIBLE : GONE);
        content.addView(cbCert);

        com.google.android.material.checkbox.MaterialCheckBox cbTestSigning =
            new com.google.android.material.checkbox.MaterialCheckBox(this);
        cbTestSigning.setText(R.string.windows_driver_install_builtin_testsigning);
        cbTestSigning.setChecked(info.testSigning);
        content.addView(cbTestSigning);

        com.google.android.material.checkbox.MaterialCheckBox cbRootDevices =
            new com.google.android.material.checkbox.MaterialCheckBox(this);
        cbRootDevices.setText(R.string.windows_driver_install_builtin_root_devices);
        cbRootDevices.setChecked(true);
        content.addView(cbRootDevices);

        View divider = new View(this);
        divider.setBackgroundColor(resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(MATCH_PARENT, dp(1));
        divLp.topMargin = dp(8);
        divLp.bottomMargin = dp(8);
        content.addView(divider, divLp);

        List<com.google.android.material.checkbox.MaterialCheckBox> driverBoxes = new ArrayList<>();
        for (WindowsOperationClient.BuiltinDriverEntry entry : info.drivers) {
            com.google.android.material.checkbox.MaterialCheckBox cb =
                new com.google.android.material.checkbox.MaterialCheckBox(this);
            String label = entry.inf.isEmpty() ? entry.name : fmt("%s (%s)", entry.name, entry.inf);
            if (!entry.rootDevice.isEmpty()) {
                label = fmt("%s \u00b7 %s", label, entry.rootDevice);
            }
            cb.setText(label);
            cb.setChecked(true);
            content.addView(cb);
            driverBoxes.add(cb);
        }
        scroll.addView(content);

        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_driver_install_builtin_title)
            .setView(scroll)
            .setPositiveButton(R.string.windows_driver_install_builtin, (d, w) -> {
                List<String> chosen = new ArrayList<>();
                for (int i = 0; i < info.drivers.size(); i++) {
                    if (driverBoxes.get(i).isChecked()) {
                        chosen.add(info.drivers.get(i).id);
                    }
                }
                if (chosen.isEmpty()) {
                    toast(getString(R.string.windows_driver_install_builtin_select_none));
                    return;
                }
                List<String> subset = chosen.size() == info.drivers.size() ? null : chosen;
                try {
                    JSONObject op = WindowsOperationClient.installBuiltinDriversOp(
                        selectedDiskId,
                        subset,
                        info.hasCert && cbCert.isChecked(),
                        cbTestSigning.isChecked(),
                        cbRootDevices.isChecked(),
                        info.realTimeIsUniversal
                    );
                    runOperation(op, status -> {
                        JSONObject p = status.payload();
                        int count = p == null ? chosen.size() : p.optInt("installedCount", chosen.size());
                        toast(getString(R.string.windows_driver_install_builtin_done, count));
                        onInspectDisk();
                    });
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onExportDrivers() {
        if (!requireDiskSelected()) return;
        TextInputRowWidget input = new TextInputRowWidget(this);
        input.setHint(getString(R.string.windows_driver_export_dir_hint));
        input.setText(fmt("/sdcard/Download/DroidVM-Drivers-%d", System.currentTimeMillis() / 1000L));
        input.setPadding(dp(16), dp(8), dp(16), dp(8));
        List<String> names = selectedOemDrivers.isEmpty() ? null : new ArrayList<>(selectedOemDrivers);
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_driver_export)
            .setMessage(names == null
                ? getString(R.string.windows_driver_export_all_hint)
                : getString(R.string.windows_driver_export_selected_hint, names.size()))
            .setView(input)
            .setNeutralButton(R.string.windows_tools_pick_folder, (d, w) -> pickHostFolder(folder ->
                submitExportDrivers(folder, names)))
            .setPositiveButton(R.string.windows_driver_export, (d, w) -> {
                String dir = trimText(input);
                if (!dir.startsWith("/")) {
                    toast(getString(R.string.windows_tools_invalid_path));
                    return;
                }
                submitExportDrivers(dir, names);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void submitExportDrivers(@NonNull String dir, @Nullable List<String> names) {
        try {
            runOperation(WindowsOperationClient.exportDriverOp(selectedDiskId, dir, names), status -> {
                JSONObject p = status.payload();
                int count = p == null ? 0 : p.optInt("count", 0);
                toast(getString(R.string.windows_driver_export_done, count, dir));
            });
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void onAddRootDevice() {
        if (!requireDiskSelected()) return;
        TextInputRowWidget input = new TextInputRowWidget(this);
        input.setHint(getString(R.string.windows_driver_root_hwid_hint));
        input.setText("ROOT\\");
        input.setPadding(dp(16), dp(8), dp(16), dp(8));
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_driver_add_root_device)
            .setView(input)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                String hwid = trimText(input);
                if (hwid.length() < 6) {
                    toast(getString(R.string.windows_tools_invalid_params));
                    return;
                }
                try {
                    runOperation(WindowsOperationClient.addRootDeviceOp(selectedDiskId, hwid), status -> {
                        JSONObject p = status.payload();
                        String inst = p == null ? hwid : p.optString("instance_id", hwid);
                        toast(getString(R.string.windows_driver_root_added, inst));
                    });
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    @NonNull
    private static String friendlyCapabilityName(@NonNull String raw) {
        int idx = raw.indexOf("~~~~");
        return idx > 0 ? raw.substring(0, idx) : raw;
    }

    private void onRemoveCapability(@NonNull WindowsOperationClient.CapabilityInfo cap) {
        if (!requireDiskSelected()) return;
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_cap_uninstall)
            .setMessage(getString(R.string.windows_cap_uninstall_confirm, cap.name))
            .setPositiveButton(R.string.windows_cap_uninstall, (d, w) -> {
                try {
                    runOperation(WindowsOperationClient.removeCapabilityOp(selectedDiskId, cap.name), s -> {
                        toast(getString(R.string.windows_tools_done));
                        onLoadCapabilities();
                    });
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    // ==================== Tab 4: Certificates & Setup ====================

    private void onAddCert() {
        if (!requireDiskSelected()) return;
        String path = trimText(inputCertPath);
        if (!path.startsWith("/")) {
            toast(getString(R.string.windows_tools_invalid_path));
            return;
        }
        try {
            runOperation(
                WindowsOperationClient.addCertificateOp(selectedDiskId, path, certStore),
                status -> toast(getString(R.string.windows_tools_done))
            );
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void onSetUnattend() {
        if (!requireDiskSelected()) return;
        String path = trimText(inputUnattendPath);
        if (!path.startsWith("/")) {
            toast(getString(R.string.windows_tools_invalid_path));
            return;
        }
        try {
            runOperation(
                WindowsOperationClient.setUnattendOp(selectedDiskId, path),
                status -> toast(getString(R.string.windows_tools_done))
            );
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void onApplyUnattend() {
        if (!requireDiskSelected()) return;
        String path = trimText(inputUnattendPath);
        if (!path.startsWith("/")) {
            toast(getString(R.string.windows_tools_invalid_path));
            return;
        }
        try {
            runOperation(
                WindowsOperationClient.applyUnattendOp(selectedDiskId, path),
                status -> {
                    JSONObject p = status.payload();
                    int applied = p == null ? 0 : p.optInt("settings", 0);
                    toast(getString(R.string.windows_tools_apply_unattend_done, applied));
                }
            );
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void onLoadAssociations() {
        if (!requireDiskSelected()) return;
        try {
            runOperation(WindowsOperationClient.getDefaultAssociationsOp(selectedDiskId), status -> {
                boxAssocList.removeAllViews();
                JSONObject p = status.payload();
                if (p == null) {
                    tvAssocSummary.setText(R.string.windows_tools_empty_result);
                    return;
                }
                org.json.JSONArray arr = p.optJSONArray("associations");
                int count = arr == null ? 0 : arr.length();
                tvAssocSummary.setText(getString(
                    R.string.windows_assoc_summary,
                    count, p.optLong("bytes", 0L)));
                if (arr != null) {
                    int maxShow = Math.min(count, 40);
                    int subColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
                    for (int i = 0; i < maxShow; i++) {
                        JSONObject item = arr.optJSONObject(i);
                        if (item == null) continue;
                        TextView tv = new TextView(this);
                        tv.setText(fmt("%s \u2192 %s (%s)",
                            item.optString("Identifier", ""),
                            item.optString("ProgId", ""),
                            item.optString("ApplicationName", "")));
                        tv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                        tv.setTextColor(subColor);
                        tv.setPadding(0, dp(2), 0, dp(2));
                        boxAssocList.addView(tv);
                    }
                }
            });
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void onImportAssociations() {
        if (!requireDiskSelected()) return;
        pickHostFile(file -> {
            try {
                runOperation(WindowsOperationClient.importDefaultAssociationsOp(selectedDiskId, file), s -> {
                    toast(getString(R.string.windows_tools_done));
                    onLoadAssociations();
                });
            } catch (Exception e) {
                toast(e.getMessage());
            }
        });
    }

    private void onRemoveAssociations() {
        if (!requireDiskSelected()) return;
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_assoc_remove)
            .setMessage(R.string.windows_assoc_remove_confirm)
            .setPositiveButton(R.string.windows_assoc_remove, (d, w) -> {
                try {
                    runOperation(WindowsOperationClient.removeDefaultAssociationsOp(selectedDiskId), s -> {
                        boxAssocList.removeAllViews();
                        tvAssocSummary.setText(R.string.windows_assoc_idle);
                        toast(getString(R.string.windows_tools_done));
                    });
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onResetSpecialize() {
        if (!requireDiskSelected()) return;
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_tools_reset_specialize)
            .setMessage(R.string.windows_tools_reset_specialize_confirm)
            .setPositiveButton(R.string.windows_tools_reset_specialize, (d, w) -> {
                try {
                    runOperation(
                        WindowsOperationClient.resetSpecializeOp(selectedDiskId),
                        status -> toast(getString(R.string.windows_tools_done))
                    );
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    // ==================== Tab 3: Microsoft Update Catalog (WUC) ====================

    private void onWucSearchSystemUpdates() {
        if (currentInspection == null) {
            if (!requireDiskSelected()) return;
            toast(getString(R.string.windows_service_not_inspected));
            return;
        }
        String osName = WindowsLocaleHelper.inferWindowsMarketingOs(
            currentInspection.productName, currentInspection.version);
        String dispVer = currentInspection.displayVersion.trim();
        String arch = currentInspection.architecture.trim().toLowerCase(Locale.ROOT);
        if (arch.isEmpty()) arch = "arm64";
        String archQuery = "amd64".equals(arch) || "x64".equals(arch) ? "x64-based Systems" : "arm64-based Systems";
        String archLabel = "amd64".equals(arch) || "x64".equals(arch) ? "x64" : "ARM64";
        String query;
        if (!dispVer.isEmpty()) {
            query = fmt("%s Version %s for %s", osName, dispVer, archQuery);
        } else {
            int build = WindowsLocaleHelper.parseWindowsBuildNumber(currentInspection.version);
            query = build > 0 ? fmt("%s %d %s", osName, build, archLabel) : fmt("%s for %s", osName, archQuery);
        }
        inputWucQuery.setText(query);
        if (tvWucSystemHint != null) {
            StringBuilder osSummary = new StringBuilder(osName);
            if (!dispVer.isEmpty()) osSummary.append(' ').append(dispVer);
            osSummary.append(" \u00b7 ").append(archLabel);
            if (!currentInspection.version.isEmpty()) {
                osSummary.append(" (").append(currentInspection.version).append(')');
            }
            tvWucSystemHint.setText(getString(R.string.windows_wuc_system_matched, osSummary.toString()));
            tvWucSystemHint.setVisibility(VISIBLE);
        }
        onWucSearch(1);
    }

    private void onWucSearch(int page) {
        String query = trimText(inputWucQuery);
        if (query.isEmpty()) {
            query = lastWucQuery;
        }
        if (query.isEmpty()) {
            toast(getString(R.string.windows_tools_invalid_params));
            return;
        }
        lastWucQuery = query;
        currentWucPage = Math.max(1, page);
        try {
            runOperation(WindowsOperationClient.catalogSearchOp(query, currentWucPage), status -> {
                currentWucSearch = status.catalogSearch();
                renderWucTab();
            });
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private static boolean isWucDriverUpdate(@NonNull WindowsOperationClient.CatalogUpdate u) {
        return u.classification.toLowerCase(Locale.ROOT).contains("driver");
    }

    private boolean isNewerThanCurrentDisk(@NonNull WindowsOperationClient.CatalogUpdate u) {
        if (currentInspection == null) return false;
        int curBuild = WindowsLocaleHelper.parseWindowsBuildNumber(currentInspection.version);
        int curUbr = WindowsLocaleHelper.parseWindowsUbr(currentInspection.version);
        if (curBuild <= 0) return false;
        String needle = fmt("(%d.", curBuild);
        int idx = u.title.indexOf(needle);
        if (idx < 0) return false;
        int start = idx + needle.length();
        int end = u.title.indexOf(')', start);
        if (end <= start) return false;
        try {
            int updUbr = Integer.parseInt(u.title.substring(start, end).trim());
            return updUbr > curUbr;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private void renderWucTab() {
        boxWucResults.removeAllViews();
        if (currentWucSearch == null || currentWucSearch.updates.isEmpty()) {
            tvWucPage.setVisibility(GONE);
            btnWucPrev.setVisibility(GONE);
            btnWucNext.setVisibility(GONE);
            cardWucEmpty.setVisibility(VISIBLE);
            tvWucEmpty.setText(currentWucSearch == null
                ? R.string.windows_wuc_empty_hint
                : R.string.windows_tools_empty_result);
            boxWucResults.setVisibility(GONE);
            return;
        }
        cardWucEmpty.setVisibility(GONE);
        boxWucResults.setVisibility(VISIBLE);
        tvWucPage.setText(getString(
            R.string.windows_wuc_page_fmt,
            Math.max(1, currentWucSearch.page),
            Math.max(1, currentWucSearch.pages),
            currentWucSearch.total
        ));
        tvWucPage.setVisibility(VISIBLE);
        btnWucPrev.setVisibility(currentWucSearch.pages > 1 ? VISIBLE : GONE);
        btnWucNext.setVisibility(currentWucSearch.pages > 1 ? VISIBLE : GONE);
        btnWucPrev.setEnabled(toolAvailable && !busy && currentWucSearch.page > 1);
        btnWucNext.setEnabled(toolAvailable && !busy && currentWucSearch.page < currentWucSearch.pages);

        int surfaceLow = resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainerLow);
        int outlineColor = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
        int secondaryColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);

        List<View> cards = new ArrayList<>(currentWucSearch.updates.size());
        for (WindowsOperationClient.CatalogUpdate u : currentWucSearch.updates) {
            MaterialCardView card = new MaterialCardView(this);
            card.setRadius(dp(14));
            card.setCardElevation(0);
            card.setStrokeWidth(dp(1));
            card.setStrokeColor(outlineColor);
            card.setCardBackgroundColor(surfaceLow);
            card.setClickable(true);
            card.setFocusable(true);

            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            inner.setPadding(dp(14), dp(12), dp(14), dp(12));

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvTitle = new TextView(this);
            tvTitle.setText(u.title);
            tvTitle.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            tvTitle.setTypeface(null, Typeface.BOLD);
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
            titleLp.setMarginEnd(dp(10));
            top.addView(tvTitle, titleLp);

            Chip badge = new Chip(this);
            if (isNewerThanCurrentDisk(u)) {
                badge.setText(R.string.windows_wuc_badge_available);
            } else {
                String cls = WindowsLocaleHelper.formatWucClassification(this, u.classification);
                badge.setText(cls.isEmpty() ? getString(R.string.windows_wuc_class_updates) : cls);
            }
            badge.setClickable(false);
            badge.setCheckable(false);
            badge.setEnsureMinTouchTargetSize(false);
            top.addView(badge);
            inner.addView(top);

            List<String> meta = new ArrayList<>();
            if (!u.products.isEmpty()) meta.add(u.products);
            if (!u.version.isEmpty() && !"n/a".equalsIgnoreCase(u.version.trim())) {
                meta.add(fmt("v%s", u.version.trim()));
            }
            if (!u.lastUpdated.isEmpty()) meta.add(u.lastUpdated);
            if (!u.sizeText.isEmpty()) meta.add(u.sizeText);
            if (!meta.isEmpty()) {
                TextView tvMeta = new TextView(this);
                tvMeta.setText(String.join(" \u00b7 ", meta));
                tvMeta.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                tvMeta.setTextColor(secondaryColor);
                tvMeta.setMaxLines(2);
                tvMeta.setEllipsize(TextUtils.TruncateAt.END);
                tvMeta.setPadding(0, dp(4), 0, 0);
                inner.addView(tvMeta);
            }

            card.addView(inner);
            card.setOnClickListener(v -> onWucItemClicked(u));
            cards.add(card);
        }
        WindowsDetailDialog.populateTwoColumnGrid(this, boxWucResults, cards, 8);
    }

    private void onWucItemClicked(@NonNull WindowsOperationClient.CatalogUpdate u) {
        try {
            runOperation(WindowsOperationClient.catalogFilesOp(u.updateId), status -> {
                WindowsOperationClient.CatalogFiles cf = status.catalogFiles();
                showWucDetailDialog(u, cf);
            });
        } catch (Exception e) {
            showWucDetailDialog(u, null);
        }
    }

    private void showWucDetailDialog(
        @NonNull WindowsOperationClient.CatalogUpdate u,
        @Nullable WindowsOperationClient.CatalogFiles cf
    ) {
        List<WindowsDetailDialog.Field> fields = new ArrayList<>();
        fields.add(new WindowsDetailDialog.Field(getString(R.string.windows_wuc_field_id), u.updateId));
        if (!u.products.isEmpty()) {
            fields.add(new WindowsDetailDialog.Field(getString(R.string.windows_wuc_field_products), u.products));
        }
        if (!u.classification.isEmpty()) {
            fields.add(new WindowsDetailDialog.Field(
                getString(R.string.windows_wuc_field_classification),
                WindowsLocaleHelper.formatWucClassification(this, u.classification)));
        }
        if (!u.version.isEmpty() && !"n/a".equalsIgnoreCase(u.version.trim())) {
            fields.add(new WindowsDetailDialog.Field(getString(R.string.windows_appx_field_version), u.version));
        }
        if (!u.lastUpdated.isEmpty()) {
            fields.add(new WindowsDetailDialog.Field(getString(R.string.windows_wuc_field_updated), u.lastUpdated));
        }
        if (!u.sizeText.isEmpty()) {
            fields.add(new WindowsDetailDialog.Field(getString(R.string.windows_wuc_field_size), u.sizeText));
        }
        if (cf != null && !cf.files.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (WindowsOperationClient.CatalogFile f : cf.files) {
                if (sb.length() > 0) sb.append("\n\n");
                sb.append(f.name);
                if (!f.sha256.isEmpty()) sb.append("\nSHA-256: ").append(f.sha256);
                else if (!f.sha1.isEmpty()) sb.append("\nSHA-1: ").append(f.sha1);
            }
            fields.add(new WindowsDetailDialog.Field(getString(R.string.windows_wuc_field_files), sb.toString()));
        }

        List<WindowsDetailDialog.Action> actions = new ArrayList<>();
        if (isWucDriverUpdate(u)) {
            actions.add(new WindowsDetailDialog.Action(
                getString(R.string.windows_wuc_install_driver), true,
                () -> onWucInstallDriver(u)));
            actions.add(new WindowsDetailDialog.Action(
                getString(R.string.windows_wuc_download_only), false,
                () -> onWucDownloadOnly(u)));
        } else if (isWucInstallablePackage(u, cf)) {
            boolean isX64 = currentInspection != null
                && ("amd64".equalsIgnoreCase(currentInspection.architecture)
                    || "x64".equalsIgnoreCase(currentInspection.architecture));
            actions.add(new WindowsDetailDialog.Action(
                getString(isX64 ? R.string.windows_wuc_install_update_exp : R.string.windows_wuc_install_update),
                true,
                () -> onWucInstallPackage(u)));
            actions.add(new WindowsDetailDialog.Action(
                getString(R.string.windows_wuc_download_only), false,
                () -> onWucDownloadOnly(u)));
        } else {
            actions.add(new WindowsDetailDialog.Action(
                getString(R.string.windows_wuc_download_update), true,
                () -> onWucDownloadOnly(u)));
        }
        WindowsDetailDialog.show(this, u.title, null, fields, actions);
    }

    private static boolean isWucInstallablePackage(
        @NonNull WindowsOperationClient.CatalogUpdate u,
        @Nullable WindowsOperationClient.CatalogFiles cf
    ) {
        String titleLower = u.title.toLowerCase(Locale.ROOT);
        String prodLower = u.products.toLowerCase(Locale.ROOT);
        if (titleLower.contains("dynamic update") || prodLower.contains("dynamic update")) {
            return false;
        }
        if (cf == null || cf.files.isEmpty()) return false;
        for (WindowsOperationClient.CatalogFile f : cf.files) {
            String n = f.name.toLowerCase(Locale.ROOT);
            if (n.endsWith(".msu") || n.endsWith(".cab") || n.endsWith(".esd")) {
                return true;
            }
        }
        return false;
    }

    private void onWucInstallPackage(@NonNull WindowsOperationClient.CatalogUpdate u) {
        if (!requireDiskSelected()) return;
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_wuc_install_update)
            .setMessage(getString(R.string.windows_wuc_install_update_confirm, u.title))
            .setPositiveButton(R.string.windows_wuc_install_update, (d, w) -> {
                try {
                    runOperation(
                        WindowsOperationClient.catalogInstallPackageOp(selectedDiskId, u.updateId),
                        status -> {
                            toast(getString(R.string.windows_tools_done));
                            onInspectDisk();
                        }
                    );
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onWucDownloadOnly(@NonNull WindowsOperationClient.CatalogUpdate u) {
        EditText input = new EditText(this);
        input.setHint(R.string.windows_wuc_download_dir_hint);
        input.setText(cn.classfun.droidvm.lib.utils.StringUtils.pathJoin(
            cn.classfun.droidvm.lib.utils.FileUtils.externalPath(),
            "DroidVM/wuc", u.updateId));
        FrameLayout container = new FrameLayout(this);
        container.setPadding(dp(20), dp(8), dp(20), 0);
        container.addView(input);

        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_wuc_download_only)
            .setView(container)
            .setPositiveButton(R.string.windows_wuc_download_only, (d, w) -> {
                String dir = input.getText().toString().trim();
                if (!dir.startsWith("/")) {
                    toast(getString(R.string.windows_tools_invalid_path));
                    return;
                }
                try {
                    runOperation(
                        WindowsOperationClient.catalogDownloadOp(u.updateId, dir, true),
                        status -> toast(getString(R.string.windows_wuc_download_done, dir))
                    );
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onWucInstallDriver(@NonNull WindowsOperationClient.CatalogUpdate u) {
        if (!requireDiskSelected()) return;
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.windows_wuc_install_driver)
            .setMessage(getString(R.string.windows_wuc_install_confirm, u.title))
            .setPositiveButton(R.string.windows_wuc_install_driver, (d, w) -> {
                try {
                    runOperation(
                        WindowsOperationClient.catalogInstallDriverOp(selectedDiskId, u.updateId, false),
                        status -> {
                            toast(getString(R.string.windows_tools_done));
                            onInspectDisk();
                        }
                    );
                } catch (Exception e) {
                    toast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    // ==================== Helpers ====================

    private boolean requireDiskSelected() {
        if (selectedDiskId == null || selectedDiskId.isEmpty()) {
            toast(getString(R.string.windows_tools_select_disk_hint));
            return false;
        }
        return true;
    }

    private GradientDrawable roundedFill(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }

    private int resolveAttrColor(int attrRes) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(attrRes, tv, true);
        return tv.data;
    }

    private int resolveSelectableBg() {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    private int resolveSelectableBorderlessBg() {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        return tv.resourceId;
    }

    private static String trimText(@NonNull TextInputRowWidget input) {
        String s = input.getText();
        return s == null ? "" : s.trim();
    }

    private void toast(@Nullable String msg) {
        if (msg == null || msg.isEmpty()) return;
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
