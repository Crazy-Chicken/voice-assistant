package com.opencode.voice;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import com.github.csukuangfj.piper.phonemize.PiperPhonemizeKt;
import com.github.csukuangfj.piper.phonemize.PiperPhonemizeResult;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.GenerationConfig;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Offline neural speech synthesis powered by sherpa-onnx and bundled Russian
 * Piper VITS voices. Model files are extracted once to app-private storage and
 * loaded on a background thread; espeak-ng data ships inside piper-phonemize.
 */
public final class LocalTts {
    public static final String PREF_VOICE = "localTtsVoice";
    public static final String PREF_RATE = "localTtsRate";
    public static final String DEFAULT_VOICE = "xenia";
    public static final String ENGINE_PIPER = "piper";
    public static final String ENGINE_SILERO = "silero";
    public static final float DEFAULT_RATE = 1.0f;

    public static final class Voice {
        public final String id;
        public final String label;
        public final String gender;
        public final String assetDir;
        public final String espeakVoice;
        public final String engine;

        Voice(String id, String label, String gender, String assetDir, String espeakVoice,
              String engine) {
            this.id = id;
            this.label = label;
            this.gender = gender;
            this.assetDir = assetDir;
            this.espeakVoice = espeakVoice;
            this.engine = engine;
        }

        public String displayName() {
            return label + " · " + gender + " · нейросеть "
                    + (ENGINE_SILERO.equals(engine) ? "Silero v5.6" : "Piper");
        }
    }

    public static final class Audio {
        public final float[] samples;
        public final int sampleRate;

        Audio(float[] samples, int sampleRate) {
            this.samples = samples;
            this.sampleRate = sampleRate;
        }

        public float durationSeconds() {
            return sampleRate <= 0 ? 0f : samples.length / (float) sampleRate;
        }
    }

    public interface CancelCheck {
        boolean isCancelled();
    }

    private static final String TAG = "VoiceAssistant";
    private static final List<Voice> VOICES = Collections.unmodifiableList(Arrays.asList(
            new Voice("xenia", "Ксения", "женский", "", "", ENGINE_SILERO),
            new Voice("kseniya", "Ксения-2", "женский", "", "", ENGINE_SILERO),
            new Voice("baya", "Бая", "женский", "", "", ENGINE_SILERO),
            new Voice("aidar", "Айдар", "мужской", "", "", ENGINE_SILERO),
            new Voice("eugene", "Евгений", "мужской", "", "", ENGINE_SILERO),
            new Voice("irina", "Ирина", "женский", "piper/irina", "ru", ENGINE_PIPER),
            new Voice("denis", "Денис", "мужской", "piper/denis", "ru", ENGINE_PIPER),
            new Voice("dmitri", "Дмитрий", "мужской", "piper/dmitri", "ru", ENGINE_PIPER),
            new Voice("ruslan", "Руслан", "мужской", "piper/ruslan", "ru", ENGINE_PIPER)));

    private static final Object LOCK = new Object();
    private static final Object WARMUP_LOCK = new Object();
    private static boolean warmupStarted;
    private static boolean phonemizerReady;
    private static OfflineTts engine;
    private static String engineVoiceId = "";

    private LocalTts() {
    }

    public static List<Voice> voices() {
        return VOICES;
    }

    public static Voice findVoice(String id) {
        if (id != null) {
            for (Voice voice : VOICES) {
                if (voice.id.equals(id)) return voice;
            }
        }
        return VOICES.get(0);
    }

    public static Voice voiceFromPrefs(Context context) {
        android.content.SharedPreferences prefs = context.getSharedPreferences(
                "opencode_voice", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("sileroDefaultApplied", false)) {
            String saved = prefs.getString(PREF_VOICE, "");
            if (saved.isEmpty() || !SileroTts.isVoice(saved)) {
                prefs.edit().putString(PREF_VOICE, DEFAULT_VOICE)
                        .putBoolean("sileroDefaultApplied", true).apply();
                return findVoice(DEFAULT_VOICE);
            }
            prefs.edit().putBoolean("sileroDefaultApplied", true).apply();
        }
        return findVoice(prefs.getString(PREF_VOICE, DEFAULT_VOICE));
    }

    public static void saveVoice(Context context, String id) {
        Voice voice = findVoice(id);
        context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .edit().putString(PREF_VOICE, voice.id)
                .putBoolean("sileroDefaultApplied", true).apply();
    }

    public static float rateFromPrefs(Context context) {
        float value = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .getFloat(PREF_RATE, DEFAULT_RATE);
        return Math.max(0.5f, Math.min(2.0f, value));
    }

    public static void saveRate(Context context, float rate) {
        float value = Math.max(0.5f, Math.min(2.0f, rate));
        context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .edit().putFloat(PREF_RATE, value).apply();
    }

    /**
     * Starts extracting and loading the default local voice in the background
     * so the first utterance does not wait for disk/native model init.
     */
    public static void warmUp(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        final Voice selected = voiceFromPrefs(app);
        if (ENGINE_SILERO.equals(selected.engine)) {
            synchronized (LOCK) {
                releaseEngine();
            }
            SileroTts.warmUp(app);
            return;
        }
        synchronized (WARMUP_LOCK) {
            if (warmupStarted || engine != null) return;
            warmupStarted = true;
        }
        Thread thread = new Thread(() -> {
            try {
                Voice voice = voiceFromPrefs(app);
                if (ENGINE_SILERO.equals(voice.engine)) {
                    SileroTts.warmUp(app);
                    return;
                }
                SileroTts.release();
                synchronized (LOCK) {
                    ensurePhonemizer(app);
                    ensureVoiceExtracted(app, voice);
                    ensureEngine(app, voice);
                }
            } catch (Throwable error) {
                Log.w(TAG, "Local TTS warm-up failed: " + errorText(error));
                synchronized (WARMUP_LOCK) {
                    warmupStarted = false;
                }
            }
        }, "local-tts-warmup");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Synthesizes text offline. Must be called from a background thread.
     */
    public static Audio synthesize(Context context, String voiceId, String text, float speed,
                                   CancelCheck cancel) throws Exception {
        if (context == null) throw new Exception("нет контекста");
        if (text == null || text.trim().isEmpty()) throw new Exception("пустой текст");
        Context app = context.getApplicationContext();
        Voice voice = findVoice(voiceId);
        float safeSpeed = Math.max(0.5f, Math.min(2.0f, speed <= 0f ? 1.0f : speed));
        if (ENGINE_SILERO.equals(voice.engine)) {
            synchronized (LOCK) {
                releaseEngine();
            }
            return SileroTts.synthesize(app, voice.id, text, safeSpeed, cancel);
        }
        SileroTts.release();
        synchronized (LOCK) {
            ensurePhonemizer(app);
            OfflineTts tts = ensureEngine(app, voice);
            if (cancel != null && cancel.isCancelled()) throw new InterruptedException("cancelled");
            PiperPhonemizeResult phonemes =
                    PiperPhonemizeKt.piperPhonemizeText(text, voice.espeakVoice);
            if (phonemes == null) {
                throw new Exception("не удалось подготовить текст для озвучки");
            }
            int sentenceCount = phonemes.getNumSentences();
            int[][] codepoints = new int[Math.max(0, sentenceCount)][];
            boolean any = false;
            try {
                for (int i = 0; i < sentenceCount; i++) {
                    int[] item = phonemes.getPhonemes(i);
                    codepoints[i] = item == null ? new int[0] : item;
                    if (codepoints[i].length > 0) any = true;
                }
            } finally {
                try {
                    phonemes.close();
                } catch (Exception ignored) {
                    // native result already freed
                }
            }
            if (!any) throw new Exception("в тексте нет произносимых слов");
            GenerationConfig config = new GenerationConfig();
            config.setSpeed(safeSpeed);
            config.setSid(0);
            config.setPhonemeCodepoints(codepoints);
            GeneratedAudio generated = tts.generateWithConfigAndCallback("", config,
                    samples -> (cancel != null && cancel.isCancelled()) ? 0 : 1);
            if (cancel != null && cancel.isCancelled()) {
                throw new InterruptedException("cancelled");
            }
            if (generated == null) throw new Exception("локальный синтез не вернул аудио");
            float[] samples = generated.getSamples();
            int sampleRate = generated.getSampleRate();
            if (samples == null || samples.length == 0 || sampleRate <= 0) {
                throw new Exception("локальный синтез вернул пустое аудио");
            }
            return new Audio(samples, sampleRate);
        }
    }

    private static void ensurePhonemizer(Context app) throws Exception {
        if (phonemizerReady) return;
        int result;
        try {
            result = PiperPhonemizeKt.piperPhonemizeInitialize(app);
        } catch (UnsatisfiedLinkError | NoClassDefFoundError error) {
            throw new Exception("Не удалось загрузить piper-phonemize для этой архитектуры: "
                    + errorText(error));
        }
        if (result <= 0) {
            throw new Exception("Не удалось инициализировать espeak-ng для локальной озвучки");
        }
        phonemizerReady = true;
    }

    private static OfflineTts ensureEngine(Context app, Voice voice) throws Exception {
        if (engine != null && voice.id.equals(engineVoiceId)) return engine;
        releaseEngine();
        File dir = ensureVoiceExtracted(app, voice);
        OfflineTts loaded = null;
        try {
            OfflineTtsConfig config = new OfflineTtsConfig();
            OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig();
            vits.setModel(new File(dir, "model.onnx").getAbsolutePath());
            vits.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
            // Piper 1.5+ Russian models are trained for lower stochastic noise.
            vits.setNoiseScale(0.5f);
            vits.setNoiseScaleW(0.333f);
            vits.setLengthScale(1.0f);
            config.getModel().setVits(vits);
            config.getModel().setNumThreads(2);
            config.getModel().setProvider("cpu");
            loaded = new OfflineTts(null, config);
            if (loaded.sampleRate() <= 0) {
                throw new Exception("модель не сообщила частоту дискретизации");
            }
            engine = loaded;
            engineVoiceId = voice.id;
            return engine;
        } catch (Exception e) {
            if (loaded != null) {
                try {
                    loaded.release();
                } catch (Exception ignored) {
                    // native engine already gone
                }
            }
            throw new Exception("Не удалось загрузить локальную модель озвучки "
                    + voice.label + ": " + errorText(e));
        } catch (UnsatisfiedLinkError | NoClassDefFoundError e) {
            throw new Exception("Не удалось загрузить sherpa-onnx для этой архитектуры: "
                    + errorText(e));
        }
    }

    private static void releaseEngine() {
        if (engine == null) return;
        try {
            engine.release();
        } catch (Exception ignored) {
            // native engine already gone
        }
        engine = null;
        engineVoiceId = "";
    }

    private static File ensureVoiceExtracted(Context app, Voice voice) throws IOException {
        AssetManager assets = app.getAssets();
        File root = new File(app.getFilesDir(), "piper");
        if (!root.exists() && !root.mkdirs()) {
            throw new IOException("не удалось создать папку локальной озвучки");
        }
        File target = new File(root, voice.id);
        String expectedVersion = readAssetText(assets, voice.assetDir + "/uuid").trim();
        if (expectedVersion.isEmpty()) expectedVersion = "1";
        if (isComplete(target, expectedVersion)) return target;

        File temp = new File(root, voice.id + ".tmp." + System.nanoTime());
        deleteTree(temp);
        try {
            copyAssetTree(assets, voice.assetDir, temp);
            if (!isComplete(temp, expectedVersion)) {
                throw new IOException("в APK отсутствуют файлы модели " + voice.label);
            }
            deleteTree(target);
            if (!temp.renameTo(target)) {
                throw new IOException("не удалось заменить папку модели " + voice.label);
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
                    && new File(dir, "model.onnx").isFile()
                    && new File(dir, "tokens.txt").isFile();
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

    private static String readAssetText(AssetManager assets, String path) throws IOException {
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

    static String errorText(Throwable error) {
        if (error == null) return "неизвестная ошибка";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return error.toString();
        return message;
    }
}
