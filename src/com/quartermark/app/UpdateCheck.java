package com.quartermark.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class UpdateCheck {
    private static final String REPOSITORY = "XiaoyuZhuang/yige-android";
    private static final String WEB = "https://github.com/" + REPOSITORY + "/releases";
    private static final String API = "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 5_000;
    private static final int REQUEST_TIMEOUT_MS = 10_000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final Pattern VERSION = Pattern.compile("[vV]?(\\d{1,12})(?:\\.(\\d{1,12}))?(?:\\.(\\d{1,12}))?(?:\\+[a-zA-Z0-9.-]{1,60})?");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor(
            work -> new Thread(work, "github-release-check"));
    private static Request inFlight;
    private static Result waiting;
    private static Listener listener;

    private UpdateCheck() { }

    interface Listener {
        void checking();
        void show(Result result);
    }

    enum Status { NEWER, CURRENT, TIMEOUT, NETWORK_ERROR, HTTP_ERROR, INVALID_VERSION }

    static final class Result {
        final Status status;
        final String tag;
        final int httpStatus;
        final boolean manual;

        Result(Status status, String tag, int httpStatus, boolean manual) {
            this.status = status;
            this.tag = tag;
            this.httpStatus = httpStatus;
            this.manual = manual;
        }

        Uri destination() { return Uri.parse(manual ? WEB + "/tag/" + Uri.encode(tag) : WEB); }
    }

    private static final class Request {
        boolean manual;
        Future<?> worker;
        final Runnable deadline = () -> {
            worker.cancel(true);
            finish(this, result(Status.TIMEOUT));
        };

        Request(boolean manual) { this.manual = manual; }
    }

    static void attach(Listener active) {
        listener = active;
        deliver();
        if (inFlight != null && inFlight.manual) listener.checking();
    }

    static void detach(Listener active) {
        if (listener == active) listener = null;
    }

    static void check(Context context, boolean manual) {
        if (inFlight != null) {
            if (manual) {
                inFlight.manual = true;
                if (listener != null) listener.checking();
            }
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
        Request request = new Request(manual);
        inFlight = request;
        if (manual && listener != null) listener.checking();
        String installed = installedVersion(context);
        if (!VERSION.matcher(installed).matches()) {
            finish(request, result(Status.INVALID_VERSION));
            return;
        }
        request.worker = NETWORK.submit(() -> {
            Result response = requestLatest(installed);
            MAIN.post(() -> finish(request, response));
        });
        MAIN.postDelayed(request.deadline, REQUEST_TIMEOUT_MS);
    }

    private static Result result(Status status) {
        return new Result(status, null, 0, false);
    }

    private static void finish(Request request, Result response) {
        if (inFlight != request) return;
        MAIN.removeCallbacks(request.deadline);
        inFlight = null;
        if (!request.manual && response.status != Status.NEWER) return;
        waiting = new Result(response.status, response.tag, response.httpStatus, request.manual);
        deliver();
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
            long left = a.group(field) == null ? 0 : Long.parseLong(a.group(field));
            long right = b.group(field) == null ? 0 : Long.parseLong(b.group(field));
            if (left != right) return left > right;
        }
        return false;
    }

    private static Result requestLatest(String installed) {
        HttpURLConnection connection = null;
        try {
            long deadline = SystemClock.elapsedRealtime() + REQUEST_TIMEOUT_MS;
            connection = (HttpURLConnection) new URL(API).openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "Yige-Android/" + installed);
            int status = connection.getResponseCode();
            if (status < 100) return result(Status.NETWORK_ERROR);
            if (status != HttpURLConnection.HTTP_OK) return new Result(Status.HTTP_ERROR, null, status, false);
            try (InputStream response = connection.getInputStream(); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int size;
                while ((size = response.read(buffer)) != -1) {
                    if (SystemClock.elapsedRealtime() > deadline || Thread.currentThread().isInterrupted()) return result(Status.TIMEOUT);
                    if (data.size() + size > MAX_RESPONSE_BYTES) return result(Status.INVALID_VERSION);
                    data.write(buffer, 0, size);
                }
                String tag = new JSONObject(new String(data.toByteArray(), StandardCharsets.UTF_8)).optString("tag_name");
                if (!VERSION.matcher(tag).matches()) return result(Status.INVALID_VERSION);
                return isNewer(tag, installed) ? new Result(Status.NEWER, tag, 0, false) : result(Status.CURRENT);
            }
        } catch (SocketTimeoutException timeout) {
            return result(Status.TIMEOUT);
        } catch (IOException | SecurityException unavailable) {
            return result(Status.NETWORK_ERROR);
        } catch (JSONException invalid) {
            return result(Status.INVALID_VERSION);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
