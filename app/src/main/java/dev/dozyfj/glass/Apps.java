package dev.dozyfj.glass;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.os.UserHandle;
import android.util.LruCache;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Список приложений (включая рабочий профиль), иконки с кэшем и закреплённые приложения. */
final class Apps {
    static final class App {
        final LauncherActivityInfo info;
        final String key;
        final String label;
        final String search;

        App(LauncherActivityInfo info) {
            this.info = info;
            ComponentName component = info.getComponentName();
            this.key = component.flattenToShortString() + "#" + info.getUser().hashCode();
            this.label = String.valueOf(info.getLabel());
            this.search = (label + " " + component.getPackageName()).toLowerCase(Locale.ROOT);
        }

        boolean isWork() {
            return !Process.myUserHandle().equals(info.getUser());
        }
    }

    private final Context context;
    private final LauncherApps launcherApps;
    private final SharedPreferences prefs;
    private final LruCache<String, Drawable> icons;
    private final Map<String, App> byKey = new LinkedHashMap<>();
    List<App> all = new ArrayList<>();

    Apps(Context context, SharedPreferences prefs) {
        this.context = context;
        this.prefs = prefs;
        this.launcherApps = context.getSystemService(LauncherApps.class);
        // Кэш иконок ~ 1/16 памяти процесса: лаунчер не держит лишних битмапов.
        int budget = (int) Math.min(24L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 16);
        this.icons = new LruCache<String, Drawable>(budget) {
            @Override
            protected int sizeOf(String key, Drawable value) {
                return value instanceof BitmapDrawable ? ((BitmapDrawable) value).getBitmap().getByteCount() : 64 * 1024;
            }
        };
    }

    LauncherApps launcherApps() {
        return launcherApps;
    }

    /** Загрузка списка — вызывать в фоне. */
    List<App> load() {
        List<App> result = new ArrayList<>();
        for (UserHandle user : launcherApps.getProfiles()) {
            for (LauncherActivityInfo info : launcherApps.getActivityList(null, user)) {
                if (info.getComponentName().getPackageName().equals(context.getPackageName())) {
                    continue;
                }
                result.add(new App(info));
            }
        }
        Collator collator = Collator.getInstance();
        Collections.sort(result, (a, b) -> collator.compare(a.label, b.label));
        return result;
    }

    void set(List<App> list) {
        all = list;
        byKey.clear();
        for (App app : list) {
            byKey.put(app.key, app);
        }
    }

    App find(String key) {
        return byKey.get(key);
    }

    /** Иконка в нужном размере; дорогая отрисовка выполняется один раз и кэшируется. */
    Drawable icon(App app, int sizePx) {
        String cacheKey = app.key + "@" + sizePx;
        Drawable cached = icons.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        Drawable source = app.info.getBadgedIcon(context.getResources().getDisplayMetrics().densityDpi);
        Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        source.setBounds(0, 0, sizePx, sizePx);
        source.draw(canvas);
        Drawable result = new BitmapDrawable(context.getResources(), bitmap);
        icons.put(cacheKey, result);
        return result;
    }

    Drawable cachedIcon(App app, int sizePx) {
        return icons.get(app.key + "@" + sizePx);
    }

    void clearIcons() {
        icons.evictAll();
    }

    // ---- Закреплённые: главный экран и док ----

    List<String> list(String name) {
        String raw = prefs.getString(name, "");
        if (raw.isEmpty()) {
            return new ArrayList<>();
        }
        return new ArrayList<>(Arrays.asList(raw.split("\n")));
    }

    void save(String name, List<String> keys) {
        prefs.edit().putString(name, String.join("\n", keys)).apply();
    }

    boolean contains(String name, App app) {
        return list(name).contains(app.key);
    }

    void toggle(String name, App app, int limit) {
        List<String> keys = list(name);
        if (!keys.remove(app.key)) {
            if (limit > 0 && keys.size() >= limit) {
                keys.remove(keys.size() - 1);
            }
            keys.add(app.key);
        }
        save(name, keys);
    }

    List<App> resolve(String name) {
        List<App> result = new ArrayList<>();
        for (String key : list(name)) {
            App app = byKey.get(key);
            if (app != null) {
                result.add(app);
            }
        }
        return result;
    }
}
