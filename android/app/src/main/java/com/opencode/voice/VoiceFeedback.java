package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * Microphone feedback: vibration on microphone start and user cancellation
 * (enabled by default, can be turned off in settings) and an optional short
 * start/cancel tone (disabled by default in settings).
 */
public final class VoiceFeedback {
    public static final String PREF_SOUND = "micSoundNotification";
    public static final String PREF_VIBRATION = "micVibrationEnabled";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static ToneGenerator tone;
    private static final Runnable RELEASE_TONE = () -> {
        if (tone != null) {
            try {
                tone.release();
            } catch (Exception ignored) {
                // already released
            }
            tone = null;
        }
    };

    private VoiceFeedback() {
    }

    public static boolean soundEnabled(Context context) {
        if (context == null) return false;
        return context.getApplicationContext()
                .getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .getBoolean(PREF_SOUND, false);
    }

    public static void setSoundEnabled(Context context, boolean enabled) {
        if (context == null) return;
        context.getApplicationContext()
                .getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_SOUND, enabled).apply();
    }

    public static boolean vibrationEnabled(Context context) {
        if (context == null) return true;
        return context.getApplicationContext()
                .getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .getBoolean(PREF_VIBRATION, true);
    }

    public static void setVibrationEnabled(Context context, boolean enabled) {
        if (context == null) return;
        context.getApplicationContext()
                .getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_VIBRATION, enabled).apply();
    }

    /** Call when the microphone actually becomes active. */
    public static void micStarted(Context context) {
        if (vibrationEnabled(context)) vibrate(context, false);
        if (soundEnabled(context)) playTone(true);
    }

    /** Call when an active microphone session is cancelled by the user. */
    public static void micCanceled(Context context) {
        if (vibrationEnabled(context)) vibrate(context, true);
        if (soundEnabled(context)) playTone(false);
    }

    private static void vibrate(Context context, boolean cancel) {
        if (context == null) return;
        try {
            Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager manager = (VibratorManager) context
                        .getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = manager == null ? null : manager.getDefaultVibrator();
            } else {
                vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) return;
            VibrationEffect effect = cancel
                    ? VibrationEffect.createWaveform(
                    new long[]{0L, 30L, 48L, 58L},
                    new int[]{0, 190, 0, 190}, -1)
                    : VibrationEffect.createOneShot(38L, 175);
            vibrator.vibrate(effect);
        } catch (Exception ignored) {
            // vibration is best-effort on devices that restrict it
        }
    }

    private static void playTone(boolean start) {
        try {
            if (tone == null) {
                tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 78);
            }
            MAIN.removeCallbacks(RELEASE_TONE);
            tone.startTone(start
                    ? ToneGenerator.TONE_PROP_BEEP
                    : ToneGenerator.TONE_PROP_BEEP2, 110);
            MAIN.postDelayed(RELEASE_TONE, 260L);
        } catch (Exception ignored) {
            // tone generator may be unavailable in silent/restricted mode
        }
    }
}
