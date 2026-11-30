package dev.dozyfj.glass;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.LauncherApps;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Glass Launcher: главный экран (часы, «одним взглядом», закреплённые приложения, поиск, док)
 * и меню приложений, которое выезжает свайпом вверх. Material You + «жидкое стекло».
 */
public final class LauncherActivity extends Activity {
    private static final String HOME = "home";
    private static final String DOCK = "dock";
    private static final int DOCK_LIMIT = 5;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService iconWorker = Executors.newFixedThreadPool(2);
    private final PathInterpolator emphasized = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private SharedPreferences prefs;
    private Glass glass;
    private Apps apps;

    private FrameLayout root;
    private LinearLayout home;
    private GridLayout homeGrid;
    private TextView homeHint;
    private LinearLayout dock;
    private TextView glance;
    private FrameLayout drawer;
    private EditText search;
    private GridView drawerGrid;
    private DrawerAdapter adapter;
    private FrameLayout sheet;
    private PopupWindow popup;
    private boolean drawerOpen;
    private int insetTop;
    private int insetBottom;
    private ValueAnimator blurAnimator;

    private final LauncherApps.Callback appsCallback = new LauncherApps.Callback() {
        @Override
        public void onPackageRemoved(String packageName, UserHandle user) {
            reload();
        }

        @Override
        public void onPackageAdded(String packageName, UserHandle user) {
            reload();
        }

        @Override
        public void onPackageChanged(String packageName, UserHandle user) {
            reload();
        }

        @Override
        public void onPackagesAvailable(String[] packageNames, UserHandle user, boolean replacing) {
            reload();
        }

        @Override
        public void onPackagesUnavailable(String[] packageNames, UserHandle user, boolean replacing) {
            reload();
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("glass", MODE_PRIVATE);
        glass = new Glass(this, prefs.getInt("glass", 40));
        apps = new Apps(this, prefs);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().getDecorView().setSystemUiVisibility(0);
        build();
        apps.launcherApps().registerCallback(appsCallback, main);
        reload();
    }

    @Override
    protected void onDestroy() {
        apps.launcherApps().unregisterCallback(appsCallback);
        worker.shutdownNow();
        iconWorker.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateGlance();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Кнопка «Домой» на главном экране — закрываем всё лишнее.
        dismissPopup();
        closeSheet();
        if (drawerOpen) {
            closeDrawer();
        }
    }

    @Override
    public void onBackPressed() {
        if (popup != null && popup.isShowing()) {
            dismissPopup();
        } else if (sheet != null) {
            closeSheet();
        } else if (drawerOpen) {
            closeDrawer();
        }
        // Лаунчер не закрывается кнопкой «Назад».
    }

    // region Построение экрана

    private void build() {
        root = new FrameLayout(this);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            insetTop = bars.top;
            insetBottom = bars.bottom;
            home.setPadding(glass.dp(18), insetTop + glass.dp(26), glass.dp(18), insetBottom + glass.dp(14));
            if (drawer != null) {
                drawer.setPadding(0, insetTop + glass.dp(8), 0, 0);
                drawerGrid.setPadding(glass.dp(10), glass.dp(4), glass.dp(10), insetBottom + glass.dp(16));
            }
            return insets;
        });

        home = new LinearLayout(this);
        home.setOrientation(LinearLayout.VERTICAL);
        root.addView(home, new FrameLayout.LayoutParams(-1, -1));

        // Часы и дата — крупно, на обоях, как в Material You.
        TextClock clock = new TextClock(this);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("h:mm");
        clock.setTextSize(76);
        clock.setTextColor(Color.WHITE);
        clock.setTypeface(android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL));
        clock.setShadowLayer(glass.dp(6), 0, glass.dp(1), 0x80000000);
        clock.setIncludeFontPadding(false);
        clock.setOnClickListener(v -> startSafely(new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)));
        home.addView(clock);
        TextClock date = new TextClock(this);
        date.setFormat24Hour("EEEE, d MMMM");
        date.setFormat12Hour("EEEE, d MMMM");
        date.setTextSize(18);
        date.setTextColor(Color.WHITE);
        date.setShadowLayer(glass.dp(4), 0, glass.dp(1), 0x80000000);
        date.setOnClickListener(v -> startSafely(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)));
        home.addView(date, margins(0, 4, 0, 0));

        // «Одним взглядом»: заряд и ближайший будильник — стеклянная пилюля.
        glance = glass.text("", 14, glass.ink(), true);
        glance.setPadding(glass.dp(16), glass.dp(9), glass.dp(16), glass.dp(9));
        glance.setBackground(glass.pill());
        LinearLayout.LayoutParams glanceParams = new LinearLayout.LayoutParams(-2, -2);
        glanceParams.topMargin = glass.dp(14);
        home.addView(glance, glanceParams);

        // Закреплённые приложения.
        ScrollView gridScroll = new ScrollView(this);
        gridScroll.setVerticalScrollBarEnabled(false);
        gridScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        FrameLayout gridBox = new FrameLayout(this);
        homeGrid = new GridLayout(this);
        homeGrid.setColumnCount(columns());
        gridBox.addView(homeGrid, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        homeHint = glass.onWall("Свайп вверх — все приложения.\nДолгое нажатие на значок → «На главный экран».", 14, false);
        homeHint.setGravity(Gravity.CENTER);
        gridBox.addView(homeHint, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        gridScroll.addView(gridBox, new FrameLayout.LayoutParams(-1, -2));
        gridScroll.setFillViewport(true);
        home.addView(gridScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Поиск — стеклянная пилюля.
        LinearLayout searchPill = new LinearLayout(this);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        searchPill.setPadding(glass.dp(18), 0, glass.dp(18), 0);
        searchPill.setBackground(glass.ripple(glass.pill()));
        TextView lens = glass.text("⌕", 22, glass.accent(), true);
        searchPill.addView(lens);
        TextView searchHint = glass.text("Поиск приложений", 16, glass.muted(), false);
        searchHint.setPadding(glass.dp(10), 0, 0, 0);
        searchPill.addView(searchHint);
        searchPill.setOnClickListener(v -> openDrawer(true));
        home.addView(searchPill, margins(0, 12, 0, 12, -1, 52));

        // Док.
        dock = new LinearLayout(this);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(glass.dp(10), glass.dp(10), glass.dp(10), glass.dp(10));
        dock.setBackground(glass.panel(32));
        home.addView(dock, new LinearLayout.LayoutParams(-1, -2));

        buildDrawer();

        GestureDetector gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || Math.abs(vy) < Math.abs(vx)) {
                    return false;
                }
                if (vy < -600) {
                    openDrawer(false);
                    return true;
                }
                if (vy > 600) {
                    expandNotifications();
                    return true;
                }
                return false;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                openSettings();
            }
        });
        View.OnTouchListener homeTouch = (v, event) -> gestures.onTouchEvent(event);
        home.setOnTouchListener(homeTouch);
        gridScroll.setOnTouchListener((v, event) -> {
            gestures.onTouchEvent(event);
            return false;
        });
    }

    private void buildDrawer() {
        drawer = new FrameLayout(this);
        drawer.setBackground(glass.panel(34));
        drawer.setVisibility(View.GONE);
        drawer.setClickable(true);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        drawer.addView(column, new FrameLayout.LayoutParams(-1, -1));

        View handle = new View(this);
        handle.setBackground(glass.accentPill());
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(glass.dp(40), glass.dp(5));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.topMargin = glass.dp(10);
        column.addView(handle, handleParams);

        search = new EditText(this);
        search.setHint("Поиск приложений");
        search.setSingleLine(true);
        search.setTextColor(glass.ink());
        search.setHintTextColor(glass.muted());
        search.setTextSize(16);
        search.setPadding(glass.dp(20), 0, glass.dp(20), 0);
        search.setBackground(glass.pill());
        search.setImeOptions(EditorInfo.IME_ACTION_GO);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {}

            @Override
            public void afterTextChanged(Editable s) {
                adapter.filter(s.toString());
            }
        });
        search.setOnEditorActionListener((v, actionId, event) -> {
            if (adapter.getCount() > 0) {
                launch(adapter.getItem(0), v);
                return true;
            }
            if (!v.getText().toString().trim().isEmpty()) {
                startSafely(new Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", v.getText().toString()));
                return true;
            }
            return false;
        });
        column.addView(search, margins(16, 14, 16, 8, -1, 50));

        drawerGrid = new GridView(this);
        drawerGrid.setNumColumns(columns());
        drawerGrid.setVerticalSpacing(glass.dp(6));
        drawerGrid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        drawerGrid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        drawerGrid.setClipToPadding(false);
        drawerGrid.setVerticalScrollBarEnabled(false);
        drawerGrid.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        adapter = new DrawerAdapter();
        drawerGrid.setAdapter(adapter);
        drawerGrid.setOnItemClickListener((parent, view, position, id) -> launch(adapter.getItem(position), view));
        drawerGrid.setOnItemLongClickListener((parent, view, position, id) -> {
            showAppMenu(adapter.getItem(position), view);
            return true;
        });
        // Свайп вниз от верха списка закрывает меню.
        GestureDetector closeGesture = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (vy > 900 && Math.abs(vy) > Math.abs(vx) && !drawerGrid.canScrollVertically(-1)) {
                    closeDrawer();
                    return true;
                }
                return false;
            }
        });
        drawerGrid.setOnTouchListener((v, event) -> closeGesture.onTouchEvent(event) && false);
        drawerGrid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (scrollState != SCROLL_STATE_IDLE) {
                    hideKeyboard();
                }
            }

            @Override
            public void onScroll(AbsListView view, int first, int visible, int total) {}
        });
        handle.setOnClickListener(v -> closeDrawer());
        column.addView(drawerGrid, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(drawer, new FrameLayout.LayoutParams(-1, -1));
        drawer.setOnTouchListener((v, event) -> closeGesture.onTouchEvent(event));
    }

    // endregion

    // region Данные

    private void reload() {
        worker.execute(() -> {
            List<Apps.App> list = apps.load();
            main.post(() -> {
                apps.set(list);
                ensureDefaultDock();
                renderHome();
                adapter.filter(search.getText().toString());
            });
        });
    }

    /** При первом запуске кладём в док телефон, сообщения, браузер и камеру. */
    private void ensureDefaultDock() {
        if (prefs.getBoolean("dockReady", false) || apps.all.isEmpty()) {
            return;
        }
        Intent[] intents = {
                new Intent(Intent.ACTION_DIAL),
                new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
                new Intent(Intent.ACTION_VIEW, Uri.parse("https://")),
                new Intent(MediaStore.ACTION_IMAGE_CAPTURE),
        };
        List<String> dockKeys = new ArrayList<>();
        for (Intent intent : intents) {
            ResolveInfo info = getPackageManager().resolveActivity(intent, 0);
            if (info == null || info.activityInfo == null) {
                continue;
            }
            String pkg = info.activityInfo.packageName;
            for (Apps.App app : apps.all) {
                if (!app.isWork() && app.info.getComponentName().getPackageName().equals(pkg) && !dockKeys.contains(app.key)) {
                    dockKeys.add(app.key);
                    break;
                }
            }
        }
        apps.save(DOCK, dockKeys);
        prefs.edit().putBoolean("dockReady", true).apply();
    }

    private int columns() {
        return prefs.getInt("columns", 4);
    }

    private int iconSize() {
        return glass.dp(prefs.getInt("iconSize", 54));
    }

    private boolean labels() {
        return prefs.getBoolean("labels", true);
    }

    // endregion

    // region Главный экран

    private void renderHome() {
        homeGrid.removeAllViews();
        homeGrid.setColumnCount(columns());
        List<Apps.App> pinned = apps.resolve(HOME);
        int cell = (getResources().getDisplayMetrics().widthPixels - glass.dp(36)) / columns();
        for (Apps.App app : pinned) {
            View tile = appTile(app, true);
            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.width = cell;
            params.height = GridLayout.LayoutParams.WRAP_CONTENT;
            params.bottomMargin = glass.dp(14);
            homeGrid.addView(tile, params);
        }
        homeHint.setVisibility(pinned.isEmpty() ? View.VISIBLE : View.GONE);

        dock.removeAllViews();
        List<Apps.App> docked = apps.resolve(DOCK);
        for (Apps.App app : docked) {
            ImageView icon = new ImageView(this);
            bindIcon(icon, app, iconSize());
            icon.setContentDescription(app.label);
            icon.setBackground(glass.ripple(null));
            icon.setOnClickListener(v -> launch(app, v));
            icon.setOnLongClickListener(v -> {
                showAppMenu(app, v);
                return true;
            });
            dock.addView(icon, new LinearLayout.LayoutParams(0, iconSize() + glass.dp(8), 1f));
        }
        dock.setVisibility(docked.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private View appTile(Apps.App app, boolean onWallpaper) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(0, glass.dp(6), 0, glass.dp(6));
        tile.setBackground(glass.ripple(null));
        ImageView icon = new ImageView(this);
        bindIcon(icon, app, iconSize());
        tile.addView(icon, new LinearLayout.LayoutParams(iconSize(), iconSize()));
        if (labels()) {
            TextView label = onWallpaper ? glass.onWall(app.label, 12, false) : glass.text(app.label, 12, glass.ink(), false);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER);
            label.setPadding(glass.dp(4), glass.dp(6), glass.dp(4), 0);
            tile.addView(label, new LinearLayout.LayoutParams(-1, -2));
        }
        tile.setContentDescription(app.label);
        tile.setOnClickListener(v -> launch(app, v));
        tile.setOnLongClickListener(v -> {
            showAppMenu(app, v);
            return true;
        });
        return tile;
    }

    /** Иконка грузится в фоне; если она уже в кэше — ставится сразу. */
    private void bindIcon(ImageView view, Apps.App app, int size) {
        view.setTag(app.key);
        Drawable cached = apps.cachedIcon(app, size);
        if (cached != null) {
            view.setImageDrawable(cached);
            return;
        }
        view.setImageDrawable(null);
        iconWorker.execute(() -> {
            Drawable icon = apps.icon(app, size);
            main.post(() -> {
                if (app.key.equals(view.getTag())) {
                    view.setImageDrawable(icon);
                }
            });
        });
    }

    private void updateGlance() {
        StringBuilder text = new StringBuilder();
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery != null) {
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            boolean charging = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            if (level >= 0) {
                text.append(charging ? "⚡ " : "🔋 ").append(level * 100 / scale).append('%');
            }
        }
        AlarmManager alarms = getSystemService(AlarmManager.class);
        AlarmManager.AlarmClockInfo next = alarms == null ? null : alarms.getNextAlarmClock();
        if (next != null) {
            if (text.length() > 0) {
                text.append("   ");
            }
            text.append("⏰ ").append(new SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(new Date(next.getTriggerTime())));
        }
        glance.setText(text);
        glance.setVisibility(text.length() == 0 ? View.GONE : View.VISIBLE);
    }

    // endregion

    // region Меню приложений

    private void openDrawer(boolean focusSearch) {
        if (drawerOpen) {
            return;
        }
        drawerOpen = true;
        dismissPopup();
        search.setText("");
        drawer.setVisibility(View.VISIBLE);
        drawer.setAlpha(0f);
        drawer.setTranslationY(root.getHeight() * 0.25f);
        drawer.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(emphasized).start();
        home.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(260).start();
        animateBlur(true);
        if (focusSearch) {
            search.requestFocus();
            main.postDelayed(() -> getSystemService(InputMethodManager.class).showSoftInput(search, 0), 150);
        }
    }

    private void closeDrawer() {
        if (!drawerOpen) {
            return;
        }
        drawerOpen = false;
        hideKeyboard();
        search.clearFocus();
        drawer.animate().alpha(0f).translationY(root.getHeight() * 0.25f).setDuration(240).setInterpolator(emphasized)
                .withEndAction(() -> {
                    if (!drawerOpen) {
                        drawer.setVisibility(View.GONE);
                        drawerGrid.setSelection(0);
                    }
                }).start();
        home.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(emphasized).start();
        animateBlur(false);
    }

    /** Размытие обоев за окном — «жидкое стекло» по-настоящему (если устройство его поддерживает). */
    private void animateBlur(boolean in) {
        WindowManager wm = getSystemService(WindowManager.class);
        if (wm == null || !wm.isCrossWindowBlurEnabled()) {
            return;
        }
        if (blurAnimator != null) {
            blurAnimator.cancel();
        }
        int max = glass.dp(28);
        blurAnimator = ValueAnimator.ofInt(in ? 0 : max, in ? max : 0);
        blurAnimator.setDuration(280);
        blurAnimator.addUpdateListener(a -> getWindow().setBackgroundBlurRadius((Integer) a.getAnimatedValue()));
        blurAnimator.start();
    }

    private void hideKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        }
    }

    private final class DrawerAdapter extends BaseAdapter {
        private final List<Apps.App> items = new ArrayList<>();

        void filter(String query) {
            items.clear();
            String q = query.trim().toLowerCase(Locale.ROOT);
            for (Apps.App app : apps.all) {
                if (q.isEmpty() || app.search.contains(q)) {
                    items.add(app);
                }
            }
            if (!q.isEmpty()) {
                // Совпадение с начала названия — выше.
                items.sort((a, b) -> Boolean.compare(!a.label.toLowerCase(Locale.ROOT).startsWith(q), !b.label.toLowerCase(Locale.ROOT).startsWith(q)));
            }
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Apps.App getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout tile;
            if (convertView instanceof LinearLayout) {
                tile = (LinearLayout) convertView;
            } else {
                tile = new LinearLayout(LauncherActivity.this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER_HORIZONTAL);
                tile.setPadding(0, glass.dp(8), 0, glass.dp(8));
                tile.setBackground(glass.ripple(null));
                ImageView icon = new ImageView(LauncherActivity.this);
                tile.addView(icon, new LinearLayout.LayoutParams(iconSize(), iconSize()));
                TextView label = glass.text("", 12, glass.ink(), false);
                label.setSingleLine(true);
                label.setEllipsize(TextUtils.TruncateAt.END);
                label.setGravity(Gravity.CENTER);
                label.setPadding(glass.dp(4), glass.dp(6), glass.dp(4), 0);
                tile.addView(label, new LinearLayout.LayoutParams(-1, -2));
            }
            Apps.App app = items.get(position);
            bindIcon((ImageView) tile.getChildAt(0), app, iconSize());
            TextView label = (TextView) tile.getChildAt(1);
            label.setText(app.isWork() ? app.label + " ⌂" : app.label);
            label.setVisibility(labels() ? View.VISIBLE : View.GONE);
            tile.setContentDescription(app.label);
            return tile;
        }
    }

    // endregion

    // region Действия с приложениями

    private void launch(Apps.App app, View source) {
        Rect bounds = new Rect();
        if (source != null) {
            source.getGlobalVisibleRect(bounds);
        }
        try {
            apps.launcherApps().startMainActivity(app.info.getComponentName(), app.info.getUser(), bounds,
                    source == null ? null : android.app.ActivityOptions.makeClipRevealAnimation(source, 0, 0,
                            source.getWidth(), source.getHeight()).toBundle());
            if (drawerOpen) {
                main.postDelayed(this::closeDrawer, 350);
            }
        } catch (RuntimeException e) {
            toast("Не удалось открыть «" + app.label + "»");
        }
    }

    /** Меню по долгому нажатию: ярлыки приложения + закрепление, сведения, удаление. */
    private void showAppMenu(Apps.App app, View anchor) {
        dismissPopup();
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(glass.dp(8), glass.dp(8), glass.dp(8), glass.dp(8));
        menu.setBackground(glass.panel(24));
        TextView title = glass.text(app.label, 15, glass.ink(), true);
        title.setPadding(glass.dp(12), glass.dp(6), glass.dp(12), glass.dp(8));
        menu.addView(title);

        LauncherApps launcherApps = apps.launcherApps();
        if (launcherApps.hasShortcutHostPermission()) {
            try {
                LauncherApps.ShortcutQuery query = new LauncherApps.ShortcutQuery()
                        .setPackage(app.info.getComponentName().getPackageName())
                        .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                                | LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
                List<ShortcutInfo> shortcuts = launcherApps.getShortcuts(query, app.info.getUser());
                if (shortcuts != null) {
                    int shown = 0;
                    for (ShortcutInfo shortcut : shortcuts) {
                        if (shown++ >= 4 || !shortcut.isEnabled()) {
                            continue;
                        }
                        CharSequence label = shortcut.getShortLabel();
                        menuItem(menu, "↗", label == null ? "Ярлык" : label.toString(), () -> {
                            try {
                                launcherApps.startShortcut(shortcut, null, null);
                            } catch (RuntimeException e) {
                                toast("Ярлык недоступен");
                            }
                        });
                    }
                }
            } catch (RuntimeException ignored) {
                // Ярлыки доступны, только когда Glass — лаунчер по умолчанию.
            }
        }
        boolean onHome = apps.contains(HOME, app);
        menuItem(menu, onHome ? "✕" : "＋", onHome ? "Убрать с главного экрана" : "На главный экран", () -> {
            apps.toggle(HOME, app, 0);
            renderHome();
        });
        boolean inDock = apps.contains(DOCK, app);
        menuItem(menu, inDock ? "✕" : "▭", inDock ? "Убрать из дока" : "В док", () -> {
            apps.toggle(DOCK, app, DOCK_LIMIT);
            renderHome();
        });
        menuItem(menu, "ⓘ", "О приложении", () -> launcherApps.startAppDetailsActivity(app.info.getComponentName(), app.info.getUser(), null, null));
        menuItem(menu, "🗑", "Удалить", () -> startSafely(new Intent(Intent.ACTION_DELETE,
                Uri.parse("package:" + app.info.getComponentName().getPackageName()))));

        popup = new PopupWindow(menu, glass.dp(250), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(glass.dp(10));
        popup.setAnimationStyle(android.R.style.Animation_Dialog);
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        menu.measure(View.MeasureSpec.makeMeasureSpec(glass.dp(250), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        int x = Math.max(glass.dp(8), Math.min(location[0] + anchor.getWidth() / 2 - glass.dp(125),
                root.getWidth() - glass.dp(258)));
        int y = location[1] - menu.getMeasuredHeight() - glass.dp(6);
        if (y < insetTop + glass.dp(8)) {
            y = location[1] + anchor.getHeight() + glass.dp(6);
        }
        anchor.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        popup.showAtLocation(root, Gravity.NO_GRAVITY, x, y);
    }

    private void menuItem(LinearLayout menu, String glyph, String label, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(glass.dp(12), 0, glass.dp(12), 0);
        row.setBackground(glass.ripple(null));
        TextView icon = glass.text(glyph, 16, glass.accent(), true);
        icon.setGravity(Gravity.CENTER);
        row.addView(icon, new LinearLayout.LayoutParams(glass.dp(26), -2));
        TextView text = glass.text(label, 15, glass.ink(), false);
        text.setPadding(glass.dp(10), 0, 0, 0);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
        row.setOnClickListener(v -> {
            dismissPopup();
            action.run();
        });
        menu.addView(row, new LinearLayout.LayoutParams(-1, glass.dp(46)));
    }

    private void dismissPopup() {
        if (popup != null) {
            popup.dismiss();
            popup = null;
        }
    }

    // endregion

    // region Настройки (стеклянная панель снизу)

    private void openSettings() {
        if (sheet != null || drawerOpen) {
            return;
        }
        root.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        sheet = new FrameLayout(this);
        sheet.setBackgroundColor(0x55000000);
        sheet.setOnClickListener(v -> closeSheet());
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        panel.setPadding(glass.dp(20), glass.dp(18), glass.dp(20), insetBottom + glass.dp(20));
        panel.setBackground(glass.panel(30));
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        panelParams.setMargins(glass.dp(8), 0, glass.dp(8), glass.dp(8));
        sheet.addView(panel, panelParams);

        panel.addView(glass.text("Настройки лаунчера", 22, glass.ink(), true));

        choiceRow(panel, "Колонки", new String[]{"4", "5", "6"}, new int[]{4, 5, 6}, columns(), value -> {
            prefs.edit().putInt("columns", value).apply();
            applyLayoutSettings();
        });
        choiceRow(panel, "Размер значков", new String[]{"S", "M", "L"}, new int[]{46, 54, 62}, prefs.getInt("iconSize", 54), value -> {
            prefs.edit().putInt("iconSize", value).apply();
            apps.clearIcons();
            applyLayoutSettings();
        });
        choiceRow(panel, "Подписи", new String[]{"Вкл", "Выкл"}, new int[]{1, 0}, labels() ? 1 : 0, value -> {
            prefs.edit().putBoolean("labels", value == 1).apply();
            applyLayoutSettings();
        });

        TextView strengthTitle = glass.text("Плотность стекла", 14, glass.muted(), true);
        panel.addView(strengthTitle, margins(0, 18, 0, 6));
        SeekBar strength = new SeekBar(this);
        strength.setMax(100);
        strength.setProgress(glass.strength);
        strength.setProgressTintList(android.content.res.ColorStateList.valueOf(glass.accent()));
        strength.setThumbTintList(android.content.res.ColorStateList.valueOf(glass.accent()));
        strength.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                glass.strength = progress;
                panel.setBackground(glass.panel(30));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                prefs.edit().putInt("glass", seekBar.getProgress()).apply();
                restyle();
            }
        });
        panel.addView(strength);

        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(0, glass.dp(18), 0, 0);
        actions.addView(actionButton("Обои", () -> startSafely(Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), "Обои"))),
                new LinearLayout.LayoutParams(0, glass.dp(50), 1f));
        View gap = new View(this);
        actions.addView(gap, new LinearLayout.LayoutParams(glass.dp(10), 1));
        actions.addView(actionButton("По умолчанию", this::requestDefaultLauncher), new LinearLayout.LayoutParams(0, glass.dp(50), 1f));
        panel.addView(actions);

        root.addView(sheet, new FrameLayout.LayoutParams(-1, -1));
        panel.setTranslationY(glass.dp(400));
        panel.animate().translationY(0).setDuration(320).setInterpolator(emphasized).start();
    }

    private interface IntChoice {
        void chosen(int value);
    }

    private void choiceRow(LinearLayout panel, String title, String[] labels, int[] values, int current, IntChoice onChoice) {
        panel.addView(glass.text(title, 14, glass.muted(), true), margins(0, 18, 0, 8));
        LinearLayout row = new LinearLayout(this);
        TextView[] chips = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int value = values[i];
            TextView chip = glass.text(labels[i], 15, glass.ink(), true);
            chip.setGravity(Gravity.CENTER);
            chips[i] = chip;
            chip.setOnClickListener(v -> {
                for (int c = 0; c < chips.length; c++) {
                    boolean on = values[c] == value;
                    chips[c].setBackground(glass.ripple(on ? glass.accentPill() : glass.pill()));
                    chips[c].setTextColor(on ? glass.onAccentContainer() : glass.ink());
                }
                onChoice.chosen(value);
            });
            boolean on = value == current;
            chip.setBackground(glass.ripple(on ? glass.accentPill() : glass.pill()));
            chip.setTextColor(on ? glass.onAccentContainer() : glass.ink());
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, glass.dp(44), 1f);
            if (i > 0) {
                params.setMarginStart(glass.dp(8));
            }
            row.addView(chip, params);
        }
        panel.addView(row);
    }

    private TextView actionButton(String label, Runnable action) {
        TextView button = glass.text(label, 15, glass.onAccentContainer(), true);
        button.setGravity(Gravity.CENTER);
        button.setBackground(glass.ripple(glass.accentPill()));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void closeSheet() {
        if (sheet == null) {
            return;
        }
        FrameLayout closing = sheet;
        sheet = null;
        closing.animate().alpha(0f).setDuration(180).withEndAction(() -> root.removeView(closing)).start();
    }

    private void applyLayoutSettings() {
        drawerGrid.setNumColumns(columns());
        renderHome();
        adapter.notifyDataSetChanged();
    }

    private void restyle() {
        dock.setBackground(glass.panel(32));
        drawer.setBackground(glass.panel(34));
        glance.setBackground(glass.pill());
        search.setBackground(glass.pill());
    }

    private void requestDefaultLauncher() {
        RoleManager roles = getSystemService(RoleManager.class);
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1);
        } else if (roles != null && roles.isRoleHeld(RoleManager.ROLE_HOME)) {
            toast("Glass уже лаунчер по умолчанию");
        } else {
            startSafely(new Intent(Settings.ACTION_HOME_SETTINGS));
        }
    }

    // endregion

    // region Разное

    @SuppressWarnings({"WrongConstant", "JavaReflectionMemberAccess"})
    private void expandNotifications() {
        try {
            Object service = getSystemService("statusbar");
            service.getClass().getMethod("expandNotificationsPanel").invoke(service);
        } catch (Exception e) {
            // На некоторых прошивках метод закрыт — тогда просто ничего не делаем.
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // Начать печатать на главном экране = поиск приложений.
        if (!drawerOpen && sheet == null && event.isPrintingKey()) {
            openDrawer(true);
        }
        return super.onKeyDown(keyCode, event);
    }

    private void startSafely(Intent intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            toast("Нет приложения для этого действия");
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private LinearLayout.LayoutParams margins(int left, int top, int right, int bottom) {
        return margins(left, top, right, bottom, -2, -2);
    }

    private LinearLayout.LayoutParams margins(int left, int top, int right, int bottom, int width, int heightDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, heightDp == -2 ? -2 : glass.dp(heightDp));
        params.setMargins(glass.dp(left), glass.dp(top), glass.dp(right), glass.dp(bottom));
        return params;
    }

    // endregion
}
