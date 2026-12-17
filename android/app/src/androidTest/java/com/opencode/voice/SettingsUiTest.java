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
import static org.junit.Assume.assumeTrue;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.android.material.tabs.TabLayout;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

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
        assumeTrue("Offline models must be downloaded", LocalModels.isAllInstalled(context));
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
        assumeTrue("Vosk and GigaAM models must be downloaded",
                LocalModels.isVoskInstalled(context) && LocalModels.isGigaAmInstalled(context));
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
                .putString(VoiceAnimationPreferences.PREF, "plasma")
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
            onView(withText("Стиль анимации: 1/10 · Плазма"))
                    .perform(scrollTo()).perform(click());
            onView(withText(containsString("2. Эквалайзер"))).perform(click());
            assertEquals("equalizer", VoiceAnimationPreferences.get(context));
            onView(withText("Стиль анимации: 2/10 · Эквалайзер"))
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

    @Test
    public void offlineModelCardAndAndroidSttOptionVisible() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldStt = prefs.getString(SpeechInput.PREF_SOURCE, null);
        String oldTts = prefs.getString("ttsSource", null);
        prefs.edit()
                .putString(SpeechInput.PREF_SOURCE, SpeechInput.SOURCE_ANDROID)
                .putString("ttsSource", TtsManager.SOURCE_ANDROID)
                .commit();
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 2) tabs.getTabAt(2).select();
            });
            onView(withText("Офлайн-модели")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Распознавание: Android (системное)"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Озвучивание: Android TTS"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            scenario.onActivity(activity -> {
                try {
                    java.lang.reflect.Field statusField = SettingsActivity.class
                            .getDeclaredField("modelsStatusText");
                    statusField.setAccessible(true);
                    TextView status = (TextView) statusField.get(activity);
                    assertNotNull(status);
                    String text = status.getText().toString();
                    assertTrue("model status should describe download state: " + text,
                            text.contains("Модели загружены")
                                    || text.contains("Модели не загружены")
                                    || text.contains("частично")
                                    || text.contains("Не удалось загрузить"));
                    java.lang.reflect.Field routeField = SettingsActivity.class
                            .getDeclaredField("speechRouteText");
                    routeField.setAccessible(true);
                    TextView route = (TextView) routeField.get(activity);
                    assertNotNull(route);
                    assertTrue(route.getText().toString().contains("экономный способ"));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        } finally {
            SharedPreferences.Editor editor = prefs.edit();
            if (oldStt == null) editor.remove(SpeechInput.PREF_SOURCE);
            else editor.putString(SpeechInput.PREF_SOURCE, oldStt);
            if (oldTts == null) editor.remove("ttsSource");
            else editor.putString("ttsSource", oldTts);
            editor.commit();
        }
    }

    @Test
    public void androidSttCanBeSelectedFromSourceDialog() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldStt = prefs.getString(SpeechInput.PREF_SOURCE, null);
        String oldProviders = prefs.getString("providersJson", null);
        String oldActive = prefs.getString("activeProviderId", null);
        prefs.edit().putString(SpeechInput.PREF_SOURCE, SpeechInput.SOURCE_LOCAL).commit();
        String selected = SpeechInput.selectedSource(context);
        String sourceText;
        if (SpeechInput.SOURCE_ANDROID.equals(selected)) {
            sourceText = "Распознавание: Android (системное)";
        } else if (SpeechInput.SOURCE_PROVIDER.equals(selected)) {
            sourceText = "Распознавание: " + new ProviderStore(context).active().name;
        } else {
            sourceText = "Распознавание: " + (SpeechInput.useGigaAm(context)
                    ? "Локально (Vosk + GigaAM)" : "Локально (Vosk, лёгкий режим)");
        }
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 2) tabs.getTabAt(2).select();
            });
            onView(withText(sourceText)).perform(scrollTo()).perform(click());
            onView(withText("Источник распознавания")).check(matches(isDisplayed()));
            onView(withText("Android · системное распознавание (экономный способ)"))
                    .check(matches(isDisplayed()));
            onView(withText("Android · системное распознавание (экономный способ)"))
                    .perform(click());
            assertEquals(SpeechInput.SOURCE_ANDROID,
                    prefs.getString(SpeechInput.PREF_SOURCE, ""));
        } finally {
            SharedPreferences.Editor editor = prefs.edit();
            if (oldStt == null) editor.remove(SpeechInput.PREF_SOURCE);
            else editor.putString(SpeechInput.PREF_SOURCE, oldStt);
            if (oldProviders == null) editor.remove("providersJson");
            else editor.putString("providersJson", oldProviders);
            if (oldActive == null) editor.remove("activeProviderId");
            else editor.putString("activeProviderId", oldActive);
            editor.commit();
        }
    }

    @Test
    public void recommendedOptionsAndDeleteAppearAfterDownload() {
        Context context = ApplicationProvider.getApplicationContext();
        assumeTrue("Offline models must be downloaded", LocalModels.isAllInstalled(context));
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldStt = prefs.getString(SpeechInput.PREF_SOURCE, null);
        String oldTts = prefs.getString("ttsSource", null);
        String oldVoice = prefs.getString(LocalTts.PREF_VOICE, null);
        String oldDecoder = prefs.getString(SpeechInput.PREF_LOCAL_DECODER, null);
        String oldProviders = prefs.getString("providersJson", null);
        String oldActive = prefs.getString("activeProviderId", null);
        boolean hadMigrationFlag = prefs.contains("sileroDefaultApplied");
        boolean oldMigrationFlag = prefs.getBoolean("sileroDefaultApplied", false);
        prefs.edit()
                .putString(SpeechInput.PREF_SOURCE, SpeechInput.SOURCE_ANDROID)
                .putString("ttsSource", TtsManager.SOURCE_ANDROID)
                .putString(LocalTts.PREF_VOICE, "irina")
                .putBoolean("sileroDefaultApplied", true)
                .commit();
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 2) tabs.getTabAt(2).select();
            });
            onView(withText(containsString("Модели загружены:")))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Распознавание: Vosk + GigaAM"))
                    .perform(scrollTo()).perform(click());
            assertEquals(SpeechInput.SOURCE_LOCAL, SpeechInput.selectedSource(context));
            assertEquals(SpeechInput.LOCAL_DECODER_GIGAAM, SpeechInput.localDecoder(context));
            onView(withText("Озвучивание: Silero v5.6"))
                    .perform(scrollTo()).perform(click());
            assertEquals(TtsManager.SOURCE_LOCAL, prefs.getString("ttsSource", ""));
            assertEquals(LocalTts.ENGINE_SILERO,
                    LocalTts.findVoice(prefs.getString(LocalTts.PREF_VOICE, "")).engine);
            onView(withText("Удалить скачанные модели"))
                    .perform(scrollTo()).perform(click());
            onView(withText("Удалить скачанные модели?")).check(matches(isDisplayed()));
            onView(withText("Отмена")).perform(click());
            assertTrue("models must remain after cancelling deletion",
                    LocalModels.isAllInstalled(context));
        } finally {
            SharedPreferences.Editor editor = prefs.edit();
            if (oldStt == null) editor.remove(SpeechInput.PREF_SOURCE);
            else editor.putString(SpeechInput.PREF_SOURCE, oldStt);
            if (oldTts == null) editor.remove("ttsSource");
            else editor.putString("ttsSource", oldTts);
            if (oldVoice == null) editor.remove(LocalTts.PREF_VOICE);
            else editor.putString(LocalTts.PREF_VOICE, oldVoice);
            if (oldDecoder == null) editor.remove(SpeechInput.PREF_LOCAL_DECODER);
            else editor.putString(SpeechInput.PREF_LOCAL_DECODER, oldDecoder);
            if (oldProviders == null) editor.remove("providersJson");
            else editor.putString("providersJson", oldProviders);
            if (oldActive == null) editor.remove("activeProviderId");
            else editor.putString("activeProviderId", oldActive);
            if (hadMigrationFlag) editor.putBoolean("sileroDefaultApplied", oldMigrationFlag);
            else editor.remove("sileroDefaultApplied");
            editor.commit();
        }
    }

    @Test
    public void smartEndpointSectionOnlyShownForSelectedLocalModels() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldStt = prefs.getString(SpeechInput.PREF_SOURCE, null);
        try {
            prefs.edit().putString(SpeechInput.PREF_SOURCE, SpeechInput.SOURCE_ANDROID).commit();
            try (ActivityScenario<SettingsActivity> scenario =
                         ActivityScenario.launch(SettingsActivity.class)) {
                scenario.onActivity(activity -> {
                    TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                    if (tabs != null && tabs.getTabCount() > 2) tabs.getTabAt(2).select();
                    try {
                        java.lang.reflect.Field field = SettingsActivity.class
                                .getDeclaredField("smartEndpointSection");
                        field.setAccessible(true);
                        View section = (View) field.get(activity);
                        assertNotNull(section);
                        assertEquals("smart endpoint must be hidden for Android STT",
                                View.GONE, section.getVisibility());
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
            }
            boolean localAvailable;
            prefs.edit().putString(SpeechInput.PREF_SOURCE, SpeechInput.SOURCE_LOCAL).commit();
            localAvailable = SpeechInput.localModelsAvailable(context);
            try (ActivityScenario<SettingsActivity> scenario =
                         ActivityScenario.launch(SettingsActivity.class)) {
                scenario.onActivity(activity -> {
                    TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                    if (tabs != null && tabs.getTabCount() > 2) tabs.getTabAt(2).select();
                    try {
                        java.lang.reflect.Field field = SettingsActivity.class
                                .getDeclaredField("smartEndpointSection");
                        field.setAccessible(true);
                        View section = (View) field.get(activity);
                        assertNotNull(section);
                        assertEquals("smart endpoint visibility should follow local models",
                                localAvailable ? View.VISIBLE : View.GONE,
                                section.getVisibility());
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
            }
        } finally {
            if (oldStt == null) prefs.edit().remove(SpeechInput.PREF_SOURCE).commit();
            else prefs.edit().putString(SpeechInput.PREF_SOURCE, oldStt).commit();
        }
    }

    @Test
    public void agentDetailsSwitchCanBeDisabledInViewSettings() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        boolean had = prefs.contains(ChatDisplayPreferences.PREF_AGENT_DETAILS);
        boolean old = prefs.getBoolean(ChatDisplayPreferences.PREF_AGENT_DETAILS, true);
        prefs.edit().remove(ChatDisplayPreferences.PREF_AGENT_DETAILS).commit();
        try (ActivityScenario<SettingsActivity> scenario =
                     ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(activity -> {
                TabLayout tabs = findTabs(activity.getWindow().getDecorView());
                if (tabs != null && tabs.getTabCount() > 8) tabs.getTabAt(8).select();
            });
            onView(withText("Показывать подробности агента"))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            assertTrue("agent details should be shown by default",
                    ChatDisplayPreferences.showAgentDetails(context));
            scenario.onActivity(activity -> {
                try {
                    java.lang.reflect.Field field = SettingsActivity.class
                            .getDeclaredField("showAgentDetailsSwitch");
                    field.setAccessible(true);
                    com.google.android.material.switchmaterial.SwitchMaterial toggle =
                            (com.google.android.material.switchmaterial.SwitchMaterial)
                                    field.get(activity);
                    assertNotNull(toggle);
                    toggle.performClick();
                    assertFalse("details should be disabled by the switch",
                            ChatDisplayPreferences.showAgentDetails(context));
                    toggle.performClick();
                    assertTrue("details should be enabled again",
                            ChatDisplayPreferences.showAgentDetails(context));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        } finally {
            if (had) prefs.edit().putBoolean(ChatDisplayPreferences.PREF_AGENT_DETAILS, old).commit();
            else prefs.edit().remove(ChatDisplayPreferences.PREF_AGENT_DETAILS).commit();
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
