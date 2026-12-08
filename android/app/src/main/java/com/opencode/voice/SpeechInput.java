package com.opencode.voice;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Android SpeechRecognizer wrapper used by both the visible assistant and the
 * lock-screen foreground service. It replaces the PC-side Whisper runtime.
 */
public class SpeechInput implements RecognitionListener {
    public interface Listener {
        void onReady();

        void onBeginningOfSpeech();

        void onRmsChanged(float level);

        void onPartialResult(String text);

        void onEndOfSpeech();

        void onResult(String text, long durationMs);

        void onError(String message);

        void onCanceled();
    }

    private final Context context;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private SpeechRecognizer recognizer;
    private AudioManager audioManager;
    private boolean active;
    private boolean canceled;
    private boolean usingSco;
    private boolean preferOffline;
    private boolean forceNoSco;
    private long silenceMsForRequest;
    private long startedAt;

    public SpeechInput(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.prefs = this.context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
    }

    public boolean isActive() {
        return active;
    }

    public void start() {
        mainHandler.post(() -> {
            forceNoSco = false;
            startInternal(false, 0);
        });
    }

    public void start(boolean offline) {
        mainHandler.post(() -> {
            forceNoSco = false;
            startInternal(offline, 0);
        });
    }

    /**
     * One long recognition session for continuous dialogue. The recognizer
     * does not restart on silence; the caller turns continuous mode off when
     * this session reports a timeout.
     */
    public void startContinuous(long silenceMs) {
        mainHandler.post(() -> {
            forceNoSco = false;
            startInternal(false, silenceMs);
        });
    }

    /**
     * Listens while TTS is playing without switching the output to SCO.
     * Used for barge-in when a headset is already the media route.
     */
    public void startForBargeIn(long silenceMs) {
        mainHandler.post(() -> {
            forceNoSco = true;
            startInternal(false, silenceMs);
        });
    }

    private void startInternal(boolean offline, long silenceMs) {
        silenceMsForRequest = silenceMs;
        cancelInternal(false);
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            listener.onError("На телефоне нет сервиса распознавания речи");
            return;
        }
        preferOffline = offline || prefs.getBoolean("speechOffline", false);
        canceled = false;
        active = true;
        startedAt = System.currentTimeMillis();
        prepareAudioRoute();
        mainHandler.postDelayed(this::startRecognizer, usingSco ? 350L : 0L);
    }

    private void prepareAudioRoute() {
        usingSco = false;
        try {
            audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null || forceNoSco) return;
            boolean bluetoothSco = false;
            for (AudioDeviceInfo device : audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                if (device.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    bluetoothSco = true;
                    break;
                }
            }
            if (!bluetoothSco) return;
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            audioManager.startBluetoothSco();
            audioManager.setBluetoothScoOn(true);
            usingSco = true;
        } catch (Exception ignored) {
            usingSco = false;
        }
    }

    private void startRecognizer() {
        if (!active || canceled) return;
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer.setRecognitionListener(this);
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU");
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName());
            if (preferOffline) {
                intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            }
            if (silenceMsForRequest > 0) {
                intent.putExtra(
                        RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                        silenceMsForRequest);
                intent.putExtra(
                        RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                        silenceMsForRequest);
            }
            recognizer.startListening(intent);
        } catch (Exception e) {
            active = false;
            cleanup();
            listener.onError(e.getMessage() == null
                    ? "Не удалось запустить распознавание"
                    : e.getMessage());
        }
    }

    /**
     * Finishes the utterance and waits for the final result.
     */
    public void stop() {
        mainHandler.post(() -> {
            if (!active || recognizer == null) return;
            try {
                recognizer.stopListening();
            } catch (Exception ignored) {
                // already finished
            }
        });
    }

    /**
     * Cancels the current utterance without producing a result.
     */
    public void cancel() {
        mainHandler.post(() -> cancelInternal(true));
    }

    private void cancelInternal(boolean notify) {
        boolean wasActive = active;
        active = false;
        canceled = true;
        if (recognizer != null) {
            try {
                recognizer.cancel();
            } catch (Exception ignored) {
                // already gone
            }
            try {
                recognizer.destroy();
            } catch (Exception ignored) {
                // already destroyed
            }
            recognizer = null;
        }
        cleanup();
        if (notify && wasActive) listener.onCanceled();
    }

    public void destroy() {
        mainHandler.post(() -> cancelInternal(false));
    }

    @Override
    public void onReadyForSpeech(Bundle params) {
        if (active && !canceled) listener.onReady();
    }

    @Override
    public void onBeginningOfSpeech() {
        if (active && !canceled) listener.onBeginningOfSpeech();
    }

    @Override
    public void onRmsChanged(float rmsdB) {
        if (!active || canceled) return;
        float level = (rmsdB + 2f) / 12f;
        listener.onRmsChanged(Math.max(0f, Math.min(1f, level)));
    }

    @Override
    public void onBufferReceived(byte[] buffer) {
        // not used
    }

    @Override
    public void onEndOfSpeech() {
        if (active && !canceled) listener.onEndOfSpeech();
    }

    @Override
    public void onError(int error) {
        if (!active || canceled) return;
        active = false;
        cleanup();
        listener.onError(errorMessage(error));
    }

    @Override
    public void onResults(Bundle results) {
        if (!active || canceled) return;
        active = false;
        long duration = System.currentTimeMillis() - startedAt;
        String text = firstResult(results);
        cleanup();
        if (text.isEmpty()) {
            listener.onError("Речь не распознана");
        } else {
            listener.onResult(text, duration);
        }
    }

    @Override
    public void onPartialResults(Bundle partialResults) {
        if (!active || canceled) return;
        String text = firstResult(partialResults);
        if (!text.isEmpty()) listener.onPartialResult(text);
    }

    @Override
    public void onEvent(int eventType, Bundle params) {
        // not used
    }

    private String firstResult(Bundle bundle) {
        if (bundle == null) return "";
        ArrayList<String> matches = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (matches == null || matches.isEmpty()) return "";
        String value = matches.get(0);
        return value == null ? "" : value.trim();
    }

    private void cleanup() {
        if (recognizer != null) {
            try {
                recognizer.destroy();
            } catch (Exception ignored) {
                // already destroyed
            }
            recognizer = null;
        }
        if (usingSco) {
            try {
                if (audioManager != null) {
                    audioManager.stopBluetoothSco();
                    audioManager.setBluetoothScoOn(false);
                    audioManager.setMode(AudioManager.MODE_NORMAL);
                }
            } catch (Exception ignored) {
                // route already gone
            }
        }
        usingSco = false;
    }

    private String errorMessage(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_AUDIO:
                return "Ошибка аудио: микрофон занят";
            case SpeechRecognizer.ERROR_CLIENT:
                return "Распознавание отменено";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "Нет разрешения на микрофон";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "Нет связи с сервисом распознавания речи";
            case SpeechRecognizer.ERROR_NO_MATCH:
                return "Речь не распознана";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "Распознавание уже занято";
            case SpeechRecognizer.ERROR_SERVER:
                return "Сервис распознавания речи недоступен";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "Вы не сказали ни слова";
            default:
                return String.format(Locale.getDefault(), "Ошибка распознавания (%d)", error);
        }
    }
}
