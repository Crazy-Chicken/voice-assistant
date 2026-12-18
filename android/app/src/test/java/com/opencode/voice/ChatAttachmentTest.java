package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;

public class ChatAttachmentTest {
    @Test
    public void jsonRoundTripKeepsAllAttachments() {
        ArrayList<ChatAttachment> items = new ArrayList<>(Arrays.asList(
                new ChatAttachment("content://a", "one.txt", "text/plain"),
                new ChatAttachment("content://b", "two.png", "image/png")));
        JSONArray json = ChatAttachment.toJsonArray(items);
        assertEquals(2, json.length());
        ArrayList<ChatAttachment> restored = ChatAttachment.fromJsonArray(json);
        assertEquals(2, restored.size());
        assertEquals("content://a", restored.get(0).uri);
        assertEquals("one.txt", restored.get(0).name);
        assertEquals("text/plain", restored.get(0).mime);
        assertEquals("content://b", restored.get(1).uri);
        assertEquals("two.png", restored.get(1).name);
        assertEquals("image/png", restored.get(1).mime);
        assertTrue(ChatAttachment.fromJsonArray(new JSONArray()).isEmpty());
    }
}
