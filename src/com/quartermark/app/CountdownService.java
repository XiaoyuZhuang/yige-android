package com.quartermark.app;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

public final class CountdownService extends Service {
    private static boolean running;
    private Store store;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> {
        if (Store.ALARM_AT.equals(key) || Store.ALARM_KIND.equals(key) || Store.LANGUAGE.equals(key)) {
            if (showCountdown(this, store)) {
                Reminder.notifications(this).notify(Reminder.COUNTDOWN_ID, notification());
            }
        }
    };

    static void sync(Context context, boolean mayStart) {
        Store store = new Store(context);
        Intent intent = new Intent(context, CountdownService.class);
        if (!showCountdown(context, store)) {
            context.stopService(intent);
        } else if (!running && mayStart) {
            try {
                context.startForegroundService(intent);
            } catch (IllegalStateException | SecurityException restricted) {
                // Alarm delivery continues independently when Android disallows a service start.
            }
        }
    }

    private static boolean showCountdown(Context context, Store store) {
        return store.enabled() && store.alarmAt() > 0 && Reminder.canNotify(context)
                && Reminder.channelEnabled(context, Reminder.CHANNEL_COUNTDOWN);
    }

    @Override public void onCreate() {
        super.onCreate();
        store = new Store(this);
        Reminder.ensureChannels(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Notification notification = notification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Reminder.COUNTDOWN_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(Reminder.COUNTDOWN_ID, notification);
        }
        if (!showCountdown(this, store)) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        running = true;
        store.prefs.registerOnSharedPreferenceChangeListener(listener);
        return START_STICKY;
    }

    private Notification notification() {
        Context text = Store.localized(this);
        long at = store.alarmAt();
        boolean repeat = store.alarmKind() == Reminder.RETRY;
        Notification.Builder builder = new Notification.Builder(this, Reminder.CHANNEL_COUNTDOWN)
                .setSmallIcon(R.drawable.ic_notification)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(Reminder.countdownIntent(this, repeat ? store.pending() : 0))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (at == 0) return builder.setContentTitle(text.getString(R.string.countdown_preparing)).build();
        return builder.setContentTitle(text.getString(repeat ? R.string.countdown_retry_title : R.string.countdown_title,
                        SlotPlan.displayTime(text, at, System.currentTimeMillis())))
                .setContentText(text.getString(repeat ? R.string.countdown_retry_body : R.string.countdown_regular_body))
                .setWhen(at)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .build();
    }

    @Override public void onDestroy() {
        running = false;
        store.prefs.unregisterOnSharedPreferenceChangeListener(listener);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
