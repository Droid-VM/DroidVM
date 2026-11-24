// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.main.disk;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument;
import androidx.annotation.MenuRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.store.disk.DiskConfig;
import cn.classfun.droidvm.lib.store.disk.DiskStore;
import cn.classfun.droidvm.lib.ui.MaterialMenu;
import cn.classfun.droidvm.lib.ui.ReadableWidth;
import cn.classfun.droidvm.ui.disk.action.DiskActionDialog;
import cn.classfun.droidvm.ui.disk.info.DiskInfoActivity;
import cn.classfun.droidvm.ui.main.base.list.MainListFragment;

public final class MainDiskFragment extends MainListFragment<DiskConfig, DiskStore, DiskAdapter> {
    private ActivityResultLauncher<String[]> filePicker;
    private DiskActionDialog dialog;

    public MainDiskFragment() {
        super(DiskAdapter.class);
    }

    /**
     * Disks are a tree of overlays, drawn as indented rows that only read top to bottom, so they
     * stay one column; on a wide window that column is kept to a readable width instead.
     */
    @NonNull
    @Override
    protected RecyclerView.LayoutManager createLayoutManager(@NonNull Context context) {
        ReadableWidth.attach(requireView().findViewById(R.id.rv_list), ReadableWidth.DEFAULT_MAX_DP);
        return new LinearLayoutManager(context);
    }

    @Override
    protected int getLayoutResId() {
        return R.layout.fragment_main_disk;
    }

    @Override
    public int getTitleResId() {
        return R.string.nav_disk;
    }

    @Override
    public @MenuRes int getCustomMenuResId() {
        return R.menu.menu_main_disk;
    }

    @Override
    public void onFabClick(@NonNull View v) {
        var pop = new MaterialMenu(requireContext(), v);
        pop.inflate(R.menu.menu_disk_add);
        pop.setOnMenuItemClickListener(dialog::onImportItemSelected);
        pop.show();
    }

    @NonNull
    @Override
    protected Class<? extends Activity> getInfoActivity() {
        return DiskInfoActivity.class;
    }

    @Override
    protected int getItemMenuResId(@NonNull DiskConfig config) {
        return DiskActionDialog.getMenuResId(config);
    }

    @Override
    protected void onPrepareItemMenu(@NonNull DiskConfig config, @NonNull MaterialMenu menu) {
        // Reset is for writable leaf overlays only; a base with overlays never shows it.
        menu.setItemVisible(R.id.menu_disk_reset,
            config.getParentId() != null && !adapter.items.hasChildren(config.getId()));
    }

    @Override
    protected boolean onMenuClicked(@NonNull DiskConfig config, @NonNull MenuItem item) {
        return dialog.diskMenuOnClick(config, item.getItemId());
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Runnable onPicker = () -> filePicker.launch(new String[]{"*/*"});
        dialog = new DiskActionDialog(requireContext(), this::refreshView, onPicker);
        filePicker = registerForActivityResult(
            new OpenDocument(), uri -> dialog.onFileImported(uri)
        );
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        // Enables collapse persistence for the overlay tree.
        adapter.attachContext(requireContext());
    }
}
