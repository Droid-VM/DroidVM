// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.WindowsOperationClient;
import cn.classfun.droidvm.lib.ui.SimpleTextWatcher;

/**
 * In-disk Windows NTFS / EFI FAT32 file &amp; directory picker dialog shared by
 * {@link WindowsDiskServiceActivity} and {@link WindowsBcdEditorActivity}.
 * Supports direct path/filename input and instant + server-side search for large directories.
 */
public final class WindowsDiskFilePickerDialog {
    private WindowsDiskFilePickerDialog() {}

    public static void show(
        @NonNull Activity activity,
        @NonNull WindowsOperationClient client,
        @NonNull String diskId,
        boolean directoriesOnly,
        @Nullable String initialPathRaw,
        @NonNull Consumer<String> onSelected
    ) {
        View dialogView = LayoutInflater.from(activity).inflate(R.layout.dialog_windows_disk_fs_picker, null);
        MaterialButtonToggleGroup togglePart = dialogView.findViewById(R.id.toggle_disk_fs_part);
        TextInputEditText inputPath = dialogView.findViewById(R.id.input_disk_fs_path);
        MaterialButton btnGo = dialogView.findViewById(R.id.btn_disk_fs_go);
        MaterialButton btnUp = dialogView.findViewById(R.id.btn_disk_fs_up);
        TextInputEditText inputSearch = dialogView.findViewById(R.id.input_disk_fs_search);
        LinearProgressIndicator progress = dialogView.findViewById(R.id.progress_disk_fs);
        TextView tvStatus = dialogView.findViewById(R.id.tv_disk_fs_status);
        LinearLayout boxEntries = dialogView.findViewById(R.id.box_disk_fs_entries);

        String cleanInitial = normalizeWinPath(initialPathRaw == null ? "" : initialPathRaw);
        String initialPartition = cleanInitial.toLowerCase(Locale.ROOT).startsWith("\\efi")
            ? "esp"
            : "windows";
        String initialDir;
        if (cleanInitial.isEmpty() || "\\".equals(cleanInitial)) {
            initialDir = "\\";
        } else if (directoriesOnly) {
            initialDir = cleanInitial;
        } else {
            initialDir = parentWinPath(cleanInitial);
        }

        final String[] currentPartition = {initialPartition};
        final String[] currentDir = {initialDir};
        final String[] searchQuery = {""};
        final String[] loadedRemoteQuery = {""};
        final boolean[] currentTruncated = {false};
        final int[] currentTotalCount = {0};
        final List<WindowsOperationClient.DiskFileEntry> loadedEntries = new ArrayList<>();
        final AtomicInteger loadSeq = new AtomicInteger(0);
        final Handler handler = new Handler(Looper.getMainLooper());
        final Runnable[] pendingRemoteSearch = {null};
        final AlertDialog[] dialogRef = new AlertDialog[1];

        inputPath.setText(cleanInitial.isEmpty() ? initialDir : cleanInitial);

        Runnable[] renderEntries = new Runnable[1];
        Runnable[] loadCurrentDir = new Runnable[1];

        renderEntries[0] = () -> {
            boxEntries.removeAllViews();
            String q = searchQuery[0].trim().toLowerCase(Locale.ROOT);
            int rendered = 0;
            int selectableBg = resolveAttrRes(activity, android.R.attr.selectableItemBackground);
            int secondaryColor = resolveAttrColor(
                activity, com.google.android.material.R.attr.colorOnSurfaceVariant);

            for (WindowsOperationClient.DiskFileEntry entry : loadedEntries) {
                if (directoriesOnly && !entry.isDir) continue;
                if (!q.isEmpty() && !entry.name.toLowerCase(Locale.ROOT).contains(q)) continue;
                if (rendered >= 400) break;
                rendered++;

                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackgroundResource(selectableBg);
                row.setPadding(dp(activity, 8), dp(activity, 10), dp(activity, 8), dp(activity, 10));

                ImageView icon = new ImageView(activity);
                icon.setImageResource(entry.isDir ? R.drawable.ic_folder : R.drawable.ic_file);
                LinearLayout.LayoutParams iconLp =
                    new LinearLayout.LayoutParams(dp(activity, 20), dp(activity, 20));
                iconLp.setMarginEnd(dp(activity, 12));
                row.addView(icon, iconLp);

                TextView nameView = new TextView(activity);
                nameView.setText(entry.name);
                nameView.setSingleLine(true);
                nameView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                if (entry.isDir) {
                    nameView.setTypeface(null, Typeface.BOLD);
                }
                row.addView(nameView, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

                if (!entry.isDir) {
                    TextView sizeView = new TextView(activity);
                    sizeView.setText(formatBytesShort(entry.size));
                    sizeView.setTextColor(secondaryColor);
                    sizeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    LinearLayout.LayoutParams sizeLp =
                        new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
                    sizeLp.setMarginStart(dp(activity, 8));
                    row.addView(sizeView, sizeLp);
                }

                row.setOnClickListener(v -> {
                    if (entry.isDir) {
                        currentDir[0] = entry.path;
                        searchQuery[0] = "";
                        inputSearch.setText("");
                        inputPath.setText(entry.path);
                        loadCurrentDir[0].run();
                    } else {
                        onSelected.accept(entry.path);
                        if (dialogRef[0] != null) dialogRef[0].dismiss();
                    }
                });
                boxEntries.addView(row);
            }

            if (rendered == 0) {
                tvStatus.setVisibility(VISIBLE);
                tvStatus.setText(q.isEmpty()
                    ? R.string.windows_disk_fs_empty
                    : R.string.windows_tools_empty_result);
            } else if (currentTruncated[0] || !q.isEmpty()) {
                tvStatus.setVisibility(VISIBLE);
                tvStatus.setText(activity.getString(
                    R.string.windows_disk_fs_match_summary,
                    rendered,
                    Math.max(currentTotalCount[0], loadedEntries.size())
                ));
            } else {
                tvStatus.setVisibility(GONE);
            }
        };

        loadCurrentDir[0] = () -> {
            final int seq = loadSeq.incrementAndGet();
            final String part = currentPartition[0];
            final String dir = currentDir[0];
            final String query = searchQuery[0].trim();
            btnUp.setEnabled(!"\\".equals(dir));
            progress.setVisibility(VISIBLE);
            tvStatus.setVisibility(VISIBLE);
            tvStatus.setText(R.string.windows_disk_fs_loading);
            boxEntries.removeAllViews();

            runOnPool(() -> {
                try {
                    WindowsOperationClient.Task task = client.start(
                        WindowsOperationClient.listDiskFilesOp(diskId, part, dir, query)
                    );
                    WindowsOperationClient.Status terminal = client.await(task, null);
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed() || loadSeq.get() != seq) return;
                        progress.setVisibility(GONE);
                        if (!terminal.succeeded()) {
                            if (!"\\".equals(dir) && query.isEmpty()) {
                                currentDir[0] = "\\";
                                inputPath.setText("\\");
                                loadCurrentDir[0].run();
                                return;
                            }
                            String err = terminal.message != null && !terminal.message.isEmpty()
                                ? terminal.message
                                : activity.getString(R.string.windows_tools_empty_result);
                            loadedEntries.clear();
                            tvStatus.setVisibility(VISIBLE);
                            tvStatus.setText(err);
                            return;
                        }
                        WindowsOperationClient.DiskFiles listing = terminal.diskFiles();
                        loadedRemoteQuery[0] = query;
                        loadedEntries.clear();
                        if (listing != null) {
                            currentDir[0] = listing.path.isEmpty() ? "\\" : listing.path;
                            currentTruncated[0] = listing.truncated;
                            currentTotalCount[0] = listing.totalCount;
                            loadedEntries.addAll(listing.entries);
                        } else {
                            currentTruncated[0] = false;
                            currentTotalCount[0] = 0;
                        }
                        if (directoriesOnly || inputPath.getText() == null
                            || inputPath.getText().toString().trim().isEmpty()) {
                            inputPath.setText(currentDir[0]);
                        }
                        btnUp.setEnabled(!"\\".equals(currentDir[0]));
                        renderEntries[0].run();
                    });
                } catch (Exception e) {
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed() || loadSeq.get() != seq) return;
                        progress.setVisibility(GONE);
                        tvStatus.setVisibility(VISIBLE);
                        tvStatus.setText(e.getMessage() != null ? e.getMessage() : "Error");
                    });
                }
            });
        };

        Runnable navigateTypedPath = () -> {
            String raw = inputPath.getText() == null ? "" : inputPath.getText().toString().trim();
            String norm = normalizeWinPath(raw);
            if (norm.isEmpty()) norm = "\\";
            // If user typed a file name without backslash, resolve relative to currentDir
            if (!raw.contains("\\") && !raw.contains("/")) {
                norm = "\\".equals(currentDir[0]) ? fmt("\\%s", raw) : fmt("%s\\%s", currentDir[0], raw);
            }
            if (!directoriesOnly && looksLikeFileName(norm)) {
                currentDir[0] = parentWinPath(norm);
                String leaf = leafName(norm);
                searchQuery[0] = leaf;
                inputSearch.setText(leaf);
                inputPath.setText(norm);
            } else {
                currentDir[0] = norm;
                searchQuery[0] = "";
                inputSearch.setText("");
                inputPath.setText(norm);
            }
            loadCurrentDir[0].run();
        };

        btnGo.setOnClickListener(v -> navigateTypedPath.run());
        inputPath.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard(activity, v);
                navigateTypedPath.run();
                return true;
            }
            return false;
        });

        inputSearch.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String next = s == null ? "" : s.toString();
                if (next.equals(searchQuery[0])) return;
                searchQuery[0] = next;
                renderEntries[0].run();
                if (pendingRemoteSearch[0] != null) {
                    handler.removeCallbacks(pendingRemoteSearch[0]);
                    pendingRemoteSearch[0] = null;
                }
                // For large truncated directories (e.g. \Windows\System32), or when clearing a server-filtered view, run server-side filter too
                if (currentTruncated[0] || !loadedRemoteQuery[0].isEmpty() || loadedEntries.size() >= 400) {
                    pendingRemoteSearch[0] = () -> loadCurrentDir[0].run();
                    handler.postDelayed(pendingRemoteSearch[0], 350L);
                }
            }
        });
        inputSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard(activity, v);
                if (pendingRemoteSearch[0] != null) {
                    handler.removeCallbacks(pendingRemoteSearch[0]);
                    pendingRemoteSearch[0] = null;
                }
                loadCurrentDir[0].run();
                return true;
            }
            return false;
        });

        togglePart.check("esp".equals(initialPartition) ? R.id.btn_disk_fs_part_esp : R.id.btn_disk_fs_part_win);
        togglePart.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            String nextPart = checkedId == R.id.btn_disk_fs_part_esp ? "esp" : "windows";
            if (!nextPart.equals(currentPartition[0])) {
                currentPartition[0] = nextPart;
                currentDir[0] = "\\";
                searchQuery[0] = "";
                inputSearch.setText("");
                inputPath.setText("\\");
                loadCurrentDir[0].run();
            }
        });
        btnUp.setOnClickListener(v -> {
            currentDir[0] = parentWinPath(currentDir[0]);
            searchQuery[0] = "";
            inputSearch.setText("");
            inputPath.setText(currentDir[0]);
            loadCurrentDir[0].run();
        });

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
            .setTitle(directoriesOnly ? R.string.windows_disk_fs_title_dir : R.string.windows_disk_fs_title_file)
            .setView(dialogView)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(
                directoriesOnly ? R.string.windows_disk_fs_select_dir : android.R.string.ok,
                (d, w) -> {
                    String typed = inputPath.getText() == null ? "" : inputPath.getText().toString().trim();
                    String chosen;
                    if (typed.isEmpty()) {
                        chosen = currentDir[0];
                    } else if (!typed.contains("\\") && !typed.contains("/")) {
                        chosen = "\\".equals(currentDir[0]) ? fmt("\\%s", typed) : fmt("%s\\%s", currentDir[0], typed);
                    } else {
                        chosen = normalizeWinPath(typed);
                    }
                    if (!directoriesOnly && (chosen.isEmpty() || "\\".equals(chosen))) {
                        Toast.makeText(activity, R.string.windows_tools_invalid_params, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    onSelected.accept(chosen);
                }
            );
        AlertDialog dialog = builder.show();
        dialog.setOnDismissListener(d -> {
            if (pendingRemoteSearch[0] != null) handler.removeCallbacks(pendingRemoteSearch[0]);
        });
        dialogRef[0] = dialog;
        loadCurrentDir[0].run();
    }

    private static void hideKeyboard(@NonNull Context context, @NonNull View view) {
        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    @NonNull
    private static String normalizeWinPath(@NonNull String raw) {
        String s = raw.trim().replace('/', '\\');
        if (s.isEmpty()) return "";
        if (!s.startsWith("\\")) s = fmt("\\%s", s);
        while (s.endsWith("\\") && s.length() > 1) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static boolean looksLikeFileName(@NonNull String path) {
        String leaf = leafName(path);
        int dot = leaf.lastIndexOf('.');
        return dot > 0 && dot < leaf.length() - 1;
    }

    @NonNull
    private static String leafName(@NonNull String path) {
        int sep = path.lastIndexOf('\\');
        return sep >= 0 ? path.substring(sep + 1) : path;
    }

    @NonNull
    private static String parentWinPath(@NonNull String path) {
        String normalized = path.trim().replace('/', '\\');
        while (normalized.endsWith("\\") && normalized.length() > 1) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        int lastSep = normalized.lastIndexOf('\\');
        if (lastSep <= 0) return "\\";
        return normalized.substring(0, lastSep);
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

    private static int dp(@NonNull Activity activity, int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, activity.getResources().getDisplayMetrics()
        ));
    }

    private static int resolveAttrColor(@NonNull Activity activity, int attr) {
        TypedValue tv = new TypedValue();
        activity.getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    private static int resolveAttrRes(@NonNull Activity activity, int attr) {
        TypedValue tv = new TypedValue();
        activity.getTheme().resolveAttribute(attr, tv, true);
        return tv.resourceId;
    }
}
