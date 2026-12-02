package com.quartermark.app;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class ReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Reminder.ACTION_ALARM.equals(action)) {
            Reminder.fire(context, intent.getLongExtra(Reminder.EXTRA_AT, 0), intent.getIntExtra(Reminder.EXTRA_KIND, 0));
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            Reminder.restore(context, false, true);
        } else if (Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            Reminder.restore(context, true, false);
        } else if (AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)) {
            Reminder.restore(context, false, false);
        }
    }
}
