// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;
import cn.classfun.droidvm.lib.ui.SimpleTextWatcher;

/**
 * Offline Windows disk file manager tab (NTFS &amp; EFI FAT32): browse, search, preview text,
 * export to device, import, create directory, rename, and delete.
 */
public final class WindowsDiskFileManagerController {
    public interface Host {
        @Nullable
        String getSelectedDiskId();

        void runOperation(@NonNull JSONObject op, @NonNull Consumer<WindowsOperationClient.Status> onSuccess);

        void onPickHostFile(@NonNull Consumer<String> onSelected);

        void onPickHostFolder(@NonNull Consumer<String> onSelected);

        void showToast(@Nullable String message);
    }

    private static final int MENU_JUMP_PATH = 101;
    private static final int MENU_NEW_FOLDER = 102;
    private static final int MENU_IMPORT_FILE = 103;
    private static final int MENU_COPY_PATH = 104;

    private final Context context;
    private final Host host;

    private final MaterialButtonToggleGroup togglePart;
    private final MaterialButton btnMenu;
    private final HorizontalScrollView scrollBreadcrumbs;
    private final LinearLayout boxBreadcrumbs;
    private final TextInputEditText inputSearch;
    private final MaterialButton btnUp;
    private final MaterialButton btnRefresh;
    private final TextView tvSummary;
    private final TextView tvEmpty;
    private final LinearLayout boxEntries;

    private final Handler handler = new Handler(Looper.getMainLooper());
    @Nullable
    private Runnable pendingSearch;

    private boolean loaded = false;
    private String currentPartition = "windows";
    private String currentPath = "\\";
    private String searchQuery = "";
    private String loadedRemoteQuery = "";
    private boolean currentTruncated = false;
    private int currentTotalCount = 0;
    private final List<WindowsOperationClient.DiskFileEntry> entries = new ArrayList<>();

    public WindowsDiskFileManagerController(
        @NonNull Context context,
        @NonNull View root,
        @NonNull Host host
    ) {
        this.context = context;
        this.host = host;

        togglePart = root.findViewById(R.id.toggle_fm_part);
        btnMenu = root.findViewById(R.id.btn_fm_menu);
        scrollBreadcrumbs = root.findViewById(R.id.scroll_fm_breadcrumbs);
        boxBreadcrumbs = root.findViewById(R.id.box_fm_breadcrumbs);
        inputSearch = root.findViewById(R.id.input_fm_search);
        btnUp = root.findViewById(R.id.btn_fm_up);
        btnRefresh = root.findViewById(R.id.btn_fm_refresh);
        tvSummary = root.findViewById(R.id.tv_fm_summary);
        tvEmpty = root.findViewById(R.id.tv_fm_empty);
        boxEntries = root.findViewById(R.id.box_fm_entries);

        togglePart.check(R.id.btn_fm_part_win);
        togglePart.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            String next = checkedId == R.id.btn_fm_part_esp ? "esp" : "windows";
            if (!next.equals(currentPartition)) {
                currentPartition = next;
                currentPath = "\\";
                searchQuery = "";
                inputSearch.setText("");
                loadDirectory("\\", "");
            }
        });

        btnMenu.setOnClickListener(v -> showActionsMenu());
        btnUp.setOnClickListener(v -> {
            if (!"\\".equals(currentPath)) {
                searchQuery = "";
                inputSearch.setText("");
                loadDirectory(parentWinPath(currentPath), "");
            }
        });
        btnRefresh.setOnClickListener(v -> loadDirectory(currentPath, searchQuery));

        inputSearch.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String next = s == null ? "" : s.toString();
                if (next.equals(searchQuery)) return;
                searchQuery = next;
                renderEntries();
                if (pendingSearch != null) {
                    handler.removeCallbacks(pendingSearch);
                    pendingSearch = null;
                }
                if (loaded && (currentTruncated || !loadedRemoteQuery.isEmpty() || entries.size() >= 400)) {
                    pendingSearch = () -> loadDirectory(currentPath, searchQuery);
                    handler.postDelayed(pendingSearch, 350L);
                }
            }
        });
        inputSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                if (pendingSearch != null) {
                    handler.removeCallbacks(pendingSearch);
                    pendingSearch = null;
                }
                loadDirectory(currentPath, searchQuery);
                return true;
            }
            return false;
        });

        render();
    }

    public void setButtonsEnabled(boolean enabled) {
        btnRefresh.setEnabled(enabled);
        btnMenu.setEnabled(enabled);
        btnUp.setEnabled(enabled && loaded && !"\\".equals(currentPath));
    }

    public void clear() {
        if (pendingSearch != null) {
            handler.removeCallbacks(pendingSearch);
            pendingSearch = null;
        }
        loaded = false;
        currentPartition = "windows";
        currentPath = "\\";
        searchQuery = "";
        loadedRemoteQuery = "";
        currentTruncated = false;
        currentTotalCount = 0;
        entries.clear();
        togglePart.check(R.id.btn_fm_part_win);
        inputSearch.setText("");
        render();
    }

    public void loadIfNeeded() {
        if (!loaded) {
            String diskId = host.getSelectedDiskId();
            if (diskId != null && !diskId.isEmpty()) {
                loadDirectory(currentPath, searchQuery);
            }
        }
    }

    private void loadDirectory(@NonNull String path, @NonNull String query) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        String normPath = normalizeWinPath(path);
        try {
            host.runOperation(
                WindowsOperationClient.listDiskFilesOp(diskId, currentPartition, normPath, query),
                status -> {
                    WindowsOperationClient.DiskFiles listing = status.diskFiles();
                    loadedRemoteQuery = query.trim();
                    entries.clear();
                    if (listing != null) {
                        currentPath = listing.path.isEmpty() ? "\\" : listing.path;
                        currentTruncated = listing.truncated;
                        currentTotalCount = listing.totalCount;
                        entries.addAll(listing.entries);
                    } else {
                        currentPath = normPath;
                        currentTruncated = false;
                        currentTotalCount = 0;
                    }
                    loaded = true;
                    render();
                }
            );
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void showActionsMenu() {
        PopupMenu popup = new PopupMenu(context, btnMenu);
        Menu menu = popup.getMenu();
        menu.add(Menu.NONE, MENU_JUMP_PATH, 0, R.string.windows_reg_jump_to_path);
        menu.add(Menu.NONE, MENU_NEW_FOLDER, 1, R.string.windows_fm_new_folder);
        menu.add(Menu.NONE, MENU_IMPORT_FILE, 2, R.string.windows_fm_import_file);
        menu.add(Menu.NONE, MENU_COPY_PATH, 3, R.string.windows_reg_copy_path);
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == MENU_JUMP_PATH) {
                showJumpPathDialog();
                return true;
            }
            if (id == MENU_NEW_FOLDER) {
                showNewFolderDialog();
                return true;
            }
            if (id == MENU_IMPORT_FILE) {
                onImportFile();
                return true;
            }
            if (id == MENU_COPY_PATH) {
                copyText(currentPath);
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void showJumpPathDialog() {
        TextInputLayout til = new TextInputLayout(
            context, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint(context.getString(R.string.windows_disk_fs_path_input_hint));
        TextInputEditText et = new TextInputEditText(til.getContext());
        et.setSingleLine(true);
        et.setText(currentPath);
        et.setSelection(currentPath.length());
        til.addView(et);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        box.addView(til);
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_reg_jump_to_path)
            .setView(box)
            .setPositiveButton(R.string.windows_reg_go, (d, w) -> {
                String p = et.getText() == null ? "\\" : et.getText().toString().trim();
                searchQuery = "";
                inputSearch.setText("");
                loadDirectory(p.isEmpty() ? "\\" : p, "");
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void showNewFolderDialog() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        TextInputLayout til = new TextInputLayout(
            context, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint(context.getString(R.string.windows_fm_folder_name_hint));
        TextInputEditText et = new TextInputEditText(til.getContext());
        et.setSingleLine(true);
        til.addView(et);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        box.addView(til);
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_fm_new_folder)
            .setMessage(currentPath)
            .setView(box)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                String name = et.getText() == null ? "" : et.getText().toString().trim();
                if (name.isEmpty() || name.contains("\\") || name.contains("/")) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_params));
                    return;
                }
                String full = joinChildPath(currentPath, name);
                try {
                    host.runOperation(
                        WindowsOperationClient.diskFsMkdirOp(diskId, currentPartition, full),
                        status -> {
                            host.showToast(context.getString(R.string.windows_tools_done));
                            loadDirectory(currentPath, searchQuery);
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void onImportFile() {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) {
            host.showToast(context.getString(R.string.windows_tools_select_disk_first));
            return;
        }
        host.onPickHostFile(hostPath -> {
            String leaf = new File(hostPath).getName();
            if (leaf.isEmpty()) leaf = "imported.bin";
            String destPath = joinChildPath(currentPath, leaf);
            TextInputLayout til = new TextInputLayout(
                context, null, com.google.android.material.R.attr.textInputOutlinedStyle);
            til.setHint(context.getString(R.string.windows_disk_fs_path_input_hint));
            TextInputEditText et = new TextInputEditText(til.getContext());
            et.setSingleLine(true);
            et.setText(destPath);
            til.addView(et);
            LinearLayout box = new LinearLayout(context);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(20), dp(12), dp(20), dp(4));
            box.addView(til);
            new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.windows_fm_import_file)
                .setMessage(hostPath)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String target = et.getText() == null ? "" : normalizeWinPath(et.getText().toString());
                    if (target.isEmpty() || "\\".equals(target)) {
                        host.showToast(context.getString(R.string.windows_tools_invalid_params));
                        return;
                    }
                    try {
                        host.runOperation(
                            WindowsOperationClient.diskFsWriteOp(diskId, currentPartition, hostPath, target),
                            status -> {
                                host.showToast(context.getString(R.string.windows_tools_done));
                                loadDirectory(currentPath, searchQuery);
                            }
                        );
                    } catch (Exception e) {
                        host.showToast(e.getMessage());
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        });
    }

    private void onEntryClicked(@NonNull WindowsOperationClient.DiskFileEntry entry) {
        if (entry.isDir) {
            searchQuery = "";
            inputSearch.setText("");
            loadDirectory(entry.path, "");
            return;
        }
        showEntryDetailDialog(entry);
    }

    private void showEntryDetailDialog(@NonNull WindowsOperationClient.DiskFileEntry entry) {
        List<WindowsDetailDialog.Field> fields = new ArrayList<>();
        fields.add(new WindowsDetailDialog.Field(
            context.getString(R.string.windows_fm_field_path), entry.path));
        fields.add(new WindowsDetailDialog.Field(
            context.getString(R.string.windows_fm_field_partition),
            "esp".equals(currentPartition)
                ? context.getString(R.string.windows_disk_fs_part_esp)
                : context.getString(R.string.windows_disk_fs_part_windows)));
        if (!entry.isDir) {
            fields.add(new WindowsDetailDialog.Field(
                context.getString(R.string.windows_wuc_field_size), formatBytesShort(entry.size)));
        }

        List<WindowsDetailDialog.Action> actions = new ArrayList<>();
        if (!entry.isDir) {
            actions.add(new WindowsDetailDialog.Action(
                context.getString(R.string.windows_fm_preview), true,
                () -> onPreviewFile(entry)));
            actions.add(new WindowsDetailDialog.Action(
                context.getString(R.string.windows_fm_export), true,
                () -> onExportFile(entry)));
        }
        actions.add(new WindowsDetailDialog.Action(
            context.getString(R.string.windows_fm_rename), false,
            () -> showRenameDialog(entry)));
        actions.add(new WindowsDetailDialog.Action(
            context.getString(R.string.windows_fm_delete), false,
            () -> confirmDeleteEntry(entry)));
        actions.add(new WindowsDetailDialog.Action(
            context.getString(R.string.windows_reg_copy_path), false,
            () -> copyText(entry.path)));

        WindowsDetailDialog.show(context, entry.name, null, fields, actions);
    }

    private void onPreviewFile(@NonNull WindowsOperationClient.DiskFileEntry entry) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) return;
        try {
            host.runOperation(
                WindowsOperationClient.diskFsReadOp(diskId, currentPartition, entry.path, 65536),
                status -> {
                    JSONObject p = status.payload();
                    if (p == null) return;
                    boolean binary = p.optBoolean("isBinary", false);
                    boolean truncated = p.optBoolean("truncated", false);
                    String content = p.optString("content", "");
                    if (binary) {
                        host.showToast(context.getString(R.string.windows_fm_binary_notice));
                        return;
                    }
                    ScrollView sv = new ScrollView(context);
                    sv.setPadding(dp(20), dp(12), dp(20), dp(12));
                    TextView tv = new TextView(context);
                    tv.setTypeface(Typeface.MONOSPACE);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    tv.setTextIsSelectable(true);
                    String body = content.isEmpty()
                        ? fmt("(%s)", context.getString(R.string.windows_reg_empty_value))
                        : content;
                    if (truncated) {
                        body = fmt("%s\n\n\u2026 (%s)", body, context.getString(R.string.windows_fm_preview_truncated));
                    }
                    tv.setText(body);
                    sv.addView(tv);
                    new MaterialAlertDialogBuilder(context)
                        .setTitle(entry.name)
                        .setView(sv)
                        .setPositiveButton(android.R.string.ok, null)
                        .setNeutralButton(R.string.windows_fm_export, (d, w) -> onExportFile(entry))
                        .show();
                }
            );
        } catch (Exception e) {
            host.showToast(e.getMessage());
        }
    }

    private void onExportFile(@NonNull WindowsOperationClient.DiskFileEntry entry) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) return;
        host.onPickHostFolder(folder -> {
            String dest = folder.endsWith("/") ? fmt("%s%s", folder, entry.name) : fmt("%s/%s", folder, entry.name);
            try {
                host.runOperation(
                    WindowsOperationClient.diskFsExtractOp(diskId, currentPartition, entry.path, dest),
                    status -> host.showToast(context.getString(R.string.windows_fm_exported_fmt, dest))
                );
            } catch (Exception e) {
                host.showToast(e.getMessage());
            }
        });
    }

    private void showRenameDialog(@NonNull WindowsOperationClient.DiskFileEntry entry) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) return;
        TextInputLayout til = new TextInputLayout(
            context, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint(context.getString(R.string.windows_fm_rename_hint));
        TextInputEditText et = new TextInputEditText(til.getContext());
        et.setSingleLine(true);
        et.setText(entry.name);
        et.setSelection(entry.name.length());
        til.addView(et);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        box.addView(til);
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_fm_rename)
            .setMessage(entry.path)
            .setView(box)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                String newName = et.getText() == null ? "" : et.getText().toString().trim();
                if (newName.isEmpty() || newName.contains("\\") || newName.contains("/")) {
                    host.showToast(context.getString(R.string.windows_tools_invalid_params));
                    return;
                }
                String newPath = joinChildPath(parentWinPath(entry.path), newName);
                try {
                    host.runOperation(
                        WindowsOperationClient.diskFsRenameOp(diskId, currentPartition, entry.path, newPath),
                        status -> {
                            host.showToast(context.getString(R.string.windows_tools_done));
                            loadDirectory(currentPath, searchQuery);
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void confirmDeleteEntry(@NonNull WindowsOperationClient.DiskFileEntry entry) {
        String diskId = host.getSelectedDiskId();
        if (diskId == null || diskId.isEmpty()) return;
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.windows_fm_delete)
            .setMessage(context.getString(R.string.windows_fm_delete_confirm, entry.path))
            .setPositiveButton(R.string.windows_fm_delete, (d, w) -> {
                try {
                    host.runOperation(
                        WindowsOperationClient.diskFsDeleteOp(diskId, currentPartition, entry.path),
                        status -> {
                            host.showToast(context.getString(R.string.windows_tools_done));
                            loadDirectory(currentPath, searchQuery);
                        }
                    );
                } catch (Exception e) {
                    host.showToast(e.getMessage());
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void render() {
        renderBreadcrumbs();
        btnUp.setEnabled(loaded && !"\\".equals(currentPath));
        if (!loaded) {
            tvSummary.setText(R.string.windows_fm_empty_hint);
            tvEmpty.setText(R.string.windows_fm_empty_hint);
            tvEmpty.setVisibility(VISIBLE);
            boxEntries.setVisibility(GONE);
            return;
        }
        renderEntries();
    }

    private void renderBreadcrumbs() {
        boxBreadcrumbs.removeAllViews();
        int primaryColor = resolveAttrColor(androidx.appcompat.R.attr.colorPrimary);
        int subColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        int selectable = resolveSelectableBg();

        String rootLabel = "esp".equals(currentPartition) ? "ESP:\\" : "C:\\";
        boolean atRoot = "\\".equals(currentPath) || currentPath.isEmpty();
        addCrumb(rootLabel, "\\", atRoot, primaryColor, selectable);
        if (!atRoot) {
            String trimmed = currentPath.startsWith("\\") ? currentPath.substring(1) : currentPath;
            String[] parts = trimmed.split("\\\\");
            StringBuilder acc = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (parts[i].isEmpty()) continue;
                TextView sep = new TextView(context);
                sep.setText(" \u203a ");
                sep.setTextColor(subColor);
                sep.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
                boxBreadcrumbs.addView(sep);
                acc.append('\\').append(parts[i]);
                addCrumb(parts[i], acc.toString(), i == parts.length - 1, primaryColor, selectable);
            }
        }
        scrollBreadcrumbs.post(() -> scrollBreadcrumbs.fullScroll(View.FOCUS_RIGHT));
    }

    private void addCrumb(
        @NonNull String label,
        @NonNull String targetPath,
        boolean isCurrent,
        int primaryColor,
        int selectable
    ) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        tv.setPadding(dp(6), dp(4), dp(6), dp(4));
        if (isCurrent) {
            tv.setTypeface(null, Typeface.BOLD);
        } else {
            tv.setTextColor(primaryColor);
            tv.setBackgroundResource(selectable);
            tv.setClickable(true);
            tv.setFocusable(true);
            tv.setOnClickListener(v -> {
                searchQuery = "";
                inputSearch.setText("");
                loadDirectory(targetPath, "");
            });
        }
        boxBreadcrumbs.addView(tv);
    }

    private void renderEntries() {
        boxEntries.removeAllViews();
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        int dirs = 0;
        int files = 0;
        int rendered = 0;
        int selectable = resolveSelectableBg();
        int outline = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant);
        int primaryColor = resolveAttrColor(androidx.appcompat.R.attr.colorPrimary);
        int subColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);

        for (WindowsOperationClient.DiskFileEntry entry : entries) {
            if (!q.isEmpty() && !entry.name.toLowerCase(Locale.ROOT).contains(q)) continue;
            if (entry.isDir) dirs++;
            else files++;
            if (rendered >= 500) continue;
            rendered++;

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(11), dp(16), dp(11));
            row.setBackgroundResource(selectable);
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> onEntryClicked(entry));
            row.setOnLongClickListener(v -> {
                showEntryDetailDialog(entry);
                return true;
            });

            ImageView icon = new ImageView(context);
            icon.setImageResource(entry.isDir ? R.drawable.ic_folder : R.drawable.ic_file);
            icon.setColorFilter(entry.isDir ? primaryColor : subColor);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(22), dp(22));
            iconLp.setMarginEnd(dp(14));
            row.addView(icon, iconLp);

            TextView tvName = new TextView(context);
            tvName.setText(entry.name);
            tvName.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            if (entry.isDir) tvName.setTypeface(null, Typeface.BOLD);
            tvName.setMaxLines(1);
            tvName.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            row.addView(tvName, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

            TextView tvMeta = new TextView(context);
            tvMeta.setText(entry.isDir ? "\u203a" : formatBytesShort(entry.size));
            tvMeta.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            tvMeta.setTextColor(subColor);
            tvMeta.setPadding(dp(10), 0, 0, 0);
            row.addView(tvMeta);

            boxEntries.addView(row);

            View div = new View(context);
            div.setBackgroundColor(outline);
            boxEntries.addView(div, new LinearLayout.LayoutParams(MATCH_PARENT, 1));
        }

        if (rendered == 0) {
            tvEmpty.setText(q.isEmpty() ? R.string.windows_disk_fs_empty : R.string.windows_tools_empty_result);
            tvEmpty.setVisibility(VISIBLE);
            boxEntries.setVisibility(GONE);
        } else {
            tvEmpty.setVisibility(GONE);
            boxEntries.setVisibility(VISIBLE);
        }

        String summary = context.getString(R.string.windows_fm_summary_fmt, dirs, files);
        if (currentTruncated) {
            summary = fmt("%s \u00b7 %s", summary, context.getString(
                R.string.windows_disk_fs_match_summary, entries.size(), currentTotalCount));
        }
        tvSummary.setText(summary);
    }

    private void copyText(@NonNull String text) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("win_path", text));
            host.showToast(context.getString(R.string.windows_reg_path_copied));
        }
    }

    @NonNull
    private static String normalizeWinPath(@NonNull String raw) {
        String s = raw.trim().replace('/', '\\');
        if (s.isEmpty()) return "\\";
        if (!s.startsWith("\\")) s = fmt("\\%s", s);
        while (s.endsWith("\\") && s.length() > 1) s = s.substring(0, s.length() - 1);
        return s;
    }

    @NonNull
    private static String joinChildPath(@NonNull String dir, @NonNull String name) {
        String norm = normalizeWinPath(dir);
        return "\\".equals(norm) ? fmt("\\%s", name) : fmt("%s\\%s", norm, name);
    }

    @NonNull
    private static String parentWinPath(@NonNull String path) {
        String norm = normalizeWinPath(path);
        int sep = norm.lastIndexOf('\\');
        return sep <= 0 ? "\\" : norm.substring(0, sep);
    }

    @NonNull
    private static String formatBytesShort(@Nullable String rawBytes) {
        long bytes = 0L;
        if (rawBytes != null && !rawBytes.isEmpty()) {
            try {
                bytes = Long.parseLong(rawBytes.trim());
            } catch (NumberFormatException ignored) {
                return rawBytes;
            }
        }
        if (bytes < 1024L) return fmt("%d B", bytes);
        double kib = bytes / 1024.0;
        if (kib < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kib);
        double mib = kib / 1024.0;
        if (mib < 1024.0) return String.format(Locale.ROOT, "%.1f MB", mib);
        return String.format(Locale.ROOT, "%.2f GB", mib / 1024.0);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, context.getResources().getDisplayMetrics()));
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
}
