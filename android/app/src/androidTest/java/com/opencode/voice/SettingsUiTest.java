package com.opencode.voice;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.android.material.tabs.TabLayout;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class SettingsUiTest {
    @Test
    public void ruleDialogPresetFillsActionAndResource() {
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 5) {
                    tabs.getTabAt(5).select();
                }
            });
            onView(withText("Добавить правило")).perform(scrollTo(), click());
            onView(withText("Шаблон: вручную")).perform(click());
            onView(withText("Файлы: запись")).perform(click());
            onView(withText("Шаблон: Файлы: запись")).check(matches(isDisplayed()));
            onView(withText("files.write")).check(matches(isDisplayed()));
            onView(withText("Отмена")).perform(click());
        }
    }

    @Test
    public void limitsTabShowsAgentBudgets() {
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 7) {
                    tabs.getTabAt(7).select();
                }
            });
            onView(withText(containsString("Токены за run")))
                    .check(matches(isDisplayed()));
            onView(withText(containsString("Стоимость за run")))
                    .check(matches(isDisplayed()));
            onView(withText(containsString("Время за run"))).perform(click());
            onView(withText("Время агента")).check(matches(isDisplayed()));
            onView(withText("Отмена")).perform(click());
            onView(withText(containsString("Стоимость:")))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()));
            onView(withText(containsString("Сжатие при")))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()));
        }
    }

    @Test
    public void voiceTabShowsLocalNeuralTtsAndVoice() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldSource = prefs.getString("ttsSource", null);
        String oldVoice = prefs.getString(LocalTts.PREF_VOICE, null);
        String oldDecoder = prefs.getString(SpeechInput.PREF_LOCAL_DECODER, null);
        boolean hadMigrationFlag = prefs.contains("sileroDefaultApplied");
        boolean oldMigrationFlag = prefs.getBoolean("sileroDefaultApplied", false);
        prefs.edit()
                .putString("ttsSource", TtsManager.SOURCE_LOCAL)
                .putString(LocalTts.PREF_VOICE, "irina")
                .putString(SpeechInput.PREF_LOCAL_DECODER, SpeechInput.LOCAL_DECODER_GIGAAM)
                .putBoolean("sileroDefaultApplied", true)
                .apply();
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 2) {
                    tabs.getTabAt(2).select();
                }
            });
            onView(withText("Озвучивание: Локальная нейросеть"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Голос: Ирина · женский · нейросеть Piper"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Скорость речи"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText(containsString("Стиль субтитров:")))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Умное завершение речи"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Декодер речи: GigaAM v3 (высокое качество)"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Звук при активации микрофона"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Вибрация при старте и отмене"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
        } finally {
            if (oldSource == null) prefs.edit().remove("ttsSource").commit();
            else prefs.edit().putString("ttsSource", oldSource).commit();
            if (oldVoice == null) prefs.edit().remove(LocalTts.PREF_VOICE).commit();
            else prefs.edit().putString(LocalTts.PREF_VOICE, oldVoice).commit();
            if (oldDecoder == null) prefs.edit().remove(SpeechInput.PREF_LOCAL_DECODER).commit();
            else prefs.edit().putString(SpeechInput.PREF_LOCAL_DECODER, oldDecoder).commit();
            if (hadMigrationFlag) prefs.edit().putBoolean("sileroDefaultApplied", oldMigrationFlag).commit();
            else prefs.edit().remove("sileroDefaultApplied").commit();
        }
    }

    @Test
    public void localDecoderCanBeSwitchedToLightweightVosk() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldDecoder = prefs.getString(SpeechInput.PREF_LOCAL_DECODER, null);
        prefs.edit().putString(SpeechInput.PREF_LOCAL_DECODER,
                SpeechInput.LOCAL_DECODER_GIGAAM).apply();
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 2) {
                    tabs.getTabAt(2).select();
                }
            });
            onView(withText("Декодер речи: GigaAM v3 (высокое качество)"))
                    .perform(scrollTo()).perform(click());
            onView(withText("Только Vosk · лёгкий режим для слабых телефонов"))
                    .perform(click());
            assertTrue("lightweight decoder should persist",
                    SpeechInput.LOCAL_DECODER_VOSK.equals(SpeechInput.localDecoder(context)));
            onView(allOf(withText("Декодер речи: только Vosk (лёгкий режим)"),
                    isAssignableFrom(android.widget.Button.class)))
                    .perform(scrollTo()).check(matches(isDisplayed()));
        } finally {
            if (oldDecoder == null) prefs.edit().remove(SpeechInput.PREF_LOCAL_DECODER).commit();
            else prefs.edit().putString(SpeechInput.PREF_LOCAL_DECODER, oldDecoder).commit();
        }
    }

    @Test
    public void animationStyleAndMicSoundCanBeChangedInVoiceSettings() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldAnimation = prefs.getString(VoiceAnimationPreferences.PREF, null);
        boolean hadSound = prefs.contains(VoiceFeedback.PREF_SOUND);
        boolean oldSound = prefs.getBoolean(VoiceFeedback.PREF_SOUND, false);
        boolean hadVibration = prefs.contains(VoiceFeedback.PREF_VIBRATION);
        boolean oldVibration = prefs.getBoolean(VoiceFeedback.PREF_VIBRATION, true);
        prefs.edit()
                .putString(VoiceAnimationPreferences.PREF, "rings")
                .putBoolean(VoiceFeedback.PREF_SOUND, false)
                .putBoolean(VoiceFeedback.PREF_VIBRATION, true)
                .commit();
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 8) {
                    tabs.getTabAt(8).select();
                }
            });
            onView(withText("Стиль анимации: 1/10 · Плавные круги"))
                    .perform(scrollTo()).perform(click());
            onView(withText(containsString("6. Эксперимент · Аврора"))).perform(click());
            assertEquals("aurora", VoiceAnimationPreferences.get(context));
            onView(withText("Стиль анимации: 6/10 · Аврора"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 2) {
                    tabs.getTabAt(2).select();
                }
            });
            onView(withText("Звук при активации микрофона"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Вибрация при старте и отмене"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            assertFalse("mic sound should be off by default",
                    VoiceFeedback.soundEnabled(context));
            assertTrue("mic vibration should be on by default",
                    VoiceFeedback.vibrationEnabled(context));
            scenario.onActivity(activity -> {
                try {
                    java.lang.reflect.Field soundField = SettingsActivity.class
                            .getDeclaredField("micSoundSwitch");
                    soundField.setAccessible(true);
                    com.google.android.material.switchmaterial.SwitchMaterial soundSwitch =
                            (com.google.android.material.switchmaterial.SwitchMaterial)
                                    soundField.get(activity);
                    assertNotNull("mic sound switch should exist", soundSwitch);
                    soundSwitch.performClick();
                    java.lang.reflect.Field vibField = SettingsActivity.class
                            .getDeclaredField("micVibrationSwitch");
                    vibField.setAccessible(true);
                    com.google.android.material.switchmaterial.SwitchMaterial vibSwitch =
                            (com.google.android.material.switchmaterial.SwitchMaterial)
                                    vibField.get(activity);
                    assertNotNull("mic vibration switch should exist", vibSwitch);
                    vibSwitch.performClick();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            assertTrue("mic sound setting should persist",
                    VoiceFeedback.soundEnabled(context));
            assertFalse("mic vibration setting should be disableable",
                    VoiceFeedback.vibrationEnabled(context));
        } finally {
            SharedPreferences.Editor editor = prefs.edit();
            if (oldAnimation == null) editor.remove(VoiceAnimationPreferences.PREF);
            else editor.putString(VoiceAnimationPreferences.PREF, oldAnimation);
            if (hadSound) editor.putBoolean(VoiceFeedback.PREF_SOUND, oldSound);
            else editor.remove(VoiceFeedback.PREF_SOUND);
            if (hadVibration) editor.putBoolean(VoiceFeedback.PREF_VIBRATION, oldVibration);
            else editor.remove(VoiceFeedback.PREF_VIBRATION);
            editor.commit();
        }
    }

    @Test
    public void subtitleStyleCanBeSwitchedInVoiceSettings() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldStyle = prefs.getString(SubtitlePreferences.PREF, null);
        prefs.edit().putString(SubtitlePreferences.PREF, SubtitlePreferences.BLOCK).commit();
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 2) {
                    tabs.getTabAt(2).select();
                }
            });
            onView(withText("Стиль субтитров: Блок текста"))
                    .perform(scrollTo()).perform(click());
            onView(withText("Бегущая строка (синхронная прокрутка)")).perform(click());
            assertTrue("subtitle style should persist",
                    SubtitlePreferences.TICKER.equals(SubtitlePreferences.get(context)));
        } finally {
            if (oldStyle == null) prefs.edit().remove(SubtitlePreferences.PREF).commit();
            else prefs.edit().putString(SubtitlePreferences.PREF, oldStyle).commit();
        }
    }

    @Test
    public void systemTabShowsMainPermissionsBlock() {
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 3) {
                    tabs.getTabAt(3).select();
                }
            });
            onView(withText("Основные разрешения")).check(matches(isDisplayed()));
            onView(withText("Микрофон")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Bluetooth-гарнитура")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText(containsString("Геолокация:"))).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Фото, видео и аудио")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Уведомления")).perform(scrollTo()).check(matches(isDisplayed()));
        }
    }

    private static TabLayout findTabs(View view) {
        if (view instanceof TabLayout) return (TabLayout) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TabLayout found = findTabs(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
