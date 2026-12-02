package com.quartermark.app;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.View;

final class Haptics {
    static final int NAVIGATION = 0;
    static final int CHANGE = 1;
    static final int GOOD = 2;
    static final int BAD = 3;
    static final int CLEAR = 4;

    private Haptics() { }

    static void play(Context context, Store store, View view, int style) {
        if (!store.vibration()) return;
        if (style == NAVIGATION || style == CLEAR) {
            view.performHapticFeedback(style == CLEAR ? HapticFeedbackConstants.CLOCK_TICK : HapticFeedbackConstants.VIRTUAL_KEY);
            return;
        }
        if (Settings.System.getInt(context.getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return;
        Vibrator vibrator = Build.VERSION.SDK_INT >= 31
                ? context.getSystemService(VibratorManager.class).getDefaultVibrator() : context.getSystemService(Vibrator.class);
        if (vibrator == null || !vibrator.hasVibrator()) return;
        boolean amplitude = vibrator.hasAmplitudeControl();
        VibrationEffect effect;
        if (style == BAD) {
            effect = amplitude ? VibrationEffect.createWaveform(new long[]{0, 24, 30, 28}, new int[]{0, 150, 0, 190}, -1)
                    : VibrationEffect.createWaveform(new long[]{0, 24, 30, 28}, -1);
        } else {
            int strength = amplitude ? (style == GOOD ? 205 : 150) : VibrationEffect.DEFAULT_AMPLITUDE;
            effect = VibrationEffect.createOneShot(style == GOOD ? 36 : 22, strength);
        }
        vibrator.vibrate(effect);
    }
}
