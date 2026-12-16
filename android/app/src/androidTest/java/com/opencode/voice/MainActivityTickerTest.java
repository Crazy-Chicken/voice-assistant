package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

@RunWith(AndroidJUnit4.class)
public class MainActivityTickerTest {
    @Test
    public void voiceSubtitlesTrackLocalSpeechProgress() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldSource = prefs.getString("ttsSource", null);
        String oldVoice = prefs.getString(LocalTts.PREF_VOICE, null);
        prefs.edit()
                .putString("ttsSource", TtsManager.SOURCE_LOCAL)
                .putString(LocalTts.PREF_VOICE, "irina")
                .apply();
        final String phrase = "Первое предложение проверяет синхронную бегущую строку. "
                + "Второе предложение продолжает озвучку с той же скоростью.";
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                try {
                    Method show = MainActivity.class.getDeclaredMethod(
                            "showSubtitles", String.class, String.class);
                    show.setAccessible(true);
                    show.invoke(activity, "Проверка субтитров", phrase);
                    Method speak = MainActivity.class.getDeclaredMethod("speakText", String.class);
                    speak.setAccessible(true);
                    speak.invoke(activity, phrase);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            float maxPosition = 0f;
            boolean sawIntermediate = false;
            boolean finished = false;
            long deadline = System.currentTimeMillis() + 35_000L;
            while (System.currentTimeMillis() < deadline) {
                final float[] state = new float[2];
                scenario.onActivity(activity -> {
                    try {
                        Field tickerField = MainActivity.class.getDeclaredField("subtitleAssistant");
                        tickerField.setAccessible(true);
                        SyncedTickerView ticker = (SyncedTickerView) tickerField.get(activity);
                        Field ttsField = MainActivity.class.getDeclaredField("tts");
                        ttsField.setAccessible(true);
                        TtsManager manager = (TtsManager) ttsField.get(activity);
                        state[0] = ticker == null ? 0f : ticker.getCharPosition();
                        state[1] = manager != null && manager.isSpeaking() ? 1f : 0f;
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
                float position = state[0];
                if (position > maxPosition) maxPosition = position;
                if (position > 2f && position < phrase.length() - 2f) sawIntermediate = true;
                if (state[1] == 0f && maxPosition >= phrase.length() - 1f) {
                    finished = true;
                    break;
                }
                Thread.sleep(80L);
            }
            assertTrue("subtitles should advance during playback; max=" + maxPosition
                    + " intermediate=" + sawIntermediate, maxPosition > 2f);
            assertTrue("subtitles should receive intermediate positions", sawIntermediate);
            assertTrue("subtitles should finish together with speech", finished);
            assertEquals(phrase.length(), maxPosition, 1.0f);
        } finally {
            if (oldSource == null) prefs.edit().remove("ttsSource").apply();
            else prefs.edit().putString("ttsSource", oldSource).apply();
            if (oldVoice == null) prefs.edit().remove(LocalTts.PREF_VOICE).apply();
            else prefs.edit().putString(LocalTts.PREF_VOICE, oldVoice).apply();
        }
    }
}
