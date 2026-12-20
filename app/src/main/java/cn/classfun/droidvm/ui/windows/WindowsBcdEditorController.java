// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;
import cn.classfun.droidvm.ui.widgets.row.DropdownRowWidget;
import cn.classfun.droidvm.ui.widgets.row.SwitchRowWidget;
import cn.classfun.droidvm.ui.widgets.row.TextInputRowWidget;
import cn.classfun.droidvm.ui.widgets.row.TextRowWidget;

/**
 * Reusable BCD editor controller shared by {@link WindowsDiskServiceActivity} (BCD tab)
 * and {@link WindowsBcdEditorActivity} (standalone BCD file / disk editor).
 */
public final class WindowsBcdEditorController {
    private static final String[] SAFEBOOT_VALUES = {"", "Minimal", "Network", "DsRepair"};
    private static final String[] NX_VALUES = {"OptIn", "OptOut", "AlwaysOn", "AlwaysOff"};
    private static final String[] HYPERVISOR_VALUES = {"Auto", "Off"};
    private static final String[] BCD_DEBUG_TYPES = {"net", "serial", "usb", "1394", "local"};
    private static final String[] BCD_DEBUG_BAUDS = {"115200", "57600", "38400", "19200", "9600"};
    private static final String DEVICE_CUSTOM_VALUE = "__custom__";

    private static final class DeviceChoiceList {
        final String[] labels;
        final String[] values;

        DeviceChoiceList(String[] labels, String[] values) {
            this.labels = labels;
            this.values = values;
        }
    }

    public interface Host {
        @Nullable
        WindowsOperationClient.BcdTarget getBcdTarget();

        void runOperation(@NonNull JSONObject op, @NonNull Consumer<WindowsOperationClient.Status> onSuccess);

        void runOperations(@NonNull List<JSONObject> ops, @NonNull Runnable onAllDone);

        void onReloadRequested();

        void onBrowseDiskFile(boolean directoriesOnly, @Nullable String initialPath, @NonNull Consumer<String> onSelected);

        default void onPickHostFile(@NonNull Consumer<String> onSelected) {}

        default void onPickHostFolder(@NonNull Consumer<String> onSelected) {}

        void showToast(@Nullable String message);
    }

    private final Context context;
    private final Host host;

    private final LinearLayout barBcdHeader;
    private final View spacerBcdHeader;
    private final LinearLayout barBcdHeaderActions;
    private final MaterialButtonToggleGroup toggleBcdMode;
    private final MaterialSwitch swBcdReadableNames;
    private final MaterialButton btnBcdExport;
    private final MaterialButton btnBcdImport;
    private final MaterialButton btnBcdReload;
    private final View cardBcdEmpty;
    private final TextView tvBcdEmpty;
    private final View panelBcdSimple;
    private final LinearLayout panelBcdAdvanced;
    private final View cardBcdTree;
    private final View cardBcdElements;

    private final TextView tvBcdEntriesHint;
    private final RecyclerView rvBcdEntries;
    private final BcdEntryAdapter bcdEntryAdapter;
    private final ItemTouchHelper bcdEntryTouchHelper;
    private final LinearLayout barBcdEntryActions;
    private final LinearLayout rowBcdEntryActions1;
    private final LinearLayout rowBcdEntryActions2;
    private final MaterialButton btnBcdAddEntry;
    private final MaterialButton btnBcdSetDefault;
    private final MaterialButton btnBcdCopyEntry;
    private final MaterialButton btnBcdDeleteEntry;
    private final TextInputRowWidget inputBcdTimeout;
    private final DropdownRowWidget ddBcdMgrLocale;
    private final TextInputRowWidget inputBcdMgrLocaleCustom;
    private final SwitchRowWidget swBcdDisplayMenu;
    private final MaterialButton btnBcdSaveGlobal;

    private final TextRowWidget rowBcdGuid;
    private final TextInputRowWidget inputBcdDesc;
    private final DropdownRowWidget ddBcdDevice;
    private final TextInputRowWidget inputBcdDeviceCustom;
    private final TextInputRowWidget inputBcdPath;
    private final TextInputRowWidget inputBcdSysroot;
    private final DropdownRowWidget ddBcdLocale;
    private final TextInputRowWidget inputBcdLocaleCustom;
    private final DropdownRowWidget ddBcdSafeboot;
    private final DropdownRowWidget ddBcdNx;
    private final DropdownRowWidget ddBcdHypervisor;
    private final SwitchRowWidget swBcdDetecthal;
    private final SwitchRowWidget swBcdWinpe;
    private final SwitchRowWidget swBcdMetro;
    private final SwitchRowWidget swBcdTestsigning;
    private final SwitchRowWidget swBcdNointegrity;
    private final MaterialButton btnBcdSaveEntry;

    private final SwitchRowWidget swBcdDebug;
    private final SwitchRowWidget swBcdBootDebug;
    private final DropdownRowWidget ddBcdDebugType;
    private final View panelBcdDbgNet;
    private final View panelBcdDbgSerial;
    private final View panelBcdDbgUsb;
    private final View panelBcdDbg1394;
    private final TextInputRowWidget inputBcdDbgHostIp;
    private final TextInputRowWidget inputBcdDbgPort;
    private final TextInputRowWidget inputBcdDbgKey;
    private final TextInputRowWidget inputBcdDbgBusParams;
    private final SwitchRowWidget swBcdDbgDhcp;
    private final TextInputRowWidget inputBcdDbgCom;
    private final DropdownRowWidget ddBcdDbgBaud;
    private final TextInputRowWidget inputBcdDbgTargetName;
    private final TextInputRowWidget inputBcdDbgChannel;
    private final SwitchRowWidget swBcdDbgNoumex;
    private final MaterialButton btnBcdSaveDebug;

    private final LinearLayout boxBcdTree;
    private final TextView tvBcdAdvHeader;
    private final TextView tvBcdAdvGuid;
    private final LinearLayout boxBcdElements;
    private final MaterialButton btnBcdAdvAdd;

    private final List<MaterialButton> actionButtons;

    private List<WindowsOperationClient.BcdObject> bcdObjects = Collections.emptyList();
    @Nullable
    private WindowsOperationClient.PartitionTable partitionTable;
    private boolean allowDiskBrowse = false;
    private boolean bcdAdvancedMode = false;
    private boolean bcdReadableNames = true;
    private final List<WindowsOperationClient.BcdObject> osLoaderEntries = new ArrayList<>();
    private String currentDefaultGuid = "";
    private boolean dragReordered = false;
    @Nullable
    private WindowsOperationClient.BcdObject selectedSimpleBcd;
    @Nullable
    private WindowsOperationClient.BcdObject selectedAdvancedBcd;

    private String selectedSafeboot = "";
    private String selectedNx = "OptIn";
    private String selectedHypervisor = "Auto";
    private final WindowsLocaleHelper.ChoiceList bcdLocaleChoices;
    private String selectedBcdMgrLocale = "";
    private boolean bcdMgrLocaleCustom = false;
    private String selectedBcdLocale = "";
    private boolean bcdLocaleCustom = false;
    private DeviceChoiceList simpleDeviceChoices = new DeviceChoiceList(new String[0], new String[0]);
    private String selectedBcdDevice = "";
    private boolean bcdDeviceCustom = false;
    private String selectedBcdDebugType = "net";
    private String selectedBcdDebugBaud = "115200";

    public WindowsBcdEditorController(
        @NonNull Context context,
        @NonNull View root,
        @NonNull Host host
    ) {
        this.context = context;
        this.host = host;

        barBcdHeader = root.findViewById(R.id.bar_bcd_header);
        spacerBcdHeader = root.findViewById(R.id.spacer_bcd_header);
        barBcdHeaderActions = root.findViewById(R.id.bar_bcd_header_actions);
        toggleBcdMode = root.findViewById(R.id.toggle_bcd_mode);
        swBcdReadableNames = root.findViewById(R.id.sw_bcd_readable_names);
        btnBcdExport = root.findViewById(R.id.btn_bcd_export);
        btnBcdImport = root.findViewById(R.id.btn_bcd_import);
        btnBcdReload = root.findViewById(R.id.btn_bcd_reload);
        cardBcdEmpty = root.findViewById(R.id.card_bcd_empty);
        tvBcdEmpty = root.findViewById(R.id.tv_bcd_empty);
        panelBcdSimple = root.findViewById(R.id.panel_bcd_simple);
        panelBcdAdvanced = root.findViewById(R.id.panel_bcd_advanced);
        cardBcdTree = root.findViewById(R.id.card_bcd_tree);
        cardBcdElements = root.findViewById(R.id.card_bcd_elements);

        tvBcdEntriesHint = root.findViewById(R.id.tv_bcd_entries_hint);
        rvBcdEntries = root.findViewById(R.id.rv_bcd_entries);
        rvBcdEntries.setLayoutManager(new LinearLayoutManager(context));
        bcdEntryAdapter = new BcdEntryAdapter();
        rvBcdEntries.setAdapter(bcdEntryAdapter);
        bcdEntryTouchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0
        ) {
            @Override
            public boolean isLongPressDragEnabled() {
                return osLoaderEntries.size() > 1;
            }

            @Override
            public boolean onMove(
                @NonNull RecyclerView recyclerView,
                @NonNull RecyclerView.ViewHolder viewHolder,
                @NonNull RecyclerView.ViewHolder target
            ) {
                int from = viewHolder.getBindingAdapterPosition();
                int to = target.getBindingAdapterPosition();
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION
                    || from == to || from >= osLoaderEntries.size() || to >= osLoaderEntries.size()) {
                    return false;
                }
                Collections.swap(osLoaderEntries, from, to);
                bcdEntryAdapter.notifyItemMoved(from, to);
                dragReordered = true;
                return true;
            }

            @Override
            public void onSelectedChanged(@Nullable RecyclerView.ViewHolder viewHolder, int actionState) {
                super.onSelectedChanged(viewHolder, actionState);
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    dragReordered = false;
                    viewHolder.itemView.setElevation(dp(6));
                    viewHolder.itemView.setAlpha(0.95f);
                }
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                viewHolder.itemView.setElevation(0f);
                viewHolder.itemView.setAlpha(1f);
                if (dragReordered) {
                    dragReordered = false;
                    bcdEntryAdapter.notifyDataSetChanged();
                    persistCurrentEntryOrder();
                }
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }
        });
        bcdEntryTouchHelper.attachToRecyclerView(rvBcdEntries);
        barBcdEntryActions = root.findViewById(R.id.bar_bcd_entry_actions);
        rowBcdEntryActions1 = root.findViewById(R.id.row_bcd_entry_actions_1);
        rowBcdEntryActions2 = root.findViewById(R.id.row_bcd_entry_actions_2);
        btnBcdAddEntry = root.findViewById(R.id.btn_bcd_add_entry);
        btnBcdSetDefault = root.findViewById(R.id.btn_bcd_set_default);
        btnBcdCopyEntry = root.findViewById(R.id.btn_bcd_copy_entry);
        btnBcdDeleteEntry = root.findViewById(R.id.btn_bcd_delete_entry);
        inputBcdTimeout = root.findViewById(R.id.input_bcd_timeout);
        ddBcdMgrLocale = root.findViewById(R.id.dd_bcd_mgr_locale);
        inputBcdMgrLocaleCustom = root.findViewById(R.id.input_bcd_mgr_locale_custom);
        swBcdDisplayMenu = root.findViewById(R.id.sw_bcd_display_menu);
        btnBcdSaveGlobal = root.findViewById(R.id.btn_bcd_save_global);

        rowBcdGuid = root.findViewById(R.id.row_bcd_guid);
        inputBcdDesc = root.findViewById(R.id.input_bcd_desc);
        ddBcdDevice = root.findViewById(R.id.dd_bcd_device);
        inputBcdDeviceCustom = root.findViewById(R.id.input_bcd_device_custom);
        inputBcdPath = root.findViewById(R.id.input_bcd_path);
        inputBcdSysroot = root.findViewById(R.id.input_bcd_sysroot);
        ddBcdLocale = root.findViewById(R.id.dd_bcd_locale);
        inputBcdLocaleCustom = root.findViewById(R.id.input_bcd_locale_custom);
        ddBcdSafeboot = root.findViewById(R.id.dd_bcd_safeboot);
        ddBcdNx = root.findViewById(R.id.dd_bcd_nx);
        ddBcdHypervisor = root.findViewById(R.id.dd_bcd_hypervisor);
        swBcdDetecthal = root.findViewById(R.id.sw_bcd_detecthal);
        swBcdWinpe = root.findViewById(R.id.sw_bcd_winpe);
        swBcdMetro = root.findViewById(R.id.sw_bcd_metro);
        swBcdTestsigning = root.findViewById(R.id.sw_bcd_testsigning);
        swBcdNointegrity = root.findViewById(R.id.sw_bcd_nointegrity);
        btnBcdSaveEntry = root.findViewById(R.id.btn_bcd_save_entry);

        swBcdDebug = root.findViewById(R.id.sw_bcd_debug);
        swBcdBootDebug = root.findViewById(R.id.sw_bcd_bootdebug);
        ddBcdDebugType = root.findViewById(R.id.dd_bcd_debug_type);
        panelBcdDbgNet = root.findViewById(R.id.panel_bcd_dbg_net);
        panelBcdDbgSerial = root.findViewById(R.id.panel_bcd_dbg_serial);
        panelBcdDbgUsb = root.findViewById(R.id.panel_bcd_dbg_usb);
        panelBcdDbg1394 = root.findViewById(R.id.panel_bcd_dbg_1394);
        inputBcdDbgHostIp = root.findViewById(R.id.input_bcd_dbg_hostip);
        inputBcdDbgPort = root.findViewById(R.id.input_bcd_dbg_port);
        inputBcdDbgKey = root.findViewById(R.id.input_bcd_dbg_key);
        inputBcdDbgBusParams = root.findViewById(R.id.input_bcd_dbg_busparams);
        swBcdDbgDhcp = root.findViewById(R.id.sw_bcd_dbg_dhcp);
        inputBcdDbgCom = root.findViewById(R.id.input_bcd_dbg_com);
        ddBcdDbgBaud = root.findViewById(R.id.dd_bcd_dbg_baud);
        inputBcdDbgTargetName = root.findViewById(R.id.input_bcd_dbg_targetname);
        inputBcdDbgChannel = root.findViewById(R.id.input_bcd_dbg_channel);
        swBcdDbgNoumex = root.findViewById(R.id.sw_bcd_dbg_noumex);
        btnBcdSaveDebug = root.findViewById(R.id.btn_bcd_save_debug);

        boxBcdTree = root.findViewById(R.id.box_bcd_tree);
        tvBcdAdvHeader = root.findViewById(R.id.tv_bcd_adv_header);
        tvBcdAdvGuid = root.findViewById(R.id.tv_bcd_adv_guid);
        boxBcdElements = root.findViewById(R.id.box_bcd_elements);
        btnBcdAdvAdd = root.findViewById(R.id.btn_bcd_adv_add);

        actionButtons = List.of(
            btnBcdExport,
            btnBcdImport,
            btnBcdReload,
            btnBcdAddEntry,
            btnBcdSetDefault,
            btnBcdCopyEntry,
            btnBcdDeleteEntry,
            btnBcdSaveGlobal,
            btnBcdSaveEntry,
            btnBcdSaveDebug,
            btnBcdAdvAdd
        );

        bcdLocaleChoices = WindowsLocaleHelper.buildLocaleChoices(context, null);
        initControls();
    }

    private void initControls() {
        toggleBcdMode.check(R.id.btn_bcd_mode_simple);
        swBcdReadableNames.setChecked(bcdReadableNames);
        swBcdReadableNames.setVisibility(GONE);
        swBcdReadableNames.setOnCheckedChangeListener((btn, checked) -> {
            bcdReadableNames = checked;
            if (bcdAdvancedMode) renderBcdAdvanced();
        });
        toggleBcdMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            bcdAdvancedMode = checkedId == R.id.btn_bcd_mode_advanced;
            swBcdReadableNames.setVisibility(bcdAdvancedMode ? VISIBLE : GONE);
            render();
        });

        btnBcdExport.setOnClickListener(v -> onBcdExport());
        btnBcdImport.setOnClickListener(v -> onBcdImport());
        btnBcdReload.setOnClickListener(v -> host.onReloadRequested());
        btnBcdAddEntry.setOnClickListener(v -> onBcdAddEntry());
        btnBcdSetDefault.setOnClickListener(v -> onBcdSetDefault());
        btnBcdCopyEntry.setOnClickListener(v -> onBcdCopyEntry());
        btnBcdDeleteEntry.setOnClickListener(v -> onBcdDeleteEntry());
        btnBcdSaveGlobal.setOnClickListener(v -> onBcdSaveGlobal());
        btnBcdSaveEntry.setOnClickListener(v -> onBcdSaveEntry());
        btnBcdSaveDebug.setOnClickListener(v -> onBcdSaveDebug());
        btnBcdAdvAdd.setOnClickListener(v -> {
            if (selectedAdvancedBcd != null) {
                showBcdElementDialog(selectedAdvancedBcd, "", "", false);
            }
        });

        inputBcdPath.setIconButtonOnClickListener(() -> {
            if (allowDiskBrowse) {
                host.onBrowseDiskFile(false, trimText(inputBcdPath), inputBcdPath::setText);
            }
        });
        inputBcdSysroot.setIconButtonOnClickListener(() -> {
            if (allowDiskBrowse) {
                host.onBrowseDiskFile(true, trimText(inputBcdSysroot), inputBcdSysroot::setText);
            }
        });

        bindDropdown(ddBcdSafeboot, safebootLabels(), 0, pos -> selectedSafeboot = SAFEBOOT_VALUES[pos]);
        bindDropdown(ddBcdNx, nxLabels(), 0, pos -> selectedNx = NX_VALUES[pos]);
        bindDropdown(ddBcdHypervisor, hypervisorLabels(), 0, pos -> selectedHypervisor = HYPERVISOR_VALUES[pos]);
        bindDropdown(ddBcdMgrLocale, bcdLocaleChoices.labels, 0, pos -> onBcdLocaleChoicePicked(pos, true));
        bindDropdown(ddBcdLocale, bcdLocaleChoices.labels, 0, pos -> onBcdLocaleChoicePicked(pos, false));

        String[] dbgTypeLabels = {
            context.getString(R.string.windows_bcd_debug_type_net),
            context.getString(R.string.windows_bcd_debug_type_serial),
            context.getString(R.string.windows_bcd_debug_type_usb),
            context.getString(R.string.windows_bcd_debug_type_1394),
            context.getString(R.string.windows_bcd_debug_type_local)
        };
        bindDropdown(ddBcdDebugType, dbgTypeLabels, 0, pos -> {
            selectedBcdDebugType = BCD_DEBUG_TYPES[pos];
            applyBcdDebugTransportVisibility();
        });
        bindDropdown(ddBcdDbgBaud, BCD_DEBUG_BAUDS, 0, pos -> selectedBcdDebugBaud = BCD_DEBUG_BAUDS[pos]);
        inputBcdDbgKey.setIconButtonOnClickListener(
            () -> inputBcdDbgKey.setText(WindowsOperationClient.BcdDebugConfig.generateKdnetKey()));
        applyBcdDebugTransportVisibility();
    }

    public void setPartitionTable(@Nullable WindowsOperationClient.PartitionTable pt) {
        this.partitionTable = pt;
    }

    public void setBcdObjects(
        @NonNull List<WindowsOperationClient.BcdObject> objects,
        boolean allowDiskBrowse
    ) {
        this.bcdObjects = objects;
        this.allowDiskBrowse = allowDiskBrowse;
        View pathBtn = inputBcdPath.findViewById(R.id.ti_icon_button);
        if (pathBtn != null) pathBtn.setVisibility(allowDiskBrowse ? VISIBLE : GONE);
        View sysBtn = inputBcdSysroot.findViewById(R.id.ti_icon_button);
        if (sysBtn != null) sysBtn.setVisibility(allowDiskBrowse ? VISIBLE : GONE);
        render();
    }

    public void setEmptyHint(@NonNull String text) {
        tvBcdEmpty.setText(text);
    }

    public void clear() {
        bcdObjects = Collections.emptyList();
        selectedSimpleBcd = null;
        selectedAdvancedBcd = null;
        render();
    }

    public void setButtonsEnabled(boolean enabled) {
        for (MaterialButton btn : actionButtons) {
            btn.setEnabled(enabled);
        }
    }

    public void applyResponsiveLayout(int widthDp) {
        boolean wide = widthDp >= 600;

        // Top mode bar: horizontal on tablet/landscape, clean 2-row stack on narrow phone
        barBcdHeader.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        spacerBcdHeader.setVisibility(wide ? VISIBLE : GONE);
        LinearLayout.LayoutParams toggleLp = (LinearLayout.LayoutParams) toggleBcdMode.getLayoutParams();
        toggleLp.width = wide ? WRAP_CONTENT : MATCH_PARENT;
        toggleBcdMode.setLayoutParams(toggleLp);
        View btnSimple = toggleBcdMode.findViewById(R.id.btn_bcd_mode_simple);
        View btnAdv = toggleBcdMode.findViewById(R.id.btn_bcd_mode_advanced);
        if (btnSimple != null && btnAdv != null) {
            LinearLayout.LayoutParams sLp = (LinearLayout.LayoutParams) btnSimple.getLayoutParams();
            LinearLayout.LayoutParams aLp = (LinearLayout.LayoutParams) btnAdv.getLayoutParams();
            sLp.width = wide ? WRAP_CONTENT : 0;
            sLp.weight = wide ? 0f : 1f;
            aLp.width = wide ? WRAP_CONTENT : 0;
            aLp.weight = wide ? 0f : 1f;
            btnSimple.setLayoutParams(sLp);
            btnAdv.setLayoutParams(aLp);
        }
        barBcdHeaderActions.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        barBcdHeaderActions.setGravity(wide ? (Gravity.CENTER_VERTICAL | Gravity.END) : Gravity.END);
        LinearLayout.LayoutParams actLp = (LinearLayout.LayoutParams) barBcdHeaderActions.getLayoutParams();
        actLp.width = wide ? WRAP_CONTENT : MATCH_PARENT;
        actLp.topMargin = wide ? 0 : dp(8);
        barBcdHeaderActions.setLayoutParams(actLp);
        LinearLayout.LayoutParams swLp = (LinearLayout.LayoutParams) swBcdReadableNames.getLayoutParams();
        swLp.setMarginEnd(wide ? dp(10) : 0);
        swLp.bottomMargin = wide ? 0 : dp(6);
        swBcdReadableNames.setLayoutParams(swLp);

        // Entry action buttons: clean 2x2 grid (Add/Default, Copy/Delete)
        if (barBcdEntryActions != null && rowBcdEntryActions1 != null
            && rowBcdEntryActions2 != null) {
            barBcdEntryActions.setOrientation(LinearLayout.VERTICAL);
            rowBcdEntryActions1.setLayoutParams(new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
            r2Lp.topMargin = dp(8);
            rowBcdEntryActions2.setLayoutParams(r2Lp);
        }

        // Advanced mode: 36% / 64% horizontal split on wide screens, stacked vertically on narrow
        int gap = dp(14);
        panelBcdAdvanced.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams treeLp = new LinearLayout.LayoutParams(
            wide ? 0 : MATCH_PARENT, WRAP_CONTENT, wide ? 36f : 0f);
        treeLp.setMarginEnd(wide ? gap : 0);
        treeLp.bottomMargin = wide ? 0 : gap;
        cardBcdTree.setLayoutParams(treeLp);
        LinearLayout.LayoutParams elemLp = new LinearLayout.LayoutParams(
            wide ? 0 : MATCH_PARENT, WRAP_CONTENT, wide ? 64f : 0f);
        cardBcdElements.setLayoutParams(elemLp);
    }

    public void render() {
        if (bcdObjects.isEmpty()) {
            cardBcdEmpty.setVisibility(VISIBLE);
            panelBcdSimple.setVisibility(GONE);
            panelBcdAdvanced.setVisibility(GONE);
            return;
        }
        cardBcdEmpty.setVisibility(GONE);
        if (bcdAdvancedMode) {
            panelBcdSimple.setVisibility(GONE);
            panelBcdAdvanced.setVisibility(VISIBLE);
            renderBcdAdvanced();
        } else {
            panelBcdAdvanced.setVisibility(GONE);
            panelBcdSimple.setVisibility(VISIBLE);
            renderBcdSimple();
        }
    }

    @Nullable
    private WindowsOperationClient.BcdObject findBootMgr() {
        for (WindowsOperationClient.BcdObject obj : bcdObjects) {
            if (WindowsDriverClasses.classifyBcdObject(obj) == WindowsDriverClasses.BcdCategory.BOOTMGR) {
                return obj;
            }
        }
        return null;
    }

    @Nullable
    private WindowsOperationClient.BcdObject findDbgSettings() {
        for (WindowsOperationClient.BcdObject o : bcdObjects) {
            if ("{dbgsettings}".equalsIgnoreCase(o.alias)
                || "{4636856e-540f-4170-a130-a84776f4c654}".equalsIgnoreCase(o.id)) {
                return o;
            }
        }
        return null;
    }

    @Nullable
    private WindowsOperationClient.BcdObject findBcdObjectByRef(@NonNull String ref) {
        if (ref.isEmpty()) return null;
        for (WindowsOperationClient.BcdObject obj : bcdObjects) {
            if (ref.equalsIgnoreCase(obj.id) || ref.equalsIgnoreCase(obj.alias)) {
                return obj;
            }
        }
        return null;
    }

    private void renderBcdSimple() {
        WindowsOperationClient.BcdObject bootMgr = findBootMgr();
        String defaultGuid = bootMgr != null ? bootMgr.element("default") : "";

        if (bootMgr != null) {
            String timeout = bootMgr.element("timeout");
            inputBcdTimeout.setText(timeout.isEmpty() ? "30" : timeout);
            applyBcdLocaleSelection(bootMgr.element("locale"), true);
            swBcdDisplayMenu.setChecked(WindowsDriverClasses.parseBcdBool(bootMgr.element("displaybootmenu")));
        } else {
            inputBcdTimeout.setText("30");
            applyBcdLocaleSelection("", true);
            swBcdDisplayMenu.setChecked(false);
        }

        osLoaderEntries.clear();
        for (WindowsOperationClient.BcdObject obj : bcdObjects) {
            if (WindowsDriverClasses.isOsLoader(obj)) {
                osLoaderEntries.add(obj);
            }
        }
        if (osLoaderEntries.isEmpty()) {
            osLoaderEntries.addAll(bcdObjects);
        } else {
            List<String> dispOrder = currentDisplayOrder();
            if (!dispOrder.isEmpty()) {
                osLoaderEntries.sort((a, b) -> {
                    int ia = indexInOrder(dispOrder, targetBcdId(a));
                    int ib = indexInOrder(dispOrder, targetBcdId(b));
                    return Integer.compare(ia, ib);
                });
            }
        }

        currentDefaultGuid = defaultGuid;
        int selIndex = 0;
        String prevId = selectedSimpleBcd != null ? selectedSimpleBcd.id : "";
        for (int i = 0; i < osLoaderEntries.size(); i++) {
            WindowsOperationClient.BcdObject obj = osLoaderEntries.get(i);
            boolean isDef = !defaultGuid.isEmpty() && obj.id.equalsIgnoreCase(defaultGuid);
            if (!prevId.isEmpty() && obj.id.equalsIgnoreCase(prevId)) {
                selIndex = i;
            } else if (prevId.isEmpty() && isDef) {
                selIndex = i;
            }
        }
        selectedSimpleBcd = osLoaderEntries.get(selIndex);
        tvBcdEntriesHint.setVisibility(osLoaderEntries.size() > 1 ? VISIBLE : GONE);
        bcdEntryAdapter.notifyDataSetChanged();
        populateSimpleBcdFields(selectedSimpleBcd);
    }

    private void persistCurrentEntryOrder() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null || osLoaderEntries.isEmpty()) return;
        List<String> newOrder = new ArrayList<>();
        for (WindowsOperationClient.BcdObject obj : osLoaderEntries) {
            String id = targetBcdId(obj);
            if (!id.isEmpty()) newOrder.add(id);
        }
        // Preserve any non-osloader IDs that were previously in displayorder
        for (String existing : currentDisplayOrder()) {
            if (!containsIgnoreCase(newOrder, existing)) {
                newOrder.add(existing);
            }
        }
        try {
            host.runOperation(WindowsOperationClient.bcdDisplayOrderOp(bcdTarget, newOrder, "set"), s -> {
                host.showToast(context.getString(R.string.windows_bcd_order_saved));
                host.onReloadRequested();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private final class BcdEntryAdapter extends RecyclerView.Adapter<BcdEntryAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final TextView tvIndex;
            final TextView tvTitle;
            final TextView tvDefault;
            final TextView tvSub;
            final ImageView ivDrag;

            VH(@NonNull View itemView) {
                super(itemView);
                card = itemView.findViewById(R.id.card_bcd_entry_row);
                tvIndex = itemView.findViewById(R.id.tv_bcd_entry_index);
                tvTitle = itemView.findViewById(R.id.tv_bcd_entry_title);
                tvDefault = itemView.findViewById(R.id.tv_bcd_entry_default);
                tvSub = itemView.findViewById(R.id.tv_bcd_entry_sub);
                ivDrag = itemView.findViewById(R.id.iv_bcd_entry_drag);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(context).inflate(R.layout.item_windows_bcd_entry, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            WindowsOperationClient.BcdObject obj = osLoaderEntries.get(position);
            boolean isSel = selectedSimpleBcd != null && obj.id.equalsIgnoreCase(selectedSimpleBcd.id);
            boolean isDef = !currentDefaultGuid.isEmpty() && obj.id.equalsIgnoreCase(currentDefaultGuid);
            boolean canDrag = osLoaderEntries.size() > 1;

            h.tvIndex.setText(fmt("#%d", position + 1));
            h.tvTitle.setText(WindowsDriverClasses.bcdObjectLabel(obj));
            h.tvTitle.setTypeface(null, isSel ? Typeface.BOLD : Typeface.NORMAL);

            String path = obj.element("path");
            String sub = !path.isEmpty() ? path : (obj.id.isEmpty() ? obj.alias : obj.id);
            h.tvSub.setText(sub);

            if (isDef) {
                h.tvDefault.setVisibility(VISIBLE);
                int pc = resolveAttrColor(com.google.android.material.R.attr.colorPrimaryContainer);
                int onPc = resolveAttrColor(com.google.android.material.R.attr.colorOnPrimaryContainer);
                h.tvDefault.setTextColor(onPc);
                h.tvDefault.setBackground(roundedFill(pc, 99));
            } else {
                h.tvDefault.setVisibility(GONE);
            }

            if (isSel) {
                int sc = resolveAttrColor(com.google.android.material.R.attr.colorSecondaryContainer);
                int onSc = resolveAttrColor(com.google.android.material.R.attr.colorOnSecondaryContainer);
                int primary = resolveAttrColor(androidx.appcompat.R.attr.colorPrimary);
                h.card.setCardBackgroundColor(sc);
                h.card.setStrokeColor(primary);
                h.card.setStrokeWidth(dp(1));
                h.tvTitle.setTextColor(onSc);
            } else {
                int surfaceHigh = resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainerHigh);
                int outline = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
                int onSurface = resolveAttrColor(com.google.android.material.R.attr.colorOnSurface);
                h.card.setCardBackgroundColor(surfaceHigh);
                h.card.setStrokeColor(outline);
                h.card.setStrokeWidth(dp(1));
                h.tvTitle.setTextColor(onSurface);
            }

            h.card.setOnClickListener(v -> {
                selectedSimpleBcd = obj;
                notifyDataSetChanged();
                populateSimpleBcdFields(obj);
            });

            h.ivDrag.setVisibility(canDrag ? VISIBLE : GONE);
            h.ivDrag.setOnTouchListener((v, event) -> {
                if (canDrag && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    bcdEntryTouchHelper.startDrag(h);
                    return true;
                }
                return false;
            });
        }

        @Override
        public int getItemCount() {
            return osLoaderEntries.size();
        }
    }

    private void populateSimpleBcdFields(@Nullable WindowsOperationClient.BcdObject obj) {
        if (obj == null) return;
        rowBcdGuid.setSubtitle(obj.id.isEmpty() ? obj.alias : obj.id);
        inputBcdDesc.setText(WindowsDriverClasses.bcdObjectLabel(obj));
        applySimpleDeviceSelection(obj.element("device"));
        inputBcdPath.setText(obj.element("path"));
        inputBcdSysroot.setText(obj.element("systemroot"));
        applyBcdLocaleSelection(obj.element("locale"), false);

        String safeboot = obj.element("safeboot");
        int sbIdx = 0;
        for (int i = 1; i < SAFEBOOT_VALUES.length; i++) {
            if (SAFEBOOT_VALUES[i].equalsIgnoreCase(safeboot)) {
                sbIdx = i;
                break;
            }
        }
        selectedSafeboot = SAFEBOOT_VALUES[sbIdx];
        ddBcdSafeboot.setText(safebootLabels()[sbIdx]);

        String nx = obj.element("nx");
        int nxIdx = 0;
        for (int i = 0; i < NX_VALUES.length; i++) {
            if (NX_VALUES[i].equalsIgnoreCase(nx)) {
                nxIdx = i;
                break;
            }
        }
        selectedNx = NX_VALUES[nxIdx];
        ddBcdNx.setText(nxLabels()[nxIdx]);

        String hv = obj.element("hypervisorlaunchtype");
        int hvIdx = "off".equalsIgnoreCase(hv) ? 1 : 0;
        selectedHypervisor = HYPERVISOR_VALUES[hvIdx];
        ddBcdHypervisor.setText(hypervisorLabels()[hvIdx]);

        swBcdDetecthal.setChecked(WindowsDriverClasses.parseBcdBool(obj.element("detecthal")));
        swBcdWinpe.setChecked(WindowsDriverClasses.parseBcdBool(obj.element("winpe")));
        String policy = obj.element("bootmenupolicy");
        swBcdMetro.setChecked(!"legacy".equalsIgnoreCase(policy));
        boolean testSign = obj.testsigning != null
            ? obj.testsigning
            : WindowsDriverClasses.parseBcdBool(obj.element("testsigning"));
        swBcdTestsigning.setChecked(testSign);
        swBcdNointegrity.setChecked(WindowsDriverClasses.parseBcdBool(obj.element("nointegritychecks")));
        populateBcdDebug(obj);
    }

    private void applyBcdDebugTransportVisibility() {
        panelBcdDbgNet.setVisibility("net".equals(selectedBcdDebugType) ? VISIBLE : GONE);
        panelBcdDbgSerial.setVisibility("serial".equals(selectedBcdDebugType) ? VISIBLE : GONE);
        panelBcdDbgUsb.setVisibility("usb".equals(selectedBcdDebugType) ? VISIBLE : GONE);
        panelBcdDbg1394.setVisibility("1394".equals(selectedBcdDebugType) ? VISIBLE : GONE);
    }

    private void populateBcdDebug(@NonNull WindowsOperationClient.BcdObject entry) {
        swBcdDebug.setChecked(WindowsDriverClasses.parseBcdBool(entry.element("debug")));
        swBcdBootDebug.setChecked(WindowsDriverClasses.parseBcdBool(entry.element("bootdebug")));
        WindowsOperationClient.BcdObject dbg = findDbgSettings();
        String rawType = dbg != null ? dbg.element("debugtype") : "";
        int typeIdx = 0;
        if ("serial".equalsIgnoreCase(rawType) || "0".equals(rawType)) typeIdx = 1;
        else if ("usb".equalsIgnoreCase(rawType) || "2".equals(rawType)) typeIdx = 2;
        else if ("1394".equalsIgnoreCase(rawType) || "1".equals(rawType)) typeIdx = 3;
        else if ("local".equalsIgnoreCase(rawType) || "4".equals(rawType)) typeIdx = 4;
        selectedBcdDebugType = BCD_DEBUG_TYPES[typeIdx];
        String[] typeLabels = {
            context.getString(R.string.windows_bcd_debug_type_net),
            context.getString(R.string.windows_bcd_debug_type_serial),
            context.getString(R.string.windows_bcd_debug_type_usb),
            context.getString(R.string.windows_bcd_debug_type_1394),
            context.getString(R.string.windows_bcd_debug_type_local)
        };
        ddBcdDebugType.setText(typeLabels[typeIdx]);
        applyBcdDebugTransportVisibility();

        inputBcdDbgHostIp.setText(dbg != null ? dbg.element("hostip") : "");
        String portVal = dbg != null ? dbg.element("port") : "";
        inputBcdDbgPort.setText(portVal.isEmpty() ? "50000" : portVal);
        inputBcdDbgKey.setText(dbg != null ? dbg.element("key") : "");
        inputBcdDbgBusParams.setText(dbg != null ? dbg.element("busparams") : "");
        String dhcpVal = dbg != null ? dbg.element("dhcp") : "";
        swBcdDbgDhcp.setChecked(dhcpVal.isEmpty() || WindowsDriverClasses.parseBcdBool(dhcpVal));

        String comVal = dbg != null ? dbg.element("debugport") : "";
        inputBcdDbgCom.setText(comVal.isEmpty() ? "1" : comVal);
        String baudVal = dbg != null ? dbg.element("baudrate") : "";
        int baudIdx = 0;
        for (int i = 0; i < BCD_DEBUG_BAUDS.length; i++) {
            if (BCD_DEBUG_BAUDS[i].equals(baudVal)) {
                baudIdx = i;
                break;
            }
        }
        selectedBcdDebugBaud = BCD_DEBUG_BAUDS[baudIdx];
        ddBcdDbgBaud.setText(BCD_DEBUG_BAUDS[baudIdx]);

        inputBcdDbgTargetName.setText(dbg != null ? dbg.element("targetname") : "");
        String chVal = dbg != null ? dbg.element("channel") : "";
        inputBcdDbgChannel.setText(chVal.isEmpty() ? "1" : chVal);
        swBcdDbgNoumex.setChecked(dbg != null && WindowsDriverClasses.parseBcdBool(dbg.element("noumex")));
    }

    @Nullable
    private WindowsOperationClient.BcdTarget requireTarget() {
        WindowsOperationClient.BcdTarget t = host.getBcdTarget();
        if (t == null || (!t.isDisk() && !t.isFile())) {
            host.showToast(context.getString(R.string.windows_tools_invalid_params));
            return null;
        }
        return t;
    }

    private void onBcdSaveDebug() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null || selectedSimpleBcd == null) return;
        WindowsOperationClient.BcdObject entry = selectedSimpleBcd;
        String target = targetBcdId(entry);
        WindowsOperationClient.BcdObject dbg = findDbgSettings();
        String dbgTarget = dbg != null ? targetBcdId(dbg) : "{dbgsettings}";
        List<JSONObject> ops = new ArrayList<>();
        try {
            boolean wantDebug = swBcdDebug.isChecked();
            boolean wantBootDebug = swBcdBootDebug.isChecked();
            addBoolIfChanged(ops, bcdTarget, target, "debug",
                WindowsDriverClasses.parseBcdBool(entry.element("debug")), wantDebug);
            addBoolIfChanged(ops, bcdTarget, target, "bootdebug",
                WindowsDriverClasses.parseBcdBool(entry.element("bootdebug")), wantBootDebug);

            if (wantDebug || wantBootDebug || dbg != null) {
                ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, dbgTarget, "debugtype", selectedBcdDebugType));
                if ("net".equals(selectedBcdDebugType)) {
                    String hostIp = trimText(inputBcdDbgHostIp);
                    if (!hostIp.isEmpty()) {
                        if (!hostIp.matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) {
                            host.showToast(context.getString(R.string.windows_bcd_debug_invalid_ip));
                            return;
                        }
                        ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, dbgTarget, "hostip", hostIp));
                    }
                    String portStr = trimText(inputBcdDbgPort);
                    if (!portStr.isEmpty()) {
                        int portNum = Integer.parseInt(portStr);
                        if (portNum < 49152 || portNum > 65535) {
                            host.showToast(context.getString(R.string.windows_bcd_debug_invalid_port));
                            return;
                        }
                        ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, dbgTarget, "port", portStr));
                    }
                    String keyVal = trimText(inputBcdDbgKey);
                    if (!keyVal.isEmpty()) {
                        ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, dbgTarget, "key", keyVal));
                    }
                    String busVal = trimText(inputBcdDbgBusParams);
                    if (!busVal.isEmpty()) {
                        ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, dbgTarget, "busparams", busVal));
                    }
                    ops.add(WindowsOperationClient.bcdSetOp(
                        bcdTarget, dbgTarget, "dhcp", swBcdDbgDhcp.isChecked() ? "on" : "off"));
                } else if ("serial".equals(selectedBcdDebugType)) {
                    String comVal = trimText(inputBcdDbgCom);
                    if (!comVal.isEmpty()) {
                        ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, dbgTarget, "debugport", comVal));
                    }
                    ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, dbgTarget, "baudrate", selectedBcdDebugBaud));
                } else if ("usb".equals(selectedBcdDebugType)) {
                    String tn = trimText(inputBcdDbgTargetName);
                    if (!tn.isEmpty()) {
                        ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, dbgTarget, "targetname", tn));
                    }
                } else if ("1394".equals(selectedBcdDebugType)) {
                    String ch = trimText(inputBcdDbgChannel);
                    if (!ch.isEmpty()) {
                        ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, dbgTarget, "channel", ch));
                    }
                }
                boolean oldNoumex = dbg != null && WindowsDriverClasses.parseBcdBool(dbg.element("noumex"));
                addBoolIfChanged(ops, bcdTarget, dbgTarget, "noumex", oldNoumex, swBcdDbgNoumex.isChecked());
            }

            host.runOperations(ops, () -> {
                host.showToast(context.getString(R.string.windows_bcd_debug_saved));
                host.onReloadRequested();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onBcdSetDefault() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null || selectedSimpleBcd == null) return;
        String target = targetBcdId(selectedSimpleBcd);
        try {
            host.runOperation(WindowsOperationClient.bcdDefaultOp(bcdTarget, target), s -> {
                host.showToast(context.getString(R.string.windows_tools_done));
                host.onReloadRequested();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private static int indexInOrder(@NonNull List<String> order, @NonNull String id) {
        for (int i = 0; i < order.size(); i++) {
            if (order.get(i).equalsIgnoreCase(id)) return i;
        }
        return Integer.MAX_VALUE;
    }

    @NonNull
    private List<String> currentDisplayOrder() {
        List<String> order = new ArrayList<>();
        WindowsOperationClient.BcdObject mgr = findBootMgr();
        if (mgr != null) {
            String raw = mgr.element("displayorder");
            if (!raw.isEmpty()) {
                for (String token : raw.split("[,\\s]+")) {
                    String t = token.trim();
                    if (t.startsWith("{") && t.endsWith("}")) {
                        order.add(t);
                    }
                }
            }
        }
        if (order.isEmpty()) {
            for (WindowsOperationClient.BcdObject obj : osLoaderEntries) {
                String id = targetBcdId(obj);
                if (!id.isEmpty()) order.add(id);
            }
        }
        return order;
    }

    private void moveDisplayOrderItem(int index, int delta) {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null) return;
        List<String> order = currentDisplayOrder();
        int next = index + delta;
        if (index < 0 || index >= order.size() || next < 0 || next >= order.size()) {
            host.showToast(context.getString(R.string.windows_bcd_order_boundary));
            return;
        }
        Collections.swap(order, index, next);
        try {
            host.runOperation(WindowsOperationClient.bcdDisplayOrderOp(bcdTarget, order, "set"), s -> {
                host.showToast(context.getString(R.string.windows_bcd_order_saved));
                host.onReloadRequested();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onBcdExport() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null) return;
        TextInputRowWidget input = new TextInputRowWidget(context);
        input.setHint(context.getString(R.string.windows_bcd_export_path));
        input.setText(fmt("/sdcard/Download/BCD-%d", System.currentTimeMillis() / 1000L));
        input.setPadding(dp(16), dp(8), dp(16), dp(8));
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_bcd_export)
            .setView(input)
            .setNeutralButton(R.string.windows_tools_pick_folder, (d, w) -> host.onPickHostFolder(folder -> {
                String prefix = folder.endsWith("/") ? folder : fmt("%s/", folder);
                String out = fmt("%sBCD-%d", prefix, System.currentTimeMillis() / 1000L);
                runBcdExport(bcdTarget, out);
            }))
            .setPositiveButton(R.string.windows_bcd_export, (d, w) -> {
                String out = trimText(input);
                if (!out.startsWith("/")) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_path));
                    return;
                }
                runBcdExport(bcdTarget, out);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void runBcdExport(@NonNull WindowsOperationClient.BcdTarget bcdTarget, @NonNull String outPath) {
        try {
            host.runOperation(WindowsOperationClient.bcdExportOp(bcdTarget, outPath), s ->
                host.showToast(context.getString(R.string.windows_bcd_exported_to, outPath)));
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onBcdImport() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null) return;
        TextInputRowWidget input = new TextInputRowWidget(context);
        input.setHint(context.getString(R.string.windows_bcd_import_path));
        input.setPadding(dp(16), dp(8), dp(16), dp(8));
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_bcd_import)
            .setMessage(R.string.windows_bcd_import_warning)
            .setView(input)
            .setNeutralButton(R.string.windows_tools_pick_file, (d, w) -> host.onPickHostFile(file ->
                runBcdImport(bcdTarget, file)))
            .setPositiveButton(R.string.windows_bcd_import, (d, w) -> {
                String path = trimText(input);
                if (!path.startsWith("/")) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_path));
                    return;
                }
                runBcdImport(bcdTarget, path);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void runBcdImport(@NonNull WindowsOperationClient.BcdTarget bcdTarget, @NonNull String inPath) {
        try {
            host.runOperation(WindowsOperationClient.bcdImportOp(bcdTarget, inPath), s -> {
                host.showToast(context.getString(R.string.windows_bcd_imported));
                host.onReloadRequested();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onBcdAddEntry() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null) return;

        final String[] templates = {"blank", "partition", "vhd", "wim"};
        final String[] templateLabels = {
            context.getString(R.string.windows_bcd_template_blank),
            context.getString(R.string.windows_bcd_template_partition),
            context.getString(R.string.windows_bcd_template_vhd),
            context.getString(R.string.windows_bcd_template_wim),
        };
        final int[] selectedTplIdx = {1}; // Default to Disk Partition template

        View dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_windows_bcd_add_entry, null);
        DropdownRowWidget ddTemplate = dialogView.findViewById(R.id.dd_add_bcd_template);
        TextInputRowWidget inputDesc = dialogView.findViewById(R.id.input_add_bcd_desc);
        TextInputRowWidget inputPath = dialogView.findViewById(R.id.input_add_bcd_path);
        TextInputRowWidget inputSysroot = dialogView.findViewById(R.id.input_add_bcd_sysroot);
        DropdownRowWidget ddDevSpec = dialogView.findViewById(R.id.dd_add_bcd_device_spec);
        TextInputRowWidget inputDevSpecCustom = dialogView.findViewById(R.id.input_add_bcd_device_spec_custom);
        DropdownRowWidget ddParent = dialogView.findViewById(R.id.dd_add_bcd_parent);
        TextInputRowWidget inputParentCustom = dialogView.findViewById(R.id.input_add_bcd_parent_custom);
        TextInputRowWidget inputFilePath = dialogView.findViewById(R.id.input_add_bcd_file_path);
        TextInputRowWidget inputSdiPath = dialogView.findViewById(R.id.input_add_bcd_sdi_path);

        final DeviceChoiceList devChoices = buildDeviceChoices(false, bcdTarget.isDisk());
        final DeviceChoiceList parentChoices = buildDeviceChoices(true, bcdTarget.isDisk());
        final String[] selectedDevSpec = {defaultDeviceValue(devChoices, bcdTarget.isDisk(), false)};
        final boolean[] devSpecCustom = {false};
        final String[] selectedParent = {defaultDeviceValue(parentChoices, bcdTarget.isDisk(), true)};
        final boolean[] parentCustom = {false};

        int initDevIdx = findDeviceChoiceIndex(devChoices.values, selectedDevSpec[0]);
        if (initDevIdx < 0) initDevIdx = 0;
        selectedDevSpec[0] = devChoices.values[initDevIdx];
        bindDropdown(ddDevSpec, devChoices.labels, initDevIdx, pos -> {
            if (pos >= 0 && pos < devChoices.values.length) {
                String v = devChoices.values[pos];
                devSpecCustom[0] = DEVICE_CUSTOM_VALUE.equals(v);
                if (!devSpecCustom[0]) selectedDevSpec[0] = v;
                inputDevSpecCustom.setVisibility(
                    devSpecCustom[0] && "partition".equals(templates[selectedTplIdx[0]]) ? VISIBLE : GONE);
            }
        });

        int initParentIdx = findDeviceChoiceIndex(parentChoices.values, selectedParent[0]);
        if (initParentIdx < 0) initParentIdx = 0;
        selectedParent[0] = parentChoices.values[initParentIdx];
        bindDropdown(ddParent, parentChoices.labels, initParentIdx, pos -> {
            if (pos >= 0 && pos < parentChoices.values.length) {
                String v = parentChoices.values[pos];
                parentCustom[0] = DEVICE_CUSTOM_VALUE.equals(v);
                if (!parentCustom[0]) selectedParent[0] = v;
                String tpl = templates[selectedTplIdx[0]];
                inputParentCustom.setVisibility(
                    parentCustom[0] && ("vhd".equals(tpl) || "wim".equals(tpl)) ? VISIBLE : GONE);
            }
        });

        inputDesc.setText("Windows 11");
        inputPath.setText("\\Windows\\system32\\winload.efi");
        inputSysroot.setText("\\Windows");
        inputSdiPath.setText("\\boot\\boot.sdi");

        TextInputRowWidget[] browsableRows = {inputPath, inputSysroot, inputFilePath, inputSdiPath};
        for (TextInputRowWidget row : browsableRows) {
            View btn = row.findViewById(R.id.ti_icon_button);
            if (btn != null) btn.setVisibility(allowDiskBrowse ? VISIBLE : GONE);
        }
        inputPath.setIconButtonOnClickListener(() -> {
            if (allowDiskBrowse) host.onBrowseDiskFile(false, trimText(inputPath), inputPath::setText);
        });
        inputSysroot.setIconButtonOnClickListener(() -> {
            if (allowDiskBrowse) host.onBrowseDiskFile(true, trimText(inputSysroot), inputSysroot::setText);
        });
        inputFilePath.setIconButtonOnClickListener(() -> {
            if (allowDiskBrowse) host.onBrowseDiskFile(false, trimText(inputFilePath), inputFilePath::setText);
        });
        inputSdiPath.setIconButtonOnClickListener(() -> {
            if (allowDiskBrowse) host.onBrowseDiskFile(false, trimText(inputSdiPath), inputSdiPath::setText);
        });

        Runnable syncTemplateUi = () -> {
            String tpl = templates[selectedTplIdx[0]];
            boolean isPart = "partition".equals(tpl);
            boolean isFileTpl = "vhd".equals(tpl) || "wim".equals(tpl);
            ddDevSpec.setVisibility(isPart ? VISIBLE : GONE);
            inputDevSpecCustom.setVisibility(isPart && devSpecCustom[0] ? VISIBLE : GONE);
            ddParent.setVisibility(isFileTpl ? VISIBLE : GONE);
            inputParentCustom.setVisibility(isFileTpl && parentCustom[0] ? VISIBLE : GONE);
            inputFilePath.setVisibility(isFileTpl ? VISIBLE : GONE);
            inputSdiPath.setVisibility("wim".equals(tpl) ? VISIBLE : GONE);
            com.google.android.material.textfield.TextInputLayout fileTil =
                inputFilePath.findViewById(R.id.ti_layout);
            if ("vhd".equals(tpl)) {
                if (fileTil != null) fileTil.setHint(context.getString(R.string.windows_bcd_add_vhd_path));
                String cur = trimText(inputFilePath);
                if (cur.isEmpty() || cur.endsWith(".wim")) {
                    inputFilePath.setText("\\Windows.vhdx");
                }
                inputDesc.setText("Windows VHD");
                inputPath.setText("\\Windows\\system32\\winload.efi");
            } else if ("wim".equals(tpl)) {
                if (fileTil != null) fileTil.setHint(context.getString(R.string.windows_bcd_add_wim_path));
                String cur = trimText(inputFilePath);
                if (cur.isEmpty() || cur.endsWith(".vhdx") || cur.endsWith(".vhd")) {
                    inputFilePath.setText("\\sources\\boot.wim");
                }
                inputDesc.setText("Windows PE (WIM)");
                inputPath.setText("\\Windows\\system32\\boot\\winload.efi");
            } else if (isPart) {
                inputDesc.setText("Windows 11");
                inputPath.setText("\\Windows\\system32\\winload.efi");
            } else {
                inputDesc.setText("New Windows Boot Entry");
                inputPath.setText("\\Windows\\system32\\winload.efi");
            }
        };

        bindDropdown(ddTemplate, templateLabels, selectedTplIdx[0], pos -> {
            selectedTplIdx[0] = pos;
            syncTemplateUi.run();
        });
        syncTemplateUi.run();

        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_bcd_add_entry_title)
            .setView(dialogView)
            .setPositiveButton(R.string.windows_bcd_add_entry, (d, w) -> {
                String tpl = templates[selectedTplIdx[0]];
                String desc = trimText(inputDesc);
                if (desc.isEmpty()) desc = templateLabels[selectedTplIdx[0]];
                String path = trimText(inputPath);
                String sysroot = trimText(inputSysroot);
                String devSpec = "partition".equals(tpl)
                    ? (devSpecCustom[0] ? trimText(inputDevSpecCustom) : selectedDevSpec[0])
                    : null;
                String parentDev = ("vhd".equals(tpl) || "wim".equals(tpl))
                    ? (parentCustom[0] ? trimText(inputParentCustom) : selectedParent[0])
                    : null;
                String devPath = ("vhd".equals(tpl) || "wim".equals(tpl)) ? trimText(inputFilePath) : null;
                String sdiPath = "wim".equals(tpl) ? trimText(inputSdiPath) : null;
                if (("vhd".equals(tpl) || "wim".equals(tpl))
                    && (devPath == null || !devPath.startsWith("\\"))) {
                    host.showToast(context.getString(R.string.windows_bcd_add_path_required));
                    return;
                }
                String srcObj = selectedSimpleBcd != null ? targetBcdId(selectedSimpleBcd) : null;
                Boolean winpe = "wim".equals(tpl) ? Boolean.TRUE : ("partition".equals(tpl) || "vhd".equals(tpl) ? Boolean.FALSE : null);
                Boolean detectHal = ("vhd".equals(tpl) || "wim".equals(tpl)) ? Boolean.TRUE : null;
                try {
                    WindowsOperationClient.BcdEntrySpec spec = new WindowsOperationClient.BcdEntrySpec(tpl, desc)
                        .sourceObject(srcObj)
                        .path(path.isEmpty() ? null : path)
                        .systemRoot(sysroot.isEmpty() ? null : sysroot)
                        .deviceSpec(devSpec != null && !devSpec.isEmpty() ? devSpec : null)
                        .parentDevice(parentDev != null && !parentDev.isEmpty() ? parentDev : null)
                        .devicePath(devPath)
                        .sdiPath(sdiPath != null && !sdiPath.isEmpty() ? sdiPath : null)
                        .winpe(winpe)
                        .detectHal(detectHal);
                    host.runOperation(
                        WindowsOperationClient.bcdAddEntryOp(bcdTarget, spec),
                        s -> {
                            String guid = s.createdGuid();
                            host.showToast(guid.isEmpty()
                                ? context.getString(R.string.windows_tools_done)
                                : context.getString(R.string.windows_bcd_added_entry, guid));
                            host.onReloadRequested();
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onBcdCopyEntry() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null || selectedSimpleBcd == null) return;
        EditText input = new EditText(context);
        input.setText(fmt("%s (Copy)", WindowsDriverClasses.bcdObjectLabel(selectedSimpleBcd)));
        int pad = dp(20);
        FrameLayout container = new FrameLayout(context);
        container.setPadding(pad, dp(8), pad, 0);
        container.addView(input);

        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_bcd_copy_entry)
            .setView(container)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                String desc = input.getText().toString().trim();
                try {
                    host.runOperation(
                        WindowsOperationClient.bcdCopyOp(bcdTarget, targetBcdId(selectedSimpleBcd), desc),
                        s -> {
                            host.showToast(context.getString(R.string.windows_tools_done));
                            host.onReloadRequested();
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onBcdDeleteEntry() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null || selectedSimpleBcd == null) return;
        String label = WindowsDriverClasses.bcdObjectLabel(selectedSimpleBcd);
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_bcd_delete_entry)
            .setMessage(context.getString(R.string.windows_bcd_delete_confirm, label))
            .setPositiveButton(R.string.windows_bcd_delete_entry, (d, w) -> {
                try {
                    host.runOperation(
                        WindowsOperationClient.bcdDeleteOp(bcdTarget, targetBcdId(selectedSimpleBcd)),
                        s -> {
                            selectedSimpleBcd = null;
                            host.showToast(context.getString(R.string.windows_tools_done));
                            host.onReloadRequested();
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onBcdSaveGlobal() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null) return;
        WindowsOperationClient.BcdObject bootMgr = findBootMgr();
        List<JSONObject> ops = new ArrayList<>();
        try {
            String timeoutText = trimText(inputBcdTimeout);
            if (!timeoutText.isEmpty()) {
                int timeout = Integer.parseInt(timeoutText);
                if (timeout < 0 || timeout > 3600) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_params));
                    return;
                }
                String oldTimeout = bootMgr != null ? bootMgr.element("timeout") : "";
                if (!timeoutText.equals(oldTimeout)) {
                    ops.add(WindowsOperationClient.bcdTimeoutOp(bcdTarget, timeout));
                }
            }
            String locale = resolveBcdLocale(true);
            String oldLocale = bootMgr != null ? bootMgr.element("locale") : "";
            if (!locale.isEmpty() && !locale.equalsIgnoreCase(oldLocale)) {
                ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, "{bootmgr}", "locale", locale));
            }
            boolean dispMenu = swBcdDisplayMenu.isChecked();
            boolean oldDisp = bootMgr != null
                && WindowsDriverClasses.parseBcdBool(bootMgr.element("displaybootmenu"));
            if (dispMenu != oldDisp) {
                ops.add(WindowsOperationClient.bcdSetOp(
                    bcdTarget, "{bootmgr}", "displaybootmenu", dispMenu ? "on" : "off"));
            }
            host.runOperations(ops, () -> {
                host.showToast(context.getString(R.string.windows_tools_done));
                host.onReloadRequested();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onBcdSaveEntry() {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null || selectedSimpleBcd == null) return;
        WindowsOperationClient.BcdObject obj = selectedSimpleBcd;
        String target = targetBcdId(obj);
        List<JSONObject> ops = new ArrayList<>();
        try {
            addIfChanged(ops, bcdTarget, target, "description", obj.element("description"), trimText(inputBcdDesc));
            String oldDevice = obj.element("device");
            String newDevice = resolveSimpleDevice();
            if (!newDevice.isEmpty() && !newDevice.equalsIgnoreCase(oldDevice)) {
                ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, target, "device", newDevice));
                String oldOsDevice = obj.element("osdevice");
                if (oldOsDevice.isEmpty() || oldOsDevice.equalsIgnoreCase(oldDevice)) {
                    ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, target, "osdevice", newDevice));
                }
            }
            addIfChanged(ops, bcdTarget, target, "path", obj.element("path"), trimText(inputBcdPath));
            addIfChanged(ops, bcdTarget, target, "systemroot", obj.element("systemroot"), trimText(inputBcdSysroot));
            addIfChanged(ops, bcdTarget, target, "locale", obj.element("locale"), resolveBcdLocale(false));

            String oldSafeboot = obj.element("safeboot");
            if (selectedSafeboot.isEmpty()) {
                if (!oldSafeboot.isEmpty()) {
                    ops.add(WindowsOperationClient.bcdDeleteValueOp(bcdTarget, target, "safeboot"));
                }
            } else if (!selectedSafeboot.equalsIgnoreCase(oldSafeboot)) {
                ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, target, "safeboot", selectedSafeboot));
            }

            addIfChanged(ops, bcdTarget, target, "nx", obj.element("nx"), selectedNx);
            addIfChanged(ops, bcdTarget, target, "hypervisorlaunchtype", obj.element("hypervisorlaunchtype"), selectedHypervisor);

            addBoolIfChanged(ops, bcdTarget, target, "detecthal",
                WindowsDriverClasses.parseBcdBool(obj.element("detecthal")), swBcdDetecthal.isChecked());
            addBoolIfChanged(ops, bcdTarget, target, "winpe",
                WindowsDriverClasses.parseBcdBool(obj.element("winpe")), swBcdWinpe.isChecked());

            String newPolicy = swBcdMetro.isChecked() ? "Standard" : "Legacy";
            String oldPolicy = obj.element("bootmenupolicy");
            boolean oldMetro = !"legacy".equalsIgnoreCase(oldPolicy);
            if (swBcdMetro.isChecked() != oldMetro) {
                ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, target, "bootmenupolicy", newPolicy));
            }

            boolean oldTestSign = obj.testsigning != null
                ? obj.testsigning
                : WindowsDriverClasses.parseBcdBool(obj.element("testsigning"));
            addBoolIfChanged(ops, bcdTarget, target, "testsigning", oldTestSign, swBcdTestsigning.isChecked());
            addBoolIfChanged(ops, bcdTarget, target, "nointegritychecks",
                WindowsDriverClasses.parseBcdBool(obj.element("nointegritychecks")), swBcdNointegrity.isChecked());

            host.runOperations(ops, () -> {
                host.showToast(context.getString(R.string.windows_tools_done));
                host.onReloadRequested();
            });
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void renderBcdAdvanced() {
        boxBcdTree.removeAllViews();

        Map<WindowsDriverClasses.BcdCategory, List<WindowsOperationClient.BcdObject>> grouped =
            new LinkedHashMap<>();
        for (WindowsDriverClasses.BcdCategory cat : WindowsDriverClasses.BcdCategory.values()) {
            grouped.put(cat, new ArrayList<>());
        }
        for (WindowsOperationClient.BcdObject obj : bcdObjects) {
            grouped.get(WindowsDriverClasses.classifyBcdObject(obj)).add(obj);
        }

        if (selectedAdvancedBcd == null && !bcdObjects.isEmpty()) {
            WindowsOperationClient.BcdObject bootMgr = findBootMgr();
            selectedAdvancedBcd = bootMgr != null ? bootMgr : bcdObjects.get(0);
        } else if (selectedAdvancedBcd != null) {
            String prevId = selectedAdvancedBcd.id;
            WindowsOperationClient.BcdObject refreshed = null;
            for (WindowsOperationClient.BcdObject obj : bcdObjects) {
                if (obj.id.equalsIgnoreCase(prevId)) {
                    refreshed = obj;
                    break;
                }
            }
            selectedAdvancedBcd = refreshed != null
                ? refreshed
                : (bcdObjects.isEmpty() ? null : bcdObjects.get(0));
        }

        int surfaceHighlight = resolveAttrColor(com.google.android.material.R.attr.colorSecondaryContainer);
        int onSurfaceHighlight = resolveAttrColor(com.google.android.material.R.attr.colorOnSecondaryContainer);

        for (Map.Entry<WindowsDriverClasses.BcdCategory, List<WindowsOperationClient.BcdObject>> entry
            : grouped.entrySet()) {
            List<WindowsOperationClient.BcdObject> items = entry.getValue();
            if (items.isEmpty()) continue;

            TextView catHeader = new TextView(context);
            catHeader.setText(entry.getKey().titleRes);
            catHeader.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
            catHeader.setTypeface(null, Typeface.BOLD);
            catHeader.setPadding(dp(4), dp(8), dp(4), dp(4));
            boxBcdTree.addView(catHeader);

            for (WindowsOperationClient.BcdObject obj : items) {
                TextView row = new TextView(context);
                boolean isSel = selectedAdvancedBcd != null && obj.id.equalsIgnoreCase(selectedAdvancedBcd.id);
                String label = WindowsBcdLabels.formatObjectTitle(context, obj, bcdReadableNames);
                row.setText(label);
                row.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
                row.setPadding(dp(14), dp(9), dp(12), dp(9));
                if (isSel) {
                    row.setBackground(roundedFill(surfaceHighlight, 10));
                    row.setTextColor(onSurfaceHighlight);
                    row.setTypeface(null, Typeface.BOLD);
                } else {
                    row.setBackgroundResource(resolveSelectableBg());
                }
                row.setOnClickListener(v -> {
                    selectedAdvancedBcd = obj;
                    renderBcdAdvanced();
                });
                boxBcdTree.addView(row);
            }
        }

        renderBcdAdvancedElements(selectedAdvancedBcd);
    }

    private void renderBcdAdvancedElements(@Nullable WindowsOperationClient.BcdObject obj) {
        boxBcdElements.removeAllViews();
        if (obj == null) {
            tvBcdAdvHeader.setText("-");
            tvBcdAdvGuid.setText("");
            return;
        }
        tvBcdAdvHeader.setText(WindowsBcdLabels.formatObjectTitle(context, obj, bcdReadableNames));
        String guidInfo = obj.alias.isEmpty()
            ? fmt("GUID: %s", obj.id)
            : fmt("GUID: %s  (%s)", obj.id, obj.alias);
        tvBcdAdvGuid.setText(guidInfo);

        int dividerColor = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
        int primaryColor = resolveAttrColor(androidx.appcompat.R.attr.colorPrimary);
        int errorColor = resolveAttrColor(androidx.appcompat.R.attr.colorError);
        int iconTint = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        int selectableBorderless = resolveSelectableBorderlessBg();

        for (Map.Entry<String, String> elem : obj.elements.entrySet()) {
            final String rawKey = elem.getKey();
            final String rawVal = elem.getValue();

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(8), dp(6), dp(8));

            TextView tvKey = new TextView(context);
            tvKey.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 32f));
            tvKey.setText(WindowsBcdLabels.formatElementName(context, rawKey, bcdReadableNames));
            tvKey.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            tvKey.setTypeface(null, Typeface.BOLD);
            tvKey.setMaxLines(2);
            tvKey.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tvKey);

            List<String> braceRefs = WindowsBcdLabels.extractBraceRefs(rawVal);
            List<WindowsOperationClient.BcdObject> matchedTargets = new ArrayList<>();
            List<String> matchedTokens = new ArrayList<>();
            for (String ref : braceRefs) {
                WindowsOperationClient.BcdObject target = findBcdObjectByRef(ref);
                if (target != null && !target.id.equalsIgnoreCase(obj.id)) {
                    matchedTargets.add(target);
                    matchedTokens.add(ref);
                }
            }

            if (!matchedTargets.isEmpty()) {
                LinearLayout valBox = new LinearLayout(context);
                valBox.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 68f));
                valBox.setOrientation(LinearLayout.VERTICAL);
                valBox.setPadding(dp(10), 0, dp(4), 0);

                String residual = rawVal;
                for (String token : matchedTokens) {
                    residual = residual.replace(token, "");
                }
                if (!residual.replace(",", "").trim().isEmpty()) {
                    TextView tvFull = new TextView(context);
                    tvFull.setText(rawVal);
                    tvFull.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                    tvFull.setMaxLines(3);
                    tvFull.setEllipsize(TextUtils.TruncateAt.END);
                    valBox.addView(tvFull);
                }

                final boolean isDisplayOrder = "displayorder".equalsIgnoreCase(rawKey)
                    && WindowsDriverClasses.classifyBcdObject(obj) == WindowsDriverClasses.BcdCategory.BOOTMGR
                    && matchedTargets.size() > 1;
                for (int i = 0; i < matchedTargets.size(); i++) {
                    final int orderIdx = i;
                    final WindowsOperationClient.BcdObject target = matchedTargets.get(i);
                    final String token = matchedTokens.get(i);
                    String linkLabel = bcdReadableNames
                        ? WindowsBcdLabels.formatObjectTitle(context, target, true)
                        : token;

                    LinearLayout itemRow = new LinearLayout(context);
                    itemRow.setOrientation(LinearLayout.HORIZONTAL);
                    itemRow.setGravity(Gravity.CENTER_VERTICAL);

                    LinearLayout jumpRow = new LinearLayout(context);
                    jumpRow.setOrientation(LinearLayout.HORIZONTAL);
                    jumpRow.setGravity(Gravity.CENTER_VERTICAL);
                    jumpRow.setBackgroundResource(resolveSelectableBg());
                    jumpRow.setPadding(dp(4), dp(4), dp(4), dp(4));

                    TextView tvLink = new TextView(context);
                    tvLink.setText(isDisplayOrder ? fmt("#%d  %s", i + 1, linkLabel) : linkLabel);
                    tvLink.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                    tvLink.setTextColor(primaryColor);
                    tvLink.setPaintFlags(tvLink.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
                    tvLink.setMaxLines(1);
                    tvLink.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                    jumpRow.addView(tvLink, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

                    ImageView arrow = new ImageView(context);
                    arrow.setImageResource(R.drawable.ic_open_in);
                    arrow.setColorFilter(primaryColor);
                    LinearLayout.LayoutParams arrowLp = new LinearLayout.LayoutParams(dp(14), dp(14));
                    arrowLp.setMarginStart(dp(4));
                    jumpRow.addView(arrow, arrowLp);

                    jumpRow.setContentDescription(context.getString(R.string.windows_bcd_jump_to, linkLabel));
                    jumpRow.setOnClickListener(v -> {
                        selectedAdvancedBcd = target;
                        renderBcdAdvanced();
                    });
                    itemRow.addView(jumpRow, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

                    if (isDisplayOrder) {
                        ImageView btnUp = new ImageView(context);
                        btnUp.setImageResource(R.drawable.ic_arrow_up);
                        btnUp.setColorFilter(iconTint);
                        btnUp.setBackgroundResource(selectableBorderless);
                        btnUp.setPadding(dp(6), dp(6), dp(6), dp(6));
                        btnUp.setAlpha(orderIdx > 0 ? 1f : 0.35f);
                        btnUp.setEnabled(orderIdx > 0);
                        btnUp.setContentDescription(context.getString(R.string.windows_bcd_move_up));
                        btnUp.setOnClickListener(v -> moveDisplayOrderItem(orderIdx, -1));
                        itemRow.addView(btnUp, new LinearLayout.LayoutParams(dp(30), dp(30)));

                        ImageView btnDown = new ImageView(context);
                        btnDown.setImageResource(R.drawable.ic_arrow_down);
                        btnDown.setColorFilter(iconTint);
                        btnDown.setBackgroundResource(selectableBorderless);
                        btnDown.setPadding(dp(6), dp(6), dp(6), dp(6));
                        btnDown.setAlpha(orderIdx < matchedTargets.size() - 1 ? 1f : 0.35f);
                        btnDown.setEnabled(orderIdx < matchedTargets.size() - 1);
                        btnDown.setContentDescription(context.getString(R.string.windows_bcd_move_down));
                        btnDown.setOnClickListener(v -> moveDisplayOrderItem(orderIdx, +1));
                        itemRow.addView(btnDown, new LinearLayout.LayoutParams(dp(30), dp(30)));
                    }

                    valBox.addView(itemRow);
                }
                row.addView(valBox);
            } else {
                TextView tvVal = new TextView(context);
                tvVal.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 68f));
                String displayVal = WindowsBcdLabels.formatElementValue(context, rawKey, rawVal, bcdReadableNames);
                tvVal.setText(displayVal);
                tvVal.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                tvVal.setPadding(dp(10), 0, dp(4), 0);
                tvVal.setMaxLines(2);
                tvVal.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(tvVal);
            }

            LinearLayout actions = new LinearLayout(context);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);

            ImageView btnEdit = new ImageView(context);
            btnEdit.setImageResource(R.drawable.ic_edit);
            btnEdit.setColorFilter(iconTint);
            btnEdit.setBackgroundResource(selectableBorderless);
            btnEdit.setPadding(dp(8), dp(8), dp(8), dp(8));
            btnEdit.setContentDescription(context.getString(R.string.windows_bcd_action_edit));
            btnEdit.setOnClickListener(v -> showBcdElementDialog(obj, rawKey, rawVal, true));
            actions.addView(btnEdit, new LinearLayout.LayoutParams(dp(36), dp(36)));

            ImageView btnDel = new ImageView(context);
            btnDel.setImageResource(R.drawable.ic_delete);
            btnDel.setColorFilter(errorColor);
            btnDel.setBackgroundResource(selectableBorderless);
            btnDel.setPadding(dp(8), dp(8), dp(8), dp(8));
            btnDel.setContentDescription(context.getString(R.string.windows_bcd_action_delete));
            btnDel.setOnClickListener(v -> confirmDeleteBcdElement(obj, rawKey));
            actions.addView(btnDel, new LinearLayout.LayoutParams(dp(36), dp(36)));

            row.addView(actions);
            boxBcdElements.addView(row);

            View div = new View(context);
            div.setLayoutParams(new LinearLayout.LayoutParams(MATCH_PARENT, 1));
            div.setBackgroundColor(dividerColor);
            boxBcdElements.addView(div);
        }
    }

    private void confirmDeleteBcdElement(
        @NonNull WindowsOperationClient.BcdObject obj,
        @NonNull String rawKey
    ) {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null) return;
        String displayElem = WindowsBcdLabels.formatElementName(context, rawKey, bcdReadableNames);
        String displayObj = WindowsBcdLabels.formatObjectTitle(context, obj, bcdReadableNames);
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_bcd_delete_element)
            .setMessage(context.getString(R.string.windows_bcd_delete_element_confirm, displayElem, displayObj))
            .setPositiveButton(R.string.windows_bcd_action_delete, (d, w) -> {
                try {
                    host.runOperation(
                        WindowsOperationClient.bcdDeleteValueOp(bcdTarget, targetBcdId(obj), rawKey),
                        s -> {
                            host.showToast(context.getString(R.string.windows_tools_done));
                            host.onReloadRequested();
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void showBcdElementDialog(
        @NonNull WindowsOperationClient.BcdObject obj,
        @NonNull String elementName,
        @NonNull String currentValue,
        boolean existing
    ) {
        WindowsOperationClient.BcdTarget bcdTarget = requireTarget();
        if (bcdTarget == null) return;
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);

        EditText etElem = new EditText(context);
        etElem.setHint(R.string.windows_tools_bcd_element);
        etElem.setText(elementName);
        etElem.setEnabled(!existing);
        box.addView(etElem);

        EditText etVal = new EditText(context);
        etVal.setHint(R.string.windows_tools_bcd_value);
        etVal.setText(currentValue);
        box.addView(etVal);

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context)
            .setTitle(existing
                ? context.getString(R.string.windows_bcd_edit_element, elementName)
                : context.getString(R.string.windows_bcd_add_element))
            .setView(box)
            .setPositiveButton(R.string.windows_tools_bcd_set, (d, w) -> {
                String elem = etElem.getText().toString().trim();
                String val = etVal.getText().toString().trim();
                if (elem.isEmpty() || val.isEmpty()) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_params));
                    return;
                }
                try {
                    host.runOperation(
                        WindowsOperationClient.bcdSetOp(bcdTarget, targetBcdId(obj), elem, val),
                        s -> {
                            host.showToast(context.getString(R.string.windows_tools_done));
                            host.onReloadRequested();
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null);

        if (existing) {
            builder.setNeutralButton(R.string.windows_bcd_delete_element, (d, w) -> {
                try {
                    host.runOperation(
                        WindowsOperationClient.bcdDeleteValueOp(bcdTarget, targetBcdId(obj), elementName),
                        s -> {
                            host.showToast(context.getString(R.string.windows_tools_done));
                            host.onReloadRequested();
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            });
        }
        builder.show();
    }

    private void applySimpleDeviceSelection(@Nullable String rawDevice) {
        WindowsOperationClient.BcdTarget target = host.getBcdTarget();
        boolean isDisk = target != null && target.isDisk();
        simpleDeviceChoices = buildDeviceChoices(false, isDisk);
        String val = rawDevice == null ? "" : rawDevice.trim();
        int idx = findDeviceChoiceIndex(simpleDeviceChoices.values, val);
        if (idx >= 0) {
            selectedBcdDevice = simpleDeviceChoices.values[idx];
            bcdDeviceCustom = false;
            inputBcdDeviceCustom.setVisibility(GONE);
        } else if (!val.isEmpty()) {
            idx = simpleDeviceChoices.labels.length - 1;
            selectedBcdDevice = val;
            bcdDeviceCustom = true;
            inputBcdDeviceCustom.setText(val);
            inputBcdDeviceCustom.setVisibility(VISIBLE);
        } else {
            idx = 0;
            selectedBcdDevice = simpleDeviceChoices.values.length > 0 ? simpleDeviceChoices.values[0] : "";
            bcdDeviceCustom = DEVICE_CUSTOM_VALUE.equals(selectedBcdDevice);
            inputBcdDeviceCustom.setText("");
            inputBcdDeviceCustom.setVisibility(bcdDeviceCustom ? VISIBLE : GONE);
        }
        bindDropdown(ddBcdDevice, simpleDeviceChoices.labels, idx, pos -> {
            if (pos >= 0 && pos < simpleDeviceChoices.values.length) {
                String picked = simpleDeviceChoices.values[pos];
                bcdDeviceCustom = DEVICE_CUSTOM_VALUE.equals(picked);
                if (!bcdDeviceCustom) selectedBcdDevice = picked;
                inputBcdDeviceCustom.setVisibility(bcdDeviceCustom ? VISIBLE : GONE);
            }
        });
    }

    @NonNull
    private String resolveSimpleDevice() {
        return bcdDeviceCustom ? trimText(inputBcdDeviceCustom) : selectedBcdDevice;
    }

    @NonNull
    private DeviceChoiceList buildDeviceChoices(boolean parentMode, boolean isDiskTarget) {
        List<String> labels = new ArrayList<>();
        List<String> values = new ArrayList<>();
        String prefix = parentMode ? "" : "partition=";
        if (partitionTable != null && !partitionTable.partitions.isEmpty()) {
            String scheme = partitionTable.scheme == null ? "" : partitionTable.scheme.toLowerCase(java.util.Locale.ROOT);
            String diskGuid = partitionTable.diskGuid == null ? "" : partitionTable.diskGuid.trim();
            for (WindowsOperationClient.DiskPartition p : partitionTable.partitions) {
                // Skip Microsoft Reserved (MSR) partitions -- they contain no filesystem and cannot boot.
                if ("{E3C9E316-0B5C-4DB8-817D-F92DF00215AE}".equalsIgnoreCase(p.typeGuid)) continue;
                String spec = "";
                if ("gpt".equals(scheme) && !diskGuid.isEmpty() && !p.uniqueGuid.isEmpty()) {
                    spec = fmt("%sgpt:%s:%s", prefix, diskGuid, p.uniqueGuid);
                } else if ("mbr".equals(scheme) && !diskGuid.isEmpty()) {
                    spec = fmt("%smbr:%s:0x%s", prefix, diskGuid,
                        Long.toHexString(p.startBytes).toUpperCase(java.util.Locale.ROOT));
                } else if (isDiskTarget) {
                    if (p.bootable || "FAT32".equalsIgnoreCase(p.filesystem)) {
                        spec = fmt("%sesp", prefix);
                    } else if ("NTFS".equalsIgnoreCase(p.filesystem)) {
                        spec = fmt("%swindows", prefix);
                    }
                }
                if (spec.isEmpty() || containsIgnoreCase(values, spec)) continue;
                String name = p.name.isEmpty() ? p.typeName : p.name;
                String fs = p.filesystem.isEmpty() ? "" : fmt(" \u00b7 %s", p.filesystem);
                String label = fmt("#%d %s (%s%s)", p.index, name, formatCompactSize(p.sizeBytes), fs);
                labels.add(label);
                values.add(spec);
            }
        }
        if (isDiskTarget) {
            String winVal = fmt("%swindows", prefix);
            if (!containsIgnoreCase(values, winVal)) {
                labels.add(context.getString(R.string.windows_bcd_device_windows));
                values.add(winVal);
            }
            String espVal = fmt("%sesp", prefix);
            if (!containsIgnoreCase(values, espVal)) {
                labels.add(context.getString(R.string.windows_bcd_device_esp));
                values.add(espVal);
            }
        }
        labels.add(context.getString(R.string.windows_bcd_device_boot));
        values.add("boot");
        labels.add(context.getString(R.string.windows_bcd_device_locate));
        values.add("locate");
        labels.add(context.getString(R.string.windows_bcd_device_custom));
        values.add(DEVICE_CUSTOM_VALUE);
        return new DeviceChoiceList(labels.toArray(new String[0]), values.toArray(new String[0]));
    }

    @NonNull
    private static String defaultDeviceValue(
        @NonNull DeviceChoiceList choices,
        boolean isDiskTarget,
        boolean parentMode
    ) {
        if (isDiskTarget) {
            for (int i = 0; i < choices.labels.length; i++) {
                String lbl = choices.labels[i].toUpperCase(java.util.Locale.ROOT);
                if (lbl.contains("NTFS") || lbl.contains("WINDOWS")) {
                    return choices.values[i];
                }
            }
            String fallback = parentMode ? "windows" : "partition=windows";
            int idx = findDeviceChoiceIndex(choices.values, fallback);
            if (idx >= 0) return choices.values[idx];
        }
        int bootIdx = findDeviceChoiceIndex(choices.values, "boot");
        if (bootIdx >= 0) return choices.values[bootIdx];
        return choices.values.length > 0 ? choices.values[0] : "";
    }

    private static int findDeviceChoiceIndex(@NonNull String[] values, @NonNull String target) {
        if (target.isEmpty()) return -1;
        String norm = target.trim();
        for (int i = 0; i < values.length; i++) {
            if (values[i].equalsIgnoreCase(norm)) return i;
        }
        if (norm.toLowerCase(java.util.Locale.ROOT).startsWith("partition=")) {
            String bare = norm.substring("partition=".length());
            for (int i = 0; i < values.length; i++) {
                if (values[i].equalsIgnoreCase(bare)) return i;
            }
        } else {
            String pref = fmt("partition=%s", norm);
            for (int i = 0; i < values.length; i++) {
                if (values[i].equalsIgnoreCase(pref)) return i;
            }
        }
        return -1;
    }

    private static boolean containsIgnoreCase(@NonNull List<String> list, @NonNull String value) {
        for (String s : list) {
            if (s.equalsIgnoreCase(value)) return true;
        }
        return false;
    }

    @NonNull
    private static String formatCompactSize(long bytes) {
        if (bytes < 1024L * 1024L) return fmt("%d KiB", bytes / 1024L);
        double mib = bytes / (1024.0 * 1024.0);
        if (mib < 1024.0) return String.format(java.util.Locale.US, "%.1f MiB", mib);
        return String.format(java.util.Locale.US, "%.1f GiB", mib / 1024.0);
    }

    private void onBcdLocaleChoicePicked(int pos, boolean isGlobalMgr) {
        if (pos < 0 || pos >= bcdLocaleChoices.values.length) return;
        String val = bcdLocaleChoices.values[pos];
        boolean isCustom = WindowsLocaleHelper.CUSTOM_VALUE.equals(val);
        if (isGlobalMgr) {
            bcdMgrLocaleCustom = isCustom;
            if (!isCustom) selectedBcdMgrLocale = val;
            inputBcdMgrLocaleCustom.setVisibility(isCustom ? VISIBLE : GONE);
        } else {
            bcdLocaleCustom = isCustom;
            if (!isCustom) selectedBcdLocale = val;
            inputBcdLocaleCustom.setVisibility(isCustom ? VISIBLE : GONE);
        }
    }

    private void applyBcdLocaleSelection(@Nullable String rawLocale, boolean isGlobalMgr) {
        String tag = rawLocale == null ? "" : rawLocale.trim();
        DropdownRowWidget dd = isGlobalMgr ? ddBcdMgrLocale : ddBcdLocale;
        TextInputRowWidget customInput = isGlobalMgr ? inputBcdMgrLocaleCustom : inputBcdLocaleCustom;
        int idx = WindowsLocaleHelper.findLocaleIndex(bcdLocaleChoices.values, tag);
        if (idx >= 0) {
            dd.setText(bcdLocaleChoices.labels[idx]);
            customInput.setVisibility(GONE);
            if (isGlobalMgr) {
                selectedBcdMgrLocale = bcdLocaleChoices.values[idx];
                bcdMgrLocaleCustom = false;
            } else {
                selectedBcdLocale = bcdLocaleChoices.values[idx];
                bcdLocaleCustom = false;
            }
        } else if (!tag.isEmpty()) {
            int customIdx = bcdLocaleChoices.labels.length - 1;
            dd.setText(bcdLocaleChoices.labels[customIdx]);
            customInput.setText(tag);
            customInput.setVisibility(VISIBLE);
            if (isGlobalMgr) {
                selectedBcdMgrLocale = tag;
                bcdMgrLocaleCustom = true;
            } else {
                selectedBcdLocale = tag;
                bcdLocaleCustom = true;
            }
        } else {
            dd.setText("");
            customInput.setText("");
            customInput.setVisibility(GONE);
            if (isGlobalMgr) {
                selectedBcdMgrLocale = "";
                bcdMgrLocaleCustom = false;
            } else {
                selectedBcdLocale = "";
                bcdLocaleCustom = false;
            }
        }
    }

    @NonNull
    private String resolveBcdLocale(boolean isGlobalMgr) {
        if (isGlobalMgr) {
            return bcdMgrLocaleCustom ? trimText(inputBcdMgrLocaleCustom) : selectedBcdMgrLocale;
        }
        return bcdLocaleCustom ? trimText(inputBcdLocaleCustom) : selectedBcdLocale;
    }

    private void addIfChanged(
        @NonNull List<JSONObject> ops,
        @NonNull WindowsOperationClient.BcdTarget bcdTarget,
        @NonNull String target,
        @NonNull String element,
        @NonNull String oldVal,
        @NonNull String newVal
    ) throws Exception {
        if (!newVal.isEmpty() && !newVal.equals(oldVal)) {
            ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, target, element, newVal));
        }
    }

    private void addBoolIfChanged(
        @NonNull List<JSONObject> ops,
        @NonNull WindowsOperationClient.BcdTarget bcdTarget,
        @NonNull String target,
        @NonNull String element,
        boolean oldVal,
        boolean newVal
    ) throws Exception {
        if (oldVal != newVal) {
            ops.add(WindowsOperationClient.bcdSetOp(bcdTarget, target, element, newVal ? "on" : "off"));
        }
    }

    private String[] safebootLabels() {
        return new String[]{
            context.getString(R.string.windows_bcd_safeboot_normal),
            context.getString(R.string.windows_bcd_safeboot_minimal),
            context.getString(R.string.windows_bcd_safeboot_network),
            context.getString(R.string.windows_bcd_safeboot_dsrepair),
        };
    }

    private String[] nxLabels() {
        return new String[]{
            context.getString(R.string.windows_bcd_nx_optin),
            context.getString(R.string.windows_bcd_nx_optout),
            context.getString(R.string.windows_bcd_nx_alwayson),
            context.getString(R.string.windows_bcd_nx_alwaysoff),
        };
    }

    private String[] hypervisorLabels() {
        return new String[]{
            context.getString(R.string.windows_bcd_hypervisor_auto),
            context.getString(R.string.windows_bcd_hypervisor_off),
        };
    }

    private void bindDropdown(
        @NonNull DropdownRowWidget dd,
        @NonNull String[] items,
        int defaultIndex,
        @NonNull Consumer<Integer> onSelected
    ) {
        dd.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_dropdown_item_1line, items));
        if (items.length > 0 && defaultIndex >= 0 && defaultIndex < items.length) {
            dd.setText(items[defaultIndex]);
        }
        dd.setOnItemClickListener((parent, view, pos, id) -> onSelected.accept(pos));
    }

    @NonNull
    private static String targetBcdId(@NonNull WindowsOperationClient.BcdObject obj) {
        return !obj.id.isEmpty() ? obj.id : obj.alias;
    }

    @NonNull
    private static String trimText(@NonNull TextInputRowWidget input) {
        return input.getText().trim();
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private int resolveAttrColor(int attr) {
        TypedValue tv = new TypedValue();
        context.getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    private int resolveSelectableBg() {
        TypedValue tv = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    private int resolveSelectableBorderlessBg() {
        TypedValue tv = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        return tv.resourceId;
    }

    private GradientDrawable roundedFill(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }
}
