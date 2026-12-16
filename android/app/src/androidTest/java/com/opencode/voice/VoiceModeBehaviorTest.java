package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.WindowManager;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

@RunWith(AndroidJUnit4.class)
public class VoiceModeBehaviorTest {
    @Test
    public void voiceModeKeepsScreenOnWhileActiveAndClearsWhenIdle() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldStartScreen = prefs.getString("startScreen", null);
        boolean hadVoiceMode = prefs.contains("voiceMode");
        boolean oldVoiceMode = prefs.getBoolean("voiceMode", true);
        boolean hadContinuous = prefs.contains("continuousVoice");
        boolean oldContinuous = prefs.getBoolean("continuousVoice", false);
        prefs.edit()
                .putString("startScreen", "voice")
                .putBoolean("continuousVoice", false)
                .commit();
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                try {
                    invoke(activity, "setMode", new Class<?>[]{boolean.class}, true);
                    setField(activity, "busy", true);
                    invoke(activity, "updateKeepScreenOn");
                    int activeFlags = activity.getWindow().getAttributes().flags;
                    assertTrue("voice mode active process should keep the screen on",
                            (activeFlags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0);
                    setField(activity, "busy", false);
                    invoke(activity, "updateKeepScreenOn");
                    int idleFlags = activity.getWindow().getAttributes().flags;
                    assertEquals("idle voice mode should allow normal screen timeout",
                            0, idleFlags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        } finally {
            SharedPreferences.Editor editor = prefs.edit();
            if (hadVoiceMode) editor.putBoolean("voiceMode", oldVoiceMode);
            else editor.remove("voiceMode");
            if (oldStartScreen == null) editor.remove("startScreen");
            else editor.putString("startScreen", oldStartScreen);
            if (hadContinuous) editor.putBoolean("continuousVoice", oldContinuous);
            else editor.remove("continuousVoice");
            editor.commit();
        }
    }

    private static void setField(MainActivity activity, String name, Object value)
            throws Exception {
        Field field = MainActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(activity, value);
    }

    private static void invoke(MainActivity activity, String name) throws Exception {
        invoke(activity, name, new Class<?>[0]);
    }

    private static void invoke(MainActivity activity, String name,
                               Class<?>[] parameterTypes, Object... args) throws Exception {
        Method method = MainActivity.class.getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        method.invoke(activity, args);
    }
}
