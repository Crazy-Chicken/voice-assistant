package com.opencode.voice;

import android.content.Context;

/**
 * Voice input facade. By default the system SpeechRecognizer is used. If the
 * active provider has provider speech recognition enabled, a cloud recorder
 * implementing the same callbacks is returned instead.
 */
public interface SpeechInput {
    interface Listener {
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
                : new AndroidSpeechInput(context, listener);
    }

    static boolean usesCloud(Context context) {
        ProviderStore.Provider provider = new ProviderStore(context).active();
        return provider.cloudSttReady();
    }
}
