package com.opencode.voice;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Decodes the audio track of a video into 16 kHz mono 16-bit PCM, which is
 * accepted by Android SpeechRecognizer through EXTRA_AUDIO_SOURCE.
 */
public final class AudioPcmExtractor {
    public static class PcmFile {
        public File file;
        public int sampleRate = 16_000;
        public int channels = 1;
    }

    private static final int OUT_RATE = 16_000;
    private static final long MAX_DECODED_BYTES = 60L * 1024L * 1024L;
    private static final int MAX_MONO_SAMPLES = 20_000_000;

    private AudioPcmExtractor() {
    }

    public static PcmFile extract(Context context, Uri uri) throws Exception {
        File raw = new File(context.getCacheDir(),
                "video_raw_pcm_" + System.currentTimeMillis() + ".pcm");
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        int sampleRate = 44_100;
        int channels = 2;
        int encoding = AudioFormat.ENCODING_PCM_16BIT;
        boolean started = false;
        try {
            extractor.setDataSource(context, uri, null);
            int track = -1;
            MediaFormat inputFormat = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    inputFormat = format;
                    break;
                }
            }
            if (track < 0 || inputFormat == null) {
                throw new Exception("в видео нет аудиодорожки");
            }
            extractor.selectTrack(track);
            String mime = inputFormat.getString(MediaFormat.KEY_MIME);
            decoder = MediaCodec.createDecoderByType(mime);
            decoder.configure(inputFormat, null, null, 0);
            decoder.start();
            started = true;
            sampleRate = inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) : sampleRate;
            channels = inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : channels;
            MediaFormat outputFormat = inputFormat;
            ByteBuffer[] inputs = decoder.getInputBuffers();
            ByteBuffer[] outputs = decoder.getOutputBuffers();
            boolean inputDone = false;
            boolean outputDone = false;
            long total = 0;
            try (OutputStream out = new FileOutputStream(raw)) {
                while (!outputDone) {
                    if (!inputDone) {
                        int inIndex = decoder.dequeueInputBuffer(10_000);
                        if (inIndex >= 0) {
                            ByteBuffer buffer = inputs[inIndex];
                            int size = extractor.readSampleData(buffer, 0);
                            if (size < 0) {
                                decoder.queueInputBuffer(inIndex, 0, 0, 0,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                decoder.queueInputBuffer(inIndex, 0, size,
                                        extractor.getSampleTime(), 0);
                                extractor.advance();
                            }
                        }
                    }
                    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                    int outIndex = decoder.dequeueOutputBuffer(info, 10_000);
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        outputFormat = decoder.getOutputFormat();
                        sampleRate = outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                                ? outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                : sampleRate;
                        channels = outputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                                ? outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                : channels;
                        encoding = outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
                                ? outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                : AudioFormat.ENCODING_PCM_16BIT;
                    } else if (outIndex >= 0) {
                        ByteBuffer buffer = decoder.getOutputBuffer(outIndex);
                        if (buffer != null && info.size > 0) {
                            byte[] data = new byte[info.size];
                            buffer.position(info.offset);
                            buffer.get(data);
                            out.write(data);
                            total += data.length;
                            if (total > MAX_DECODED_BYTES) {
                                outputDone = true;
                            }
                        }
                        decoder.releaseOutputBuffer(outIndex, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true;
                        }
                    }
                }
            }

            File output = new File(context.getCacheDir(),
                    "video_pcm16k_" + System.currentTimeMillis() + ".pcm");
            convertToMono16k(raw, output, sampleRate, channels, encoding);
            PcmFile result = new PcmFile();
            result.file = output;
            result.sampleRate = OUT_RATE;
            result.channels = 1;
            return result;
        } finally {
            if (decoder != null) {
                try {
                    if (started) decoder.stop();
                } catch (Exception ignored) {
                    // best effort
                }
                try {
                    decoder.release();
                } catch (Exception ignored) {
                    // best effort
                }
            }
            try {
                extractor.release();
            } catch (Exception ignored) {
                // best effort
            }
            //noinspection ResultOfMethodCallIgnored
            raw.delete();
        }
    }

    private static void convertToMono16k(File raw, File output, int sampleRate,
                                         int channels, int encoding) throws Exception {
        int bytesPerSample = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2;
        int frameSize = Math.max(1, channels) * bytesPerSample;
        short[] mono = new short[MAX_MONO_SAMPLES];
        int monoCount = 0;
        try (FileInputStream in = new FileInputStream(raw)) {
            byte[] buffer = new byte[64 * 1024];
            byte[] carry = new byte[frameSize];
            int carryLen = 0;
            int read;
            while ((read = in.read(buffer)) > 0 && monoCount < mono.length) {
                int offset = 0;
                if (carryLen > 0) {
                    int need = frameSize - carryLen;
                    int take = Math.min(need, read);
                    System.arraycopy(buffer, 0, carry, carryLen, take);
                    carryLen += take;
                    offset += take;
                    if (carryLen == frameSize) {
                        monoCount = addFrame(carry, 0, channels, bytesPerSample,
                                encoding, mono, monoCount);
                        carryLen = 0;
                    }
                }
                while (offset + frameSize <= read && monoCount < mono.length) {
                    monoCount = addFrame(buffer, offset, channels, bytesPerSample,
                            encoding, mono, monoCount);
                    offset += frameSize;
                }
                int left = read - offset;
                if (left > 0 && monoCount < mono.length) {
                    int take = Math.min(left, frameSize);
                    System.arraycopy(buffer, offset, carry, 0, take);
                    carryLen = take;
                }
            }
        }
        if (monoCount == 0) throw new Exception("не удалось декодировать аудио");
        try (FileOutputStream out = new FileOutputStream(output)) {
            double ratio = (double) OUT_RATE / Math.max(1, sampleRate);
            int outCount = Math.max(1, (int) Math.round(monoCount * ratio));
            byte[] pair = new byte[2];
            for (int i = 0; i < outCount; i++) {
                double pos = i / ratio;
                int base = (int) Math.floor(pos);
                double frac = pos - base;
                int index = Math.min(monoCount - 1, Math.max(0, base));
                int next = Math.min(monoCount - 1, index + 1);
                short value = (short) (mono[index] + (mono[next] - mono[index]) * frac);
                pair[0] = (byte) (value & 0xFF);
                pair[1] = (byte) ((value >> 8) & 0xFF);
                out.write(pair);
            }
        }
    }

    private static int addFrame(byte[] data, int offset, int channels,
                                int bytesPerSample, int encoding,
                                short[] mono, int monoCount) {
        if (monoCount >= mono.length) return monoCount;
        long sum = 0;
        for (int c = 0; c < channels; c++) {
            int index = offset + c * bytesPerSample;
            if (index + bytesPerSample > data.length) break;
            if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                float value = ByteBuffer.wrap(data, index, 4)
                        .order(ByteOrder.LITTLE_ENDIAN).getFloat();
                sum += Math.max(-1f, Math.min(1f, value)) * 32767L;
            } else {
                short value = ByteBuffer.wrap(data, index, 2)
                        .order(ByteOrder.LITTLE_ENDIAN).getShort();
                sum += value;
            }
        }
        mono[monoCount++] = (short) (sum / Math.max(1, channels));
        return monoCount;
    }
}
