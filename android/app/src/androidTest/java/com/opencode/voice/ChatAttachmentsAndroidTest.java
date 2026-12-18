package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class ChatAttachmentsAndroidTest {
    @Test
    public void buildUserContentIncludesAllAttachments() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        List<PendingAttachment> list = new ArrayList<>();
        list.add(new PendingAttachment(Uri.parse("content://test/a"),
                "a.txt", "text/plain", "первый".getBytes(StandardCharsets.UTF_8), 0));
        list.add(new PendingAttachment(Uri.parse("content://test/b"),
                "b.txt", "text/plain", "второй".getBytes(StandardCharsets.UTF_8), 0));
        Object content = MainActivity.buildUserContent(context, "Сравни файлы", list);
        assertTrue("two text files should be combined into text", content instanceof String);
        String text = (String) content;
        assertTrue(text.contains("Сравни файлы"));
        assertTrue(text.contains("[Файл: a.txt]"));
        assertTrue(text.contains("первый"));
        assertTrue(text.contains("[Файл: b.txt]"));
        assertTrue(text.contains("второй"));

        List<PendingAttachment> mixed = new ArrayList<>();
        mixed.add(new PendingAttachment(Uri.parse("content://test/photo"),
                "photo.png", "image/png", new byte[]{1, 2, 3}, 0));
        mixed.add(new PendingAttachment(Uri.parse("content://test/photo2"),
                "photo2.png", "image/png", new byte[]{4, 5, 6}, 0));
        mixed.add(new PendingAttachment(Uri.parse("content://test/note"),
                "note.txt", "text/plain", "заметка".getBytes(StandardCharsets.UTF_8), 0));
        Object mixedContent = MainActivity.buildUserContent(context, "Опиши", mixed);
        assertTrue("images should use multimodal content array",
                mixedContent instanceof JSONArray);
        JSONArray array = (JSONArray) mixedContent;
        assertEquals(3, array.length());
        JSONObject textPart = array.getJSONObject(0);
        assertEquals("text", textPart.getString("type"));
        assertTrue(textPart.getString("text").contains("Опиши"));
        assertTrue(textPart.getString("text").contains("заметка"));
        assertEquals("image_url", array.getJSONObject(1).getString("type"));
        assertEquals("image_url", array.getJSONObject(2).getString("type"));
        assertTrue(array.getJSONObject(1).getJSONObject("image_url").getString("url")
                .startsWith("data:image/png;base64,"));
    }

    @Test
    public void databaseStoresMultipleAttachments() {
        Context context = ApplicationProvider.getApplicationContext();
        String name = "attachments_test_" + System.nanoTime() + ".db";
        context.deleteDatabase(name);
        AppDatabase database = AppDatabase.get(context, name);
        try {
            ChatStore.Session session = new ChatStore.Session("s_multi", "Multi");
            database.insertSession(session);
            ChatStore.Message message = new ChatStore.Message("user",
                    "📎 Файлы (2): a.txt, b.png", 1234L);
            message.setAttachments(Arrays.asList(
                    new ChatAttachment("content://test/a.txt", "a.txt", "text/plain"),
                    new ChatAttachment("content://test/b.png", "b.png", "image/png")));
            database.appendMessage(session.id, message);
            ChatStore.Session loaded = database.loadSession(session.id);
            assertNotNull(loaded);
            assertEquals(1, loaded.messages.size());
            ChatStore.Message restored = loaded.messages.get(0);
            assertEquals(2, restored.attachments.size());
            assertEquals("content://test/a.txt", restored.attachments.get(0).uri);
            assertEquals("a.txt", restored.attachments.get(0).name);
            assertEquals("content://test/b.png", restored.attachments.get(1).uri);
            assertEquals("b.png", restored.attachments.get(1).name);
            assertEquals("image/png", restored.attachments.get(1).mime);
            assertEquals("content://test/a.txt", restored.attachmentUri);
        } finally {
            database.close();
            context.deleteDatabase(name);
        }
    }

    @Test
    public void attachmentBarShowsAndRemovesMultipleChips() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldStart = prefs.getString("startScreen", null);
        boolean hadVoice = prefs.contains("voiceMode");
        boolean oldVoice = prefs.getBoolean("voiceMode", true);
        prefs.edit().putString("startScreen", "chat").putBoolean("voiceMode", false).commit();
        try (ActivityScenario<MainActivity> scenario =
                     ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                try {
                    Field pendingField = MainActivity.class
                            .getDeclaredField("pendingAttachments");
                    pendingField.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    List<PendingAttachment> pending =
                            (List<PendingAttachment>) pendingField.get(activity);
                    pending.add(new PendingAttachment(Uri.parse("content://test/one"),
                            "one.txt", "text/plain", new byte[]{1}, 1));
                    pending.add(new PendingAttachment(Uri.parse("content://test/two"),
                            "two.png", "image/png", new byte[]{2}, 1));
                    Method show = MainActivity.class.getDeclaredMethod("showAttachmentBar");
                    show.setAccessible(true);
                    show.invoke(activity);
                    Field barField = MainActivity.class.getDeclaredField("attachmentBar");
                    barField.setAccessible(true);
                    LinearLayout bar = (LinearLayout) barField.get(activity);
                    assertEquals(View.VISIBLE, bar.getVisibility());
                    Field chipsField = MainActivity.class.getDeclaredField("attachmentChips");
                    chipsField.setAccessible(true);
                    LinearLayout chips = (LinearLayout) chipsField.get(activity);
                    assertEquals(2, chips.getChildCount());
                    View firstChip = chips.getChildAt(0);
                    assertTrue(firstChip instanceof LinearLayout);
                    View remove = ((LinearLayout) firstChip).getChildAt(1);
                    remove.performClick();
                    assertEquals(1, pending.size());
                    assertEquals(1, chips.getChildCount());
                    Method clear = MainActivity.class.getDeclaredMethod("clearAttachment");
                    clear.setAccessible(true);
                    clear.invoke(activity);
                    assertTrue(pending.isEmpty());
                    assertEquals(View.GONE, bar.getVisibility());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        } finally {
            SharedPreferences.Editor editor = prefs.edit();
            if (oldStart == null) editor.remove("startScreen");
            else editor.putString("startScreen", oldStart);
            if (hadVoice) editor.putBoolean("voiceMode", oldVoice);
            else editor.remove("voiceMode");
            editor.commit();
        }
    }
}
