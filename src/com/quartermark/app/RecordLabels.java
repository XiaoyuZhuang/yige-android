package com.quartermark.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class RecordLabels {
    private static final String KEY = "record_labels_v1";
    static final int PALETTE_SIZE = 8;
    static final int GREEN = 1;
    static final int RED = 3;

    static final class Label {
        final int id;
        final String name;
        final int palette;

        Label(int id, String name, int palette) {
            this.id = id;
            this.name = name;
            this.palette = palette;
        }

        String title(Context context) {
            if (!name.isEmpty()) return name;
            return context.getString(id == Store.GOOD ? R.string.good : R.string.bad);
        }

        boolean joins() { return palette == 0 || palette == GREEN; }
    }

    private final SharedPreferences preferences;
    private List<Label> labels;

    RecordLabels(SharedPreferences preferences) {
        this.preferences = preferences;
        labels = load(preferences.getString(KEY, ""));
    }

    List<Label> all() { return Collections.unmodifiableList(labels); }

    Label find(int id) {
        int index = indexOf(id);
        return index < 0 ? null : labels.get(index);
    }

    int nextAfter(int oldId) {
        int next = indexOf(oldId) + 1;
        return next < labels.size() ? labels.get(next).id : Store.EMPTY;
    }

    private int indexOf(int id) {
        for (int i = 0; i < labels.size(); i++) if (labels.get(i).id == id) return i;
        return -1;
    }

    boolean add(String title, int palette) {
        int newId = Store.BAD + 1;
        for (Label label : labels) newId = Math.max(newId, label.id + 1);
        List<Label> updated = new ArrayList<>(labels);
        updated.add(new Label(newId, title, palette));
        return save(updated);
    }

    boolean edit(int id, String name, int palette) {
        int index = indexOf(id);
        if (index < 0) return false;
        List<Label> updated = new ArrayList<>(labels);
        updated.set(index, new Label(id, name, palette));
        return save(updated);
    }

    boolean move(int id, int destination) {
        int original = indexOf(id);
        if (original < 0 || destination < 0 || destination >= labels.size()) return false;
        if (original == destination) return true;
        List<Label> updated = new ArrayList<>(labels);
        updated.add(destination, updated.remove(original));
        return save(updated);
    }

    private boolean save(List<Label> updated) {
        JSONArray array = new JSONArray();
        try {
            for (Label label : updated) {
                array.put(new JSONObject().put("id", label.id).put("name", label.name).put("palette", label.palette));
            }
        } catch (JSONException invalid) {
            return false;
        }
        // Persist the label IDs before SQLite can start using them for new marks.
        if (!preferences.edit().putString(KEY, array.toString()).commit()) return false;
        labels = updated;
        return true;
    }

    private static List<Label> load(String value) {
        if (!value.isEmpty()) {
            try {
                JSONArray array = new JSONArray(value);
                List<Label> parsed = new ArrayList<>();
                Set<Integer> ids = new HashSet<>();
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.getJSONObject(i);
                    int id = item.getInt("id");
                    int palette = item.getInt("palette");
                    String name = item.getString("name");
                    if (id <= Store.EMPTY || !ids.add(id) || palette < 0 || palette >= PALETTE_SIZE
                            || (id > Store.BAD && name.isEmpty())) return defaults();
                    parsed.add(new Label(id, name, palette));
                }
                if (ids.contains(Store.GOOD) && ids.contains(Store.BAD)) return parsed;
            } catch (JSONException ignored) { }
        }
        return defaults();
    }

    private static List<Label> defaults() {
        List<Label> labels = new ArrayList<>();
        labels.add(new Label(Store.GOOD, "", GREEN));
        labels.add(new Label(Store.BAD, "", RED));
        return labels;
    }
}
