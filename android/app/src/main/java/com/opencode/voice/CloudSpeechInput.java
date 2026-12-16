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

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Records one utterance and sends it to an OpenAI-compatible
 * /audio/transcriptions endpoint. Used only when the active provider exposes
 * configured speech recognition; otherwise the local VoskSpeechInput is used.
 */
public class CloudSpeechInput implements SpeechInput {
    private static final String TAG = "VoiceAssistant";
    private static final int SAMPLE_RATE = 16_000;
    private static final int SILENCE_MS = 2_000;
    private static final int MAX_RECORD_MS = 45_000;
    private static final int MAX_VOICE_NOTE_MS = 60_000;

    private final Context context;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService uploader;

    private volatile boolean active;
    private volatile boolean canceled;
    private volatile boolean stopRequested;
    private volatile long silenceMs = SILENCE_MS;
    private volatile AudioRecord recorder;
    private AudioManager audioManager;
    private volatile boolean usingSco;
    private long startedAt;
    private volatile int generation;

    public CloudSpeechInput(Context context, Listener listener) {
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
                    requestedSilenceMs > 0 ? requestedSilenceMs : SILENCE_MS));
            cancelInternal(false);
            final ProviderStore.Provider provider = new ProviderStore(context).active();
            if (!provider.cloudSttReady()) {
                listener.onError("Провайдерское распознавание не настроено");
                return;
            }
            canceled = false;
            stopRequested = false;
            active = true;
            startedAt = System.currentTimeMillis();
            final int requestGeneration = ++generation;
            prepareAudioRoute(bargeIn);
            Thread worker = new Thread(
                    () -> recordAndTranscribe(provider, requestGeneration, voiceNote),
                    "cloud-stt");
            worker.setDaemon(true);
            worker.start();
        });
    }

    private void recordAndTranscribe(ProviderStore.Provider provider, int requestGeneration,
                                     boolean voiceNote) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            fail(requestGeneration, "Нет разрешения на микрофон");
            return;
        }
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        boolean speechStarted = false;
        double peakRms = 0.0;
        long lastLevelAt = 0;
        SmartEndpointDetector endpointDetector =
                new SmartEndpointDetector(startedAt, !voiceNote);
        boolean smartEndpoint = SpeechInput.smartEndpoint(context);
        long maxRecord = voiceNote
                ? MAX_VOICE_NOTE_MS
                : Math.max(MAX_RECORD_MS, silenceMs + 15_000L);
        int minBuffer;
        try {
            minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuffer <= 0) minBuffer = 4096;
            recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuffer, 4096));
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IllegalStateException("микрофон недоступен");
            }
            recorder.startRecording();
        } catch (Exception e) {
            fail(requestGeneration, "Не удалось начать запись: " + e.getMessage());
            return;
        }

        mainHandler.post(() -> {
            if (requestGeneration == generation && !canceled) listener.onReady();
        });
        byte[] buffer = new byte[1600];
        while (!canceled && !stopRequested) {
            int read;
            try {
                read = recorder.read(buffer, 0, buffer.length);
            } catch (Exception e) {
                break;
            }
            if (read < 0) break;
            if (read == 0) continue;
            pcm.write(buffer, 0, read);
            long now = System.currentTimeMillis();
            double rms = rms(buffer, read);
            if (rms > peakRms) peakRms = rms;
            endpointDetector.onFrame(now, rms);
            float level = AudioLevelMeter.fromRms(rms, endpointDetector.getNoiseFloor());
            if (now - lastLevelAt >= 50) {
                lastLevelAt = now;
                mainHandler.post(() -> {
                    if (requestGeneration == generation && !canceled) {
                        listener.onRmsChanged(level);
                    }
                });
            }
            if (endpointDetector.isSpeechStarted() && !speechStarted) {
                speechStarted = true;
                mainHandler.post(() -> {
                    if (requestGeneration == generation && !canceled) {
                        listener.onBeginningOfSpeech();
                    }
                });
            }
            if (!voiceNote && endpointDetector.shouldFinish(now, smartEndpoint, silenceMs)) {
                break;
            }
            if (now - startedAt >= maxRecord) break;
        }

        releaseRecorder();
        cleanupRoute();
        long duration = System.currentTimeMillis() - startedAt;

        if (canceled || requestGeneration != generation) return;
        active = false;
        boolean hasSpeech = speechStarted || (voiceNote && peakRms >= 380.0);
        if (!hasSpeech || pcm.size() < 3200) {
            mainHandler.post(() -> {
                if (requestGeneration == generation) listener.onError("Речь не распознана");
            });
            shutdownUploader(null);
            return;
        }
        mainHandler.post(() -> {
            if (requestGeneration == generation) listener.onEndOfSpeech();
        });

        byte[] wav = wav(pcm.toByteArray());
        final ExecutorService service = ensureUploader();
        try {
            service.execute(() -> {
                try {
                    JSONObject json = ProviderClient.transcribe(provider, wav, "ru");
                    String text = json.optString("text", "").trim();
                    if (text.isEmpty()) {
                        text = json.optString("transcription", "").trim();
                    }
                    final String result = text;
                    mainHandler.post(() -> {
                        if (requestGeneration != generation) return;
                        if (result.isEmpty()) {
                            listener.onError("Речь не распознана");
                        } else {
                            listener.onResult(result, duration);
                        }
                    });
                } catch (Exception e) {
                    String message = ProviderClient.friendlyError(e, provider.name);
                    Log.w(TAG, "Cloud STT failed: " + message);
                    mainHandler.post(() -> {
                        if (requestGeneration == generation) listener.onError(message);
                    });
                } finally {
                    shutdownUploader(service);
                }
            });
        } catch (RejectedExecutionException e) {
            shutdownUploader(service);
            if (!canceled && requestGeneration == generation) {
                mainHandler.post(() -> listener.onError("Распознавание отменено"));
            }
        }
    }

    private synchronized ExecutorService ensureUploader() {
        if (uploader == null) {
            uploader = Executors.newSingleThreadExecutor();
        }
        return uploader;
    }

    private synchronized void shutdownUploader(ExecutorService service) {
        if (service == null) {
            service = uploader;
            uploader = null;
        } else if (uploader == service) {
            uploader = null;
        }
        if (service != null) service.shutdownNow();
    }

    private void fail(int requestGeneration, String message) {
        releaseRecorder();
        cleanupRoute();
        active = false;
        mainHandler.post(() -> {
            if (requestGeneration == generation) listener.onError(message);
        });
        shutdownUploader(null);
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
        cleanupRoute();
        shutdownUploader(null);
        if (notify && wasActive) listener.onCanceled();
    }

    private void releaseRecorder() {
        AudioRecord current = recorder;
        recorder = null;
        if (current == null) return;
        try {
            current.stop();
        } catch (Exception ignored) {
            // not recording
        }
        try {
            current.release();
        } catch (Exception ignored) {
            // already released
        }
    }

    private void prepareAudioRoute(boolean bargeIn) {
        usingSco = false;
        try {
            audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null || bargeIn) return;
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

    private void cleanupRoute() {
        if (!usingSco) return;
        usingSco = false;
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

    private static byte[] wav(byte[] pcm) {
        int dataSize = pcm.length;
        int byteRate = SAMPLE_RATE * 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + dataSize);
        try {
            out.write("RIFF".getBytes(StandardCharsets.US_ASCII));
            writeInt(out, 36 + dataSize);
            out.write("WAVE".getBytes(StandardCharsets.US_ASCII));
            out.write("fmt ".getBytes(StandardCharsets.US_ASCII));
            writeInt(out, 16);
            writeShort(out, 1);
            writeShort(out, 1);
            writeInt(out, SAMPLE_RATE);
            writeInt(out, byteRate);
            writeShort(out, 2);
            writeShort(out, 16);
            out.write("data".getBytes(StandardCharsets.US_ASCII));
            writeInt(out, dataSize);
            out.write(pcm);
        } catch (Exception ignored) {
            // ByteArrayOutputStream does not throw
        }
        return out.toByteArray();
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >> 8) & 0xFF);
        out.write((value >> 16) & 0xFF);
        out.write((value >> 24) & 0xFF);
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >> 8) & 0xFF);
    }
}
