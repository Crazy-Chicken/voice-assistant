package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Shared TextToSpeech controller: engine/voice/rate/pitch persisted in the
 * same preferences as the rest of the assistant.
 */
public class TtsManager {
    public interface Listener {
        void onTtsStateChanged();

        void onSpeakingChanged(boolean speaking);
    }

    private static final String PREFS = "opencode_voice";

    private final Context context;
    private final SharedPreferences prefs;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Voice> voices = new ArrayList<>();
    private final ExecutorService cloudExecutor = Executors.newSingleThreadExecutor();

    private TextToSpeech tts;
    private MediaPlayer cloudPlayer;
    private int cloudGeneration;
    private boolean ready;
    private boolean speaking;
    private int generation;
    private String pending;
    private volatile String currentUtteranceId = "";
    private String engine = "";
    private String voice = "";
    private float rate = 1.0f;
    private float pitch = 1.0f;

    public TtsManager(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.listener = listener;
        loadPrefs();
        init();
    }

    private void loadPrefs() {
        engine = prefs.getString("ttsEngine", "");
        voice = prefs.getString("ttsVoice", "");
        rate = prefs.getFloat("ttsRate", 1.0f);
        pitch = prefs.getFloat("ttsPitch", 1.0f);
    }

    public void refresh() {
        String savedEngine = prefs.getString("ttsEngine", "");
        String savedVoice = prefs.getString("ttsVoice", "");
        float savedRate = prefs.getFloat("ttsRate", 1.0f);
        float savedPitch = prefs.getFloat("ttsPitch", 1.0f);
        boolean recreate = !savedEngine.equals(engine) || !savedVoice.equals(voice);
        engine = savedEngine;
        voice = savedVoice;
        rate = savedRate;
        pitch = savedPitch;
        if (recreate) {
            init();
        } else {
            applyRatePitch();
            applyVoice();
            notifyChanged();
        }
    }

    private void init() {
        if (tts != null) {
            try {
                currentUtteranceId = "";
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
                // engine already gone
            }
            tts = null;
        }
        ready = false;
        voices.clear();
        final int gen = ++generation;
        TextToSpeech.OnInitListener initListener = status -> {
            if (gen != generation) return;
            onInitialized(status);
        };
        if (engine.isEmpty()) {
            tts = new TextToSpeech(context, initListener);
        } else {
            tts = new TextToSpeech(context, initListener, engine);
        }
    }

    private void onInitialized(int status) {
        if (status != TextToSpeech.SUCCESS || tts == null) {
            ready = false;
            notifyChanged();
            return;
        }
        ready = true;
        try {
            tts.setLanguage(new Locale("ru", "RU"));
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    mainHandler.post(() -> {
                        if (utteranceId.equals(currentUtteranceId)) notifySpeaking(true);
                    });
                }

                @Override
                public void onDone(String utteranceId) {
                    mainHandler.post(() -> {
                        if (utteranceId.equals(currentUtteranceId)) notifySpeaking(false);
                    });
                }

                @Override
                public void onError(String utteranceId) {
                    mainHandler.post(() -> {
                        if (utteranceId.equals(currentUtteranceId)) notifySpeaking(false);
                    });
                }

                @Override
                public void onStop(String utteranceId, boolean interrupted) {
                    mainHandler.post(() -> {
                        if (utteranceId.equals(currentUtteranceId)) notifySpeaking(false);
                    });
                }
            });
        } catch (Exception ignored) {
            // some engines are picky; voices/rate still work
        }
        loadVoices();
        applyRatePitch();
        applyVoice();
        notifyChanged();
        if (pending != null) {
            String value = pending;
            pending = null;
            speak(value);
        }
    }

    private void loadVoices() {
        voices.clear();
        if (tts == null) return;
        try {
            Set<Voice> all = tts.getVoices();
            if (all == null) return;
            List<Voice> russian = new ArrayList<>();
            List<Voice> other = new ArrayList<>();
            for (Voice item : all) {
                if (item == null || item.getLocale() == null) continue;
                String name = item.getName() == null ? "" : item.getName().toLowerCase(Locale.ROOT);
                if (name.endsWith("-language")) continue;
                if ("ru".equals(item.getLocale().getLanguage())) {
                    russian.add(item);
                } else {
                    other.add(item);
                }
            }
            List<Voice> source = russian.isEmpty() ? other : russian;
            source.sort(Comparator
                    .comparing((Voice v) -> v.getLocale().toLanguageTag(), String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(Voice::getName, String.CASE_INSENSITIVE_ORDER));
            voices.addAll(source);
        } catch (Exception ignored) {
            // no voices available
        }
    }

    private void applyRatePitch() {
        if (tts == null || !ready) return;
        try {
            tts.setSpeechRate(rate);
            tts.setPitch(pitch);
        } catch (Exception ignored) {
            // out of range for this engine
        }
    }

    private void applyVoice() {
        if (tts == null || !ready) return;
        if (voice == null || voice.isEmpty()) {
            try {
                tts.setLanguage(new Locale("ru", "RU"));
            } catch (Exception ignored) {
                // keep default voice
            }
            return;
        }
        for (Voice item : voices) {
            if (voice.equals(item.getName())) {
                try {
                    tts.setVoice(item);
                } catch (Exception e) {
                    voice = "";
                    prefs.edit().remove("ttsVoice").apply();
                    try {
                        tts.setLanguage(new Locale("ru", "RU"));
                    } catch (Exception ignored) {
                        // keep default voice
                    }
                }
                return;
            }
        }
        voice = "";
        prefs.edit().remove("ttsVoice").apply();
    }

    public void speak(String text) {
        if (text == null || text.isEmpty()) return;
        ProviderStore.Provider provider = cloudTtsProvider();
        if (provider != null) {
            speakCloud(provider, text);
        } else {
            speakAndroid(text);
        }
    }

    private void speakAndroid(String text) {
        if (text == null || text.isEmpty()) return;
        if (!ready) {
            pending = text;
            return;
        }
        notifySpeaking(true);
        try {
            currentUtteranceId = "va_" + System.nanoTime();
            int result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, currentUtteranceId);
            if (result == TextToSpeech.ERROR) notifySpeaking(false);
        } catch (Exception ignored) {
            notifySpeaking(false);
        }
    }

    private ProviderStore.Provider cloudTtsProvider() {
        ProviderStore.Provider provider = new ProviderStore(context).active();
        return provider.cloudTtsReady() ? provider : null;
    }

    private void speakCloud(ProviderStore.Provider provider, String text) {
        final int generation = ++cloudGeneration;
        stopAndroidOnly();
        stopCloudPlayer();
        notifySpeaking(true);
        try {
            cloudExecutor.execute(() -> {
                try {
                    byte[] audio = ProviderClient.synthesize(provider, text, "mp3");
                    if (generation != cloudGeneration) return;
                    File file = new File(context.getCacheDir(), "provider_tts.mp3");
                    try (FileOutputStream out = new FileOutputStream(file)) {
                        out.write(audio);
                    }
                    mainHandler.post(() -> {
                        if (generation != cloudGeneration) return;
                        playCloudFile(file, generation, text);
                    });
                } catch (Exception e) {
                    Log.w("VoiceAssistant", "Cloud TTS failed: "
                            + ProviderClient.friendlyError(e, provider.name));
                    mainHandler.post(() -> {
                        if (generation != cloudGeneration) return;
                        speakAndroid(text);
                    });
                }
            });
        } catch (RejectedExecutionException e) {
            speakAndroid(text);
        }
    }

    private void playCloudFile(File file, int generation, String fallbackText) {
        try {
            MediaPlayer player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            player.setDataSource(file.getAbsolutePath());
            player.setOnCompletionListener(done -> {
                if (cloudPlayer == done) cloudPlayer = null;
                try {
                    done.release();
                } catch (Exception ignored) {
                    // already released
                }
                if (generation == cloudGeneration) notifySpeaking(false);
            });
            player.setOnErrorListener((failed, what, extra) -> {
                if (cloudPlayer == failed) cloudPlayer = null;
                try {
                    failed.release();
                } catch (Exception ignored) {
                    // already released
                }
                if (generation == cloudGeneration) speakAndroid(fallbackText);
                return true;
            });
            cloudPlayer = player;
            player.prepare();
            player.start();
        } catch (Exception e) {
            stopCloudPlayer();
            speakAndroid(fallbackText);
        }
    }

    private void stopAndroidOnly() {
        pending = null;
        currentUtteranceId = "";
        if (tts != null) {
            try {
                tts.stop();
            } catch (Exception ignored) {
                // engine is unavailable
            }
        }
    }

    private void stopCloudPlayer() {
        MediaPlayer player = cloudPlayer;
        cloudPlayer = null;
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
                // not started
            }
            try {
                player.release();
            } catch (Exception ignored) {
                // already released
            }
        }
    }

    public void stop() {
        cloudGeneration++;
        stopAndroidOnly();
        stopCloudPlayer();
        notifySpeaking(false);
    }

    public void shutdown() {
        generation++;
        cloudGeneration++;
        pending = null;
        ready = false;
        cloudExecutor.shutdownNow();
        stopCloudPlayer();
        if (tts != null) {
            try {
                currentUtteranceId = "";
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
                // engine already gone
            }
            tts = null;
        }
    }

    public boolean isReady() {
        return ready;
    }

    public List<Voice> getVoices() {
        return new ArrayList<>(voices);
    }

    public List<TextToSpeech.EngineInfo> getEngines() {
        if (tts == null) return Collections.emptyList();
        try {
            List<TextToSpeech.EngineInfo> engines = tts.getEngines();
            return engines == null ? Collections.emptyList() : new ArrayList<>(engines);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public String getEngine() {
        return engine;
    }

    public String getVoice() {
        return voice;
    }

    public String getEngineLabel() {
        if (engine == null || engine.isEmpty()) return "системный";
        for (TextToSpeech.EngineInfo info : getEngines()) {
            if (engine.equals(info.name)) return info.label;
        }
        return engine;
    }

    public String getVoiceLabel() {
        if (voice == null || voice.isEmpty()) return "системный (ru-RU)";
        for (Voice item : voices) {
            if (voice.equals(item.getName())) return voiceLabel(item);
        }
        return voice;
    }

    public void selectEngine(String packageName) {
        engine = packageName == null ? "" : packageName;
        if (engine.isEmpty()) {
            prefs.edit().remove("ttsEngine").apply();
        } else {
            prefs.edit().putString("ttsEngine", engine).apply();
        }
        voice = "";
        prefs.edit().remove("ttsVoice").apply();
        init();
    }

    public void selectVoice(String voiceName) {
        voice = voiceName == null ? "" : voiceName;
        if (voice.isEmpty()) {
            prefs.edit().remove("ttsVoice").apply();
        } else {
            prefs.edit().putString("ttsVoice", voice).apply();
        }
        applyVoice();
        notifyChanged();
    }

    public void setRate(float value) {
        rate = value;
        prefs.edit().putFloat("ttsRate", value).apply();
        applyRatePitch();
    }

    public void setPitch(float value) {
        pitch = value;
        prefs.edit().putFloat("ttsPitch", value).apply();
        applyRatePitch();
    }

    public static String voiceLabel(Voice voice) {
        if (voice == null) return "системный";
        String name = voice.getName() == null ? "" : voice.getName();
        String code = name;
        int marker = name.indexOf("-x-");
        if (marker >= 0) {
            code = name.substring(marker + 3);
            int lastDash = code.lastIndexOf('-');
            if (lastDash > 0) code = code.substring(0, lastDash);
        }
        String quality = voice.isNetworkConnectionRequired() || name.endsWith("-network")
                ? "сетевой"
                : "локальный";
        String language = voice.getLocale() == null
                ? "язык ?"
                : "ru".equals(voice.getLocale().getLanguage())
                        ? "русский"
                        : voice.getLocale().getDisplayLanguage(Locale.getDefault());
        String gender = "";
        Object features = voice.getFeatures();
        if (features != null) {
            String text = features.toString().toLowerCase(Locale.ROOT);
            if (text.contains("female")) gender = " · женский";
            else if (text.contains("male")) gender = " · мужской";
        }
        return language + " · " + code.toUpperCase(Locale.ROOT) + gender + " · " + quality;
    }

    private void notifyChanged() {
        if (listener != null) {
            mainHandler.post(listener::onTtsStateChanged);
        }
    }

    public boolean isSpeaking() {
        return speaking;
    }

    private void notifySpeaking(boolean speaking) {
        this.speaking = speaking;
        if (listener != null) {
            mainHandler.post(() -> listener.onSpeakingChanged(speaking));
        }
    }
}
