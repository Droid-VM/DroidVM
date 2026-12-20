// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.main;

import static android.content.Intent.ACTION_VIEW;
import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static java.util.Objects.requireNonNull;
import static cn.classfun.droidvm.lib.Constants.GITHUB_ISSUE_URL;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;

import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.CheckBox;
import android.widget.LinearLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.CollapsingToolbarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.navigationrail.NavigationRailView;

import java.util.Map;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.daemon.DaemonHelper;
import cn.classfun.droidvm.lib.run.ExecutionMode;
import cn.classfun.droidvm.lib.run.shizuku.ShizukuManager;
import cn.classfun.droidvm.lib.ui.AdaptiveAppBarLayout;
import cn.classfun.droidvm.lib.ui.ReadableWidth;
import cn.classfun.droidvm.lib.ui.SwipeableTabActivity;
import cn.classfun.droidvm.lib.ui.UIContext;
import cn.classfun.droidvm.lib.utils.AssetUtils;
import cn.classfun.droidvm.ui.SplashActivity;
import cn.classfun.droidvm.ui.logs.LogsActivity;
import cn.classfun.droidvm.ui.main.base.MainBaseFragment;
import cn.classfun.droidvm.ui.main.base.MainFragmentEnum;

public final class MainActivity extends SwipeableTabActivity {
    private static final String TAG = "MainActivity";
    private static final String KEY_ACTIVE = "active_tag";
    private static final String KEY_HIDE_TEST_WARNING = "hide_test_warning";
    /** What activity_main.xml reserves under the pages for the bottom bar. */
    private static final int BOTTOM_NAV_HEIGHT_DP = 80;
    /** The add button's distance from the bottom edge, above the bottom bar when it shows. */
    private static final int FAB_MARGIN_DP = 24;
    private FloatingActionButton fab;
    private CollapsingToolbarLayout collapsingToolbar;
    private AdaptiveAppBarLayout appBarLayout;
    private DaemonHelper daemon;
    private FragmentManager fm;
    private BottomNavigationView bottomNav;
    /** The bottom bar's stand-in on a wide window; both carry the same menu and selection. */
    private NavigationRailView navRail;
    /** Set while one navigation view's selection is copied to the other. */
    private boolean syncingNav = false;
    private MaterialToolbar toolbar;
    private boolean isSwipeSwitching = false;
    private MainFragmentEnum activeFragment;
    private Map<MainFragmentEnum, MainBaseFragment> fragments = null;
    private static final long SHIZUKU_BINDER_WAIT_MS = 1500L;
    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    private boolean shizukuListenerRegistered = false;
    private boolean shizukuOfflineDialogShowing = false;
    private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener shizukuLaunchListener =
        (requestCode, grantResult) -> {
            if (requestCode != ShizukuManager.REQUEST_CODE_PERMISSION_MAIN) return;
            if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                launchDaemon();
            }
        };

    private final AppBarLayout.Behavior appBarBehavior = new AppBarLayout.Behavior() {
        @Override
        public boolean onStartNestedScroll(
            @NonNull CoordinatorLayout parent,
            @NonNull AppBarLayout child,
            @NonNull View directTargetChild,
            @NonNull View target,
            int axes, int type
        ) {
            super.onStartNestedScroll(
                parent, child,
                directTargetChild,
                target, axes, type
            );
            return (axes & ViewCompat.SCROLL_AXIS_VERTICAL) != 0;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        toolbar = findViewById(R.id.toolbar);
        collapsingToolbar = findViewById(R.id.collapsing_toolbar);
        appBarLayout = findViewById(R.id.app_bar);
        fab = findViewById(R.id.fab_add);
        bottomNav = findViewById(R.id.bottom_nav);
        navRail = findViewById(R.id.nav_rail);
        // The rail's width is only known once it is laid out; the content follows it.
        navRail.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) updateNavigationInsets();
        });
        bottomNav.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) updateNavigationInsets();
        });
        applyNavigationLayout(getResources().getConfiguration());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                moveTaskToBack(true);
            }
        });
        initSwipeHelper();
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuLaunchListener);
            shizukuListenerRegistered = true;
        } catch (Throwable ignored) {
        }
        initialize(savedInstanceState);
    }

    @Override
    protected void onDestroy() {
        if (shizukuListenerRegistered) {
            try {
                rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuLaunchListener);
            } catch (Throwable ignored) {
            }
            shizukuListenerRegistered = false;
        }
        super.onDestroy();
    }

    @NonNull
    private MainBaseFragment getFragment(@NonNull MainFragmentEnum id) {
        return requireNonNull(requireNonNull(fragments).get(id));
    }

    @Override
    public int getTabCount() {
        return fragments.size();
    }

    @Override
    public int getCurrentTabIndex() {
        return activeFragment.ordinal();
    }

    @NonNull
    @Override
    public View getTabView(int index) {
        return getFragment(MainFragmentEnum.fromIndex(index)).requireView();
    }

    @Override
    public void onTabSwitchedByDrag(int newIndex) {
        if (newIndex != activeFragment.ordinal()) {
            requireNonNull(fragments);
            var newFragId = MainFragmentEnum.fromIndex(newIndex);
            var oldFrag = getFragment(activeFragment);
            var newFrag = getFragment(newFragId);
            fm.beginTransaction().hide(oldFrag).show(newFrag).commitNow();
            activeFragment = newFragId;
        }
        var curFragment = getFragment(activeFragment);
        collapsingToolbar.setTitle(getString(curFragment.getTitleResId()));
        isSwipeSwitching = true;
        selectNavItem(activeFragment.getNavId());
        isSwipeSwitching = false;
        appBarLayout.expandIfRoomy(true);
    }

    private void initialize(Bundle savedInstanceState) {
        var ui = UIContext.fromActivity(this);
        this.daemon = new DaemonHelper(ui);
        setSupportActionBar(toolbar);
        toolbar.setNavigationIcon(R.drawable.ic_logs);
        toolbar.setNavigationContentDescription(R.string.logs_title);
        toolbar.setNavigationOnClickListener(v ->
                startActivity(new Intent(this, LogsActivity.class))
        );
        var appBarParams = (CoordinatorLayout.LayoutParams) appBarLayout.getLayoutParams();
        appBarParams.setBehavior(appBarBehavior);
        fm = getSupportFragmentManager();
        if (savedInstanceState == null) {
            fragments = MainFragmentEnum.createFragments();
            var trans = fm.beginTransaction();
            for (var id : fragments.keySet()) {
                var fragment = requireNonNull(fragments.get(id));
                trans.add(R.id.main_container, fragment, id.name());
                if (fragment.isDefaultHide())
                    trans.hide(fragment);
                else
                    activeFragment = id;
            }
            trans.commit();
        } else {
            fragments = MainFragmentEnum.loadFragments(fm);
            var defaultId = MainFragmentEnum.DEFAULT;
            var activeTag = savedInstanceState.getString(KEY_ACTIVE, defaultId.name());
            var activeId = MainFragmentEnum.fromTag(activeTag);
            activeFragment = activeId != null ? activeId : defaultId;
        }
        var curFragment = getFragment(activeFragment);
        selectNavItem(activeFragment.getNavId());
        collapsingToolbar.setTitle(getString(curFragment.getTitleResId()));
        updateFab(curFragment.isShowFab());
        bottomNav.setOnItemSelectedListener(this::bottomNavOnItemSelected);
        navRail.setOnItemSelectedListener(this::bottomNavOnItemSelected);
        findViewById(R.id.main_container).post(() ->
            swipeHelper.setTabImmediate(activeFragment.ordinal())
        );
        if (showTestBuildWarning())
            launchDaemon();
    }

    private boolean bottomNavOnItemSelected(@NonNull MenuItem item) {
        if (syncingNav) return true;
        var id = MainFragmentEnum.fromNavId(item.getItemId());
        if (id == null) return false;
        selectNavItem(item.getItemId());
        var target = getFragment(id);
        collapsingToolbar.setTitle(getString(target.getTitleResId()));
        appBarLayout.expandIfRoomy(true);
        updateFab(target.isShowFab());
        if (isSwipeSwitching) return true;
        if (id != activeFragment) {
            var oldFrag = getFragment(activeFragment);
            int direction = Integer.compare(id.ordinal(), activeFragment.ordinal());
            activeFragment = id;
            swipeHelper.animateToTab(id.ordinal(), direction, () ->
                fm.beginTransaction()
                    .hide(oldFrag)
                    .show(target)
                    .commitNow()
            );
        }
        return true;
    }

    /** Shows {@code navId} as selected on both the bottom bar and the rail, without re-firing. */
    private void selectNavItem(int navId) {
        boolean was = syncingNav;
        syncingNav = true;
        try {
            if (bottomNav.getSelectedItemId() != navId) bottomNav.setSelectedItemId(navId);
            if (navRail.getSelectedItemId() != navId) navRail.setSelectedItemId(navId);
        } finally {
            syncingNav = was;
        }
        // A swipe sets isSwipeSwitching and only wants the selection shown; a tap on either
        // view goes on to switch pages in bottomNavOnItemSelected.
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Rotations and window resizes do not recreate this activity (configChanges).
        applyNavigationLayout(newConfig);
    }

    /**
     * A side rail on a wide landscape window (a tablet or a phone held sideways), the bottom bar
     * otherwise, upright tablets included. The page container, the app bar and the add button make room for whichever is
     * showing.
     */
    private void applyNavigationLayout(@NonNull Configuration config) {
        boolean rail = ReadableWidth.wantsNavRail(config);
        bottomNav.setVisibility(rail ? GONE : VISIBLE);
        navRail.setVisibility(rail ? VISIBLE : GONE);
        updateNavigationInsets();
    }

    private void updateNavigationInsets() {
        boolean rail = navRail.getVisibility() == VISIBLE;
        int start = rail ? navRail.getWidth() : 0;
        var container = findViewById(R.id.main_container);
        var containerParams = (ViewGroup.MarginLayoutParams) container.getLayoutParams();
        int bottom = rail ? 0 : bottomNav.getHeight();
        if (!rail && bottom == 0) bottom = ReadableWidth.dp(this, BOTTOM_NAV_HEIGHT_DP);
        if (containerParams.getMarginStart() != start || containerParams.bottomMargin != bottom) {
            containerParams.setMarginStart(start);
            containerParams.bottomMargin = bottom;
            container.setLayoutParams(containerParams);
        }
        var appBarParams = (ViewGroup.MarginLayoutParams) appBarLayout.getLayoutParams();
        if (appBarParams.getMarginStart() != start) {
            appBarParams.setMarginStart(start);
            appBarLayout.setLayoutParams(appBarParams);
        }
        var fabParams = (ViewGroup.MarginLayoutParams) fab.getLayoutParams();
        int fabBottom = bottom + ReadableWidth.dp(this, FAB_MARGIN_DP);
        if (fabParams.bottomMargin != fabBottom) {
            fabParams.bottomMargin = fabBottom;
            fab.setLayoutParams(fabParams);
        }
    }

    private void launchDaemon() {
        runOnPool(() -> {
            if (ExecutionMode.isAdbMode()) {
                ShizukuManager.waitForBinder(SHIZUKU_BINDER_WAIT_MS);
                if (!ShizukuManager.isAvailable()) {
                    Log.w(TAG, "ADB mode active but Shizuku is not running");
                    runOnUiThread(this::showShizukuOfflineDialog);
                    return;
                }
                if (!ShizukuManager.isGranted()) {
                    Log.i(TAG, "ADB mode active; requesting Shizuku permission");
                    runOnUiThread(() -> ShizukuManager.requestPermission(
                        ShizukuManager.REQUEST_CODE_PERMISSION_MAIN));
                    return;
                }
                if (ShizukuManager.ensureService() == null) {
                    Log.w(TAG, "Failed to bind Shizuku shell service");
                    runOnUiThread(this::showShizukuOfflineDialog);
                    return;
                }
                var appCtx = getApplicationContext();
                AssetUtils.extractBinaries(appCtx);
                AssetUtils.extractLibraries(appCtx);
                if (AssetUtils.needsExtractPrebuilt(appCtx)) {
                    Log.i(TAG, "Extracting deferred prebuilt assets in ADB mode");
                    try {
                        AssetUtils.extractPrebuilt(appCtx);
                    } catch (Exception e) {
                        Log.e(TAG, "Failed to extract deferred prebuilt assets", e);
                    }
                }
            }
            if (!DaemonHelper.isDaemonRunning()) {
                Log.i(TAG, "Starting droidvmd...");
                daemon.startDaemon();
            } else {
                Log.d(TAG, "droidvmd already running");
            }
        });
    }

    private void showShizukuOfflineDialog() {
        if (isFinishing() || isDestroyed() || shizukuOfflineDialogShowing) return;
        shizukuOfflineDialogShowing = true;
        var builder = new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.adb_shizuku_offline_title)
            .setMessage(R.string.setup_adb_not_running)
            .setPositiveButton(R.string.adb_shizuku_retry, (d, w) -> launchDaemon())
            .setNegativeButton(R.string.adb_shizuku_switch_root, (d, w) -> {
                ExecutionMode.set(getApplicationContext(), ExecutionMode.ROOT);
                launchDaemon();
            })
            .setOnDismissListener(d -> shizukuOfflineDialogShowing = false);
        var shizukuIntent = getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE);
        if (shizukuIntent != null) {
            builder.setNeutralButton(R.string.adb_shizuku_open_app, (d, w) -> {
                try {
                    startActivity(shizukuIntent);
                } catch (Exception e) {
                    Log.w(TAG, "Failed to launch Shizuku app", e);
                }
            });
        }
        builder.show();
    }

    private boolean showTestBuildWarning() {
        if (!AssetUtils.isAssetFileExists(this, "testBuildConfig.json")) return true;
        var prefs = getSharedPreferences(SplashActivity.PREFS_NAME, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_HIDE_TEST_WARNING, false)) return true;
        var layout = new LinearLayout(this);
        var checkBox = new CheckBox(this);
        checkBox.setText(R.string.test_build_warning_hide);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, 0);
        layout.addView(checkBox);
        Runnable onAccept = () -> {
            if (checkBox.isChecked())
                prefs.edit().putBoolean(KEY_HIDE_TEST_WARNING, true).apply();
            launchDaemon();
        };
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.test_build_warning_title)
            .setMessage(R.string.test_build_warning_message)
            .setView(layout)
            .setCancelable(false)
            .setPositiveButton(android.R.string.ok, (d, w) -> onAccept.run())
            .setNegativeButton(android.R.string.cancel, (d, w) -> finishAffinity())
            .setNeutralButton(R.string.settings_feedback_title, (d, w) -> {
                onAccept.run();
                var intent = new Intent(ACTION_VIEW, Uri.parse(GITHUB_ISSUE_URL));
                startActivity(intent);
            })
            .show();
        return false;
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(KEY_ACTIVE, activeFragment.name());
    }

    private void updateFab(boolean showFab) {
        if (showFab) {
            fab.setOnClickListener(v -> getFragment(activeFragment).onFabClick(v));
            if (fab.getVisibility() != VISIBLE) {
                fab.setVisibility(VISIBLE);
                fab.setScaleX(0f);
                fab.setScaleY(0f);
                fab.setAlpha(0f);
                fab.animate()
                    .scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(250)
                    .setInterpolator(new OvershootInterpolator())
                    .start();
            }
        } else {
            if (fab.getVisibility() == VISIBLE) {
                fab.animate()
                    .scaleX(0f).scaleY(0f).alpha(0f)
                    .setDuration(200)
                    .withEndAction(() -> fab.setVisibility(GONE))
                    .start();
            }
        }
    }
}
