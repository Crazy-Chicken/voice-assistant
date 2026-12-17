package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Shared speech synthesis controller. Supports offline Russian neural voices
 * (sherpa-onnx + Piper VITS), Android TextToSpeech and an optional
 * OpenAI-compatible provider /audio/speech endpoint. All backends report
 * character-level speech progress so the voice subtitle ticker follows the
 * real voice speed.
 */
public class TtsManager {
    public static final String SOURCE_LOCAL = "local";
    public static final String SOURCE_ANDROID = "android";
    public static final String SOURCE_PROVIDER = "provider";

    public interface Listener {
        void onTtsStateChanged();

        void onSpeakingChanged(boolean speaking);

        /**
         * Speech progress in the original utterance text. {@code charPosition}
         * is a character offset [0, text.length()]; optional rangeStart/rangeEnd
         * give the exact spoken word when the engine provides it (else -1).
         */
        default void onSpeechProgress(String text, float charPosition,
                                      int rangeStart, int rangeEnd) {
        }

        /** Playback audio level 0..1 when the backend exposes PCM samples. */
        default void onAudioLevel(float level) {
        }
    }

    private static final String TAG = "VoiceAssistant";
    private static final String PREFS = "opencode_voice";
    private static final int PROGRESS_INTERVAL_MS = 50;

    private final Context context;
    private final SharedPreferences prefs;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Voice> voices = new ArrayList<>();
    private final ExecutorService cloudExecutor = Executors.newSingleThreadExecutor();

    private TextToSpeech tts;
    private int initGeneration;
    private boolean ready;
    private boolean speaking;
    private String pending;
    private String engine = "";
    private String voice = "";
    private String source = SOURCE_LOCAL;
    private String localVoiceId = LocalTts.DEFAULT_VOICE;
    private float rate = 1.0f;
    private float localRate = LocalTts.DEFAULT_RATE;
    private float pitch = 1.0f;

    private volatile String activeUtteranceId = "";
    private volatile String activeText = "";

    // Android TTS progress state.
    private long androidStartUptime;
    private boolean androidRangeSeen;
    private boolean androidProgressScheduled;
    private final Runnable androidProgressRunnable = new Runnable() {
        @Override
        public void run() {
            androidProgressScheduled = false;
            String utterance = activeUtteranceId;
            String text = activeText;
            if (ready && !utterance.isEmpty() && !text.isEmpty() && !androidRangeSeen) {
                long elapsed = Math.max(0L, SystemClock.uptimeMillis() - androidStartUptime);
                float charsPerSecond = 15.5f * Math.max(0.5f, rate);
                float pos = Math.min(text.length(),
                        elapsed / 1000f * charsPerSecond);
                notifyProgress(text, pos, -1, -1);
            }
            if (ready && !activeUtteranceId.isEmpty()) {
                androidProgressScheduled = true;
                mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS);
            }
        }
    };

    // Cloud TTS progress state.
    private int cloudGeneration;
    private MediaPlayer cloudPlayer;
    private String cloudText = "";
    private boolean cloudProgressScheduled;
    private final Runnable cloudProgressRunnable = new Runnable() {
        @Override
        public void run() {
            cloudProgressScheduled = false;
            MediaPlayer player = cloudPlayer;
            String text = cloudText;
            if (player == null || text.isEmpty()) return;
            try {
                int duration = player.getDuration();
                int position = player.getCurrentPosition();
                if (duration > 0 && position >= 0) {
                    float fraction = Math.max(0f, Math.min(1f, position / (float) duration));
                    notifyProgress(text, text.length() * fraction, -1, -1);
                }
            } catch (Exception ignored) {
                // player released while polling
            }
            if (cloudPlayer != null) {
                cloudProgressScheduled = true;
                mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS);
            }
        }
    };

    // Local neural TTS state.
    private int localGeneration;
    private LocalSpeechSession localSession;
    private boolean localProgressScheduled;
    private final Runnable localProgressRunnable = new Runnable() {
        @Override
        public void run() {
            localProgressScheduled = false;
            LocalSpeechSession session = localSession;
            if (session == null || session.generation != localGeneration) return;
            AudioTrack track = session.activeTrack;
            float[] samples = session.activeSamples;
            int frames = session.activeChunkFrames;
            if (track != null && samples != null && frames > 0) {
                int head;
                try {
                    head = track.getPlaybackHeadPosition();
                } catch (Exception ignored) {
                    head = -1;
                }
                if (head >= 0) {
                    int clamped = Math.max(0, Math.min(frames, head));
                    float fraction = clamped / (float) frames;
                    int start = session.activeChunkStart;
                    int end = session.activeChunkEnd;
                    float position = start + (end - start) * fraction;
                    notifyProgress(session.text, position, -1, -1);
                    int sampleStart = Math.min(samples.length - 1, clamped);
                    int count = Math.min(1024, samples.length - sampleStart);
                    double sum = 0.0;
                    for (int i = 0; i < count; i++) {
                        float sample = samples[sampleStart + i];
                        sum += sample * sample;
                    }
                    float rms = count > 0 ? (float) Math.sqrt(sum / count) : 0f;
                    notifyAudioLevel(Math.min(1f, rms / 0.15f));
                }
            } else {
                notifyAudioLevel(0f);
            }
            if (localSession == session && session.generation == localGeneration) {
                localProgressScheduled = true;
                mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS);
            }
        }
    };

    public TtsManager(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.listener = listener;
        loadPrefs();
        if (SOURCE_LOCAL.equals(source) && LocalModels.isLocalTtsAvailable(this.context)) {
            LocalTts.warmUp(this.context);
        }
        init();
    }

    private void loadPrefs() {
        engine = prefs.getString("ttsEngine", "");
        voice = prefs.getString("ttsVoice", "");
        rate = prefs.getFloat("ttsRate", 1.0f);
        localRate = Math.max(0.5f, Math.min(2.0f,
                prefs.getFloat(LocalTts.PREF_RATE, LocalTts.DEFAULT_RATE)));
        pitch = prefs.getFloat("ttsPitch", 1.0f);
        localVoiceId = LocalTts.voiceFromPrefs(context).id;
        source = readSource();
    }

    private String readSource() {
        String saved = prefs.getString("ttsSource", "");
        boolean localAvailable = LocalModels.isLocalTtsAvailable(context);
        if (SOURCE_LOCAL.equals(saved)) return localAvailable ? SOURCE_LOCAL : SOURCE_ANDROID;
        if (SOURCE_ANDROID.equals(saved) || SOURCE_PROVIDER.equals(saved)) return saved;
        ProviderStore.Provider provider = new ProviderStore(context).active();
        if (provider != null && provider.supportsTts) return SOURCE_PROVIDER;
        return localAvailable ? SOURCE_LOCAL : SOURCE_ANDROID;
    }

    public void refresh() {
        String savedEngine = prefs.getString("ttsEngine", "");
        String savedVoice = prefs.getString("ttsVoice", "");
        float savedRate = prefs.getFloat("ttsRate", 1.0f);
        float savedLocalRate = Math.max(0.5f, Math.min(2.0f,
                prefs.getFloat(LocalTts.PREF_RATE, LocalTts.DEFAULT_RATE)));
        float savedPitch = prefs.getFloat("ttsPitch", 1.0f);
        String savedLocalVoice = LocalTts.voiceFromPrefs(context).id;
        String savedSource = readSource();
        boolean recreate = !savedEngine.equals(engine) || !savedVoice.equals(voice);
        boolean sourceChanged = !savedSource.equals(source);
        engine = savedEngine;
        voice = savedVoice;
        rate = savedRate;
        localRate = savedLocalRate;
        pitch = savedPitch;
        localVoiceId = savedLocalVoice;
        source = savedSource;
        if (SOURCE_LOCAL.equals(source) && LocalModels.isLocalTtsAvailable(context)) {
            LocalTts.warmUp(context);
        }
        if (recreate) {
            init();
        } else {
            applyRatePitch();
            applyVoice();
            notifyChanged();
        }
        if (sourceChanged) notifyChanged();
    }

    private void init() {
        if (tts != null) {
            try {
                activeUtteranceId = "";
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
                // engine already gone
            }
            tts = null;
        }
        ready = false;
        voices.clear();
        stopAndroidProgress();
        final int gen = ++initGeneration;
        TextToSpeech.OnInitListener initListener = status -> {
            if (gen != initGeneration) return;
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
                        if (!utteranceId.equals(activeUtteranceId)) return;
                        androidStartUptime = SystemClock.uptimeMillis();
                        androidRangeSeen = false;
                        scheduleAndroidProgress();
                        notifyProgress(activeText, 0f, -1, -1);
                    });
                }

                @Override
                public void onRangeStart(String utteranceId, int start, int end, int frame) {
                    mainHandler.post(() -> {
                        if (!utteranceId.equals(activeUtteranceId)) return;
                        if (androidStartUptime == 0L) {
                            androidStartUptime = SystemClock.uptimeMillis();
                        }
                        androidRangeSeen = true;
                        notifyProgress(activeText, Math.max(0, start), start, end);
                    });
                }

                @Override
                public void onDone(String utteranceId) {
                    mainHandler.post(() -> finishAndroidUtterance(utteranceId, true));
                }

                @Override
                public void onError(String utteranceId) {
                    mainHandler.post(() -> finishAndroidUtterance(utteranceId, false));
                }

                @Override
                public void onStop(String utteranceId, boolean interrupted) {
                    mainHandler.post(() -> finishAndroidUtterance(utteranceId, false));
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

    private void finishAndroidUtterance(String utteranceId, boolean completed) {
        if (!utteranceId.equals(activeUtteranceId)) return;
        stopAndroidProgress();
        String text = activeText;
        activeUtteranceId = "";
        activeText = "";
        if (completed && !text.isEmpty()) {
            notifyProgress(text, text.length(), -1, -1);
        }
        notifySpeaking(false);
    }

    private void scheduleAndroidProgress() {
        stopAndroidProgress();
        androidProgressScheduled = true;
        mainHandler.postDelayed(androidProgressRunnable, PROGRESS_INTERVAL_MS);
    }

    private void stopAndroidProgress() {
        mainHandler.removeCallbacks(androidProgressRunnable);
        androidProgressScheduled = false;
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
            List<Voice> list = russian.isEmpty() ? other : russian;
            list.sort(Comparator
                    .comparing((Voice v) -> v.getLocale().toLanguageTag(), String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(Voice::getName, String.CASE_INSENSITIVE_ORDER));
            voices.addAll(list);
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
        stopSilently();
        if (SOURCE_LOCAL.equals(source)) {
            speakLocal(text);
        } else if (SOURCE_PROVIDER.equals(source)) {
            ProviderStore.Provider provider = cloudTtsProvider();
            if (provider != null) {
                speakCloud(provider, text);
            } else {
                speakAndroid(text);
            }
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
        activeText = text;
        activeUtteranceId = "va_" + System.nanoTime();
        androidStartUptime = SystemClock.uptimeMillis();
        androidRangeSeen = false;
        notifySpeaking(true);
        notifyProgress(text, 0f, -1, -1);
        scheduleAndroidProgress();
        try {
            int result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, activeUtteranceId);
            if (result == TextToSpeech.ERROR) {
                activeUtteranceId = "";
                activeText = "";
                notifySpeaking(false);
            }
        } catch (Exception e) {
            activeUtteranceId = "";
            activeText = "";
            notifySpeaking(false);
        }
    }

    private ProviderStore.Provider cloudTtsProvider() {
        ProviderStore.Provider provider = new ProviderStore(context).active();
        return provider != null && provider.cloudTtsReady() ? provider : null;
    }

    // ---------------------------------------------------------------------
    // Provider /audio/speech playback
    // ---------------------------------------------------------------------

    private void speakCloud(ProviderStore.Provider provider, String text) {
        final int generation = ++cloudGeneration;
        activeText = text;
        notifySpeaking(true);
        notifyProgress(text, 0f, -1, -1);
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
                        playCloudFile(file, text, generation);
                    });
                } catch (Exception e) {
                    Log.w(TAG, "Cloud TTS failed: "
                            + ProviderClient.friendlyError(e, provider.name));
                    mainHandler.post(() -> {
                        if (generation != cloudGeneration) return;
                        abandonCloudAndFallback(generation, text);
                    });
                }
            });
        } catch (RejectedExecutionException e) {
            abandonCloudAndFallback(generation, text);
        }
    }

    private void playCloudFile(File file, String text, int generation) {
        if (generation != cloudGeneration) return;
        try {
            MediaPlayer player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            player.setDataSource(file.getAbsolutePath());
            player.setOnCompletionListener(done -> {
                boolean current = cloudPlayer == done;
                if (current) {
                    cloudPlayer = null;
                    cloudText = "";
                    stopCloudProgress();
                }
                try {
                    done.release();
                } catch (Exception ignored) {
                    // already released
                }
                if (current && generation == cloudGeneration) {
                    activeText = "";
                    notifyProgress(text, text.length(), -1, -1);
                    notifySpeaking(false);
                }
            });
            player.setOnErrorListener((failed, what, extra) -> {
                boolean current = cloudPlayer == failed;
                if (current) {
                    cloudPlayer = null;
                    cloudText = "";
                    stopCloudProgress();
                }
                try {
                    failed.release();
                } catch (Exception ignored) {
                    // already released
                }
                if (current && generation == cloudGeneration) {
                    abandonCloudAndFallback(generation, text);
                }
                return true;
            });
            cloudPlayer = player;
            cloudText = text;
            player.prepare();
            player.start();
            if (generation != cloudGeneration) {
                stopCloudPlayer();
                return;
            }
            startCloudProgress();
        } catch (Exception e) {
            stopCloudPlayer();
            if (generation == cloudGeneration) {
                abandonCloudAndFallback(generation, text);
            }
        }
    }

    private void abandonCloudAndFallback(int generation, String text) {
        if (generation != cloudGeneration) return;
        cloudGeneration++;
        stopCloudProgress();
        stopCloudPlayer();
        activeText = "";
        speakAndroid(text);
    }

    private void startCloudProgress() {
        stopCloudProgress();
        cloudProgressScheduled = true;
        mainHandler.postDelayed(cloudProgressRunnable, PROGRESS_INTERVAL_MS);
    }

    private void stopCloudProgress() {
        mainHandler.removeCallbacks(cloudProgressRunnable);
        cloudProgressScheduled = false;
    }

    private void stopCloudPlayer() {
        stopCloudProgress();
        MediaPlayer player = cloudPlayer;
        cloudPlayer = null;
        cloudText = "";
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

    // ---------------------------------------------------------------------
    // Local neural TTS pipeline
    // ---------------------------------------------------------------------

    private static final class LocalSpeechItem {
        final SpeechTextChunker.Chunk chunk;
        final LocalTts.Audio audio;
        final boolean end;

        LocalSpeechItem(SpeechTextChunker.Chunk chunk, LocalTts.Audio audio, boolean end) {
            this.chunk = chunk;
            this.audio = audio;
            this.end = end;
        }

        static LocalSpeechItem end() {
            return new LocalSpeechItem(null, null, true);
        }

        static LocalSpeechItem audio(SpeechTextChunker.Chunk chunk, LocalTts.Audio audio) {
            return new LocalSpeechItem(chunk, audio, false);
        }
    }

    private static final class LocalSpeechSession {
        final int generation;
        final String text;
        final List<SpeechTextChunker.Chunk> chunks;
        final String voiceId;
        final float speed;
        final ArrayBlockingQueue<LocalSpeechItem> queue = new ArrayBlockingQueue<>(2);
        volatile boolean cancelled;
        volatile Thread synthThread;
        volatile Thread playThread;
        volatile AudioTrack activeTrack;
        volatile float[] activeSamples;
        volatile int activeChunkFrames;
        volatile int activeChunkStart;
        volatile int activeChunkEnd;

        LocalSpeechSession(int generation, String text,
                           List<SpeechTextChunker.Chunk> chunks,
                           String voiceId, float speed) {
            this.generation = generation;
            this.text = text;
            this.chunks = chunks;
            this.voiceId = voiceId;
            this.speed = speed;
        }

        boolean isCancelled() {
            return cancelled;
        }
    }

    private void speakLocal(String text) {
        if (text == null || text.isEmpty()) return;
        List<SpeechTextChunker.Chunk> chunks = SpeechTextChunker.split(text);
        if (chunks.isEmpty()) {
            speakAndroid(text);
            return;
        }
        String voiceId = LocalTts.voiceFromPrefs(context).id;
        localVoiceId = voiceId;
        final int generation = ++localGeneration;
        final LocalSpeechSession session = new LocalSpeechSession(
                generation, text, chunks, voiceId, localRate);
        localSession = session;
        activeText = text;
        notifySpeaking(true);
        notifyProgress(text, 0f, -1, -1);
        startLocalProgress();
        Thread synth = new Thread(() -> synthesizeLocal(session), "local-tts-synth");
        synth.setDaemon(true);
        Thread play = new Thread(() -> playLocal(session), "local-tts-play");
        play.setDaemon(true);
        session.synthThread = synth;
        session.playThread = play;
        synth.start();
        play.start();
    }

    private void synthesizeLocal(LocalSpeechSession session) {
        try {
            for (SpeechTextChunker.Chunk chunk : session.chunks) {
                if (session.isCancelled() || session.generation != localGeneration) return;
                LocalTts.Audio audio = LocalTts.synthesize(context, session.voiceId,
                        chunk.text, session.speed, session::isCancelled);
                if (session.isCancelled() || session.generation != localGeneration) return;
                session.queue.put(LocalSpeechItem.audio(chunk, audio));
            }
            if (!session.isCancelled() && session.generation == localGeneration) {
                session.queue.put(LocalSpeechItem.end());
            }
        } catch (InterruptedException ignored) {
            // cancelled
        } catch (Exception error) {
            if (!session.isCancelled()) {
                mainHandler.post(() -> fallbackLocal(session, error));
            }
        }
    }

    private void playLocal(LocalSpeechSession session) {
        try {
            while (!session.isCancelled() && session.generation == localGeneration) {
                LocalSpeechItem item = session.queue.take();
                if (session.isCancelled() || session.generation != localGeneration) return;
                if (item.end) {
                    mainHandler.post(() -> finishLocal(session));
                    return;
                }
                boolean ok = playLocalChunk(session, item.chunk, item.audio);
                if (!ok) {
                    if (!session.isCancelled() && session.generation == localGeneration) {
                        mainHandler.post(() -> fallbackLocal(session,
                                new Exception("не удалось воспроизвести аудио")));
                    }
                    return;
                }
            }
        } catch (InterruptedException ignored) {
            // cancelled
        } catch (Exception error) {
            if (!session.isCancelled()) {
                mainHandler.post(() -> fallbackLocal(session, error));
            }
        }
    }

    private boolean playLocalChunk(LocalSpeechSession session, SpeechTextChunker.Chunk chunk,
                                   LocalTts.Audio audio) throws Exception {
        if (session.isCancelled() || session.generation != localGeneration) return false;
        float[] samples = audio.samples;
        int sampleRate = audio.sampleRate;
        int minBuffer = AudioTrack.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
        if (minBuffer <= 0) throw new Exception("AudioTrack недоступен");
        int bufferBytes = Math.max(minBuffer, sampleRate * 4 / 3);
        AudioTrack track = new AudioTrack(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setSampleRate(sampleRate)
                        .build(),
                bufferBytes, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
        if (track.getState() != AudioTrack.STATE_INITIALIZED) {
            try {
                track.release();
            } catch (Exception ignored) {
                // already released
            }
            throw new Exception("AudioTrack не инициализирован");
        }
        session.activeSamples = samples;
        session.activeChunkFrames = samples.length;
        session.activeChunkStart = chunk.start;
        session.activeChunkEnd = chunk.end;
        session.activeTrack = track;
        try {
            track.play();
            int offset = 0;
            int piece = 1024;
            while (offset < samples.length) {
                if (session.isCancelled() || session.generation != localGeneration) {
                    return false;
                }
                int count = Math.min(piece, samples.length - offset);
                int written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING);
                if (written <= 0) throw new Exception("ошибка записи в AudioTrack");
                offset += written;
            }
            long audioDurationMs = samples.length * 1000L / Math.max(1, sampleRate);
            long deadline = SystemClock.uptimeMillis() + audioDurationMs + 2500L;
            while (!session.isCancelled() && session.generation == localGeneration) {
                if (track.getPlaybackHeadPosition() >= samples.length) break;
                if (SystemClock.uptimeMillis() > deadline) break;
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException ignored) {
                    if (session.isCancelled()) break;
                }
            }
            return !session.isCancelled() && session.generation == localGeneration;
        } finally {
            session.activeTrack = null;
            try {
                track.pause();
                track.flush();
                track.stop();
            } catch (Exception ignored) {
                // track already stopped
            }
            try {
                track.release();
            } catch (Exception ignored) {
                // already released
            }
        }
    }

    private void startLocalProgress() {
        stopLocalProgress();
        localProgressScheduled = true;
        mainHandler.postDelayed(localProgressRunnable, PROGRESS_INTERVAL_MS);
    }

    private void stopLocalProgress() {
        mainHandler.removeCallbacks(localProgressRunnable);
        localProgressScheduled = false;
    }

    private void finishLocal(LocalSpeechSession session) {
        if (session.generation != localGeneration || session != localSession) return;
        localGeneration++;
        stopLocalProgress();
        localSession = null;
        session.cancelled = true;
        session.queue.clear();
        String text = session.text;
        activeText = "";
        notifyProgress(text, text.length(), -1, -1);
        notifyAudioLevel(0f);
        notifySpeaking(false);
    }

    private void fallbackLocal(LocalSpeechSession session, Exception error) {
        if (session.generation != localGeneration || session != localSession) return;
        Log.w(TAG, "Local TTS failed: " + LocalTts.errorText(error)
                + " — fallback to Android TTS");
        String text = session.text;
        localGeneration++;
        stopLocalProgress();
        localSession = null;
        cancelLocalSession(session);
        activeText = "";
        notifyAudioLevel(0f);
        speakAndroid(text);
    }

    private void cancelLocalSession(LocalSpeechSession session) {
        if (session == null) return;
        session.cancelled = true;
        session.queue.clear();
        AudioTrack track = session.activeTrack;
        if (track != null) {
            try {
                track.pause();
                track.flush();
                track.stop();
            } catch (Exception ignored) {
                // track released concurrently
            }
        }
        Thread synth = session.synthThread;
        if (synth != null) synth.interrupt();
        Thread play = session.playThread;
        if (play != null) play.interrupt();
    }

    // ---------------------------------------------------------------------
    // Lifecycle, settings and progress dispatch
    // ---------------------------------------------------------------------

    private void stopAndroidOnly() {
        pending = null;
        stopAndroidProgress();
        activeUtteranceId = "";
        if (tts != null) {
            try {
                tts.stop();
            } catch (Exception ignored) {
                // engine is unavailable
            }
        }
    }

    private void stopLocalOnly() {
        localGeneration++;
        LocalSpeechSession session = localSession;
        localSession = null;
        cancelLocalSession(session);
        stopLocalProgress();
    }

    private void stopSilently() {
        stopCloudProgress();
        cloudGeneration++;
        stopCloudPlayer();
        stopLocalOnly();
        stopAndroidOnly();
        activeUtteranceId = "";
        activeText = "";
    }

    public void stop() {
        stopSilently();
        notifyAudioLevel(0f);
        notifySpeaking(false);
    }

    public void shutdown() {
        stopSilently();
        initGeneration++;
        cloudExecutor.shutdownNow();
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
                // engine already gone
            }
            tts = null;
        }
        ready = false;
        speaking = false;
    }

    public boolean isReady() {
        return ready;
    }

    public String getSource() {
        return source;
    }

    public void selectSource(String value) {
        source = normalizeSource(value);
        if (SOURCE_LOCAL.equals(source) && !LocalModels.isLocalTtsAvailable(context)) {
            source = SOURCE_ANDROID;
        }
        prefs.edit().putString("ttsSource", source).apply();
        if (speaking) stop();
        if (SOURCE_LOCAL.equals(source) && LocalModels.isLocalTtsAvailable(context)) {
            LocalTts.warmUp(context);
        }
        notifyChanged();
    }

    private static String normalizeSource(String value) {
        if (SOURCE_ANDROID.equals(value) || SOURCE_PROVIDER.equals(value)) return value;
        return SOURCE_LOCAL;
    }

    public String getLocalVoiceId() {
        return localVoiceId;
    }

    public String getLocalVoiceLabel() {
        return LocalTts.findVoice(localVoiceId).displayName();
    }

    public void selectLocalVoice(String id) {
        LocalTts.Voice picked = LocalTts.findVoice(id);
        localVoiceId = picked.id;
        LocalTts.saveVoice(context, picked.id);
        if (speaking) stop();
        if (SOURCE_LOCAL.equals(source)) LocalTts.warmUp(context);
        notifyChanged();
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

    public void setLocalRate(float value) {
        localRate = Math.max(0.5f, Math.min(2.0f, value));
        LocalTts.saveRate(context, localRate);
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

    private void notifySpeaking(boolean next) {
        if (speaking == next) return;
        speaking = next;
        if (listener == null) return;
        Runnable callback = () -> listener.onSpeakingChanged(next);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            callback.run();
        } else {
            mainHandler.post(callback);
        }
    }

    private void notifyProgress(String text, float charPosition,
                                int rangeStart, int rangeEnd) {
        if (listener == null) return;
        String value = text == null ? "" : text;
        Runnable callback = () ->
                listener.onSpeechProgress(value, charPosition, rangeStart, rangeEnd);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            callback.run();
        } else {
            mainHandler.post(callback);
        }
    }

    private void notifyAudioLevel(float level) {
        if (listener == null) return;
        float value = Math.max(0f, Math.min(1f, level));
        Runnable callback = () -> listener.onAudioLevel(value);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            callback.run();
        } else {
            mainHandler.post(callback);
        }
    }
}
