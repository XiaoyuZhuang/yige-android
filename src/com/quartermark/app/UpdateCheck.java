package com.quartermark.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class UpdateCheck {
    private static final String REPOSITORY = "XiaoyuZhuang/yige-android";
    private static final String WEB = "https://github.com/" + REPOSITORY + "/releases";
    private static final String API = "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";
    private static final int CONNECT_TIMEOUT_MS = 4_000;
    private static final int READ_TIMEOUT_MS = 4_000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final Pattern VERSION = Pattern.compile("[vV]?(\\d{1,12})(?:\\.(\\d{1,12}))?(?:\\.(\\d{1,12}))?(?:\\+[a-zA-Z0-9.-]{1,60})?");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean running;
    private static boolean manualRequest;
    private static Result waiting;
    private static Listener listener;

    private UpdateCheck() { }

    interface Listener { void show(Result result); }

    static final class Result {
        final String tag;
        final boolean manual;

        Result(String tag, boolean manual) {
            this.tag = tag;
            this.manual = manual;
        }

        Uri destination() { return Uri.parse(manual ? WEB + "/tag/" + Uri.encode(tag) : WEB); }
    }

    static void attach(Listener active) {
        listener = active;
        deliver();
    }

    static void detach(Listener active) {
        if (listener == active) listener = null;
    }

    static void check(Context context, boolean manual) {
        if (running) {
            if (manual) manualRequest = true;
            return;
        }
        Store store = new Store(context);
        if (!manual) {
            int every = store.prefs.getInt(Store.UPDATE_DAYS, 1);
            long today = LocalDate.now().toEpochDay();
            long previous = store.prefs.getLong(Store.LAST_AUTO_UPDATE_DAY, Long.MIN_VALUE);
            if (every <= 0 || (previous != Long.MIN_VALUE && today >= previous && today - previous < every)) return;
            store.prefs.edit().putLong(Store.LAST_AUTO_UPDATE_DAY, today).apply();
        }
        String installed = installedVersion(context);
        if (!VERSION.matcher(installed).matches()) return;
        running = true;
        manualRequest = manual;
        new Thread(() -> {
            String latest = requestLatest(installed);
            MAIN.post(() -> {
                running = false;
                if (latest == null) return;
                String newer = isNewer(latest, installed) ? latest : null;
                if (newer != null || manualRequest) {
                    waiting = new Result(newer, manualRequest);
                    deliver();
                }
            });
        }, "github-release-check").start();
    }

    private static void deliver() {
        if (listener == null || waiting == null) return;
        Result result = waiting;
        waiting = null;
        listener.show(result);
    }

    private static String installedVersion(Context context) {
        try {
            String version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
            return version == null ? "" : version;
        } catch (PackageManager.NameNotFoundException unavailable) {
            return "";
        }
    }

    private static boolean isNewer(String remote, String local) {
        Matcher a = VERSION.matcher(remote);
        Matcher b = VERSION.matcher(local);
        if (!a.matches() || !b.matches()) return false;
        for (int field = 1; field <= 3; field++) {
            BigInteger left = a.group(field) == null ? BigInteger.ZERO : new BigInteger(a.group(field));
            BigInteger right = b.group(field) == null ? BigInteger.ZERO : new BigInteger(b.group(field));
            int order = left.compareTo(right);
            if (order != 0) return order > 0;
        }
        return false;
    }

    private static String requestLatest(String installed) {
        HttpURLConnection connection = null;
        try {
            long deadline = SystemClock.elapsedRealtime() + CONNECT_TIMEOUT_MS + READ_TIMEOUT_MS;
            connection = (HttpURLConnection) new URL(API).openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "Yige-Android/" + installed);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            try (InputStream response = connection.getInputStream(); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int size;
                while ((size = response.read(buffer)) != -1) {
                    if (data.size() + size > MAX_RESPONSE_BYTES || SystemClock.elapsedRealtime() > deadline) return null;
                    data.write(buffer, 0, size);
                }
                String tag = new JSONObject(new String(data.toByteArray(), StandardCharsets.UTF_8)).optString("tag_name");
                return VERSION.matcher(tag).matches() ? tag : null;
            }
        } catch (Exception unavailable) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
