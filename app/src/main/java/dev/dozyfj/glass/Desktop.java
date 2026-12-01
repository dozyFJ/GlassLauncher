package dev.dozyfj.glass;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Модель рабочего стола как в MIUI / One UI: страницы с сеткой, приложения, папки и виджеты.
 * Хранится в SharedPreferences одним JSON.
 */
final class Desktop {
    static final int APP = 0;
    static final int FOLDER = 1;
    static final int WIDGET = 2;

    static final class Item {
        int type;
        int page;
        int x;
        int y;
        int spanX = 1;
        int spanY = 1;
        /** Ключ приложения (для APP). */
        String key;
        /** Название папки. */
        String title;
        /** Приложения в папке. */
        final List<String> apps = new ArrayList<>();
        /** appWidgetId (для WIDGET). */
        int widgetId;

        boolean covers(int cx, int cy) {
            return cx >= x && cx < x + spanX && cy >= y && cy < y + spanY;
        }

        JSONObject toJson() throws JSONException {
            JSONObject json = new JSONObject().put("t", type).put("p", page).put("x", x).put("y", y)
                    .put("sx", spanX).put("sy", spanY);
            if (key != null) {
                json.put("k", key);
            }
            if (title != null) {
                json.put("n", title);
            }
            if (!apps.isEmpty()) {
                json.put("a", new JSONArray(apps));
            }
            if (type == WIDGET) {
                json.put("w", widgetId);
            }
            return json;
        }

        static Item fromJson(JSONObject json) {
            Item item = new Item();
            item.type = json.optInt("t");
            item.page = json.optInt("p");
            item.x = json.optInt("x");
            item.y = json.optInt("y");
            item.spanX = Math.max(1, json.optInt("sx", 1));
            item.spanY = Math.max(1, json.optInt("sy", 1));
            item.key = json.optString("k", null);
            item.title = json.optString("n", null);
            JSONArray apps = json.optJSONArray("a");
            for (int i = 0; apps != null && i < apps.length(); i++) {
                item.apps.add(apps.optString(i));
            }
            item.widgetId = json.optInt("w");
            return item;
        }
    }

    private final SharedPreferences prefs;
    private final String storageKey;
    final List<Item> items = new ArrayList<>();
    int pages = 1;
    int columns;
    int rows;

    Desktop(SharedPreferences prefs, String storageKey) {
        this.prefs = prefs;
        this.storageKey = storageKey;
        load();
    }

    boolean initialized() {
        return prefs.contains(storageKey);
    }

    private void load() {
        items.clear();
        try {
            JSONObject json = new JSONObject(prefs.getString(storageKey, "{}"));
            pages = Math.max(1, json.optInt("pages", 1));
            JSONArray array = json.optJSONArray("items");
            for (int i = 0; array != null && i < array.length(); i++) {
                items.add(Item.fromJson(array.getJSONObject(i)));
            }
        } catch (JSONException e) {
            pages = 1;
        }
    }

    void save() {
        try {
            JSONArray array = new JSONArray();
            for (Item item : items) {
                array.put(item.toJson());
            }
            prefs.edit().putString(storageKey, new JSONObject().put("pages", pages).put("items", array).toString()).apply();
        } catch (JSONException ignored) {
            // Сохранение не критично.
        }
    }

    Item at(int page, int x, int y) {
        for (Item item : items) {
            if (item.page == page && item.covers(x, y)) {
                return item;
            }
        }
        return null;
    }

    boolean free(int page, int x, int y, int spanX, int spanY, Item ignore) {
        if (x < 0 || y < 0 || x + spanX > columns || y + spanY > rows) {
            return false;
        }
        for (Item item : items) {
            if (item == ignore || item.page != page) {
                continue;
            }
            if (x < item.x + item.spanX && item.x < x + spanX && y < item.y + item.spanY && item.y < y + spanY) {
                return false;
            }
        }
        return true;
    }

    /** Первая свободная ячейка начиная со страницы from; при необходимости добавляет страницу. */
    int[] findSpace(int from, int spanX, int spanY) {
        for (int page = from; page < pages + 1; page++) {
            for (int y = 0; y < rows; y++) {
                for (int x = 0; x < columns; x++) {
                    if (free(page, x, y, spanX, spanY, null)) {
                        if (page >= pages) {
                            pages = page + 1;
                        }
                        return new int[]{page, x, y};
                    }
                }
            }
        }
        pages++;
        return new int[]{pages - 1, 0, 0};
    }

    boolean containsApp(String key) {
        for (Item item : items) {
            if ((item.type == APP && key.equals(item.key)) || (item.type == FOLDER && item.apps.contains(key))) {
                return true;
            }
        }
        return false;
    }

    Item addApp(String key, int fromPage) {
        int[] spot = findSpace(fromPage, 1, 1);
        Item item = new Item();
        item.type = APP;
        item.key = key;
        item.page = spot[0];
        item.x = spot[1];
        item.y = spot[2];
        items.add(item);
        return item;
    }

    /** Удаляет из стола приложения, которых больше нет, и пустые страницы в конце. */
    void prune(java.util.Set<String> existing) {
        List<Item> remove = new ArrayList<>();
        for (Item item : items) {
            if (item.type == APP && !existing.contains(item.key)) {
                remove.add(item);
            } else if (item.type == FOLDER) {
                item.apps.retainAll(existing);
                if (item.apps.isEmpty()) {
                    remove.add(item);
                } else if (item.apps.size() == 1) {
                    item.type = APP;
                    item.key = item.apps.get(0);
                    item.apps.clear();
                    item.title = null;
                }
            }
        }
        items.removeAll(remove);
        compactPages();
    }

    void compactPages() {
        // Убираем пустые страницы, сдвигая следующие.
        for (int page = pages - 1; page >= 0 && pages > 1; page--) {
            boolean empty = true;
            for (Item item : items) {
                if (item.page == page) {
                    empty = false;
                    break;
                }
            }
            if (empty) {
                for (Item item : items) {
                    if (item.page > page) {
                        item.page--;
                    }
                }
                pages--;
            }
        }
    }

    /** При смене сетки — раскладываем всё заново по порядку. */
    void reflow() {
        List<Item> ordered = new ArrayList<>(items);
        ordered.sort((a, b) -> a.page != b.page ? Integer.compare(a.page, b.page)
                : a.y != b.y ? Integer.compare(a.y, b.y) : Integer.compare(a.x, b.x));
        items.clear();
        pages = 1;
        for (Item item : ordered) {
            item.spanX = Math.min(item.spanX, columns);
            item.spanY = Math.min(item.spanY, rows);
            int[] spot = findSpace(0, item.spanX, item.spanY);
            item.page = spot[0];
            item.x = spot[1];
            item.y = spot[2];
            items.add(item);
        }
    }
}
