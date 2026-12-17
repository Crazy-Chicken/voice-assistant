package com.opencode.voice;

import static org.junit.Assert.assertFalse;
import static org.junit.Assume.assumeTrue;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.util.Log;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;

@RunWith(AndroidJUnit4.class)
public class SileroTtsModelTest {
    private static final String TAG = "SileroTtsTest";

    @Test
    public void sileroSynthesizesNaturalRussianSpeech() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        assumeTrue("Silero and Vosk models must be downloaded",
                LocalModels.isSileroInstalled(context) && LocalModels.isVoskInstalled(context));
        long started = System.currentTimeMillis();
        LocalTts.Audio audio = LocalTts.synthesize(context, "xenia",
                "Привет! Это проверка новой умной озвучки. Как у тебя дела?", 1.0f, null);
        long elapsed = System.currentTimeMillis() - started;
        Log.i(TAG, "xenia: " + elapsed + " ms, audio="
                + String.format(java.util.Locale.US, "%.2f", audio.durationSeconds()) + " s");
        assertTrue(audio.sampleRate == SileroTts.SAMPLE_RATE);
        assertTrue(audio.durationSeconds() > 1.5f);
        boolean signal = false;
        for (int i = 0; i < audio.samples.length; i += 16) {
            if (Math.abs(audio.samples[i]) > 0.01f) {
                signal = true;
                break;
            }
        }
        assertTrue("Silero audio should contain speech signal", signal);

        // Downsample 48 kHz -> 16 kHz mono PCM16 and verify with bundled Vosk.
        int outLen = audio.samples.length / 3;
        byte[] pcm = new byte[outLen * 2];
        for (int i = 0; i < outLen; i++) {
            float sum = audio.samples[i * 3] + audio.samples[i * 3 + 1] + audio.samples[i * 3 + 2];
            int value = (int) Math.round(Math.max(-1f, Math.min(1f, sum / 3f)) * 32767f);
            pcm[i * 2] = (byte) (value & 0xff);
            pcm[i * 2 + 1] = (byte) ((value >> 8) & 0xff);
        }
        File pcmFile = new File(context.getCacheDir(), "silero_xenia.pcm");
        try (FileOutputStream out = new FileOutputStream(pcmFile)) {
            out.write(pcm);
        }
        String recognized = LocalAsr.transcribePcm(context, pcmFile, "ru");
        Log.i(TAG, "VOSK: " + recognized);
        assertFalse(recognized.trim().isEmpty());
        assertTrue(recognized.toLowerCase(java.util.Locale.ROOT).contains("проверк"));
        assertTrue(recognized.toLowerCase(java.util.Locale.ROOT).contains("озвучк"));
    }
}
