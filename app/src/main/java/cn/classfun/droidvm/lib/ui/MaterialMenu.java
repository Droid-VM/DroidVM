// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListPopupWindow;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.IdRes;
import androidx.annotation.MenuRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.shape.MaterialShapeDrawable;
import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.ArrayList;
import java.util.List;

import cn.classfun.droidvm.R;

public final class MaterialMenu {
    private final Context context;
    private final View anchor;
    private final Menu menu;
    private final MenuInflater menuInflater;
    private final ListPopupWindow popup;
    private MenuItem.OnMenuItemClickListener listener;
    private int gravity = Gravity.NO_GRAVITY;
    private View headerView;

    public MaterialMenu(@NonNull Context context, @NonNull View anchor) {
        this.context = context;
        this.anchor = anchor;
        var helper = new PopupMenu(context, anchor);
        this.menu = helper.getMenu();
        this.menuInflater = helper.getMenuInflater();
        this.popup = new ListPopupWindow(context);
        popup.setAnchorView(anchor);
        popup.setModal(true);
    }

    @NonNull
    public Menu getMenu() {
        return menu;
    }

    public void setItemVisible(@IdRes int id, boolean visible) {
        var item = menu.findItem(id);
        if (item != null) item.setVisible(visible);
    }

    public void inflate(@MenuRes int menuRes) {
        menuInflater.inflate(menuRes, menu);
    }

    public void setOnMenuItemClickListener(
        @Nullable MenuItem.OnMenuItemClickListener listener
    ) {
        this.listener = listener;
    }

    /**
     * Custom view rendered above the menu list inside the popup (ListPopupWindow prompt view) -
     * e.g. a segmented input-mode selector. Set before {@link #show()}.
     */
    public void setHeaderView(@Nullable View header) {
        this.headerView = header;
    }

    /** Closes the popup; header-view controls use this after handling a selection. */
    public void dismiss() {
        popup.dismiss();
    }

    @SuppressWarnings("unused")
    public void setGravity(int gravity) {
        this.gravity = gravity;
    }

    public void show() {
        preparePopup();
        popup.setDropDownGravity(gravity);
        showPopup();
    }

    public void showAtTouch(float x, float y) {
        int contentWidth = preparePopup();
        // rawX and the anchor position are physical screen coordinates, including in RTL.
        popup.setDropDownGravity(x == 0 ? Gravity.START : Gravity.LEFT);
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        if (x != 0) {
            int offset = (int) x - loc[0] - contentWidth / 2;
            popup.setHorizontalOffset(offset);
        }
        if (y != 0) {
            int offset = (int) y - loc[1] - anchor.getHeight();
            popup.setVerticalOffset(offset);
        }
        showPopup();
    }

    private int preparePopup() {
        var items = collectItems();
        var hasIcons = items.stream().anyMatch(i -> i.icon != null);
        var adapter = new MenuAdapter(context, items, hasIcons);
        popup.setAdapter(adapter);
        Rect frame = new Rect();
        anchor.getWindowVisibleDisplayFrame(frame);
        int widthLimit = anchor.getRootView().getWidth();
        if (frame.width() > 0 && widthLimit > 0) widthLimit = Math.min(widthLimit, frame.width());
        if (widthLimit <= 0) widthLimit = Math.max(1, frame.width());
        int width = Math.min(measureContentWidth(adapter), widthLimit);
        if (headerView != null) {
            int atMost = View.MeasureSpec.makeMeasureSpec(widthLimit, View.MeasureSpec.AT_MOST);
            int natural = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            headerView.measure(atMost, natural);
            width = Math.max(width, headerView.getMeasuredWidth());
            popup.setPromptPosition(ListPopupWindow.POSITION_PROMPT_ABOVE);
            popup.setPromptView(headerView);
        }
        popup.setBackgroundDrawable(createMaterial3Background());
        popup.setContentWidth(width);
        // Let the platform measure the list in the available space above or below
        // the anchor, including when the keyboard shortens the window.
        popup.setHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        popup.setOnItemClickListener((parent, view, position, id) -> {
            popup.dismiss();
            if (listener != null && position < items.size())
                listener.onMenuItemClick(items.get(position).menuItem);
        });
        return width;
    }

    private void showPopup() {
        popup.show();
        applyListViewStyle();
    }

    @NonNull
    private List<MenuEntry> collectItems() {
        var result = new ArrayList<MenuEntry>();
        for (int i = 0; i < menu.size(); i++) {
            var item = menu.getItem(i);
            if (!item.isVisible()) continue;
            var title = item.getTitle();
            result.add(new MenuEntry(
                item,
                title != null ? title.toString() : "",
                item.getIcon()
            ));
        }
        return result;
    }

    private int measureContentWidth(@NonNull BaseAdapter adapter) {
        int maxWidth = 0;
        int widthSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        var parent = anchor instanceof ViewGroup ?
            (ViewGroup) anchor : (ViewGroup) anchor.getParent();
        for (int i = 0; i < adapter.getCount(); i++) {
            var view = adapter.getView(i, null, parent);
            view.measure(widthSpec, heightSpec);
            maxWidth = Math.max(maxWidth, view.getMeasuredWidth());
        }
        float density = context.getResources().getDisplayMetrics().density;
        int minWidth = (int) (196 * density);
        int maxAllowed = (int) (280 * density);
        int hPad = (int) (16 * density);
        return Math.min(Math.max(maxWidth + hPad, minWidth), maxAllowed);
    }

    @NonNull
    private Drawable createMaterial3Background() {
        float density = context.getResources().getDisplayMetrics().density;
        float cornerSize = 16 * density;
        var shape = new ShapeAppearanceModel.Builder()
            .setAllCornerSizes(cornerSize)
            .build();
        var bg = new MaterialShapeDrawable(shape);
        int colorAttr = com.google.android.material.R.attr.colorSurfaceContainer;
        try (var ta = context.obtainStyledAttributes(new int[]{colorAttr})) {
            int surfaceColor = ta.getColor(0, 0xFFFFFFFF);
            bg.setFillColor(ColorStateList.valueOf(surfaceColor));
        }
        int verticalPadding = Math.round(8 * density);
        bg.setPadding(0, verticalPadding, 0, verticalPadding);
        bg.setElevation(8 * density);
        return bg;
    }

    private void applyListViewStyle() {
        var listView = popup.getListView();
        if (listView == null) return;
        listView.setPadding(0, 0, 0, 0);
        listView.setClipToPadding(false);
        listView.setDivider(null);
        listView.setDividerHeight(0);
    }

    @NonNull
    public static MenuItem setupToolbarMenu(
        @NonNull MaterialToolbar toolbar,
        @MenuRes int menuId,
        @Nullable MenuItem.OnMenuItemClickListener listener
    ) {
        return setupToolbarMenu(toolbar, menuId, listener, null);
    }

    public static MenuItem setupToolbarMenu(
        @NonNull MaterialToolbar toolbar,
        @MenuRes int menuId,
        @Nullable MenuItem.OnMenuItemClickListener listener,
        @Nullable java.util.function.Consumer<Menu> prepare
    ) {
        var id = View.generateViewId();
        var menu = toolbar.getMenu();
        var item = menu.add(0, id, 0, R.string.menu);
        item.setIcon(R.drawable.ic_more_vert);
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        toolbar.setOnMenuItemClickListener(mi -> {
            if (mi.getItemId() == id) {
                var ctx = toolbar.getContext();
                var anchor = toolbar.findViewById(id);
                var popup = new MaterialMenu(ctx, anchor);
                popup.inflate(menuId);
                if (prepare != null) prepare.accept(popup.getMenu());
                popup.setOnMenuItemClickListener(listener);
                popup.show();
                return true;
            }
            return false;
        });
        return item;
    }

    private static final class MenuEntry {
        final MenuItem menuItem;
        final String title;
        final Drawable icon;

        MenuEntry(MenuItem menuItem, String title, Drawable icon) {
            this.menuItem = menuItem;
            this.title = title;
            this.icon = icon;
        }
    }

    private static final class MenuAdapter extends BaseAdapter {
        private final Context context;
        private final List<MenuEntry> items;
        private final boolean hasIcons;

        MenuAdapter(
            @NonNull Context context,
            @NonNull List<MenuEntry> items,
            boolean hasIcons
        ) {
            this.context = context;
            this.items = items;
            this.hasIcons = hasIcons;
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public MenuEntry getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public boolean isEnabled(int position) {
            return items.get(position).menuItem.isEnabled();
        }

        @NonNull
        @Override
        public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                var inf = LayoutInflater.from(context);
                convertView = inf.inflate(R.layout.item_material_menu, parent, false);
                holder = new ViewHolder(convertView);
                convertView.setTag(holder);
            } else {
                holder = (ViewHolder) convertView.getTag();
            }
            var entry = items.get(position);
            holder.title.setText(entry.title);
            if (!hasIcons) {
                holder.icon.setVisibility(View.GONE);
            } else if (entry.icon != null) {
                holder.icon.setImageDrawable(entry.icon);
                holder.icon.setVisibility(View.VISIBLE);
            } else {
                holder.icon.setImageDrawable(null);
                holder.icon.setVisibility(View.INVISIBLE);
            }
            convertView.setEnabled(entry.menuItem.isEnabled());
            convertView.setAlpha(entry.menuItem.isEnabled() ? 1f : 0.38f);
            return convertView;
        }

        private static final class ViewHolder {
            final ImageView icon;
            final TextView title;

            ViewHolder(@NonNull View view) {
                icon = view.findViewById(R.id.menu_icon);
                title = view.findViewById(R.id.menu_title);
            }
        }
    }
}
