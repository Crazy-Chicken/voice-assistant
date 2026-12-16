package com.opencode.voice;

import android.content.Context;

/**
 * Voice input facade. By default offline Vosk recognition with the bundled
 * Russian model is used. If the active provider has provider speech
 * recognition enabled and configured, a cloud recorder implementing the same
 * callbacks is returned instead.
 */
public interface SpeechInput {
    String PREF_PAUSE_MS = "voicePauseMs";
    String PREF_SMART_ENDPOINT = "smartEndpoint";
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
