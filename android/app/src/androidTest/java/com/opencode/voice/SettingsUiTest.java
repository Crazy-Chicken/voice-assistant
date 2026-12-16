package com.opencode.voice;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import static org.hamcrest.Matchers.containsString;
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
        boolean hadMigrationFlag = prefs.contains("sileroDefaultApplied");
        boolean oldMigrationFlag = prefs.getBoolean("sileroDefaultApplied", false);
        prefs.edit()
                .putString("ttsSource", TtsManager.SOURCE_LOCAL)
                .putString(LocalTts.PREF_VOICE, "irina")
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
        } finally {
            if (oldSource == null) prefs.edit().remove("ttsSource").apply();
            else prefs.edit().putString("ttsSource", oldSource).apply();
            if (oldVoice == null) prefs.edit().remove(LocalTts.PREF_VOICE).apply();
            else prefs.edit().putString(LocalTts.PREF_VOICE, oldVoice).apply();
            if (hadMigrationFlag) prefs.edit().putBoolean("sileroDefaultApplied", oldMigrationFlag).apply();
            else prefs.edit().remove("sileroDefaultApplied").apply();
        }
    }

    @Test
    public void subtitleStyleCanBeSwitchedInVoiceSettings() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldStyle = prefs.getString(SubtitlePreferences.PREF, null);
        prefs.edit().putString(SubtitlePreferences.PREF, SubtitlePreferences.BLOCK).apply();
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
            if (oldStyle == null) prefs.edit().remove(SubtitlePreferences.PREF).apply();
            else prefs.edit().putString(SubtitlePreferences.PREF, oldStyle).apply();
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
