package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

@RunWith(AndroidJUnit4.class)
public class ChatVoiceNoteUiTest {
    @Test
    public void sendButtonSwitchesIconAndVoiceNoteUiSupportsSwipeCancel() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldStartScreen = prefs.getString("startScreen", null);
        boolean hadVoiceMode = prefs.contains("voiceMode");
        boolean oldVoiceMode = prefs.getBoolean("voiceMode", true);
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                try {
                    invoke(activity, "setMode", new Class<?>[]{boolean.class}, false);
                    ImageButton send = field(activity, "chatSendButton", ImageButton.class);
                    EditText input = field(activity, "input", EditText.class);
                    assertNotNull(send);
                    assertEquals("Удерживайте для голосового сообщения",
                            String.valueOf(send.getContentDescription()));
                    input.setText("привет");
                    assertEquals("Отправить", String.valueOf(send.getContentDescription()));
                    input.setText("   ");
                    assertEquals("Удерживайте для голосового сообщения",
                            String.valueOf(send.getContentDescription()));
                    input.setText("");
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            scenario.onActivity(activity -> {
                try {
                    setField(activity, "chatRecording", true);
                    setField(activity, "chatVoiceStartedAt",
                            System.currentTimeMillis() - 2_300L);
                    setField(activity, "chatVoiceDownX", 1_000f);
                    invoke(activity, "enterChatRecordingUi");
                    EditText input = field(activity, "input", EditText.class);
                    LinearLayout recordInfo = field(activity, "chatRecordInfo", LinearLayout.class);
                    TextView timer = field(activity, "chatRecordTimer", TextView.class);
                    TextView hint = field(activity, "chatRecordCancelHint", TextView.class);
                    ImageButton attach = field(activity, "chatAttachButton", ImageButton.class);
                    VoiceWaveRingView wave = field(activity, "chatRecordWave",
                            VoiceWaveRingView.class);
                    assertEquals(View.GONE, input.getVisibility());
                    assertEquals(View.VISIBLE, recordInfo.getVisibility());
                    assertTrue("timer should be shown: " + timer.getText(),
                            timer.getText().toString().matches("\\d+:\\d\\d"));
                    assertTrue("swipe hint should be visible: " + hint.getText(),
                            hint.getText().toString().contains("смахните влево"));
                    assertEquals("Идёт запись голосового сообщения",
                            String.valueOf(attach.getContentDescription()));
                    assertTrue("recording wave should be active", wave.isActive());
                    assertTrue("microphone button should have a mic recording description",
                            String.valueOf(send(activity).getContentDescription())
                                    .contains("Идёт запись"));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            Thread.sleep(260L);
            scenario.onActivity(activity -> {
                try {
                    assertTrue("microphone button should grow beyond the input bar while recording",
                            send(activity).getScaleX() > 1.5f);
                    float startX = 1_000f;
                    float thresholdPx = 100f * activity.getResources()
                            .getDisplayMetrics().density;
                    invoke(activity, "updateChatVoiceSwipe",
                            new Class<?>[]{float.class}, startX - thresholdPx);
                    assertTrue(field(activity, "chatCancelArmed", Boolean.class));
                    TextView hint = field(activity, "chatRecordCancelHint", TextView.class);
                    assertEquals("Отпустите — отмена", hint.getText().toString());
                    FrameLayout container = field(activity, "chatMicContainer", FrameLayout.class);
                    assertTrue("recording button should follow the swipe left",
                            container.getTranslationX() < 0f);

                    invoke(activity, "finishChatVoiceGesture",
                            new Class<?>[]{float.class}, startX - thresholdPx);
                    EditText input = field(activity, "input", EditText.class);
                    LinearLayout recordInfo = field(activity, "chatRecordInfo",
                            LinearLayout.class);
                    ImageButton attach = field(activity, "chatAttachButton", ImageButton.class);
                    VoiceWaveRingView wave = field(activity, "chatRecordWave",
                            VoiceWaveRingView.class);
                    assertEquals(View.VISIBLE, input.getVisibility());
                    assertEquals(View.GONE, recordInfo.getVisibility());
                    assertEquals("Прикрепить файл или фото",
                            String.valueOf(attach.getContentDescription()));
                    assertFalse("wave should stop after cancel", wave.isActive());
                    assertEquals("Удерживайте для голосового сообщения",
                            String.valueOf(send(activity).getContentDescription()));
                    assertFalse(field(activity, "chatCancelArmed", Boolean.class));
                    TextView status = field(activity, "statusText", TextView.class);
                    assertEquals("Запись отменена", status.getText().toString());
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
            editor.commit();
        }
    }

    private static ImageButton send(MainActivity activity) throws Exception {
        return field(activity, "chatSendButton", ImageButton.class);
    }

    private static <T> T field(MainActivity activity, String name, Class<T> type)
            throws Exception {
        Field field = MainActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(activity));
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
