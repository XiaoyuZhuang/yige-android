package com.quartermark.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

final class Reminder {
    static final String ACTION_ALARM = "com.yige.mark.ALARM";
    static final String ACTION_OPEN = "com.yige.mark.OPEN";
    static final String EXTRA_SLOT = "slot";
    static final String EXTRA_AT = "at";
    static final String EXTRA_KIND = "kind";
    static final String CHANNEL_COUNTDOWN = "next-reminder";
    static final int COUNTDOWN_ID = 401;
    static final int REGULAR = 1;
    static final int RETRY = 2;
    private static final String CHANNEL_ALERT = "ring";
    private static final String CHANNEL_VIBRATE = "ring-vibrate";
    private static final String CHANNEL_RETRY_VIBRATE = "repeat-vibrate";
    private static final int ALERT_ID = 402;
    private static final int RETRY_ALERT_ID = 403;
    private static final int REQUEST_ALARM = 1;
    private static final int REQUEST_OPEN = 2;
    private static final int REQUEST_CLOCK = 3;
    private static final int REQUEST_COUNTDOWN = 4;

    private Reminder() { }

    static NotificationManager notifications(Context context) {
        return context.getSystemService(NotificationManager.class);
    }

    static void ensureChannels(Context context) {
        Context text = Store.localized(context);
        NotificationManager manager = notifications(context);
        NotificationChannel countdown = new NotificationChannel(CHANNEL_COUNTDOWN,
                text.getString(R.string.countdown_channel), NotificationManager.IMPORTANCE_LOW);
        countdown.setSound(null, null);
        countdown.enableVibration(false);
        countdown.setShowBadge(false);
        manager.createNotificationChannel(countdown);

        AudioAttributes audio = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        Uri sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        NotificationChannel alert = new NotificationChannel(CHANNEL_ALERT,
                text.getString(R.string.alert_channel), NotificationManager.IMPORTANCE_HIGH);
        alert.setSound(sound, audio);
        alert.enableVibration(false);
        manager.createNotificationChannel(alert);

        NotificationChannel vibrate = new NotificationChannel(CHANNEL_VIBRATE,
                text.getString(R.string.alert_vibrate_channel), NotificationManager.IMPORTANCE_HIGH);
        vibrate.setSound(sound, audio);
        vibrate.setVibrationPattern(new long[]{0, 200, 90, 200});
        vibrate.enableVibration(true);
        manager.createNotificationChannel(vibrate);

        NotificationChannel retry = new NotificationChannel(CHANNEL_RETRY_VIBRATE,
                text.getString(R.string.retry_vibrate_channel), NotificationManager.IMPORTANCE_HIGH);
        retry.setSound(sound, audio);
        retry.setVibrationPattern(new long[]{0, 170, 110, 170, 110, 320});
        retry.enableVibration(true);
        manager.createNotificationChannel(retry);
    }

    static String alertChannel(Store store) { return store.vibration() ? CHANNEL_VIBRATE : CHANNEL_ALERT; }

    static boolean canNotify(Context context) {
        return (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) && notifications(context).areNotificationsEnabled();
    }

    static boolean channelEnabled(Context context, String channel) {
        NotificationChannel existing = notifications(context).getNotificationChannel(channel);
        return existing != null && existing.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static boolean canExact(Context context) {
        return Build.VERSION.SDK_INT < 31 || alarms(context).canScheduleExactAlarms();
    }

    private static AlarmManager alarms(Context context) {
        return context.getSystemService(AlarmManager.class);
    }

    private static boolean ready(Context context, Store store) {
        return store.enabled() && canNotify(context) && canExact(context)
                && channelEnabled(context, alertChannel(store));
    }

    static void resume(Context context) {
        Store store = new Store(context);
        long at = store.alarmAt();
        long now = System.currentTimeMillis();
        if (at > 0 && at <= now && ready(context, store)) {
            fire(context, at, store.alarmKind());
        } else {
            plan(context, false, true);
        }
    }

    static void updateSettings(Context context, boolean resetRetry) {
        Store store = new Store(context);
        if (resetRetry && store.pending() > 0) {
            store.prefs.edit().putLong(Store.RETRY_AT, System.currentTimeMillis() + store.retrySeconds() * 1000L).apply();
        }
        plan(context, false, true);
    }

    static void restore(Context context, boolean clockChanged, boolean mayStartService) {
        ensureChannels(context);
        if (clockChanged) discardPending(context, new Store(context));
        plan(context, true, mayStartService);
    }

    static void marked(Context context, long slotEnd) {
        Store store = new Store(context);
        if (store.pending() != slotEnd) return;
        discardPending(context, store);
        plan(context, false, true);
    }

    private static void discardPending(Context context, Store store) {
        store.prefs.edit().remove(Store.PENDING_SLOT).remove(Store.RETRY_AT).apply();
        notifications(context).cancel(ALERT_ID);
        notifications(context).cancel(RETRY_ALERT_ID);
    }

    private static void plan(Context context, boolean force, boolean mayStartService) {
        Store store = new Store(context);
        long next = 0;
        int kind = 0;
        if (!store.enabled()) {
            if (store.pending() != 0) discardPending(context, store);
        } else if (ready(context, store)) {
            long now = System.currentTimeMillis();
            SlotPlan slots = new SlotPlan(store);
            long pending = store.pending();
            if (pending > 0 && Store.rating(context, pending) != Store.EMPTY) {
                discardPending(context, store);
                pending = 0;
            }
            next = slots.nextAlarm(now);
            if (next > 0) kind = REGULAR;
            if (pending > 0 && slots.sameWindow(pending, now)) {
                long retry = store.retryAt();
                if (retry <= now) {
                    retry = now + store.retrySeconds() * 1000L;
                    store.prefs.edit().putLong(Store.RETRY_AT, retry).apply();
                }
                if ((next == 0 || retry < next) && slots.sameWindow(pending, retry)) {
                    next = retry;
                    kind = RETRY;
                }
            }
        }
        if (force || next != store.alarmAt() || kind != store.alarmKind()) {
            cancelAlarm(context, store.alarmAt(), store.alarmKind());
            if (next > 0 && !arm(context, next, kind)) {
                next = 0;
                kind = 0;
            }
            store.prefs.edit().putLong(Store.ALARM_AT, next).putInt(Store.ALARM_KIND, kind).apply();
        }
        CountdownService.sync(context, mayStartService);
    }

    private static Intent alarmIntent(Context context, long at, int kind) {
        return new Intent(context, ReminderReceiver.class).setAction(ACTION_ALARM)
                .setData(Uri.parse("yige://alarm/" + at + "/" + kind))
                .putExtra(EXTRA_AT, at).putExtra(EXTRA_KIND, kind);
    }

    private static void cancelAlarm(Context context, long at, int kind) {
        if (at == 0) return;
        PendingIntent pending = PendingIntent.getBroadcast(context, REQUEST_ALARM, alarmIntent(context, at, kind),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pending == null) return;
        alarms(context).cancel(pending);
        pending.cancel();
    }

    private static boolean arm(Context context, long at, int kind) {
        PendingIntent pending = PendingIntent.getBroadcast(context, REQUEST_ALARM, alarmIntent(context, at, kind),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            alarms(context).setAlarmClock(new AlarmManager.AlarmClockInfo(at, open(context, 0, REQUEST_CLOCK)), pending);
            return true;
        } catch (SecurityException denied) {
            pending.cancel();
            return false;
        }
    }

    static PendingIntent countdownIntent(Context context, long slot) {
        return open(context, slot, REQUEST_COUNTDOWN);
    }

    private static PendingIntent open(Context context, long slot, int request) {
        Intent intent = new Intent(context, MainActivity.class).setAction(ACTION_OPEN)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_SLOT, slot);
        return PendingIntent.getActivity(context, request, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void fire(Context context, long at, int kind) {
        Store store = new Store(context);
        if (at <= 0 || store.alarmAt() != at || store.alarmKind() != kind) return;
        ensureChannels(context);
        cancelAlarm(context, at, kind);
        store.prefs.edit().remove(Store.ALARM_AT).remove(Store.ALARM_KIND).apply();
        if (!ready(context, store)) {
            plan(context, false, false);
            return;
        }
        long now = System.currentTimeMillis();
        SlotPlan slots = new SlotPlan(store);
        long pending = store.pending();
        int alert = kind;
        if (kind == RETRY && !slots.sameWindow(pending, now)) {
            plan(context, false, true);
            return;
        }
        long latest = slots.lastAlarm(kind == REGULAR ? at : pending + SlotPlan.MINUTE, now);
        if (latest > 0) {
            pending = latest;
            alert = REGULAR;
        } else if (kind == REGULAR || pending == 0) {
            plan(context, false, true);
            return;
        }
        if (Store.rating(context, pending) == Store.EMPTY) {
            store.prefs.edit().putLong(Store.PENDING_SLOT, pending)
                    .putLong(Store.RETRY_AT, now + store.retrySeconds() * 1000L).apply();
            postAlert(context, store, slots.endingAt(pending), alert);
        } else {
            discardPending(context, store);
        }
        plan(context, false, true);
    }

    private static void postAlert(Context context, Store store, SlotPlan.Slot slot, int kind) {
        Context text = Store.localized(context);
        boolean repeat = kind == RETRY;
        String channel = repeat && store.vibration() ? CHANNEL_RETRY_VIBRATE : alertChannel(store);
        Notification notification = new Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(text.getString(kind == RETRY ? R.string.repeat_alert : R.string.initial_alert))
                .setContentText(text.getString(R.string.alert_body, SlotPlan.clock(slot.start), SlotPlan.clock(slot.end)))
                .setContentIntent(open(context, slot.end, REQUEST_OPEN))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOnlyAlertOnce(false)
                .setShowWhen(false)
                .build();
        NotificationManager manager = notifications(context);
        manager.cancel(repeat ? ALERT_ID : RETRY_ALERT_ID);
        manager.notify(repeat ? RETRY_ALERT_ID : ALERT_ID, notification);
    }
}
