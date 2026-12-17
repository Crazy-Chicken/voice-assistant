package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public class TtsManagerLocalTest {
    @Test
    public void androidSpeechReportsProgress() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldSource = prefs.getString("ttsSource", null);
        prefs.edit().putString("ttsSource", TtsManager.SOURCE_ANDROID).apply();
        final String phrase = "Проверка системной озвучки и субтитров.";
        final CountDownLatch finished = new CountDownLatch(1);
        final List<Float> positions = Collections.synchronizedList(new ArrayList<>());
        final List<String> errors = Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<String> progressText = new AtomicReference<>("");
        final List<TtsManager> holder = new ArrayList<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            TtsManager manager = new TtsManager(context, new TtsManager.Listener() {
                @Override
                public void onTtsStateChanged() {
                }

                @Override
                public void onSpeakingChanged(boolean speaking) {
                    if (!speaking) finished.countDown();
                }

                @Override
                public void onSpeechProgress(String text, float charPosition,
                                             int rangeStart, int rangeEnd) {
                    progressText.set(text);
                    positions.add(charPosition);
                    if (charPosition < 0 || charPosition > text.length()) {
                        errors.add("out of range: " + charPosition);
                    }
                }
            });
            holder.add(manager);
            manager.speak(phrase);
        });
        try {
            assertTrue("Android TTS should finish", finished.await(25, TimeUnit.SECONDS));
            TtsManager manager = holder.get(0);
            assertFalse(manager.isSpeaking());
            assertTrue(errors.toString(), errors.isEmpty());
            assertEquals(phrase, progressText.get());
            assertTrue("progress events expected", positions.size() >= 2);
            float last = positions.get(positions.size() - 1);
            assertEquals(phrase.length(), last, 0.01f);
            boolean intermediate = false;
            for (float pos : positions) {
                if (pos > 1f && pos < phrase.length() - 1f) intermediate = true;
            }
            assertTrue("intermediate Android TTS progress expected", intermediate);
        } finally {
            TtsManager manager = holder.isEmpty() ? null : holder.get(0);
            if (manager != null) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(manager::shutdown);
            }
            if (oldSource == null) prefs.edit().remove("ttsSource").commit();
            else prefs.edit().putString("ttsSource", oldSource).commit();
        }
    }

    @Test
    public void localSpeechReportsProgressSyncedToAudio() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        assumeTrue("Local Piper voice must be downloaded",
                LocalModels.isPiperVoiceInstalled(context, "irina"));
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldSource = prefs.getString("ttsSource", null);
        String oldVoice = prefs.getString(LocalTts.PREF_VOICE, null);
        boolean hadMigrationFlag = prefs.contains("sileroDefaultApplied");
        boolean oldMigrationFlag = prefs.getBoolean("sileroDefaultApplied", false);
        prefs.edit()
                .putString("ttsSource", TtsManager.SOURCE_LOCAL)
                .putString(LocalTts.PREF_VOICE, "irina")
                .putBoolean("sileroDefaultApplied", true)
                .apply();

        final String phrase = "Привет! Проверка синхронных субтитров.";
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final List<Float> positions = Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<String> progressText = new AtomicReference<>("");
        final AtomicReference<Float> maxLevel = new AtomicReference<>(0f);
        final AtomicBoolean reportedFalseWhileSpeaking = new AtomicBoolean(false);
        final AtomicInteger progressEvents = new AtomicInteger(0);
        final List<TtsManager> holder = new ArrayList<>();
        final AtomicBoolean speakingState = new AtomicBoolean(false);

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            TtsManager manager = new TtsManager(context, new TtsManager.Listener() {
                @Override
                public void onTtsStateChanged() {
                }

                @Override
                public void onSpeakingChanged(boolean speaking) {
                    speakingState.set(speaking);
                    if (speaking) {
                        started.countDown();
                    } else if (started.getCount() == 0) {
                        finished.countDown();
                    }
                }

                @Override
                public void onSpeechProgress(String text, float charPosition,
                                             int rangeStart, int rangeEnd) {
                    progressText.set(text);
                    positions.add(charPosition);
                    progressEvents.incrementAndGet();
                    if (charPosition < 0 || charPosition > text.length()) {
                        reportedFalseWhileSpeaking.set(true);
                    }
                }

                @Override
                public void onAudioLevel(float level) {
                    maxLevel.accumulateAndGet(level, Math::max);
                }
            });
            holder.add(manager);
            manager.speak(phrase);
        });

        assertTrue("speech should start", started.await(15, TimeUnit.SECONDS));
        assertTrue("speech should finish", finished.await(30, TimeUnit.SECONDS));
        TtsManager manager = holder.get(0);
        try {
            assertFalse("no out of range progress", reportedFalseWhileSpeaking.get());
            assertEquals(phrase, progressText.get());
            assertFalse(manager.isSpeaking());
            assertTrue("multiple progress updates", progressEvents.get() >= 3);
            float last = positions.get(positions.size() - 1);
            assertEquals(phrase.length(), last, 0.01f);
            float max = 0f;
            boolean mid = false;
            for (float pos : positions) {
                if (pos > max) max = pos;
                if (pos > 1f && pos < phrase.length() - 1f) mid = true;
            }
            assertEquals(phrase.length(), max, 0.01f);
            assertTrue("intermediate speech progress expected", mid);
            assertTrue("audio level should be reported from PCM", maxLevel.get() > 0f);

        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(manager::shutdown);
            if (oldSource == null) prefs.edit().remove("ttsSource").commit();
            else prefs.edit().putString("ttsSource", oldSource).commit();
            if (oldVoice == null) prefs.edit().remove(LocalTts.PREF_VOICE).commit();
            else prefs.edit().putString(LocalTts.PREF_VOICE, oldVoice).commit();
            if (hadMigrationFlag) prefs.edit().putBoolean("sileroDefaultApplied", oldMigrationFlag).commit();
            else prefs.edit().remove("sileroDefaultApplied").commit();
        }
    }
}
