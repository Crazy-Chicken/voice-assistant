package com.opencode.voice;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assume.assumeTrue;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.util.Log;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

@RunWith(AndroidJUnit4.class)
public class LocalTtsModelTest {
    private static final String TAG = "LocalTtsTest";

    @Test
    public void bundledRussianVoicesSynthesizeOffline() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        assumeTrue("All local TTS models must be downloaded", LocalModels.isAllInstalled(context));
        assertTrue(LocalTts.voices().size() >= 9);
        for (LocalTts.Voice voice : LocalTts.voices()) {
            long started = System.currentTimeMillis();
            LocalTts.Audio audio = LocalTts.synthesize(context, voice.id,
                    "Привет! Это проверка локальной озвучки.", 1.0f, null);
            long elapsed = System.currentTimeMillis() - started;
            Log.i(TAG, voice.id + ": " + elapsed + " ms, audio="
                    + String.format(java.util.Locale.US, "%.2f", audio.durationSeconds()) + " s");
            assertNotNull(audio.samples);
            assertTrue(audio.sampleRate > 0);
            assertTrue(audio.samples.length > audio.sampleRate / 2);
            boolean hasSignal = false;
            for (int i = 0; i < Math.min(audio.samples.length, 4096); i++) {
                if (Math.abs(audio.samples[i]) > 0.001f) {
                    hasSignal = true;
                    break;
                }
            }
            assertTrue("generated voice should contain signal", hasSignal);
            File wav = new File(context.getCacheDir(), "local_tts_" + voice.id + ".wav");
            writeWav(wav, audio.samples, audio.sampleRate);
            assertTrue(wav.isFile());
        }
    }

    private static void writeWav(File file, float[] samples, int sampleRate) throws IOException {
        int dataSize = samples.length * 2;
        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        header.putInt(36 + dataSize);
        header.put("WAVE".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        header.put("fmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        header.putInt(16);
        header.putShort((short) 1);
        header.putShort((short) 1);
        header.putInt(sampleRate);
        header.putInt(sampleRate * 2);
        header.putShort((short) 2);
        header.putShort((short) 16);
        header.put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        header.putInt(dataSize);
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
            out.write(header.array());
            byte[] chunk = new byte[4096];
            int pos = 0;
            for (float sample : samples) {
                int value = (int) Math.round(Math.max(-1f, Math.min(1f, sample)) * 32767f);
                chunk[pos++] = (byte) (value & 0xff);
                chunk[pos++] = (byte) ((value >> 8) & 0xff);
                if (pos == chunk.length) {
                    out.write(chunk);
                    pos = 0;
                }
            }
            if (pos > 0) out.write(chunk, 0, pos);
        }
    }
}
