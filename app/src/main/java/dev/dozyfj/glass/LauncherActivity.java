package dev.dozyfj.glass;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AlarmManager;
import android.app.role.RoleManager;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ClipData;
import android.view.DragEvent;
import android.view.ViewConfiguration;
import android.widget.GridLayout;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.LauncherApps;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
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
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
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
    private Desktop desktop;
    private Desktop classicDesktop;
    private Desktop appStack;
    private LinearLayout stackPanel;
    private TextView chooseStackApps;
    private TextView previousPage;
    private TextView nextPage;
    private FrameLayout pageControls;
    private Pager pager;
    private LinearLayout dots;
    private LinearLayout dragBar;
    private FrameLayout folderOverlay;
    private AppWidgetHost widgetHost;
    private AppWidgetManager widgetManager;
    private int pendingWidgetId = -1;
    private boolean dragging;
    private Runnable edgeScroll;
    private static final int REQ_BIND_WIDGET = 11;
    private static final int REQ_CONFIGURE_WIDGET = 12;
    private LinearLayout dock;
    private LinearLayout clockWidget;
    private FrameLayout content;
    private LinearLayout navigationDock;
    private ScrollView foldersPane;
    private TextView nextAlarm;
    private ClipDrawable batteryFill;
    private TextView statusBattery;
    private TextView editDone;
    private LinearLayout editActions;
    private boolean editingDesktop;

    private final BroadcastReceiver homeStatusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) {
                updateBattery(intent);
            } else {
                updateNextAlarm();
            }
        }
    };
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
        classicDesktop = new Desktop(prefs, "desktop");
        appStack = new Desktop(prefs, "appStack");
        desktop = prefs.getBoolean("useAppStack", true) ? appStack : classicDesktop;
        widgetManager = AppWidgetManager.getInstance(this);
        widgetHost = new AppWidgetHost(this, 1024) {
            @Override
            protected android.appwidget.AppWidgetHostView onCreateView(android.content.Context context, int appWidgetId, AppWidgetProviderInfo appWidget) {
                return new WidgetView(context);
            }
        };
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
    protected void onStart() {
        super.onStart();
        IntentFilter status = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        status.addAction(Intent.ACTION_TIME_CHANGED);
        status.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        status.addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(homeStatusReceiver, status, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(homeStatusReceiver, status);
        }
        try {
            widgetHost.startListening();
        } catch (RuntimeException ignored) {
            // Некоторые прошивки бросают исключение до первой привязки виджета.
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        unregisterReceiver(homeStatusReceiver);
        try {
            widgetHost.stopListening();
        } catch (RuntimeException ignored) {
            // См. onStart.
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateNextAlarm();
        offerDefaultLauncher();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Кнопка «Домой» на главном экране — закрываем всё лишнее.
        dismissPopup();
        closeSheet();
        closeFolder();
        showHome();
    }

    @Override
    public void onBackPressed() {
        if (popup != null && popup.isShowing()) {
            dismissPopup();
        } else if (sheet != null) {
            closeSheet();
        } else if (folderOverlay != null) {
            closeFolder();
        } else if (drawerOpen) {
            closeDrawer();
        } else if (foldersPane != null) {
            closeFoldersPane();
        } else if (editingDesktop) {
            setDesktopEditing(false);
        }
        // Лаунчер не закрывается кнопкой «Назад».
    }

    // region Построение экрана

    private void build() {
        root = new FrameLayout(this);
        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsets.Type.statusBars());
        }
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            insetTop = bars.top;
            insetBottom = bars.bottom;
            layoutNavigationDock();
            if (foldersPane != null) {
                foldersPane.setPadding(glass.dp(18), glass.dp(18), glass.dp(18), glass.dp(16));
            }
            if (drawer != null) {
                drawer.setPadding(0, glass.dp(8), 0, 0);
                drawerGrid.setPadding(glass.dp(10), glass.dp(4), glass.dp(10), glass.dp(16));
            }
            return insets;
        });

        home = new LinearLayout(this);
        home.setOrientation(LinearLayout.VERTICAL);
        content.addView(home, new FrameLayout.LayoutParams(-1, -1));

        buildNavigationDock();
        buildClockWidget();
        editDone = actionButton("Готово", () -> setDesktopEditing(false));
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(glass.dp(96), glass.dp(44));
        doneParams.gravity = Gravity.END;
        home.addView(editDone, doneParams);
        editDone.setVisibility(View.GONE);

        stackPanel = new LinearLayout(this);
        stackPanel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams stackParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        stackParams.topMargin = glass.dp(10);
        home.addView(stackPanel, stackParams);

        pager = new Pager(this);
        pager.listener = (page, offset) -> updateDots(page);
        stackPanel.addView(pager, new LinearLayout.LayoutParams(-1, 0, 1f));
        buildPageControls();
        chooseStackApps = actionButton("Выбрать приложения", this::openStackPicker);
        stackPanel.addView(chooseStackApps, margins(10, 4, 10, 8, -1, 44));

        editActions = new LinearLayout(this);
        editActions.setBackground(glass.panel(24));
        editActions.setPadding(glass.dp(8), glass.dp(8), glass.dp(8), glass.dp(8));
        addEditAction("Обои", this::openWallpaperPicker);
        addEditAction("Виджеты", this::openWidgetPicker);
        addEditAction("Больше", this::openSettings);
        home.addView(editActions, margins(0, 12, 0, 0, -1, -2));
        editActions.setVisibility(View.GONE);

        // Док.
        dock = new LinearLayout(this);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(glass.dp(10), glass.dp(4), glass.dp(10), glass.dp(4));

        root.addView(dock, new FrameLayout.LayoutParams(-1, glass.dp(48), Gravity.BOTTOM));
        dock.setBackground(glass.panel(26));
        layoutNavigationDock();
        buildDrawer();
        buildDragBar();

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

        });
        gestures.setIsLongpressEnabled(false);
        homeGestures = gestures;
    }

    private GestureDetector homeGestures;

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (!drawerOpen && foldersPane == null && sheet == null && folderOverlay == null && !dragging && !holdingTile && homeGestures != null) {
            homeGestures.onTouchEvent(event);
        }
        return super.dispatchTouchEvent(event);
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
        content.addView(drawer, new FrameLayout.LayoutParams(-1, -1));
        drawer.setOnTouchListener((v, event) -> closeGesture.onTouchEvent(event));
    }

    // endregion

    private void buildClockWidget() {
        clockWidget = new LinearLayout(this);
        clockWidget.setOrientation(LinearLayout.VERTICAL);
        clockWidget.setGravity(Gravity.CENTER_HORIZONTAL);
        clockWidget.setPadding(glass.dp(14), glass.dp(10), glass.dp(14), glass.dp(10));
        clockWidget.setBackground(glass.panel(26));
        home.addView(clockWidget, margins(0, 8, 0, 0, -1, -2));

        TextClock clock = new TextClock(this);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("h:mm");
        clock.setMaxLines(1);
        clock.setAutoSizeTextTypeUniformWithConfiguration(22, 54, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        clock.setTextColor(glass.ink());
        clock.setGravity(Gravity.CENTER);
        clock.setTypeface(android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        clock.setOnClickListener(v -> startSafely(new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)));
        clockWidget.addView(clock, new LinearLayout.LayoutParams(-1, glass.dp(60)));

        TextClock date = new TextClock(this);
        date.setFormat24Hour("EEEE, d MMMM");
        date.setFormat12Hour("EEEE, d MMMM");
        date.setTextSize(14);
        date.setTextColor(glass.ink());
        date.setMaxLines(2);
        date.setGravity(Gravity.CENTER);
        date.setOnClickListener(v -> openCalendar());
        clockWidget.addView(date);

        nextAlarm = glass.text("", 11, glass.muted(), false);
        nextAlarm.setSingleLine(true);
        nextAlarm.setEllipsize(TextUtils.TruncateAt.END);
        nextAlarm.setVisibility(View.GONE);
        clockWidget.addView(nextAlarm, margins(0, 4, 0, 0));

        GradientDrawable track = new GradientDrawable();
        track.setCornerRadius(glass.dp(4));
        track.setColor(glass.accentContainer());
        View batteryTrack = new View(this);
        batteryTrack.setBackground(track);
        batteryTrack.setClipToOutline(true);
        batteryTrack.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        batteryFill = new ClipDrawable(new ColorDrawable(glass.accent()), Gravity.LEFT, ClipDrawable.HORIZONTAL);
        batteryTrack.setForeground(batteryFill);
        LinearLayout batteryRow = new LinearLayout(this);
        batteryRow.setGravity(Gravity.CENTER_VERTICAL);
        batteryRow.addView(batteryTrack, new LinearLayout.LayoutParams(0, glass.dp(4), 1f));
        statusBattery = glass.text("—", 12, glass.ink(), true);
        statusBattery.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        statusBattery.setSingleLine(true);
        batteryRow.addView(statusBattery, margins(8, 0, 0, 0));
        batteryRow.setOnClickListener(v -> expandNotifications());
        batteryRow.setContentDescription("Заряд батареи");
        clockWidget.addView(batteryRow, margins(0, 8, 0, 0, -1, 24));
    }

    private void openCalendar() {
        startSafely(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR));
    }

    private void buildNavigationDock() {
        navigationDock = new LinearLayout(this);
        navigationDock.setOrientation(LinearLayout.VERTICAL);
        navigationDock.setPadding(glass.dp(6), 0, glass.dp(6), 0);
        navigationDock.setBackground(glass.panel(26));

        LinearLayout navigationRow = new LinearLayout(this);
        navigationDock.addView(navigationRow, new LinearLayout.LayoutParams(-1, glass.dp(48)));
        LinearLayout left = new LinearLayout(this);
        navigationRow.addView(left, new LinearLayout.LayoutParams(0, -1, 1f));
        addNavigationButton(left, R.drawable.nav_home, "Главная", false, this::showHome);

        LinearLayout center = new LinearLayout(this);
        navigationRow.addView(center, new LinearLayout.LayoutParams(glass.dp(56), -1));
        addNavigationButton(center, R.drawable.nav_apps, "Все приложения", true, () -> openDrawer(false));

        LinearLayout right = new LinearLayout(this);
        navigationRow.addView(right, new LinearLayout.LayoutParams(0, -1, 1f));
        addNavigationButton(right, R.drawable.nav_search, "Поиск", false, () -> openDrawer(true));
        addNavigationButton(right, R.drawable.nav_folders, "Папки", false, this::openFoldersPane);

        root.addView(navigationDock, new FrameLayout.LayoutParams(-1, glass.dp(48), Gravity.TOP));
    }

    private void addNavigationButton(LinearLayout group, int icon, String label, boolean primary, Runnable action) {
        ImageView button = new ImageView(this);
        button.setImageResource(icon);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setColorFilter(primary ? glass.onAccentContainer() : glass.ink());
        button.setBackground(glass.ripple(primary ? glass.accentPill() : null));
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, glass.dp(44), 1f);
        params.gravity = Gravity.CENTER_VERTICAL;
        group.addView(button, params);
    }

    private void layoutNavigationDock() {
        if (dock == null || dock.getParent() == null) {
            return;
        }
        FrameLayout.LayoutParams dockParams = (FrameLayout.LayoutParams) dock.getLayoutParams();
        dockParams.setMargins(glass.dp(18), 0, glass.dp(18), insetBottom + glass.dp(8));
        FrameLayout.LayoutParams navParams = (FrameLayout.LayoutParams) navigationDock.getLayoutParams();
        navParams.setMargins(glass.dp(18), insetTop + glass.dp(8), glass.dp(18), 0);
        navigationDock.setLayoutParams(navParams);
        FrameLayout.LayoutParams contentParams = (FrameLayout.LayoutParams) content.getLayoutParams();
        contentParams.topMargin = editingDesktop ? insetTop : navParams.topMargin + navParams.height;
        boolean dockVisible = !editingDesktop || dragging;
        contentParams.bottomMargin = dockVisible ? dockParams.height + dockParams.bottomMargin : 0;
        dock.setLayoutParams(dockParams);
        content.setLayoutParams(contentParams);
        home.setPadding(glass.dp(18), glass.dp(8), glass.dp(18),
                dockVisible ? glass.dp(6) : insetBottom + glass.dp(14));
    }

    private void showHome() {
        closeFoldersPane();
        closeDrawer();
        if (editingDesktop) {
            setDesktopEditing(false);
        }
        if (pager.page() != 0) {
            pager.setPage(0, true);
        }
    }

    private void openFoldersPane() {
        if (foldersPane != null) {
            return;
        }
        closeDrawer();
        foldersPane = new ScrollView(this);
        foldersPane.setFillViewport(true);
        foldersPane.setBackground(glass.panel(28));
        foldersPane.setPadding(glass.dp(18), glass.dp(18), glass.dp(18), glass.dp(16));

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        foldersPane.addView(list, new ScrollView.LayoutParams(-1, -2));
        list.addView(glass.text("Папки", 24, glass.ink(), true), margins(0, 0, 0, 12));
        boolean hasFolders = false;
        for (Desktop.Item folder : desktop.items) {
            if (folder.type != Desktop.FOLDER) {
                continue;
            }
            hasFolders = true;
            String name = folder.title == null ? "Папка" : folder.title;
            TextView entry = glass.text(name, 16, glass.ink(), true);
            entry.setGravity(Gravity.CENTER_VERTICAL);
            entry.setPadding(glass.dp(14), 0, glass.dp(14), 0);
            entry.setBackground(glass.ripple(glass.pill()));
            entry.setOnClickListener(v -> {
                closeFoldersPane();
                pager.setPage(folder.page, false);
                openFolder(folder);
            });
            list.addView(entry, margins(0, 0, 0, 8, -1, 48));
        }
        if (!hasFolders) {
            list.addView(glass.text("На рабочем столе пока нет папок", 15, glass.muted(), false));
        }
        content.addView(foldersPane, new FrameLayout.LayoutParams(-1, -1));
    }

    private void closeFoldersPane() {
        if (foldersPane != null) {
            content.removeView(foldersPane);
            foldersPane = null;
        }
    }

    private void addEditAction(String label, Runnable action) {
        TextView button = actionButton(label, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, glass.dp(46), 1f);
        params.setMargins(glass.dp(3), 0, glass.dp(3), 0);
        editActions.addView(button, params);
    }

    private void setDesktopEditing(boolean editing) {
        editingDesktop = editing;
        clockWidget.setVisibility(editing ? View.GONE : View.VISIBLE);
        editDone.setVisibility(editing ? View.VISIBLE : View.GONE);
        navigationDock.setVisibility(editing ? View.GONE : View.VISIBLE);
        updateEditingActions();
    }

    private void updateEditingActions() {
        editActions.setVisibility(editingDesktop && !dragging ? View.VISIBLE : View.GONE);
        dock.setVisibility(editingDesktop && !dragging ? View.GONE : View.VISIBLE);
        chooseStackApps.setVisibility(desktop == appStack && !dragging ? View.VISIBLE : View.GONE);
        layoutNavigationDock();
    }

    // region Данные

    private void reload() {
        worker.execute(() -> {
            List<Apps.App> list = apps.load();
            main.post(() -> {
                apps.set(list);
                ensureDefaultDock();
                syncDesktop();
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

    private int rows() {
        return desktop == appStack ? 2 : prefs.getInt("rows", 5);
    }

    private boolean allAppsOnDesktop() {
        return prefs.getBoolean("allOnDesktop", true);
    }

    /** Новые приложения — на стол (режим MIUI), удалённые — со стола. */
    private void syncDesktop() {
        desktop.columns = columns();
        desktop.rows = rows();
        java.util.Set<String> existing = new java.util.HashSet<>();
        for (Apps.App app : apps.all) {
            existing.add(app.key);
        }
        boolean first = !desktop.initialized();
        desktop.prune(existing);
        for (Desktop.Item item : desktop.items) {
            if (item.x + item.spanX > desktop.columns || item.y + item.spanY > desktop.rows) {
                desktop.reflow();
                break;
            }
        }
        if (desktop == appStack) {
            desktop.save();
            return;
        }
        List<String> dockKeys = apps.list(DOCK);
        if (first) {
            // Переносим закреплённые из 1.0, потом (в режиме MIUI) все остальные по алфавиту.
            for (String key : apps.list(HOME)) {
                if (existing.contains(key) && !desktop.containsApp(key)) {
                    desktop.addApp(key, 0);
                }
            }
        }
        if (allAppsOnDesktop()) {
            for (Apps.App app : apps.all) {
                if (!dockKeys.contains(app.key) && !desktop.containsApp(app.key)) {
                    desktop.addApp(app.key, 0);
                }
            }
        }
        desktop.save();
    }

    private void renderHome() {
        desktop.columns = columns();
        desktop.rows = rows();
        chooseStackApps.setVisibility(desktop == appStack && !dragging ? View.VISIBLE : View.GONE);
        chooseStackApps.setEnabled(!apps.all.isEmpty());
        chooseStackApps.setText(desktop.items.isEmpty() ? "Выбрать приложения" : "Изменить приложения");
        stackPanel.setBackground(desktop == appStack ? glass.panel(26) : null);
        int keep = pager.page();
        pager.row.removeAllViews();
        int pageCount = desktop.pages + (dragging ? 1 : 0);
        for (int page = 0; page < pageCount; page++) {
            CellLayout cells = new CellLayout(this, page, desktop.columns, desktop.rows, glass.panel(22));
            cells.setOnLongClickListener(v -> {
                setDesktopEditing(true);
                return true;
            });
            cells.setOnDragListener(this::onDesktopDrag);
            for (Desktop.Item item : desktop.items) {
                if (item.page != page) {
                    continue;
                }
                View view = itemView(item);
                if (view != null) {
                    view.setTag(item);
                    cells.addView(view);
                }
            }
            pager.addPage(cells);
        }
        pager.post(() -> pager.setPage(Math.min(keep, pager.count() - 1), false));
        updateDots(Math.min(keep, pageCount - 1));
        renderDock();
    }

    private void renderDock() {
        dock.removeAllViews();
        List<Apps.App> docked = apps.resolve(DOCK);
        int shortcutSize = Math.min(iconSize(), glass.dp(40));
        for (Apps.App app : docked) {
            ImageView icon = new ImageView(this);
            bindIcon(icon, app, shortcutSize);
            icon.setContentDescription(app.label);
            icon.setBackground(glass.ripple(null));
            DragInfo info = new DragInfo();
            info.appKey = app.key;
            info.fromDock = true;
            icon.setOnTouchListener(new TileTouch(app, info));
            dock.addView(icon, new LinearLayout.LayoutParams(0, shortcutSize + glass.dp(4), 1f));
        }
        if (docked.isEmpty()) {
            TextView hint = glass.text("Перетащите сюда приложение", 13, glass.muted(), false);
            hint.setGravity(Gravity.CENTER);
            dock.addView(hint, new LinearLayout.LayoutParams(-1, shortcutSize));
        }
        dock.setOnDragListener(this::onDockDrag);
    }

    private void buildPageControls() {
        pageControls = new FrameLayout(this);
        stackPanel.addView(pageControls, margins(6, 2, 6, 0, -1, 44));
        previousPage = addPageArrow("‹", "Предыдущая страница", -1, Gravity.LEFT);
        nextPage = addPageArrow("›", "Следующая страница", 1, Gravity.RIGHT);
        dots = new LinearLayout(this);
        dots.setGravity(Gravity.CENTER);
        pageControls.addView(dots, new FrameLayout.LayoutParams(-2, -1, Gravity.CENTER));
        pageControls.setVisibility(View.GONE);
    }

    private TextView addPageArrow(String symbol, String label, int direction, int gravity) {
        TextView arrow = glass.onWall(symbol, 28, false);
        arrow.setGravity(Gravity.CENTER);
        arrow.setContentDescription(label);
        arrow.setBackground(glass.ripple(glass.pill()));
        arrow.setOnClickListener(v -> pager.setPage(pager.page() + direction, true));
        pageControls.addView(arrow, new FrameLayout.LayoutParams(glass.dp(44), -1, gravity));
        return arrow;
    }

    private void updateDots(int current) {
        if (dots == null) {
            return;
        }
        int count = pager.count();
        pageControls.setVisibility(count > 1 ? View.VISIBLE : View.GONE);
        previousPage.setEnabled(current > 0);
        nextPage.setEnabled(current < count - 1);
        previousPage.setAlpha(previousPage.isEnabled() ? 1f : 0.35f);
        nextPage.setAlpha(nextPage.isEnabled() ? 1f : 0.35f);
        int visible = Math.min(7, count);
        int first = Math.max(0, Math.min(current - 3, count - visible));
        if (dots.getChildCount() != visible) {
            dots.removeAllViews();
            for (int i = 0; i < visible; i++) {
                View dot = new View(this);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(glass.dp(7), glass.dp(7));
                params.setMargins(glass.dp(4), 0, glass.dp(4), 0);
                dots.addView(dot, params);
            }
        }
        for (int i = 0; i < visible; i++) {
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(first + i == current ? Color.WHITE : 0x66FFFFFF);
            dots.getChildAt(i).setBackground(shape);
        }
        dots.setContentDescription("Страница " + (current + 1) + " из " + count);
    }

    private void openStackPicker() {
        List<Apps.App> options = new ArrayList<>(apps.all);
        String[] names = new String[options.size()];
        boolean[] checked = new boolean[options.size()];
        for (int i = 0; i < options.size(); i++) {
            Apps.App app = options.get(i);
            names[i] = app.label + (app.isWork() ? " · рабочий профиль" : "");
            checked[i] = appStack.containsApp(app.key);
        }
        new AlertDialog.Builder(this)
                .setTitle("Приложения на главной")
                .setMultiChoiceItems(names, checked, (dialog, index, enabled) -> checked[index] = enabled)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Готово", (dialog, which) -> {
                    java.util.Set<String> selected = new java.util.HashSet<>();
                    for (int i = 0; i < options.size(); i++) {
                        if (checked[i] && apps.find(options.get(i).key) != null) {
                            selected.add(options.get(i).key);
                        }
                    }
                    appStack.prune(selected);
                    for (Apps.App app : options) {
                        if (selected.contains(app.key) && !appStack.containsApp(app.key)) {
                            appStack.addApp(app.key, 0);
                        }
                    }
                    appStack.save();
                    renderHome();
                }).show();
    }

    private View itemView(Desktop.Item item) {
        if (item.type == Desktop.APP) {
            Apps.App app = apps.find(item.key);
            if (app == null) {
                return null;
            }
            DragInfo info = new DragInfo();
            info.appKey = app.key;
            info.item = item;
            View tile = appTile(app, true);
            tile.setOnTouchListener(new TileTouch(app, info));
            return tile;
        }
        if (item.type == Desktop.FOLDER) {
            return folderTile(item);
        }
        if (item.type == Desktop.WIDGET) {
            return widgetTile(item);
        }
        return null;
    }

    private View appTile(Apps.App app, boolean onWallpaper) {
        LinearLayout tile = onWallpaper ? new DesktopTile() : new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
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
        return tile;
    }

    private final class DesktopTile extends LinearLayout {
        DesktopTile() {
            super(LauncherActivity.this);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int height = MeasureSpec.getSize(heightSpec);
            int gap = glass.dp(8);
            int labelHeight = 0;
            if (getChildCount() > 1) {
                View label = getChildAt(1);
                label.measure(widthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                labelHeight = label.getMeasuredHeight();
                boolean labelFits = height - gap - labelHeight >= glass.dp(24);
                label.getLayoutParams().height = labelFits ? labelHeight : 0;
                if (!labelFits) {
                    labelHeight = 0;
                }
            }
            int size = Math.max(0, Math.min(iconSize(), Math.min(width - gap, height - gap - labelHeight)));
            ViewGroup.LayoutParams iconParams = getChildAt(0).getLayoutParams();
            iconParams.width = size;
            iconParams.height = size;
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    // ---- Папки (как в MIUI: перетащите значок на значок) ----

    private View folderTile(Desktop.Item item) {
        LinearLayout tile = new DesktopTile();
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        int size = iconSize();
        GridLayout preview = new GridLayout(this) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int edge = MeasureSpec.getSize(widthSpec);
                int pad = Math.round(edge * 0.12f);
                int mini = (edge - pad * 3) / 2;
                setPadding(pad, pad, pad, pad);
                for (int i = 0; i < getChildCount(); i++) {
                    View icon = getChildAt(i);
                    GridLayout.LayoutParams params = (GridLayout.LayoutParams) icon.getLayoutParams();
                    int left = i % 2 == 1 ? pad / 2 : 0;
                    int top = i >= 2 ? pad / 2 : 0;
                    if (params.width != mini || params.leftMargin != left || params.topMargin != top) {
                        params.width = mini;
                        params.height = mini;
                        params.setMargins(left, top, 0, 0);
                        icon.setLayoutParams(params);
                    }
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        preview.setColumnCount(2);
        preview.setBackground(glass.panel(size * 0.28f / glass.density));
        for (int i = 0; i < Math.min(4, item.apps.size()); i++) {
            Apps.App app = apps.find(item.apps.get(i));
            ImageView icon = new ImageView(this);
            if (app != null) {
                bindIcon(icon, app, Math.round(size * 0.32f));
            }
            preview.addView(icon, new GridLayout.LayoutParams());
        }
        tile.addView(preview, new LinearLayout.LayoutParams(size, size));
        if (labels()) {
            TextView label = glass.onWall(item.title == null ? "Папка" : item.title, 12, false);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER);
            label.setPadding(glass.dp(4), glass.dp(6), glass.dp(4), 0);
            tile.addView(label, new LinearLayout.LayoutParams(-1, -2));
        }
        DragInfo info = new DragInfo();
        info.item = item;
        tile.setOnTouchListener(new TileTouch(null, info));
        tile.setContentDescription("Папка " + item.title);
        return tile;
    }

    private void openFolder(Desktop.Item folder) {
        closeFolder();
        folderOverlay = new FrameLayout(this);
        folderOverlay.setBackgroundColor(0x66000000);
        folderOverlay.setOnClickListener(v -> closeFolder());
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        panel.setPadding(glass.dp(18), glass.dp(16), glass.dp(18), glass.dp(18));
        panel.setBackground(glass.panel(30));
        EditText title = new EditText(this);
        title.setText(folder.title == null ? "Папка" : folder.title);
        title.setTextColor(glass.ink());
        title.setTextSize(20);
        title.setSingleLine(true);
        title.setGravity(Gravity.CENTER);
        title.setBackground(null);
        title.setOnFocusChangeListener((v, focus) -> {
            if (!focus) {
                folder.title = title.getText().toString().trim().isEmpty() ? "Папка" : title.getText().toString().trim();
                desktop.save();
            }
        });
        panel.addView(title, new LinearLayout.LayoutParams(-1, -2));
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(Math.min(4, Math.max(3, columns() - 1)));
        int cell = glass.dp(76);
        for (String key : folder.apps) {
            Apps.App app = apps.find(key);
            if (app == null) {
                continue;
            }
            View tile = appTile(app, false);
            DragInfo info = new DragInfo();
            info.appKey = key;
            info.folder = folder;
            tile.setOnTouchListener(new TileTouch(app, info));
            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.width = cell;
            params.height = cell + glass.dp(10);
            grid.addView(tile, params);
        }
        panel.addView(grid, new LinearLayout.LayoutParams(-2, -2));
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        folderOverlay.addView(panel, panelParams);
        root.addView(folderOverlay, new FrameLayout.LayoutParams(-1, -1));
        panel.setScaleX(0.85f);
        panel.setScaleY(0.85f);
        panel.setAlpha(0f);
        panel.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).setInterpolator(emphasized).start();
        animateBlur(true);
        folderOverlay.setTag(folder);
        folderOverlay.setTag(R.id.folder_title, title);
    }

    private void closeFolder() {
        if (folderOverlay == null) {
            return;
        }
        Object folderTag = folderOverlay.getTag();
        Object titleTag = folderOverlay.getTag(R.id.folder_title);
        if (folderTag instanceof Desktop.Item && titleTag instanceof EditText) {
            String text = ((EditText) titleTag).getText().toString().trim();
            ((Desktop.Item) folderTag).title = text.isEmpty() ? "Папка" : text;
            desktop.save();
        }
        hideKeyboard();
        FrameLayout closing = folderOverlay;
        folderOverlay = null;
        closing.animate().alpha(0f).setDuration(160).withEndAction(() -> root.removeView(closing)).start();
        if (!drawerOpen) {
            animateBlur(false);
        }
        renderHome();
    }

    // ---- Виджеты ----

    private View widgetTile(Desktop.Item item) {
        AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(item.widgetId);
        if (info == null) {
            return null;
        }
        WidgetView view = (WidgetView) widgetHost.createView(getApplicationContext(), item.widgetId, info);
        view.setAppWidget(item.widgetId, info);
        view.listener = widget -> showWidgetMenu(item, widget);
        int pad = glass.dp(4);
        view.setPadding(pad, pad, pad, pad);
        return view;
    }

    private void showWidgetMenu(Desktop.Item item, View anchor) {
        dismissPopup();
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(glass.dp(8), glass.dp(8), glass.dp(8), glass.dp(8));
        menu.setBackground(glass.panel(24));
        menuItem(menu, "✕", "Убрать виджет", () -> {
            desktop.items.remove(item);
            widgetHost.deleteAppWidgetId(item.widgetId);
            desktop.compactPages();
            desktop.save();
            renderHome();
        });
        menuItem(menu, "⇢", "На следующую страницу", () -> {
            int[] spot = desktop.findSpace(item.page + 1, item.spanX, item.spanY);
            item.page = spot[0];
            item.x = spot[1];
            item.y = spot[2];
            desktop.compactPages();
            desktop.save();
            renderHome();
        });
        showMenuAt(menu, anchor);
    }

    private void openWidgetPicker() {
        closeSheet();
        List<AppWidgetProviderInfo> providers = widgetManager.getInstalledProviders();
        providers.sort((a, b) -> String.valueOf(a.loadLabel(getPackageManager())).compareToIgnoreCase(String.valueOf(b.loadLabel(getPackageManager()))));
        sheet = new FrameLayout(this);
        sheet.setBackgroundColor(0x55000000);
        sheet.setOnClickListener(v -> closeSheet());
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        panel.setPadding(glass.dp(16), glass.dp(18), glass.dp(16), insetBottom + glass.dp(12));
        panel.setBackground(glass.panel(30));
        panel.addView(glass.text("Виджеты", 22, glass.ink(), true));
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        for (AppWidgetProviderInfo provider : providers) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(glass.dp(10), glass.dp(8), glass.dp(10), glass.dp(8));
            row.setBackground(glass.ripple(null));
            ImageView icon = new ImageView(this);
            try {
                icon.setImageDrawable(provider.loadIcon(this, getResources().getDisplayMetrics().densityDpi));
            } catch (RuntimeException ignored) {
                // Без иконки.
            }
            row.addView(icon, new LinearLayout.LayoutParams(glass.dp(36), glass.dp(36)));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(glass.dp(12), 0, 0, 0);
            texts.addView(glass.text(String.valueOf(provider.loadLabel(getPackageManager())), 15, glass.ink(), true));
            String appLabel = provider.provider.getPackageName();
            try {
                appLabel = String.valueOf(getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(appLabel, 0)));
            } catch (Exception ignored) {
                // Покажем имя пакета.
            }
            int[] span = widgetSpan(provider);
            texts.addView(glass.text(appLabel + " · " + span[0] + "×" + span[1], 12, glass.muted(), false));
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
            row.setOnClickListener(v -> addWidget(provider));
            list.addView(row);
        }
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, Math.round(getResources().getDisplayMetrics().heightPixels * 0.6f)));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        params.setMargins(glass.dp(8), 0, glass.dp(8), glass.dp(8));
        sheet.addView(panel, params);
        root.addView(sheet, new FrameLayout.LayoutParams(-1, -1));
    }

    private int[] widgetSpan(AppWidgetProviderInfo info) {
        View page = pager.count() > 0 ? pager.row.getChildAt(0) : null;
        float cellW = page != null && page.getWidth() > 0 ? page.getWidth() / (float) columns() : getResources().getDisplayMetrics().widthPixels / (float) columns();
        float cellH = page != null && page.getHeight() > 0 ? page.getHeight() / (float) rows() : cellW * 1.2f;
        int spanX = Math.max(1, Math.min(columns(), (int) Math.ceil(info.minWidth / cellW)));
        int spanY = Math.max(1, Math.min(rows(), (int) Math.ceil(info.minHeight / cellH)));
        if (info.targetCellWidth > 0) {
            spanX = Math.min(columns(), info.targetCellWidth);
        }
        if (info.targetCellHeight > 0) {
            spanY = Math.min(rows(), info.targetCellHeight);
        }
        return new int[]{spanX, spanY};
    }

    private void addWidget(AppWidgetProviderInfo provider) {
        closeSheet();
        int id = widgetHost.allocateAppWidgetId();
        pendingWidgetId = id;
        if (widgetManager.bindAppWidgetIdIfAllowed(id, provider.getProfile(), provider.provider, null)) {
            configureOrPlace(id);
        } else {
            Intent bind = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, provider.getProfile());
            startActivityForResult(bind, REQ_BIND_WIDGET);
        }
    }

    private void configureOrPlace(int id) {
        AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(id);
        if (info == null) {
            widgetHost.deleteAppWidgetId(id);
            return;
        }
        if (info.configure != null) {
            try {
                widgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIGURE_WIDGET, null);
                return;
            } catch (RuntimeException e) {
                // Если настройка не открылась — ставим как есть.
            }
        }
        placeWidget(id);
    }

    private void placeWidget(int id) {
        AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(id);
        if (info == null) {
            return;
        }
        int[] span = widgetSpan(info);
        Desktop.Item item = new Desktop.Item();
        item.type = Desktop.WIDGET;
        item.widgetId = id;
        item.spanX = span[0];
        item.spanY = span[1];
        int[] spot = desktop.findSpace(pager.page(), span[0], span[1]);
        item.page = spot[0];
        item.x = spot[1];
        item.y = spot[2];
        desktop.items.add(item);
        desktop.save();
        renderHome();
        pager.post(() -> pager.setPage(item.page, true));
        pendingWidgetId = -1;
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQ_BIND_WIDGET && request != REQ_CONFIGURE_WIDGET) {
            return;
        }
        int id = data != null ? data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingWidgetId) : pendingWidgetId;
        if (result != RESULT_OK) {
            if (id != -1) {
                widgetHost.deleteAppWidgetId(id);
            }
            pendingWidgetId = -1;
            return;
        }
        if (request == REQ_BIND_WIDGET) {
            configureOrPlace(id);
        } else {
            placeWidget(id);
        }
    }

    // ---- Перетаскивание (drag & drop) ----

    private static final class DragInfo {
        String appKey;
        Desktop.Item item;
        Desktop.Item folder;
        boolean fromDock;
    }

    /** Касание значка: тап — запуск, удержание — меню, удержание + движение — перетаскивание. */
    private final class TileTouch implements View.OnTouchListener {
        private final Apps.App app;
        private final DragInfo info;
        private float downX;
        private float downY;
        private boolean longPressed;
        private View view;
        private final Runnable longPress = () -> {
            longPressed = true;
            holdingTile = true;
            if (view != null) {
                // Дальше палец двигает значок, а не листает страницы.
                view.getParent().requestDisallowInterceptTouchEvent(true);
                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                if (TileTouch.this.app != null) {
                    showAppMenu(TileTouch.this.app, view);
                } else if (TileTouch.this.info.item != null && TileTouch.this.info.item.type == Desktop.FOLDER) {
                    showFolderMenu(TileTouch.this.info.item, view);
                }
            }
        };

        TileTouch(Apps.App app, DragInfo info) {
            this.app = app;
            this.info = info;
        }

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view = v;
                    longPressed = false;
                    downX = event.getRawX();
                    downY = event.getRawY();
                    v.setPressed(true);
                    v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float distance = (float) Math.hypot(event.getRawX() - downX, event.getRawY() - downY);
                    if (!longPressed && distance > ViewConfiguration.get(LauncherActivity.this).getScaledTouchSlop()) {
                        // Обычная прокрутка/свайп — отдаём жест дальше.
                        v.removeCallbacks(longPress);
                        v.setPressed(false);
                        return false;
                    }
                    if (longPressed && distance > glass.dp(12)) {
                        dismissPopup();
                        v.setPressed(false);
                        startDrag(v, info);
                        longPressed = false;
                        holdingTile = false;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    holdingTile = false;
                    v.removeCallbacks(longPress);
                    v.setPressed(false);
                    if (!longPressed) {
                        if (app != null) {
                            launch(app, v);
                        } else if (info.item != null && info.item.type == Desktop.FOLDER) {
                            openFolder(info.item);
                        }
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    holdingTile = false;
                    v.removeCallbacks(longPress);
                    v.setPressed(false);
                    return true;
                default:
                    return true;
            }
        }
    }

    private boolean holdingTile;

    private void showFolderMenu(Desktop.Item folder, View anchor) {
        dismissPopup();
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(glass.dp(8), glass.dp(8), glass.dp(8), glass.dp(8));
        menu.setBackground(glass.panel(24));
        menuItem(menu, "▢", "Открыть", () -> openFolder(folder));
        menuItem(menu, "⇱", "Разгруппировать", () -> {
            desktop.items.remove(folder);
            for (String key : folder.apps) {
                desktop.addApp(key, folder.page);
            }
            desktop.save();
            renderHome();
        });
        showMenuAt(menu, anchor);
    }

    private void startDrag(View source, DragInfo info) {
        if (folderOverlay != null) {
            FrameLayout closing = folderOverlay;
            folderOverlay = null;
            root.removeView(closing);
            animateBlur(false);
        }
        if (drawerOpen) {
            closeDrawer();
        }
        dragging = true;
        updateEditingActions();
        View.DragShadowBuilder shadow = new View.DragShadowBuilder(source);
        if (!source.startDragAndDrop(ClipData.newPlainText("glass", "app"), shadow, info, View.DRAG_FLAG_OPAQUE)) {
            dragging = false;
            updateEditingActions();
            return;
        }
        source.setAlpha(0.35f);
        root.post(() -> {
            renderHome(); // добавляет пустую страницу в конце для переноса
            showDragBar(true);
        });
    }

    private void endDrag() {
        if (!dragging) {
            return;
        }
        dragging = false;
        updateEditingActions();
        if (edgeScroll != null) {
            pager.removeCallbacks(edgeScroll);
            edgeScroll = null;
        }
        showDragBar(false);
        desktop.compactPages();
        desktop.save();
        renderHome();
    }

    private boolean onDesktopDrag(View view, DragEvent event) {
        CellLayout cells = (CellLayout) view;
        Object state = event.getLocalState();
        if (!(state instanceof DragInfo)) {
            return false;
        }
        DragInfo info = (DragInfo) state;
        int spanX = info.item != null ? info.item.spanX : 1;
        int spanY = info.item != null ? info.item.spanY : 1;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return true;
            case DragEvent.ACTION_DRAG_LOCATION: {
                int cx = Math.min(cells.cellX(event.getX()), desktop.columns - spanX);
                int cy = Math.min(cells.cellY(event.getY()), desktop.rows - spanY);
                cells.showHighlight(cx, cy, spanX, spanY);
                scheduleEdgeScroll(event.getX(), cells.getWidth());
                return true;
            }
            case DragEvent.ACTION_DRAG_EXITED:
                cells.clearHighlight();
                return true;
            case DragEvent.ACTION_DROP: {
                cells.clearHighlight();
                int cx = Math.min(cells.cellX(event.getX()), desktop.columns - spanX);
                int cy = Math.min(cells.cellY(event.getY()), desktop.rows - spanY);
                dropOnDesktop(info, cells.page, cx, cy);
                return true;
            }
            case DragEvent.ACTION_DRAG_ENDED:
                cells.clearHighlight();
                root.post(this::endDrag);
                return true;
            default:
                return true;
        }
    }

    private void scheduleEdgeScroll(float x, int width) {
        int edge = glass.dp(28);
        int direction = x < edge ? -1 : x > width - edge ? 1 : 0;
        if (direction == 0) {
            if (edgeScroll != null) {
                pager.removeCallbacks(edgeScroll);
                edgeScroll = null;
            }
            return;
        }
        if (edgeScroll != null) {
            return;
        }
        edgeScroll = () -> {
            edgeScroll = null;
            pager.setPage(pager.page() + direction, true);
        };
        pager.postDelayed(edgeScroll, 550);
    }

    /** Бросили на стол: в пустую ячейку — перенос, на значок — папка, на папку — в папку. */
    private void dropOnDesktop(DragInfo info, int page, int x, int y) {
        if (page >= desktop.pages) {
            desktop.pages = page + 1;
        }
        Desktop.Item moving = info.item;
        Desktop.Item target = desktop.at(page, x, y);
        if (target == moving) {
            target = null;
        }
        String key = info.appKey;
        boolean isApp = key != null;
        if (target != null && isApp && (moving == null || moving.type == Desktop.APP)) {
            if (target.type == Desktop.APP && !key.equals(target.key)) {
                detachSource(info);
                target.type = Desktop.FOLDER;
                target.apps.clear();
                target.apps.add(target.key);
                target.apps.add(key);
                target.key = null;
                target.title = "Папка";
                return;
            }
            if (target.type == Desktop.FOLDER && !target.apps.contains(key)) {
                detachSource(info);
                target.apps.add(key);
                return;
            }
        }
        int spanX = moving != null ? moving.spanX : 1;
        int spanY = moving != null ? moving.spanY : 1;
        if (!desktop.free(page, x, y, spanX, spanY, moving)) {
            return; // занято — значок вернётся на место
        }
        if (moving != null && desktop.items.contains(moving)) {
            moving.page = page;
            moving.x = x;
            moving.y = y;
            return;
        }
        detachSource(info);
        Desktop.Item item = new Desktop.Item();
        item.type = Desktop.APP;
        item.key = key;
        item.page = page;
        item.x = x;
        item.y = y;
        desktop.items.add(item);
    }

    /** Убирает перетаскиваемый значок с прежнего места (стол, док или папка). */
    private void detachSource(DragInfo info) {
        if (info.fromDock && info.appKey != null) {
            List<String> dockKeys = apps.list(DOCK);
            dockKeys.remove(info.appKey);
            apps.save(DOCK, dockKeys);
        }
        if (info.folder != null) {
            info.folder.apps.remove(info.appKey);
            if (info.folder.apps.size() == 1) {
                info.folder.type = Desktop.APP;
                info.folder.key = info.folder.apps.get(0);
                info.folder.apps.clear();
                info.folder.title = null;
            } else if (info.folder.apps.isEmpty()) {
                desktop.items.remove(info.folder);
            }
        }
        if (info.item != null) {
            desktop.items.remove(info.item);
        }
    }

    private boolean onDockDrag(View view, DragEvent event) {
        Object state = event.getLocalState();
        if (!(state instanceof DragInfo)) {
            return false;
        }
        DragInfo info = (DragInfo) state;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return info.appKey != null;
            case DragEvent.ACTION_DRAG_ENTERED:
                dock.animate().scaleX(1.03f).scaleY(1.03f).setDuration(120).start();
                return true;
            case DragEvent.ACTION_DRAG_EXITED:
            case DragEvent.ACTION_DRAG_ENDED:
                dock.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                if (event.getAction() == DragEvent.ACTION_DRAG_ENDED) {
                    root.post(this::endDrag);
                }
                return true;
            case DragEvent.ACTION_DROP: {
                List<String> dockKeys = apps.list(DOCK);
                if (dockKeys.contains(info.appKey) && !info.fromDock) {
                    return true;
                }
                boolean wasDock = info.fromDock;
                detachSource(info);
                dockKeys = apps.list(DOCK);
                int index = Math.max(0, Math.min(dockKeys.size(), (int) (event.getX() / Math.max(1, dock.getWidth()) * (dockKeys.size() + 1))));
                if (!wasDock && dockKeys.size() >= DOCK_LIMIT) {
                    // Док полон: вытесненное приложение уходит на стол.
                    String out = dockKeys.remove(dockKeys.size() - 1);
                    desktop.addApp(out, pager.page());
                }
                dockKeys.add(Math.min(index, dockKeys.size()), info.appKey);
                apps.save(DOCK, dockKeys);
                return true;
            }
            default:
                return true;
        }
    }

    private void buildDragBar() {
        dragBar = new LinearLayout(this);
        dragBar.setGravity(Gravity.CENTER);
        dragBar.setVisibility(View.GONE);
        TextView remove = dropZone("✕  Убрать", false);
        TextView uninstall = dropZone("🗑  Удалить", true);
        dragBar.addView(remove, new LinearLayout.LayoutParams(0, glass.dp(52), 1f));
        View gap = new View(this);
        dragBar.addView(gap, new LinearLayout.LayoutParams(glass.dp(10), 1));
        dragBar.addView(uninstall, new LinearLayout.LayoutParams(0, glass.dp(52), 1f));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        params.setMargins(glass.dp(16), 0, glass.dp(16), 0);
        root.addView(dragBar, params);
    }

    private TextView dropZone(String label, boolean uninstall) {
        TextView zone = glass.text(label, 15, glass.ink(), true);
        zone.setGravity(Gravity.CENTER);
        zone.setBackground(glass.pill());
        zone.setOnDragListener((v, event) -> {
            Object state = event.getLocalState();
            if (!(state instanceof DragInfo)) {
                return false;
            }
            DragInfo info = (DragInfo) state;
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED:
                    v.setBackground(glass.accentPill());
                    return true;
                case DragEvent.ACTION_DRAG_EXITED:
                    v.setBackground(glass.pill());
                    return true;
                case DragEvent.ACTION_DROP:
                    v.setBackground(glass.pill());
                    if (uninstall) {
                        String key = info.appKey;
                        if (key == null && info.item != null && info.item.type == Desktop.APP) {
                            key = info.item.key;
                        }
                        Apps.App app = key == null ? null : apps.find(key);
                        if (app != null) {
                            startSafely(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.info.getComponentName().getPackageName())));
                        }
                    } else {
                        if (info.item != null && info.item.type == Desktop.WIDGET) {
                            widgetHost.deleteAppWidgetId(info.item.widgetId);
                        }
                        detachSource(info);
                    }
                    return true;
                case DragEvent.ACTION_DRAG_ENDED:
                    v.setBackground(glass.pill());
                    root.post(this::endDrag);
                    return true;
                default:
                    return true;
            }
        });
        return zone;
    }

    private void showDragBar(boolean show) {
        dragBar.setPadding(0, insetTop + glass.dp(6), 0, 0);
        if (show) {
            dragBar.setVisibility(View.VISIBLE);
            dragBar.setAlpha(0f);
            dragBar.animate().alpha(1f).setDuration(150).start();
        } else {
            dragBar.animate().alpha(0f).setDuration(150).withEndAction(() -> dragBar.setVisibility(View.GONE)).start();
        }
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

    private void updateBattery(Intent battery) {
        int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (level < 0 || scale <= 0) {
            batteryFill.setLevel(0);
            statusBattery.setText("—");
            return;
        }
        int percent = Math.min(100, Math.round(level * 100f / scale));
        boolean charging = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        batteryFill.setLevel(percent * 100);
        statusBattery.setText((charging ? "⚡ " : "") + percent + "%");
        ((View) statusBattery.getParent()).setContentDescription(
                (charging ? "Заряжается, " : "Заряд батареи, ") + percent + "%");
    }

    private void updateNextAlarm() {
        AlarmManager alarms = getSystemService(AlarmManager.class);
        AlarmManager.AlarmClockInfo next = alarms == null ? null : alarms.getNextAlarmClock();
        nextAlarm.setVisibility(next == null ? View.GONE : View.VISIBLE);
        if (next != null) {
            nextAlarm.setText("Будильник · " + new SimpleDateFormat("EEE HH:mm", Locale.forLanguageTag("ru"))
                    .format(new Date(next.getTriggerTime())));
        }
    }

    // endregion

    // region Меню приложений

    private void openDrawer(boolean focusSearch) {
        if (editingDesktop) {
            return;
        }
        closeFoldersPane();
        if (drawerOpen) {
            if (focusSearch) {
                focusDrawerSearch();
            } else {
                hideKeyboard();
                search.clearFocus();
                search.setText("");
                drawerGrid.setSelection(0);
            }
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
            focusDrawerSearch();
        }
    }

    private void focusDrawerSearch() {
        search.requestFocus();
        main.postDelayed(() -> {
            if (drawerOpen && search.hasFocus()) {
                getSystemService(InputMethodManager.class).showSoftInput(search, 0);
            }
        }, 150);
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
        boolean onHome = desktop.containsApp(app.key);
        menuItem(menu, onHome ? "✕" : "＋", onHome ? "Убрать с рабочего стола" : "На рабочий стол", () -> {
            if (onHome) {
                removeFromDesktop(app.key);
            } else {
                desktop.addApp(app.key, pager.page());
            }
            desktop.save();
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

        showMenuAt(menu, anchor);
    }

    private void removeFromDesktop(String key) {
        for (Desktop.Item item : new ArrayList<>(desktop.items)) {
            if (item.type == Desktop.APP && key.equals(item.key)) {
                desktop.items.remove(item);
            } else if (item.type == Desktop.FOLDER && item.apps.remove(key)) {
                if (item.apps.size() == 1) {
                    item.type = Desktop.APP;
                    item.key = item.apps.get(0);
                    item.apps.clear();
                    item.title = null;
                } else if (item.apps.isEmpty()) {
                    desktop.items.remove(item);
                }
            }
        }
        // В режиме «все приложения на столе» убранное не вернётся само.
        if (allAppsOnDesktop()) {
            prefs.edit().putBoolean("allOnDesktop", false).apply();
            toast("Автодобавление новых приложений выключено");
        }
    }

    private void showMenuAt(LinearLayout menu, View anchor) {
        // Не фокусируемое окно — чтобы после удержания можно было сразу тащить значок.
        popup = new PopupWindow(menu, glass.dp(250), ViewGroup.LayoutParams.WRAP_CONTENT, false);
        popup.setOutsideTouchable(true);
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
        choiceRow(panel, "Ряды обычного стола", new String[]{"4", "5", "6", "7"}, new int[]{4, 5, 6, 7}, prefs.getInt("rows", 5), value -> {
            prefs.edit().putInt("rows", value).apply();
            applyLayoutSettings();
        });
        int style = desktop == appStack ? 2 : allAppsOnDesktop() ? 1 : 0;
        choiceRow(panel, "Стиль стола", new String[]{"Подборка", "Все на столе", "Меню"}, new int[]{2, 1, 0}, style, value -> {
            SharedPreferences.Editor settings = prefs.edit().putBoolean("useAppStack", value == 2);
            if (value != 2) {
                settings.putBoolean("allOnDesktop", value == 1);
            }
            settings.apply();
            desktop = value == 2 ? appStack : classicDesktop;
            pager.setPage(0, false);
            syncDesktop();
            renderHome();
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
        actions.addView(actionButton("Виджеты", this::openWidgetPicker), new LinearLayout.LayoutParams(0, glass.dp(50), 1f));
        View gap0 = new View(this);
        actions.addView(gap0, new LinearLayout.LayoutParams(glass.dp(10), 1));
        actions.addView(actionButton("Обои", this::openWallpaperPicker),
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
        if (desktop.columns != columns() || desktop.rows != rows()) {
            desktop.columns = columns();
            desktop.rows = rows();
            desktop.reflow();
            desktop.save();
        }
        renderHome();
        adapter.notifyDataSetChanged();
    }

    private void restyle() {
        drawer.setBackground(glass.panel(34));
        clockWidget.setBackground(glass.panel(26));
        navigationDock.setBackground(glass.panel(26));
        dock.setBackground(glass.panel(26));
        stackPanel.setBackground(desktop == appStack ? glass.panel(26) : null);
        editActions.setBackground(glass.panel(24));
        search.setBackground(glass.pill());
    }

    private void openWallpaperPicker() {
        startSafely(Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), "Обои"));
    }

    private void offerDefaultLauncher() {
        RoleManager roles = getSystemService(RoleManager.class);
        if (prefs.getBoolean("defaultLauncherOffered", false) || roles == null
                || !roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) {
            return;
        }
        prefs.edit().putBoolean("defaultLauncherOffered", true).apply();
        new AlertDialog.Builder(this)
                .setTitle("Сделать Glass Launcher основным?")
                .setMessage("Android будет открывать Glass Launcher при нажатии кнопки «Домой».")
                .setNegativeButton("Позже", null)
                .setPositiveButton("Сделать основным", (dialog, which) -> requestDefaultLauncher())
                .show();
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
