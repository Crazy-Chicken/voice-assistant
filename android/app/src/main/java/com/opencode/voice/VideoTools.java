package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/** Extracts representative frames and audio from a video for agent analysis. */
public final class VideoTools {
    public static class Analysis {
        public String name;
        public long durationMs;
        public int width;
        public int height;
        public String transcript = "";
        public String audioNote = "";
        public String sttSource = "";
        public final List<Long> frameTimes = new ArrayList<>();
        public final List<VisionAttachment> frames = new ArrayList<>();
    }

    public static class FrameBatch {
        public String name;
        public long durationMs;
        public String note = "";
        public final List<Long> frameTimes = new ArrayList<>();
        public final List<VisionAttachment> frames = new ArrayList<>();
    }

    private static final long MAX_AUDIO_US = 10L * 60L * 1_000_000L;
    private static final int MAX_FRAME_BYTES = 1_500_000;
    private static final int MAX_FRAMES = 24;

    private VideoTools() {
    }

    public static Analysis analyze(Context context, String uriString, int frameCount)
            throws Exception {
        String normalized = FileTools.normalizeMediaUri(uriString);
        Uri uri = Uri.parse(normalized);
        Analysis analysis = new Analysis();
        analysis.name = uri.getLastPathSegment() == null ? "video" : uri.getLastPathSegment();

        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            analysis.durationMs = parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION));
            analysis.width = (int) parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            analysis.height = (int) parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rotation = (int) parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (analysis.durationMs <= 0) {
                throw new Exception("не удалось определить длительность видео");
            }
            int budget = frameCount <= 0 ? 10 : Math.max(3, Math.min(MAX_FRAMES, frameCount));
            List<Long> times = selectFrameTimes(retriever, analysis.durationMs, budget);
            analysis.frameTimes.addAll(times);
            analysis.frames.addAll(extractFrames(retriever, analysis.name,
                    times, rotation, "общей сводки"));
            if (analysis.frames.isEmpty()) {
                throw new Exception("не удалось извлечь кадры из видео");
            }
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // best effort
            }
        }

        File audio = extractAudio(context, Uri.parse(normalized));
        if (audio == null) {
            analysis.audioNote = "В видео нет аудиодорожки или не удалось её извлечь.";
            return analysis;
        }
        ProviderStore.Provider provider = new ProviderStore(context).active();
        boolean providerStt = provider != null && provider.supportsStt;
        if (providerStt && provider.cloudSttReady()) {
            try {
                byte[] bytes = readFile(audio);
                JSONObject json = ProviderClient.transcribe(provider, bytes, "ru",
                        "video-audio.m4a", "audio/mp4");
                analysis.transcript = json.optString("text",
                        json.optString("transcription", "")).trim();
                analysis.sttSource = "провайдер: " + provider.name;
                if (analysis.transcript.isEmpty()) {
                    analysis.audioNote = "STT вернул пустую расшифровку.";
                }
            } catch (Exception e) {
                analysis.audioNote = "Не удалось распознать речь через провайдера: "
                        + (e.getMessage() == null ? e.toString() : e.getMessage());
            } finally {
                //noinspection ResultOfMethodCallIgnored
                audio.delete();
            }
            if (!analysis.transcript.isEmpty()) {
                return analysis;
            }
        } else {
            //noinspection ResultOfMethodCallIgnored
            audio.delete();
        }

        // The voice setting is "Android" (or provider STT is not ready):
        // use the system/local recognizer with injected PCM audio.
        AudioPcmExtractor.PcmFile pcm = null;
        try {
            pcm = AudioPcmExtractor.extract(context, Uri.parse(normalized));
            SharedPreferences prefs = context.getSharedPreferences(
                    "opencode_voice", Context.MODE_PRIVATE);
            boolean offline = prefs.getBoolean("speechOffline", false);
            analysis.transcript = LocalSpeechTranscriber.transcribe(context,
                    pcm.file, "ru-RU", offline);
            analysis.sttSource = offline
                    ? "Android/локальное (офлайн-режим)"
                    : "Android/системное распознавание";
            if (analysis.transcript.isEmpty()) {
                analysis.audioNote = "Системное распознавание вернуло пустой текст.";
            } else {
                analysis.audioNote = "";
            }
        } catch (Exception e) {
            Log.w("VoiceAssistant", "Local video STT failed", e);
            String providerNote = analysis.audioNote.isEmpty() ? ""
                    : analysis.audioNote + " ";
            analysis.audioNote = providerNote + "Локальная расшифровка недоступна: "
                    + (e.getMessage() == null ? e.toString() : e.getMessage())
                    + ". Можно выбрать провайдерское STT в настройках «Голос».";
        } finally {
            if (pcm != null && pcm.file != null) {
                //noinspection ResultOfMethodCallIgnored
                pcm.file.delete();
            }
        }
        return analysis;
    }

    /**
     * Extracts additional frames at requested timestamps or inside a segment.
     * Used by the agent when the overview frames are not enough.
     */
    public static FrameBatch extractAtTimes(Context context, String uriString,
                                            String timesSpec, String startSpec,
                                            String endSpec, int count) throws Exception {
        String normalized = FileTools.normalizeMediaUri(uriString);
        Uri uri = Uri.parse(normalized);
        FrameBatch batch = new FrameBatch();
        batch.name = uri.getLastPathSegment() == null ? "video" : uri.getLastPathSegment();
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            batch.durationMs = parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION));
            int rotation = (int) parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (batch.durationMs <= 0) throw new Exception("не удалось определить длительность видео");
            List<Long> times = parseTimes(timesSpec);
            if (times.isEmpty()) {
                long start = startSpec == null || startSpec.trim().isEmpty()
                        ? 0 : Math.max(0, parseTimeMs(startSpec));
                long end = endSpec == null || endSpec.trim().isEmpty()
                        ? batch.durationMs : Math.max(0, parseTimeMs(endSpec));
                if (end <= start) end = batch.durationMs;
                int n = Math.max(1, Math.min(12, count <= 0 ? 6 : count));
                for (int i = 0; i < n; i++) {
                    times.add(n == 1 ? start : start + (end - start) * i / (n - 1));
                }
            }
            if (times.isEmpty()) {
                throw new Exception("укажите times или start/end");
            }
            if (times.size() > 12) {
                times = new ArrayList<>(times.subList(0, 12));
            }
            for (int i = 0; i < times.size(); i++) {
                times.set(i, Math.max(0, Math.min(batch.durationMs, times.get(i))));
            }
            batch.frameTimes.addAll(times);
            batch.frames.addAll(extractFrames(retriever, batch.name, times, rotation,
                    "детального просмотра"));
            if (batch.frames.isEmpty()) throw new Exception("не удалось извлечь кадры");
            batch.note = "Дополнительные кадры извлечены. Если нужно, запроси ещё "
                    + "конкретные моменты через device_video_frames.";
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // best effort
            }
        }
        return batch;
    }

    private static List<VisionAttachment> extractFrames(MediaMetadataRetriever retriever,
                                                        String videoName,
                                                        List<Long> timesMs,
                                                        int rotation,
                                                        String purpose) {
        List<VisionAttachment> result = new ArrayList<>();
        for (int i = 0; i < timesMs.size(); i++) {
            long timeMs = timesMs.get(i);
            Bitmap bitmap = retriever.getFrameAtTime(timeMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (bitmap == null) {
                bitmap = retriever.getFrameAtTime(timeMs * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST);
            }
            if (bitmap == null) continue;
            bitmap = rotate(bitmap, rotation);
            byte[] jpeg = toJpeg(bitmap);
            if (jpeg == null || jpeg.length == 0) continue;
            String label = "video frame " + (i + 1) + "/" + timesMs.size()
                    + " (" + formatTime(timeMs) + ")";
            result.add(new VisionAttachment(label, "image/jpeg", jpeg,
                    "Кадр " + (i + 1) + " из " + timesMs.size() + " видео " + videoName
                            + " на " + formatTime(timeMs) + ". Используй его вместе с "
                            + "остальными кадрами для " + purpose + "."));
        }
        return result;
    }

    /**
     * Selects a mix of evenly spaced frames and scene-change frames. This keeps
     * coverage of the whole video and highlights visual transitions instead of
     * blindly taking a few fixed positions.
     */
    private static List<Long> selectFrameTimes(MediaMetadataRetriever retriever,
                                               long durationMs, int budget) {
        List<Long> sampledTimes = new ArrayList<>();
        List<Long> sampledDiffs = new ArrayList<>();
        long stepMs;
        if (durationMs <= 30_000) stepMs = 500;
        else if (durationMs <= 120_000) stepMs = 1_000;
        else if (durationMs <= 600_000) stepMs = 3_000;
        else stepMs = 10_000;
        int samples = (int) Math.min(180, Math.max(6, durationMs / Math.max(1, stepMs)));
        int[] previous = null;
        for (int i = 0; i < samples; i++) {
            long timeMs = samples == 1 ? 0 : durationMs * i / (samples - 1);
            Bitmap thumb = scaledFrame(retriever, timeMs, 48, 48);
            if (thumb == null) continue;
            int[] pixels = new int[thumb.getWidth() * thumb.getHeight()];
            thumb.getPixels(pixels, 0, thumb.getWidth(), 0, 0,
                    thumb.getWidth(), thumb.getHeight());
            thumb.recycle();
            long diff = previous == null ? 0 : meanDiff(previous, pixels);
            previous = pixels;
            sampledTimes.add(timeMs);
            sampledDiffs.add(diff);
        }

        TreeSet<Long> selected = new TreeSet<>();
        long minGap = Math.max(500, durationMs / Math.max(2, budget * 2));
        selected.add(0L);
        selected.add(Math.max(0, durationMs - 1));

        if (sampledTimes.size() > 2) {
            List<Integer> order = new ArrayList<>();
            for (int i = 1; i < sampledTimes.size() - 1; i++) order.add(i);
            order.sort(Comparator.comparingLong(
                    (Integer i) -> sampledDiffs.get(i)).reversed());
            int sceneBudget = Math.max(1, budget / 2);
            for (int index : order) {
                if (selected.size() >= sceneBudget + 2) break;
                long t = sampledTimes.get(index);
                if (sampledDiffs.get(index) <= 0) continue;
                if (nearAny(selected, t, minGap)) continue;
                selected.add(t);
            }
        }

        for (int i = 0; i < budget * 4 && selected.size() < budget; i++) {
            long t = durationMs * i / Math.max(1, budget * 4 - 1);
            if (!nearAny(selected, t, minGap)) selected.add(t);
        }
        for (Long t : sampledTimes) {
            if (selected.size() >= budget) break;
            if (!nearAny(selected, t, minGap / 2)) selected.add(t);
        }

        List<Long> result = new ArrayList<>(selected);
        if (result.size() > budget) {
            List<Long> trimmed = new ArrayList<>();
            for (int i = 0; i < budget; i++) {
                trimmed.add(result.get(i * result.size() / budget));
            }
            result = trimmed;
        }
        return result;
    }

    private static Bitmap scaledFrame(MediaMetadataRetriever retriever,
                                      long timeMs, int width, int height) {
        try {
            Bitmap bitmap = retriever.getScaledFrameAtTime(timeMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width, height);
            if (bitmap == null) {
                bitmap = retriever.getFrameAtTime(timeMs * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (bitmap != null) {
                    Bitmap scaled = Bitmap.createScaledBitmap(bitmap, width, height, true);
                    if (scaled != bitmap) bitmap.recycle();
                    bitmap = scaled;
                }
            }
            return bitmap;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean nearAny(TreeSet<Long> selected, long timeMs, long gapMs) {
        Long lower = selected.floor(timeMs);
        Long higher = selected.ceiling(timeMs);
        return (lower != null && Math.abs(lower - timeMs) < gapMs)
                || (higher != null && Math.abs(higher - timeMs) < gapMs);
    }

    private static long meanDiff(int[] left, int[] right) {
        int count = Math.min(left.length, right.length);
        if (count == 0) return 0;
        long sum = 0;
        for (int i = 0; i < count; i++) {
            int a = left[i];
            int b = right[i];
            sum += Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF));
            sum += Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF));
            sum += Math.abs((a & 0xFF) - (b & 0xFF));
        }
        return sum / (count * 3L);
    }

    private static List<Long> parseTimes(String spec) {
        List<Long> result = new ArrayList<>();
        if (spec == null) return result;
        String cleaned = spec.replace("[", " ").replace("]", " ")
                .replace("\"", " ").replace("'", " ");
        for (String part : cleaned.split("[,;\\s]+")) {
            if (part.trim().isEmpty()) continue;
            long value = parseTimeMs(part);
            if (value >= 0) result.add(value);
        }
        return result;
    }

    private static long parseTimeMs(String value) {
        try {
            String clean = value.trim();
            if (clean.isEmpty()) return -1;
            if (clean.contains(":")) {
                String[] parts = clean.split(":");
                long seconds = 0;
                for (String part : parts) {
                    seconds = seconds * 60 + Long.parseLong(part.trim());
                }
                return seconds * 1000L;
            }
            return Math.round(Double.parseDouble(clean) * 1000.0);
        } catch (Exception ignored) {
            return -1;
        }
    }

    private static File extractAudio(Context context, Uri uri) {
        MediaExtractor extractor = new MediaExtractor();
        MediaMuxer muxer = null;
        File out = new File(context.getCacheDir(),
                "video_audio_" + System.currentTimeMillis() + ".m4a");
        boolean started = false;
        try {
            extractor.setDataSource(context, uri, null);
            int track = -1;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    break;
                }
            }
            if (track < 0) return null;
            extractor.selectTrack(track);
            MediaFormat format = extractor.getTrackFormat(track);
            muxer = new MediaMuxer(out.getAbsolutePath(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int outTrack = muxer.addTrack(format);
            muxer.start();
            started = true;
            ByteBuffer buffer = ByteBuffer.allocateDirect(512 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                int size = extractor.readSampleData(buffer, 0);
                if (size < 0) break;
                long time = extractor.getSampleTime();
                if (time > MAX_AUDIO_US) break;
                int flags = (extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                info.set(0, size, time, flags);
                muxer.writeSampleData(outTrack, buffer, info);
                extractor.advance();
            }
            if (started) {
                muxer.stop();
                started = false;
            }
            return out.length() > 0 ? out : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (muxer != null) {
                try {
                    if (started) muxer.stop();
                } catch (Exception ignored) {
                    // best effort
                }
                try {
                    muxer.release();
                } catch (Exception ignored) {
                    // best effort
                }
            }
            try {
                extractor.release();
            } catch (Exception ignored) {
                // best effort
            }
            if (out.length() == 0) {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
            }
        }
    }

    private static Bitmap rotate(Bitmap source, int degrees) {
        if (degrees == 0) return source;
        Matrix matrix = new Matrix();
        matrix.postRotate(degrees);
        Bitmap rotated = Bitmap.createBitmap(source, 0, 0,
                source.getWidth(), source.getHeight(), matrix, true);
        if (rotated != source) source.recycle();
        return rotated;
    }

    private static byte[] toJpeg(Bitmap bitmap) {
        try {
            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            int max = Math.max(width, height);
            Bitmap scaled = bitmap;
            if (max > 1280) {
                float ratio = 1280f / max;
                scaled = Bitmap.createScaledBitmap(bitmap,
                        Math.max(1, Math.round(width * ratio)),
                        Math.max(1, Math.round(height * ratio)), true);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, out);
            if (out.size() > MAX_FRAME_BYTES) {
                out.reset();
                scaled.compress(Bitmap.CompressFormat.JPEG, 65, out);
            }
            if (scaled != bitmap) scaled.recycle();
            bitmap.recycle();
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readFile(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value == null ? "" : value.trim());
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static String formatTime(long ms) {
        long totalSeconds = Math.max(0, ms / 1000);
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds);
    }
}
