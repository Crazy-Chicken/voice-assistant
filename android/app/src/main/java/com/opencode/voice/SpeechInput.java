package com.opencode.voice;

import android.content.Context;

/**
 * Voice input facade. The user can choose Android system recognition (cheap
 * and available without downloads), offline Vosk + GigaAM (requires
 * downloaded models) or the active provider's cloud STT. Existing Vosk+GigaAM
 * and provider behavior is preserved once selected.
 */
public interface SpeechInput {
    String PREF_PAUSE_MS = "voicePauseMs";
    String PREF_SMART_ENDPOINT = "smartEndpoint";
    String PREF_LOCAL_DECODER = "localAsrDecoder";
    String PREF_SOURCE = "sttSource";
    String SOURCE_LOCAL = "local";
    String SOURCE_ANDROID = "android";
    String SOURCE_PROVIDER = "provider";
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

    static String normalizeSource(String value) {
        if (SOURCE_ANDROID.equals(value) || SOURCE_LOCAL.equals(value)
                || SOURCE_PROVIDER.equals(value)) {
            return value;
        }
        return "";
    }

    /**
     * Resolves the source shown/selected in settings. Without a stored choice
     * this preserves the old behavior: provider if it has STT enabled, else
     * local models when installed, else the cheap Android recognizer.
     */
    static String resolveSelectedSource(String saved, boolean providerSupportsStt,
                                        boolean localAvailable) {
        String normalized = normalizeSource(saved);
        if (!normalized.isEmpty()) {
            if (SOURCE_LOCAL.equals(normalized) && !localAvailable) return SOURCE_ANDROID;
            return normalized;
        }
        if (providerSupportsStt) return SOURCE_PROVIDER;
        return localAvailable ? SOURCE_LOCAL : SOURCE_ANDROID;
    }

    /**
     * Resolves the actually used recognizer, including fallbacks when models
     * were deleted or a selected provider lacks key/model.
     */
    static String resolveEffectiveSource(String selected, boolean providerReady,
                                         boolean localAvailable) {
        if (SOURCE_PROVIDER.equals(selected)) {
            if (providerReady) return SOURCE_PROVIDER;
            return localAvailable ? SOURCE_LOCAL : SOURCE_ANDROID;
        }
        if (SOURCE_LOCAL.equals(selected)) {
            return localAvailable ? SOURCE_LOCAL : SOURCE_ANDROID;
        }
        return SOURCE_ANDROID;
    }

    /** True when Vosk (and GigaAM, if selected as decoder) is installed. */
    static boolean localModelsAvailable(Context context) {
        if (!LocalModels.isVoskInstalled(context)) return false;
        return !useGigaAm(context) || LocalModels.isGigaAmInstalled(context);
    }

    static String selectedSource(Context context) {
        android.content.SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String saved = prefs.getString(PREF_SOURCE, "");
        ProviderStore.Provider provider = new ProviderStore(context).active();
        boolean providerSupportsStt = provider != null && provider.supportsStt;
        return resolveSelectedSource(saved, providerSupportsStt,
                localModelsAvailable(context));
    }

    static String effectiveSource(Context context) {
        String selected = selectedSource(context);
        ProviderStore.Provider provider = new ProviderStore(context).active();
        boolean providerReady = provider != null && provider.cloudSttReady();
        return resolveEffectiveSource(selected, providerReady,
                localModelsAvailable(context));
    }

    static boolean usesAndroid(Context context) {
        return SOURCE_ANDROID.equals(effectiveSource(context));
    }

    static boolean usesLocal(Context context) {
        return SOURCE_LOCAL.equals(effectiveSource(context));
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
        String source = effectiveSource(context);
        if (SOURCE_PROVIDER.equals(source)) return new CloudSpeechInput(context, listener);
        if (SOURCE_ANDROID.equals(source)) return new AndroidSpeechInput(context, listener);
        return new VoskSpeechInput(context, listener);
    }

    static boolean usesCloud(Context context) {
        return SOURCE_PROVIDER.equals(effectiveSource(context));
    }
}
