package com.opencode.voice;

import android.content.Context;

/**
 * Voice input facade. By default offline Vosk recognition with the bundled
 * Russian model is used, optionally followed by GigaAM v3 final decoding
 * (configurable: GigaAM + Vosk or lightweight Vosk-only). If the active
 * provider has provider speech recognition enabled and configured, a cloud
 * recorder implementing the same callbacks is returned instead.
 */
public interface SpeechInput {
    String PREF_PAUSE_MS = "voicePauseMs";
    String PREF_SMART_ENDPOINT = "smartEndpoint";
    String PREF_LOCAL_DECODER = "localAsrDecoder";
    String LOCAL_DECODER_GIGAAM = "gigaam";
    String LOCAL_DECODER_VOSK = "vosk";
    long DEFAULT_PAUSE_MS = 8_000L;

    static long pauseMs(android.content.Context context) {
        android.content.SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences("opencode_voice", android.content.Context.MODE_PRIVATE);
        long value = prefs.getLong(PREF_PAUSE_MS, DEFAULT_PAUSE_MS);
        return Math.max(1_000L, Math.min(30_000L, value));
    }

    static boolean smartEndpoint(android.content.Context context) {
        android.content.SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences("opencode_voice", android.content.Context.MODE_PRIVATE);
        return prefs.getBoolean(PREF_SMART_ENDPOINT, true);
    }

    /**
     * Local decoding mode. GigaAM v3 + Vosk gives the most accurate final
     * transcript; Vosk-only is the lightweight mode for weaker phones.
     */
    static String localDecoder(android.content.Context context) {
        android.content.SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences("opencode_voice", android.content.Context.MODE_PRIVATE);
        return normalizeLocalDecoder(prefs.getString(PREF_LOCAL_DECODER, LOCAL_DECODER_GIGAAM));
    }

    static String normalizeLocalDecoder(String value) {
        return LOCAL_DECODER_VOSK.equals(value) ? LOCAL_DECODER_VOSK : LOCAL_DECODER_GIGAAM;
    }

    static boolean useGigaAm(android.content.Context context) {
        return LOCAL_DECODER_GIGAAM.equals(localDecoder(context));
    }

    interface Listener {
        default void onLoading(String message) {
        }

        void onReady();

        void onBeginningOfSpeech();

        void onRmsChanged(float level);

        void onPartialResult(String text);

        void onEndOfSpeech();

        void onResult(String text, long durationMs);

        void onError(String message);

        void onCanceled();
    }

    void start();

    void start(boolean offline);

    void startContinuous(long silenceMs);

    void startForBargeIn(long silenceMs);

    /**
     * Records a push-to-talk voice note until stop() or cancel() is called,
     * using the same decoding pipeline as regular voice input.
     */
    void startVoiceNote();

    void stop();

    void cancel();

    void destroy();

    boolean isActive();

    static SpeechInput create(Context context, Listener listener) {
        return usesCloud(context)
                ? new CloudSpeechInput(context, listener)
                : new VoskSpeechInput(context, listener);
    }

    static boolean usesCloud(Context context) {
        ProviderStore.Provider provider = new ProviderStore(context).active();
        return provider.cloudSttReady();
    }
}
