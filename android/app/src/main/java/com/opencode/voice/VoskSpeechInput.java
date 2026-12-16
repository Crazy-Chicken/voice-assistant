package com.opencode.voice;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.content.ContextCompat;

import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.ByteArrayOutputStream;

/**
 * Offline microphone recognition using the bundled Vosk model. It streams
 * 16 kHz mono PCM into Vosk on a worker thread, emits partial text and RMS
 * levels, and finishes an utterance after the configured silence window.
 */
public final class VoskSpeechInput implements SpeechInput {
    private static final String TAG = "VoiceAssistant";
    private static final int CHUNK_BYTES = 1_600;
    private static final int MAX_RECORD_MS = 45_000;
    private static final int MAX_VOICE_NOTE_MS = 60_000;

    private final Context context;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile int generation;
    private volatile boolean active;
    private volatile boolean canceled;
    private volatile boolean stopRequested;
    private volatile long silenceMs = 8_000L;
    private volatile long startedAt;
    private volatile AudioRecord recorder;
    private AudioManager audioManager;
    private boolean usingSco;
    private int routeGeneration = -1;

    public VoskSpeechInput(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    @Override
    public boolean isActive() {
        return active;
    }

    @Override
    public void start() {
        startInternal(false, SpeechInput.pauseMs(context), false);
    }

    @Override
    public void start(boolean offline) {
        startInternal(false, SpeechInput.pauseMs(context), false);
    }

    @Override
    public void startContinuous(long silenceMs) {
        startInternal(false, silenceMs, false);
    }

    @Override
    public void startForBargeIn(long silenceMs) {
        startInternal(true, silenceMs, false);
    }

    @Override
    public void startVoiceNote() {
        startInternal(false, MAX_VOICE_NOTE_MS, true);
    }

    private void startInternal(boolean bargeIn, long requestedSilenceMs,
                               boolean voiceNote) {
        mainHandler.post(() -> {
            silenceMs = Math.max(1_000L, Math.min(30_000L,
                    requestedSilenceMs > 0 ? requestedSilenceMs : 8_000L));
            cancelInternal(false);
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                listener.onError("Нет разрешения на микрофон");
                return;
            }
            canceled = false;
            stopRequested = false;
            active = true;
            startedAt = System.currentTimeMillis();
            final int requestGeneration = ++generation;
            Thread worker = new Thread(
                    () -> recordAndRecognize(requestGeneration, bargeIn, voiceNote),
                    "vosk-stt");
            worker.setDaemon(true);
            worker.start();
        });
    }

    private void recordAndRecognize(int requestGeneration, boolean bargeIn,
                                    boolean voiceNote) {
        Recognizer recognizer = null;
        AudioRecord createdRecord = null;
        boolean announcedStart = false;
        boolean announcedEnd = false;
        boolean speechStarted = false;
        String lastPartial = "";
        StringBuilder transcript = new StringBuilder();
        boolean useGigaAm = SpeechInput.useGigaAm(context);
        ByteArrayOutputStream recordedPcm = useGigaAm ? new ByteArrayOutputStream() : null;
        long lastLevelAt = 0L;
        long effectiveSilence = silenceMs;
        boolean smartEndpoint = SpeechInput.smartEndpoint(context);
        SmartEndpointDetector endpointDetector = new SmartEndpointDetector(startedAt, !voiceNote);
        long maxRecord = voiceNote
                ? MAX_VOICE_NOTE_MS
                : Math.max(MAX_RECORD_MS, effectiveSilence + 15_000L);
        double peakRms = 0.0;
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            fail(requestGeneration, "Нет разрешения на микрофон");
            return;
        }
        try {
            mainHandler.post(() -> {
                if (isCurrent(requestGeneration)) {
                    listener.onLoading("Загружаю локальную модель Vosk...");
                }
            });
            Model model = LocalAsr.getModel(context);
            if (!isCurrent(requestGeneration)) return;
            prepareAudioRoute(bargeIn, requestGeneration);
            if (usingSco) sleepQuietly(350L);
            if (!isCurrent(requestGeneration)) return;

            int minBuffer;
            try {
                minBuffer = AudioRecord.getMinBufferSize(LocalAsr.SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            } catch (Exception ignored) {
                minBuffer = 4_096;
            }
            if (minBuffer <= 0) minBuffer = 4_096;
            AudioRecord record = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    LocalAsr.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuffer, 8_192));
            createdRecord = record;
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new Exception("микрофон недоступен");
            }
            if (!attachRecorder(record, requestGeneration)) return;
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new Exception("не удалось начать запись");
            }
            recognizer = new Recognizer(model, LocalAsr.SAMPLE_RATE);
            recognizer.setWords(false);
            mainHandler.post(() -> {
                if (isCurrent(requestGeneration)) listener.onReady();
            });

            byte[] buffer = new byte[CHUNK_BYTES];
            while (!canceled && !stopRequested && isCurrent(requestGeneration)) {
                int read = record.read(buffer, 0, buffer.length);
                if (read < 0) throw new Exception("ошибка чтения микрофона");
                if (read == 0) continue;
                if (recordedPcm != null) recordedPcm.write(buffer, 0, read);
                long now = System.currentTimeMillis();
                double rms = rms(buffer, read);
                if (rms > peakRms) peakRms = rms;
                endpointDetector.onFrame(now, rms);
                float level = AudioLevelMeter.fromRms(rms, endpointDetector.getNoiseFloor());
                if (now - lastLevelAt >= 50L) {
                    lastLevelAt = now;
                    final float value = level;
                    mainHandler.post(() -> {
                        if (isCurrent(requestGeneration)) listener.onRmsChanged(value);
                    });
                }
                boolean endpoint = recognizer.acceptWaveForm(buffer, read);
                if (endpoint) {
                    String result = LocalAsr.textOf(recognizer.getResult(), "text");
                    if (!result.isEmpty()) {
                        LocalAsr.appendText(transcript, result);
                        endpointDetector.onText(now, transcript.toString(), true);
                    }
                    lastPartial = "";
                } else {
                    String partial = LocalAsr.textOf(
                            recognizer.getPartialResult(), "partial");
                    if (!partial.isEmpty() && !partial.equals(lastPartial)) {
                        lastPartial = partial;
                        String combined = transcript.length() == 0
                                ? partial : transcript + " " + partial;
                        endpointDetector.onText(now, combined, false);
                        final String partialText = partial;
                        mainHandler.post(() -> {
                            if (isCurrent(requestGeneration)) {
                                listener.onPartialResult(partialText);
                            }
                        });
                    }
                }
                if (endpointDetector.isSpeechStarted() && !speechStarted) {
                    speechStarted = true;
                    if (!announcedStart) {
                        announcedStart = true;
                        mainHandler.post(() -> {
                            if (isCurrent(requestGeneration)) {
                                listener.onBeginningOfSpeech();
                            }
                        });
                    }
                }
                if (!voiceNote
                        && endpointDetector.shouldFinish(now, smartEndpoint, effectiveSilence)) {
                    break;
                }
                if (now - startedAt >= maxRecord) break;
            }
            if (!isCurrent(requestGeneration) || canceled) return;
            LocalAsr.appendText(transcript,
                    LocalAsr.textOf(recognizer.getFinalResult(), "text"));
            String result = transcript.toString().trim();
            long duration = System.currentTimeMillis() - startedAt;
            boolean hasSpeech = speechStarted || transcript.length() > 0
                    || (voiceNote && peakRms >= 380.0);
            if (hasSpeech && !announcedEnd) {
                announcedEnd = true;
                mainHandler.post(() -> {
                    if (isCurrent(requestGeneration)) listener.onEndOfSpeech();
                });
            }
            if (useGigaAm && hasSpeech && recordedPcm != null
                    && recordedPcm.size() >= 3200) {
                try {
                    String accurate = GigaAsr.transcribePcm(context,
                            recordedPcm.toByteArray(), LocalAsr.SAMPLE_RATE);
                    if (!isCurrent(requestGeneration) || canceled) return;
                    if (accurate != null && !accurate.trim().isEmpty()) {
                        result = accurate.trim();
                    }
                } catch (Throwable error) {
                    Log.w(TAG, "GigaAM live transcription failed, keeping Vosk: "
                            + LocalAsr.errorText(error));
                }
            }
            if (result.isEmpty()) {
                fail(requestGeneration, "Речь не распознана");
                return;
            }
            final String finalResult = result;
            active = false;
            mainHandler.post(() -> {
                if (requestGeneration == generation && !canceled) {
                    listener.onResult(finalResult, duration);
                }
            });
        } catch (Throwable error) {
            Log.w(TAG, "Local Vosk STT failed: " + LocalAsr.errorText(error));
            if (isCurrent(requestGeneration)) {
                fail(requestGeneration, "Локальное распознавание: "
                        + LocalAsr.errorText(error));
            }
        } finally {
            if (recognizer != null) {
                try {
                    recognizer.close();
                } catch (Exception ignored) {
                    // native recognizer already gone
                }
            }
            releaseRecord(createdRecord);
            synchronized (this) {
                if (recorder == createdRecord) recorder = null;
            }
            cleanupRoute(requestGeneration);
        }
    }

    private synchronized boolean attachRecorder(AudioRecord record,
                                                int requestGeneration) {
        if (!isCurrent(requestGeneration)) return false;
        recorder = record;
        return true;
    }

    private boolean isCurrent(int requestGeneration) {
        return active && !canceled && generation == requestGeneration;
    }

    private void fail(int requestGeneration, String message) {
        if (generation != requestGeneration) return;
        active = false;
        mainHandler.post(() -> {
            if (generation == requestGeneration && !canceled) {
                listener.onError(message);
            }
        });
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void stop() {
        mainHandler.post(() -> stopRequested = true);
    }

    @Override
    public void cancel() {
        mainHandler.post(() -> cancelInternal(true));
    }

    @Override
    public void destroy() {
        mainHandler.post(() -> cancelInternal(false));
    }

    private void cancelInternal(boolean notify) {
        boolean wasActive = active;
        active = false;
        canceled = true;
        stopRequested = true;
        generation++;
        releaseRecorder();
        cleanupRoute(-1);
        if (notify && wasActive) listener.onCanceled();
    }

    private synchronized void releaseRecorder() {
        AudioRecord current = recorder;
        recorder = null;
        releaseRecord(current);
    }

    private static void releaseRecord(AudioRecord record) {
        if (record == null) return;
        try {
            if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop();
            }
        } catch (Exception ignored) {
            // not recording
        }
        try {
            record.release();
        } catch (Exception ignored) {
            // already released
        }
    }

    private synchronized void prepareAudioRoute(boolean bargeIn, int requestGeneration) {
        usingSco = false;
        routeGeneration = requestGeneration;
        try {
            audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null || bargeIn) {
                routeGeneration = -1;
                return;
            }
            boolean bluetoothSco = false;
            for (AudioDeviceInfo device : audioManager.getDevices(
                    AudioManager.GET_DEVICES_INPUTS)) {
                if (device.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    bluetoothSco = true;
                    break;
                }
            }
            if (!bluetoothSco) {
                routeGeneration = -1;
                return;
            }
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            audioManager.startBluetoothSco();
            audioManager.setBluetoothScoOn(true);
            usingSco = true;
        } catch (Exception ignored) {
            usingSco = false;
            routeGeneration = -1;
        }
    }

    private synchronized void cleanupRoute(int expectedGeneration) {
        if (expectedGeneration >= 0 && routeGeneration != expectedGeneration) return;
        boolean hadRoute = usingSco;
        usingSco = false;
        routeGeneration = -1;
        if (!hadRoute) return;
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

    private static double rms(byte[] buffer, int length) {
        if (length < 2) return 0;
        long sum = 0;
        int samples = length / 2;
        for (int i = 0; i + 1 < length; i += 2) {
            int value = (short) ((buffer[i] & 0xFF) | (buffer[i + 1] << 8));
            sum += (long) value * value;
        }
        return Math.sqrt((double) sum / Math.max(1, samples));
    }
}
