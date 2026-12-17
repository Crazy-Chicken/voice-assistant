package com.opencode.voice;

import android.content.Context;
import android.util.Log;

import com.github.csukuangfj.piper.phonemize.PiperPhonemizeKt;
import com.github.csukuangfj.piper.phonemize.PiperPhonemizeResult;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.GenerationConfig;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Offline neural speech synthesis powered by sherpa-onnx and Russian Piper
 * VITS voices. Heavy model files are downloaded on demand into app-private
 * storage; espeak-ng data ships inside piper-phonemize.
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
        if (!LocalModels.isLocalVoiceAvailable(app, selected)) return;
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
                if (!LocalModels.isLocalVoiceAvailable(app, voice)) return;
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
     * Releases loaded Piper/Silero engines, e.g. before deleting downloaded
     * models so a later download can load fresh files.
     */
    public static void releaseAll() {
        synchronized (LOCK) {
            releaseEngine();
        }
        SileroTts.unload();
        synchronized (WARMUP_LOCK) {
            warmupStarted = false;
        }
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
            if (!LocalModels.isSileroInstalled(app)) {
                throw new Exception("Модели Silero не загружены. Скачайте модели в настройках → Голос.");
            }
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
        if (!LocalModels.isPiperVoiceInstalled(app, voice.id)) {
            throw new IOException("Модель голоса " + voice.label + " не загружена. "
                    + "Скачайте модели в настройках → Голос.");
        }
        LocalModels.ensurePiperAux(app, voice.id);
        File dir = LocalModels.piperDir(app, voice.id);
        if (!new File(dir, "tokens.txt").isFile()) {
            throw new IOException("Не найден словарь tokens.txt для голоса " + voice.label);
        }
        return dir;
    }

    static String errorText(Throwable error) {
        if (error == null) return "неизвестная ошибка";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return error.toString();
        return message;
    }
}
