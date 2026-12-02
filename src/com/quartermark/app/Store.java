package com.quartermark.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.LocaleList;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

final class Store {
    static final String ENABLED = "enabled";
    static final String PERIODS = "period_history";
    static final String RETRY_SECONDS = "retry_seconds";
    static final String TIMED = "timed";
    static final String START = "window_start";
    static final String END = "window_end";
    static final String VIBRATION = "vibration";
    static final String THEME = "theme";
    static final String LANGUAGE = "language";
    static final String UPDATE_DAYS = "update_days";
    static final String LAST_AUTO_UPDATE_DAY = "last_auto_update_day";
    static final String ASKED_NOTIFICATIONS = "asked_notifications";
    static final String PENDING_SLOT = "pending_slot";
    static final String RETRY_AT = "retry_at";
    static final String ALARM_AT = "alarm_at";
    static final String ALARM_KIND = "alarm_kind";
    static final int EMPTY = 0;
    static final int GOOD = 1;
    static final int BAD = 2;
    static final int DEFAULT_PERIOD = 15;
    static final int[] PERIOD_CHOICES = {5, 10, 15, 20, 30, 60};
    private static Marks database;

    final SharedPreferences prefs;

    Store(Context context) {
        prefs = context.getSharedPreferences("yige", Context.MODE_PRIVATE);
    }

    static Context localized(Context context) {
        String language = new Store(context).prefs.getString(LANGUAGE, "system");
        if ("system".equals(language)) {
            language = context.getResources().getConfiguration().getLocales().get(0).getLanguage();
        }
        Locale locale = "zh".equals(language) ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.setLocales(new LocaleList(locale));
        return context.createConfigurationContext(configuration);
    }

    boolean enabled() { return prefs.getBoolean(ENABLED, false); }
    boolean timed() { return prefs.getBoolean(TIMED, false); }
    boolean vibration() { return prefs.getBoolean(VIBRATION, true); }
    int start() { return prefs.getInt(START, 8 * 60); }
    int end() { return prefs.getInt(END, 0); }
    int retrySeconds() { return prefs.getInt(RETRY_SECONDS, 60); }
    long pending() { return prefs.getLong(PENDING_SLOT, 0); }
    long retryAt() { return prefs.getLong(RETRY_AT, 0); }
    long alarmAt() { return prefs.getLong(ALARM_AT, 0); }
    int alarmKind() { return prefs.getInt(ALARM_KIND, 0); }

    int currentPeriod() {
        return periods().floorEntry(System.currentTimeMillis()).getValue();
    }

    NavigableMap<Long, Integer> periods() {
        NavigableMap<Long, Integer> result = new TreeMap<>();
        result.put(Long.MIN_VALUE, DEFAULT_PERIOD);
        String entries = prefs.getString(PERIODS, "");
        if (entries.isEmpty()) return result;
        for (String entry : entries.split(",")) {
            int colon = entry.indexOf(':');
            result.put(Long.parseLong(entry.substring(0, colon)), Integer.parseInt(entry.substring(colon + 1)));
        }
        return result;
    }

    void setPeriod(int period) {
        long now = System.currentTimeMillis();
        NavigableMap<Long, Integer> history = periods();
        if (history.floorEntry(now).getValue() == period) return;
        history.tailMap(now, false).clear();
        history.put(now, period);
        history.remove(Long.MIN_VALUE);
        StringBuilder entries = new StringBuilder();
        for (Map.Entry<Long, Integer> entry : history.entrySet()) {
            if (entries.length() > 0) entries.append(',');
            entries.append(entry.getKey()).append(':').append(entry.getValue());
        }
        prefs.edit().putString(PERIODS, entries.toString()).apply();
    }

    private static synchronized Marks database(Context context) {
        if (database == null) database = new Marks(context.getApplicationContext());
        return database;
    }

    static Map<Long, Integer> marks(Context context, long lower, long upper) {
        Map<Long, Integer> result = new HashMap<>();
        try (Cursor cursor = database(context).getReadableDatabase().query("marks",
                new String[]{"slot_end", "rating"}, "slot_end >= ? AND slot_end <= ?",
                new String[]{Long.toString(lower), Long.toString(upper)}, null, null, null)) {
            while (cursor.moveToNext()) result.put(cursor.getLong(0), cursor.getInt(1));
        }
        return result;
    }

    static int rating(Context context, long slotEnd) {
        return marks(context, slotEnd, slotEnd).getOrDefault(slotEnd, EMPTY);
    }

    static int cycle(Context context, long slotEnd, RecordLabels labels) {
        SQLiteDatabase db = database(context).getWritableDatabase();
        db.beginTransaction();
        try {
            int previous = rating(context, slotEnd);
            int next = labels.nextAfter(previous);
            if (next == EMPTY) {
                db.delete("marks", "slot_end = ?", new String[]{Long.toString(slotEnd)});
            } else {
                ContentValues values = new ContentValues();
                values.put("slot_end", slotEnd);
                values.put("rating", next);
                db.replaceOrThrow("marks", null, values);
            }
            db.setTransactionSuccessful();
            return next;
        } finally {
            db.endTransaction();
        }
    }

    private static final class Marks extends SQLiteOpenHelper {
        Marks(Context context) { super(context, "marks.db", null, 1); }

        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE marks (slot_end INTEGER PRIMARY KEY, rating INTEGER NOT NULL)");
        }

        @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) { }
    }
}
