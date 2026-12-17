package com.opencode.voice;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.regex.Pattern;

/**
 * Downloadable offline speech recognition powered by Vosk and the Russian
 * vosk-model-small-ru-0.22 model. Files are downloaded into app-private
 * storage and loaded once per process; the shared model is reused by live
 * microphone input and file/video transcription.
 */
public final class LocalAsr {
    public static final String MODEL_NAME = "Vosk Small Russian 0.22";
    public static final int SAMPLE_RATE = 16_000;

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Object LOCK = new Object();
    private static final Object WARMUP_LOCK = new Object();
    private static Model model;
    private static boolean warmupStarted;

    private LocalAsr() {
    }

    /**
     * Starts loading the downloaded model in the background so the first
     * voice press does not wait for native init.
     */
    public static void warmUp(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        if (model != null || !LocalModels.isVoskInstalled(app)) return;
        synchronized (WARMUP_LOCK) {
            if (warmupStarted || model != null) return;
            warmupStarted = true;
        }
        Thread thread = new Thread(() -> {
            try {
                getModel(app);
            } catch (Throwable error) {
                Log.w("VoiceAssistant", "Vosk warm-up failed: " + errorText(error));
                synchronized (WARMUP_LOCK) {
                    warmupStarted = false;
                }
            }
            if (SpeechInput.useGigaAm(app) && LocalModels.isGigaAmInstalled(app)) {
                GigaAsr.warmUp(app);
            }
        }, "vosk-warmup");
        thread.setDaemon(true);
        thread.start();
    }

    /** Frees the native Vosk model, e.g. before deleting downloaded models. */
    public static void release() {
        synchronized (LOCK) {
            if (model != null) {
                try {
                    model.close();
                } catch (Exception ignored) {
                    // native model already gone
                }
                model = null;
            }
            synchronized (WARMUP_LOCK) {
                warmupStarted = false;
            }
        }
    }

    /**
     * Returns the shared Vosk model. Loading runs on the caller's background
     * thread; never call this on the main thread.
     */
    public static Model getModel(Context context) throws Exception {
        if (context == null) throw new Exception("нет контекста");
        Context app = context.getApplicationContext();
        synchronized (LOCK) {
            if (model != null) return model;
            try {
                File dir = ensureModelExtracted(app);
                Model loaded = new Model(dir.getAbsolutePath());
                model = loaded;
                return loaded;
            } catch (Exception e) {
                throw new Exception("Не удалось загрузить локальную модель Vosk: "
                        + errorText(e));
            } catch (UnsatisfiedLinkError | NoClassDefFoundError e) {
                throw new Exception("Не удалось загрузить Vosk для этой архитектуры: "
                        + errorText(e));
            }
        }
    }

    static File ensureModelExtracted(Context context) throws IOException {
        if (context == null) throw new IOException("нет контекста");
        if (!LocalModels.isVoskInstalled(context)) {
            throw new IOException("Модель Vosk не загружена. Скачайте модели в настройках → Голос.");
        }
        return LocalModels.voskDir(context);
    }

    /**
     * Transcribes 16 kHz mono PCM16 audio offline with the downloaded Vosk
     * model (GigaAM first when selected and installed).
     */
    public static String transcribePcm(Context context, File pcmFile,
                                       String language) throws Exception {
        if (pcmFile == null || !pcmFile.isFile()) {
            throw new Exception("аудиофайл для распознавания не найден");
        }
        if (SpeechInput.useGigaAm(context) && LocalModels.isGigaAmInstalled(context)) {
            try {
                String accurate = GigaAsr.transcribePcmFile(context, pcmFile);
                if (accurate != null && !accurate.trim().isEmpty()) return accurate.trim();
            } catch (Throwable error) {
                Log.w("VoiceAssistant", "GigaAM file transcription failed, falling back to Vosk: "
                        + errorText(error));
            }
        }
        Model loaded = getModel(context);
        Recognizer recognizer = null;
        try {
            recognizer = new Recognizer(loaded, SAMPLE_RATE);
            recognizer.setWords(false);
            StringBuilder result = new StringBuilder();
            byte[] buffer = new byte[16_000];
            try (InputStream in = new FileInputStream(pcmFile)) {
                int read;
                while ((read = in.read(buffer)) > 0) {
                    if (recognizer.acceptWaveForm(buffer, read)) {
                        appendText(result, textOf(recognizer.getResult(), "text"));
                    }
                }
                appendText(result, textOf(recognizer.getFinalResult(), "text"));
            }
            return result.toString().trim();
        } finally {
            if (recognizer != null) {
                try {
                    recognizer.close();
                } catch (Exception ignored) {
                    // native recognizer already gone
                }
            }
        }
    }

    static String textOf(String json, String key) {
        if (json == null || json.isEmpty()) return "";
        try {
            String value = new JSONObject(json).optString(key, "");
            if (value == null) return "";
            return WHITESPACE.matcher(value.trim()).replaceAll(" ");
        } catch (Exception ignored) {
            return "";
        }
    }

    static void appendText(StringBuilder target, String text) {
        if (target == null || text == null) return;
        String value = WHITESPACE.matcher(text.trim()).replaceAll(" ");
        if (value.isEmpty()) return;
        if (target.length() > 0) target.append(' ');
        target.append(value);
    }

    static String errorText(Throwable error) {
        if (error == null) return "неизвестная ошибка";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return error.toString();
        return message;
    }
}
