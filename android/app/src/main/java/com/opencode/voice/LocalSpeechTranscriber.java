package com.opencode.voice;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Best-effort file transcription through the system SpeechRecognizer using
 * RecognizerIntent.EXTRA_AUDIO_SOURCE (Android 13+). This honors the
 * "Android/local" voice setting; whether the installed recognizer actually
 * supports injected audio depends on the device implementation.
 */
public final class LocalSpeechTranscriber {
    private static final int CHUNK_SECONDS = 20;
    private static final int SAMPLE_RATE = 16_000;

    private LocalSpeechTranscriber() {
    }

    public static String transcribe(Context context, File pcm16kMono,
                                    String language, boolean preferOffline) throws Exception {
        if (Build.VERSION.SDK_INT < 33) {
            throw new Exception("файловая расшифровка через системный STT требует Android 13+");
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            throw new Exception("на телефоне нет сервиса распознавания речи");
        }
        int chunkBytes = SAMPLE_RATE * 2 * CHUNK_SECONDS;
        StringBuilder result = new StringBuilder();
        String lastError = "";
        byte[] buffer = new byte[chunkBytes];
        try (FileInputStream in = new FileInputStream(pcm16kMono)) {
            int read;
            int chunk = 0;
            while ((read = in.read(buffer)) > 0) {
                File file = File.createTempFile("stt_" + chunk + "_", ".pcm",
                        context.getCacheDir());
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(buffer, 0, read);
                }
                try {
                    String text = transcribeChunk(context, file, language, preferOffline);
                    if (!text.isEmpty()) {
                        if (result.length() > 0) result.append(' ');
                        result.append(text);
                    }
                } catch (Exception e) {
                    lastError = e.getMessage() == null ? e.toString() : e.getMessage();
                } finally {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
                chunk++;
            }
        }
        if (result.length() == 0) {
            throw new Exception(lastError.isEmpty()
                    ? "системное распознавание не вернуло текст"
                    : lastError);
        }
        return result.toString().trim();
    }

    private static String transcribeChunk(Context context, File pcmFile,
                                          String language, boolean preferOffline)
            throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<String> text = new AtomicReference<>("");
        final AtomicReference<String> error = new AtomicReference<>("");
        final SpeechRecognizer[] recognizer = new SpeechRecognizer[1];
        final ParcelFileDescriptor[] descriptor = new ParcelFileDescriptor[1];
        final ParcelFileDescriptor[] writeSide = new ParcelFileDescriptor[1];
        final Thread[] writer = new Thread[1];
        Handler handler = new Handler(Looper.getMainLooper());
        handler.post(() -> {
            try {
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                descriptor[0] = pipe[0];
                writeSide[0] = pipe[1];
                recognizer[0] = SpeechRecognizer.createSpeechRecognizer(context);
                recognizer[0].setRecognitionListener(new RecognitionListener() {
                    @Override
                    public void onReadyForSpeech(Bundle params) {
                    }

                    @Override
                    public void onBeginningOfSpeech() {
                    }

                    @Override
                    public void onRmsChanged(float rmsdB) {
                    }

                    @Override
                    public void onBufferReceived(byte[] buffer) {
                    }

                    @Override
                    public void onEndOfSpeech() {
                    }

                    @Override
                    public void onError(int errorCode) {
                        Log.w("VoiceAssistant", "Local STT onError=" + errorCode);
                        error.set("системное распознавание: ошибка " + errorCode);
                        latch.countDown();
                    }

                    @Override
                    public void onResults(Bundle results) {
                        ArrayList<String> matches = results == null ? null
                                : results.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION);
                        Log.d("VoiceAssistant", "Local STT onResults keys="
                                + (results == null ? "null" : results.keySet())
                                + " matches=" + matches);
                        if (matches != null && !matches.isEmpty()) {
                            String value = matches.get(0);
                            text.set(value == null ? "" : value.trim());
                        }
                        latch.countDown();
                    }

                    @Override
                    public void onSegmentResults(Bundle segmentResults) {
                        ArrayList<String> matches = segmentResults == null ? null
                                : segmentResults.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION);
                        Log.d("VoiceAssistant", "Local STT segment keys="
                                + (segmentResults == null ? "null" : segmentResults.keySet())
                                + " matches=" + matches);
                        if (matches != null && !matches.isEmpty()) {
                            String value = matches.get(0);
                            if (value != null && !value.trim().isEmpty()) {
                                String old = text.get();
                                text.set(old == null || old.isEmpty()
                                        ? value.trim() : old + " " + value.trim());
                            }
                        }
                    }

                    @Override
                    public void onEndOfSegmentedSession() {
                        Log.d("VoiceAssistant", "Local STT segmented session ended");
                        latch.countDown();
                    }

                    @Override
                    public void onPartialResults(Bundle partialResults) {
                        ArrayList<String> matches = partialResults == null ? null
                                : partialResults.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) {
                            String value = matches.get(0);
                            if (value != null && !value.trim().isEmpty()) {
                                text.set(value.trim());
                            }
                        }
                    }

                    @Override
                    public void onEvent(int eventType, Bundle params) {
                    }
                });
                Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,
                        language == null || language.isEmpty() ? "ru-RU" : language);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,
                        language == null || language.isEmpty() ? "ru-RU" : language);
                intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline);
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, descriptor[0]);
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                        android.media.AudioFormat.ENCODING_PCM_16BIT);
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE,
                        SAMPLE_RATE);
                intent.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                        RecognizerIntent.EXTRA_AUDIO_SOURCE);
                Log.d("VoiceAssistant", "Local STT start, bytes=" + pcmFile.length()
                        + ", offline=" + preferOffline);
                recognizer[0].startListening(intent);
                writer[0] = new Thread(() -> {
                    try (FileInputStream in = new FileInputStream(pcmFile);
                         FileOutputStream out = new FileOutputStream(
                                 writeSide[0].getFileDescriptor())) {
                        byte[] buffer = new byte[3200]; // 100 ms of 16 kHz mono PCM
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            out.write(buffer, 0, read);
                            out.flush();
                            try {
                                Thread.sleep(100);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                    } catch (Exception e) {
                        Log.w("VoiceAssistant", "Local STT writer stopped", e);
                    } finally {
                        try {
                            writeSide[0].close();
                        } catch (Exception ignored) {
                            // already closed
                        }
                    }
                }, "local-stt-writer");
                writer[0].start();
            } catch (Exception e) {
                error.set(e.getMessage() == null ? e.toString() : e.getMessage());
                latch.countDown();
            }
        });

        boolean done = false;
        try {
            done = latch.await(45, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        handler.post(() -> {
            if (recognizer[0] != null) {
                try {
                    recognizer[0].cancel();
                } catch (Exception ignored) {
                    // already finished
                }
                try {
                    recognizer[0].destroy();
                } catch (Exception ignored) {
                    // already destroyed
                }
            }
            if (descriptor[0] != null) {
                try {
                    descriptor[0].close();
                } catch (Exception ignored) {
                    // already closed
                }
            }
        });
        if (writer[0] != null) {
            try {
                writer[0].join(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (!done) throw new Exception("таймаут системного распознавания");
        if (!error.get().isEmpty()) throw new Exception(error.get());
        String value = text.get();        if (value == null || value.isEmpty()) {
            throw new Exception("системное распознавание не вернуло текст");
        }
        return value;
    }
}
