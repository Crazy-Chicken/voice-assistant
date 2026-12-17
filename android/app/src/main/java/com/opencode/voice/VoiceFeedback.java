package com.opencode.voice;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Microphone feedback: vibration on microphone start and user cancellation
 * (enabled by default, can be turned off in settings) and an optional short
 * rising start / falling cancel chime (disabled by default in settings).
 */
public final class VoiceFeedback {
    public static final String PREF_SOUND = "micSoundNotification";
    public static final String PREF_VIBRATION = "micVibrationEnabled";
    static final int TONE_RATE = 22050;

    private static final ExecutorService TONE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "voice-feedback-tone");
        thread.setDaemon(true);
        return thread;
    });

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
        if (soundEnabled(context)) playChime(true);
    }

    /** Call when an active microphone session is cancelled by the user. */
    public static void micCanceled(Context context) {
        if (vibrationEnabled(context)) vibrate(context, true);
        if (soundEnabled(context)) playChime(false);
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

    private static void playChime(boolean start) {
        final short[] samples = buildChime(start);
        TONE_EXECUTOR.execute(() -> {
            AudioTrack track = null;
            try {
                int minBuffer = AudioTrack.getMinBufferSize(TONE_RATE,
                        AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                int bufferSize = Math.max(Math.max(1024, minBuffer), samples.length * 2);
                AudioAttributes attributes = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                AudioFormat format = new AudioFormat.Builder()
                        .setSampleRate(TONE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build();
                track = new AudioTrack.Builder()
                        .setAudioAttributes(attributes)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(bufferSize)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                if (track.getState() != AudioTrack.STATE_INITIALIZED) return;
                track.play();
                track.write(samples, 0, samples.length);
                Thread.sleep(Math.max(120L,
                        samples.length * 1000L / TONE_RATE + 60L));
            } catch (Exception error) {
                Log.w("VoiceFeedback", "chime failed: " + error);
            } finally {
                if (track != null) {
                    try {
                        track.stop();
                    } catch (Exception ignored) {
                        // not playing
                    }
                    try {
                        track.release();
                    } catch (Exception ignored) {
                        // already released
                    }
                }
            }
        });
    }

    /**
     * Two-note chime: rising (E5 -> A5) when the microphone activates and
     * falling (A5 -> E5) when it is cancelled.
     */
    static short[] buildChime(boolean start) {
        int first = (int) (TONE_RATE * 0.065f);
        int gap = (int) (TONE_RATE * 0.008f);
        int second = (int) (TONE_RATE * 0.105f);
        short[] out = new short[first + gap + second];
        float firstFreq = start ? 659.25f : 880.0f;
        float secondFreq = start ? 880.0f : 659.25f;
        int offset = appendNote(out, 0, first, firstFreq);
        offset += gap;
        appendNote(out, offset, second, secondFreq);
        return out;
    }

    private static int appendNote(short[] out, int offset, int count, float frequency) {
        double phase = 0.0;
        double step = 2.0 * Math.PI * frequency / TONE_RATE;
        for (int i = 0; i < count; i++) {
            float fraction = count <= 1 ? 0f : i / (float) (count - 1);
            float envelope = (float) Math.sin(Math.PI * fraction);
            envelope *= envelope;
            phase += step;
            double value = Math.sin(phase)
                    + 0.10 * Math.sin(2.0 * phase)
                    + 0.04 * Math.sin(3.0 * phase);
            out[offset + i] = (short) (value * envelope * 0.28 * 32767.0);
        }
        return offset + count;
    }
}
