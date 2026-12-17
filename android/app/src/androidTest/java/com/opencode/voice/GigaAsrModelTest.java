package com.opencode.voice;

import static org.junit.Assert.assertFalse;
import static org.junit.Assume.assumeTrue;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.util.Log;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

@RunWith(AndroidJUnit4.class)
public class GigaAsrModelTest {
    private static final String TAG = "GigaAsrTest";

    @Test
    public void bundledGigaAmRecognizesRussianWithPunctuation() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        assumeTrue("GigaAM/Vosk models must be downloaded",
                LocalModels.isGigaAmInstalled(context) && LocalModels.isVoskInstalled(context));
        Context testContext = InstrumentationRegistry.getInstrumentation().getContext();
        byte[] pcm = readWavPcm(testContext.getAssets().open("gigaam_example.bin"));
        long started = System.currentTimeMillis();
        String text = GigaAsr.transcribePcm(context, pcm, 16000);
        long elapsed = System.currentTimeMillis() - started;
        Log.i(TAG, "decoded in " + elapsed + " ms: " + text);
        assertFalse(text.trim().isEmpty());
        String lower = text.toLowerCase(Locale.ROOT);
        assertTrue(text, lower.contains("лукоморья"));
        assertTrue(text, lower.contains("зелёный") || lower.contains("зеленый"));
        assertTrue("punctuation and capitalization expected: " + text,
                text.contains(",") && Character.isUpperCase(text.charAt(0)));

        // File/video path goes through LocalAsr.transcribePcm and uses GigaAM first.
        java.io.File pcmFile = new java.io.File(context.getCacheDir(), "gigaam_example.pcm");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(pcmFile)) {
            out.write(pcm);
        }
        String viaLocalAsr = LocalAsr.transcribePcm(context, pcmFile, "ru");
        assertTrue(viaLocalAsr, viaLocalAsr.toLowerCase(Locale.ROOT).contains("лукоморья"));
    }

    @Test
    public void lightweightVoskDecoderSkipsGigaAm() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        assumeTrue("Vosk model must be downloaded", LocalModels.isVoskInstalled(context));
        Context testContext = InstrumentationRegistry.getInstrumentation().getContext();
        android.content.SharedPreferences prefs = context.getSharedPreferences(
                "opencode_voice", Context.MODE_PRIVATE);
        String oldDecoder = prefs.getString(SpeechInput.PREF_LOCAL_DECODER, null);
        prefs.edit().putString(SpeechInput.PREF_LOCAL_DECODER,
                SpeechInput.LOCAL_DECODER_VOSK).apply();
        try {
            byte[] pcm = readWavPcm(testContext.getAssets().open("gigaam_example.bin"));
            java.io.File pcmFile = new java.io.File(context.getCacheDir(), "vosk_example.pcm");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(pcmFile)) {
                out.write(pcm);
            }
            String text = LocalAsr.transcribePcm(context, pcmFile, "ru");
            Log.i(TAG, "Vosk-only decoded: " + text);
            assertFalse(text.trim().isEmpty());
            assertFalse("Vosk-only mode should not use GigaAM punctuation: " + text,
                    text.contains(",") || text.contains("."));
            assertTrue(text, text.toLowerCase(Locale.ROOT).contains("лукоморья"));
        } finally {
            if (oldDecoder == null) {
                prefs.edit().remove(SpeechInput.PREF_LOCAL_DECODER).commit();
            } else {
                prefs.edit().putString(SpeechInput.PREF_LOCAL_DECODER, oldDecoder).commit();
            }
        }
    }

    private static byte[] readWavPcm(InputStream raw) throws Exception {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(raw))) {
            in.readInt();
            in.readInt();
            in.readInt();
            while (true) {
                byte[] id = new byte[4];
                in.readFully(id);
                int size = Integer.reverseBytes(in.readInt());
                String name = new String(id, java.nio.charset.StandardCharsets.US_ASCII);
                if ("data".equals(name)) {
                    byte[] data = new byte[size];
                    in.readFully(data);
                    return data;
                }
                skipFully(in, size + (size & 1));
            }
        }
    }

    private static void skipFully(DataInputStream in, int count) throws Exception {
        int left = count;
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped <= 0) {
                if (in.read() < 0) return;
                skipped = 1;
            }
            left -= (int) skipped;
        }
    }
}
