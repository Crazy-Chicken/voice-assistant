package com.opencode.voice;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.regex.Pattern;

/**
 * Bundled offline speech recognition powered by Vosk and the Russian
 * vosk-model-small-ru-0.22 model shipped in assets/vosk-model-ru.
 *
 * The model is extracted once to app-private storage, then loaded once per
 * process and shared by live microphone input and file/video transcription.
 */
public final class LocalAsr {
    public static final String MODEL_ASSET = "vosk-model-ru";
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
     * Starts extracting/loading the model in the background so the first
     * voice press can start listening immediately.
     */
    public static void warmUp(Context context) {
        if (context == null || model != null) return;
        final Context app = context.getApplicationContext();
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
            if (SpeechInput.useGigaAm(app)) GigaAsr.warmUp(app);
        }, "vosk-warmup");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Returns the shared Vosk model. Loading/extraction runs on the caller's
     * background thread; never call this on the main thread.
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
        Context app = context.getApplicationContext();
        AssetManager assets = app.getAssets();
        File root = new File(app.getFilesDir(), "vosk");
        if (!root.exists() && !root.mkdirs()) {
            throw new IOException("не удалось создать папку модели");
        }
        File target = new File(root, "model-ru");
        String expectedVersion = readAssetText(assets, MODEL_ASSET + "/uuid").trim();
        if (expectedVersion.isEmpty()) expectedVersion = "1";
        if (isComplete(target, expectedVersion)) return target;

        File temp = new File(root, "model-ru.tmp." + System.nanoTime());
        deleteTree(temp);
        try {
            copyAssetTree(assets, MODEL_ASSET, temp);
            if (!isComplete(temp, expectedVersion)) {
                throw new IOException("в APK отсутствуют файлы модели Vosk");
            }
            deleteTree(target);
            if (!temp.renameTo(target)) {
                throw new IOException("не удалось заменить папку модели");
            }
            return target;
        } catch (IOException e) {
            deleteTree(temp);
            throw e;
        } catch (Exception e) {
            deleteTree(temp);
            throw new IOException(errorText(e));
        }
    }

    private static boolean isComplete(File dir, String expectedVersion) {
        if (dir == null || !dir.isDirectory()) return false;
        try {
            String version = readFileText(new File(dir, "uuid")).trim();
            return expectedVersion.equals(version)
                    && new File(dir, "am/final.mdl").isFile()
                    && new File(dir, "graph/HCLr.fst").isFile()
                    && new File(dir, "ivector/final.ie").isFile();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void copyAssetTree(AssetManager assets, String assetPath,
                                      File target) throws IOException {
        String[] children = assets.list(assetPath);
        if (children == null || children.length == 0) {
            File parent = target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("не удалось создать папку " + parent.getName());
            }
            try (InputStream in = assets.open(assetPath);
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            }
            return;
        }
        if (!target.exists() && !target.mkdirs()) {
            throw new IOException("не удалось создать папку " + target.getName());
        }
        for (String child : children) {
            if (child == null || child.isEmpty()) continue;
            copyAssetTree(assets, assetPath + "/" + child, new File(target, child));
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteTree(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static String readAssetText(AssetManager assets, String path)
            throws IOException {
        try (InputStream in = assets.open(path)) {
            return readText(in);
        }
    }

    private static String readFileText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return readText(in);
        }
    }

    private static String readText(InputStream in) throws IOException {
        byte[] buffer = new byte[256];
        int read = in.read(buffer);
        if (read <= 0) return "";
        return new String(buffer, 0, read, java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * Transcribes 16 kHz mono PCM16 audio offline with the bundled Vosk model.
     */
    public static String transcribePcm(Context context, File pcmFile,
                                       String language) throws Exception {
        if (pcmFile == null || !pcmFile.isFile()) {
            throw new Exception("аудиофайл для распознавания не найден");
        }
        if (SpeechInput.useGigaAm(context)) {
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
