package com.opencode.voice;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * High-accuracy offline Russian ASR: GigaAM v3 CTC (int8, with punctuation)
 * running through sherpa-onnx. Used as the final recognizer for live Vosk
 * recordings and for file/video transcription; Vosk remains the fast live
 * partial/endpoint engine and the fallback.
 */
public final class GigaAsr {
    private static final String TAG = "VoiceAssistant";
    public static final int SAMPLE_RATE = 16_000;
    private static final String ASSET_DIR = "asr/gigaam";
    private static final String EXTRACT_DIR = "asr/gigaam";
    private static final String[] MODEL_PARTS = {
            "model.int8.onnx.part0", "model.int8.onnx.part1", "model.int8.onnx.part2"
    };
    private static final long EXPECTED_MODEL_SIZE = 224_893_661L;
    private static final int MAX_CHUNK_SAMPLES = SAMPLE_RATE * 28;

    private static final Object LOCK = new Object();
    private static final Object WARMUP_LOCK = new Object();
    private static boolean warmupStarted;
    private static OfflineRecognizer recognizer;
    private static File modelsDir;

    private GigaAsr() {
    }

    public static void warmUp(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        if (!SpeechInput.useGigaAm(app)) return;
        synchronized (WARMUP_LOCK) {
            if (warmupStarted || recognizer != null) return;
            warmupStarted = true;
        }
        Thread thread = new Thread(() -> {
            try {
                synchronized (LOCK) {
                    ensureLoaded(app);
                }
            } catch (Throwable error) {
                Log.w(TAG, "GigaAM warm-up failed: " + errorText(error));
                synchronized (WARMUP_LOCK) {
                    warmupStarted = false;
                }
            }
        }, "gigaam-warmup");
        thread.setDaemon(true);
        thread.start();
    }

    public static void release() {
        synchronized (LOCK) {
            if (recognizer != null) {
                try {
                    recognizer.release();
                } catch (Exception ignored) {
                    // already released
                }
                recognizer = null;
            }
            synchronized (WARMUP_LOCK) {
                warmupStarted = false;
            }
        }
    }

    /**
     * Frees the loaded GigaAM model and deletes its extracted copy, e.g. when
     * the user switches to the lightweight Vosk-only decoder on a weak phone.
     */
    public static void disable(Context context) {
        release();
        if (context == null) return;
        final Context app = context.getApplicationContext();
        Thread thread = new Thread(() -> {
            synchronized (LOCK) {
                // The user may already have switched back to GigaAM.
                if (SpeechInput.useGigaAm(app)) return;
                File extracted = new File(new File(app.getFilesDir(), "asr"), "gigaam");
                deleteTree(extracted);
            }
        }, "gigaam-cleanup");
        thread.setDaemon(true);
        thread.start();
    }

    public static boolean isLoaded() {
        return recognizer != null;
    }

    public static String transcribePcm(Context context, byte[] pcm16le, int sampleRate)
            throws Exception {
        if (pcm16le == null || pcm16le.length < 640) return "";
        float[] samples = pcm16ToFloat(pcm16le);
        if (sampleRate != SAMPLE_RATE) samples = resample(samples, sampleRate, SAMPLE_RATE);
        return transcribeSamples(context, samples);
    }

    public static String transcribePcmFile(Context context, File pcmFile) throws Exception {
        if (pcmFile == null || !pcmFile.isFile()) throw new Exception("аудиофайл не найден");
        if (pcmFile.length() < 640) return "";
        if (pcmFile.length() > 64L * 1024 * 1024) {
            throw new Exception("аудиофайл слишком большой для GigaAM");
        }
        byte[] bytes = new byte[(int) pcmFile.length()];
        try (InputStream in = new FileInputStream(pcmFile)) {
            int off = 0;
            while (off < bytes.length) {
                int read = in.read(bytes, off, bytes.length - off);
                if (read < 0) break;
                off += read;
            }
        }
        return transcribePcm(context, bytes, SAMPLE_RATE);
    }

    public static String transcribeSamples(Context context, float[] samples) throws Exception {
        if (context == null) throw new Exception("нет контекста");
        if (samples == null || samples.length < 320) return "";
        final Context app = context.getApplicationContext();
        synchronized (LOCK) {
            OfflineRecognizer rec = ensureLoaded(app);
            List<int[]> segments = splitSegments(samples);
            StringBuilder out = new StringBuilder();
            for (int[] range : segments) {
                int start = range[0];
                int end = range[1];
                float[] piece = new float[end - start];
                System.arraycopy(samples, start, piece, 0, piece.length);
                OfflineStream stream = rec.createStream();
                OfflineRecognizerResult result;
                try {
                    stream.acceptWaveform(piece, SAMPLE_RATE);
                    rec.decode(stream);
                    result = rec.getResult(stream);
                } finally {
                    try {
                        stream.release();
                    } catch (Exception ignored) {
                        // already released
                    }
                }
                String text = result == null || result.getText() == null
                        ? "" : result.getText().trim();
                if (!text.isEmpty()) {
                    if (out.length() > 0) out.append(' ');
                    out.append(text);
                }
            }
            return out.toString().trim();
        }
    }

    private static List<int[]> splitSegments(float[] samples) {
        List<int[]> ranges = new ArrayList<>();
        int pos = 0;
        int total = samples.length;
        while (pos < total) {
            int end = Math.min(total, pos + MAX_CHUNK_SAMPLES);
            if (end < total) {
                // Prefer a quiet boundary in the last 3 seconds of the window.
                int searchFrom = Math.max(pos + SAMPLE_RATE * 5, end - SAMPLE_RATE * 3);
                int best = end;
                double bestEnergy = Double.MAX_VALUE;
                int window = SAMPLE_RATE / 5;
                for (int candidate = searchFrom; candidate + window <= end;
                     candidate += SAMPLE_RATE / 10) {
                    double energy = 0.0;
                    for (int i = candidate; i < candidate + window; i += 4) {
                        float s = samples[i];
                        energy += s * s;
                    }
                    if (energy < bestEnergy) {
                        bestEnergy = energy;
                        best = candidate + window / 2;
                    }
                }
                end = best;
            }
            if (end <= pos) end = Math.min(total, pos + MAX_CHUNK_SAMPLES);
            ranges.add(new int[]{pos, end});
            pos = end;
        }
        return ranges;
    }

    private static float[] pcm16ToFloat(byte[] bytes) {
        int count = bytes.length / 2;
        float[] out = new float[count];
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            out[i] = buffer.getShort() / 32768f;
        }
        return out;
    }

    private static float[] resample(float[] input, int fromRate, int toRate) {
        if (fromRate == toRate) return input;
        int outLength = Math.max(1, (int) (input.length * (long) toRate / fromRate));
        float[] out = new float[outLength];
        double ratio = (double) fromRate / toRate;
        for (int i = 0; i < outLength; i++) {
            double src = i * ratio;
            int i0 = Math.min(input.length - 1, (int) src);
            int i1 = Math.min(input.length - 1, i0 + 1);
            float frac = (float) (src - i0);
            out[i] = input[i0] * (1f - frac) + input[i1] * frac;
        }
        return out;
    }

    private static OfflineRecognizer ensureLoaded(Context app) throws Exception {
        if (recognizer != null) return recognizer;
        try {
            File dir = ensureExtracted(app);
            modelsDir = dir;
            OfflineRecognizerConfig config = new OfflineRecognizerConfig();
            OfflineNemoEncDecCtcModelConfig nemo = new OfflineNemoEncDecCtcModelConfig();
            nemo.setModel(new File(dir, "model.int8.onnx").getAbsolutePath());
            config.getModelConfig().setNemo(nemo);
            config.getModelConfig().setTokens(new File(dir, "tokens.txt").getAbsolutePath());
            int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
            config.getModelConfig().setNumThreads(threads);
            config.getModelConfig().setProvider("cpu");
            OfflineRecognizer loaded = new OfflineRecognizer(null, config);
            recognizer = loaded;
            Log.i(TAG, "GigaAM ASR loaded");
            return loaded;
        } catch (Exception e) {
            throw new Exception("Не удалось загрузить GigaAM ASR: " + errorText(e));
        } catch (UnsatisfiedLinkError | NoClassDefFoundError e) {
            throw new Exception("Не удалось загрузить sherpa-onnx ASR: " + errorText(e));
        }
    }

    private static File ensureExtracted(Context app) throws IOException {
        AssetManager assets = app.getAssets();
        File root = new File(app.getFilesDir(), "asr");
        if (!root.exists() && !root.mkdirs()) {
            throw new IOException("не удалось создать папку ASR");
        }
        File target = new File(root, "gigaam");
        String expected = readAssetText(assets, ASSET_DIR + "/uuid").trim();
        if (expected.isEmpty()) expected = "1";
        if (isComplete(target, expected)) return target;

        File temp = new File(root, "gigaam.tmp." + System.nanoTime());
        deleteTree(temp);
        if (!temp.mkdirs()) throw new IOException("не удалось создать временную папку ASR");
        try {
            File outFile = new File(temp, "model.int8.onnx");
            try (OutputStream out = new FileOutputStream(outFile)) {
                byte[] buffer = new byte[64 * 1024];
                for (String part : MODEL_PARTS) {
                    try (InputStream in = assets.open(ASSET_DIR + "/" + part)) {
                        int read;
                        while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                    }
                }
            }
            copyAsset(assets, ASSET_DIR + "/tokens.txt", new File(temp, "tokens.txt"));
            copyAsset(assets, ASSET_DIR + "/uuid", new File(temp, "uuid"));
            if (!isComplete(temp, expected)) {
                throw new IOException("в APK отсутствуют или повреждены файлы GigaAM");
            }
            deleteTree(target);
            if (!temp.renameTo(target)) {
                throw new IOException("не удалось заменить папку GigaAM");
            }
            return target;
        } catch (IOException e) {
            deleteTree(temp);
            throw e;
        } catch (Exception e) {
            deleteTree(temp);
            throw new IOException(errorText(e));
        }
    }

    private static boolean isComplete(File dir, String expectedVersion) {
        if (dir == null || !dir.isDirectory()) return false;
        try {
            String version = readText(new File(dir, "uuid")).trim();
            File model = new File(dir, "model.int8.onnx");
            return expectedVersion.equals(version)
                    && model.isFile() && model.length() == EXPECTED_MODEL_SIZE
                    && new File(dir, "tokens.txt").isFile();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void copyAsset(AssetManager assets, String path, File target) throws IOException {
        try (InputStream in = assets.open(path);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static String readAssetText(AssetManager assets, String path) throws IOException {
        try (InputStream in = assets.open(path)) {
            return readText(in);
        }
    }

    private static String readText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return readText(in);
        }
    }

    private static String readText(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String errorText(Throwable error) {
        if (error == null) return "неизвестная ошибка";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return error.toString();
        return message;
    }
}
