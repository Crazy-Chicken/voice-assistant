package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

public class AgentContextBudgetTest {
    @Test
    public void underBudgetReturnsOriginalArray() throws Exception {
        JSONArray messages = new JSONArray();
        messages.put(system("system"));
        messages.put(user("hello"));
        JSONArray tools = new JSONArray();

        assertSame(messages, AgentContextBudget.fit(messages, tools,
                32_000, 4_000, ""));
    }

    @Test
    public void compactsOldUnitsAndPreservesToolPairs() throws Exception {
        JSONArray messages = new JSONArray();
        messages.put(system("system prompt"));
        messages.put(user("goal"));
        for (int i = 0; i < 20; i++) {
            String id = "call_" + i;
            messages.put(assistantCall(id, "terminal_exec",
                    "{\"command\":\"echo " + i + "\"}"));
            messages.put(tool(id, repeat("result-" + i + " ", 300)));
        }

        JSONArray result = AgentContextBudget.fit(messages, new JSONArray(),
                8_000, 1_000, "1. Открыть\n2. Проверить");

        assertTrue(AgentContextBudget.estimate(result, new JSONArray())
                <= AgentContextBudget.budget(8_000, 1_000));
        assertEquals("system", result.optJSONObject(0).optString("role"));
        assertTrue(containsText(result, "Текущий план"));

        Set<String> pending = new HashSet<>();
        String lastToolId = "";
        for (int i = 0; i < result.length(); i++) {
            JSONObject message = result.optJSONObject(i);
            if (message == null) continue;
            String role = message.optString("role");
            if ("assistant".equals(role)) {
                JSONArray calls = message.optJSONArray("tool_calls");
                if (calls != null) {
                    for (int j = 0; j < calls.length(); j++) {
                        JSONObject call = calls.optJSONObject(j);
                        if (call != null) pending.add(call.optString("id"));
                    }
                }
            } else if ("tool".equals(role)) {
                String id = message.optString("tool_call_id");
                assertTrue("orphan tool result " + id, pending.remove(id));
                lastToolId = id;
            }
        }
        assertFalse("last tool pair was cut", lastToolId.isEmpty());
        assertEquals("call_19", lastToolId);
    }

    @Test
    public void keepsImagesInsteadOfSilentlyStrippingThem() throws Exception {
        JSONArray messages = new JSONArray();
        messages.put(system("system"));
        messages.put(user("goal"));
        JSONObject imageMessage = new JSONObject();
        imageMessage.put("role", "user");
        JSONArray content = new JSONArray();
        JSONObject text = new JSONObject();
        text.put("type", "text");
        text.put("text", "old screenshot");
        content.put(text);
        JSONObject image = new JSONObject();
        image.put("type", "image_url");
        JSONObject url = new JSONObject();
        url.put("url", "data:image/png;base64," + repeat("A", 40_000));
        image.put("image_url", url);
        content.put(image);
        imageMessage.put("content", content);
        messages.put(imageMessage);
        messages.put(assistant("done"));

        JSONArray result = AgentContextBudget.fit(messages, new JSONArray(),
                4_000, 1_000, "");

        assertTrue("image must not be silently stripped",
                result.toString().contains("image_url"));
    }


    @Test
    public void keepsLastImageEvenWhenManyNewerTextMessagesExist() throws Exception {
        JSONArray messages = new JSONArray();
        messages.put(system("system"));
        messages.put(user("goal"));
        JSONObject imageMessage = new JSONObject();
        imageMessage.put("role", "user");
        JSONArray content = new JSONArray();
        JSONObject text = new JSONObject();
        text.put("type", "text");
        text.put("text", "photo");
        content.put(text);
        JSONObject image = new JSONObject();
        image.put("type", "image_url");
        JSONObject url = new JSONObject();
        url.put("url", "data:image/jpeg;base64," + repeat("A", 40_000));
        image.put("image_url", url);
        content.put(image);
        imageMessage.put("content", content);
        messages.put(imageMessage);
        for (int i = 0; i < 30; i++) {
            messages.put(assistant("later assistant " + i + " " + repeat("x", 80)));
            messages.put(user("later user " + i + " " + repeat("y", 80)));
        }

        JSONArray result = AgentContextBudget.fit(messages, new JSONArray(),
                4_000, 1_000, "");

        assertTrue("last image must be pinned",
                result.toString().contains("image_url"));
    }

    @Test
    public void includesDeterministicSummaryOfDroppedSteps() throws Exception {
        JSONArray messages = new JSONArray();
        messages.put(system("system"));
        messages.put(user("goal"));
        for (int i = 0; i < 12; i++) {
            messages.put(assistant("assistant step " + i + " " + repeat("x", 80)));
            messages.put(user("user step " + i + " " + repeat("y", 80)));
        }
        messages.put(assistant("final"));

        JSONArray result = AgentContextBudget.fit(messages, new JSONArray(),
                4_000, 1_000, "");

        assertTrue(containsText(result, "Сокращённые шаги"));
        assertTrue(containsText(result, "assistant step"));
    }

    @Test
    public void modelSummaryCanReplaceDeterministicSummary() throws Exception {
        JSONArray messages = new JSONArray();
        messages.put(system("system"));
        messages.put(user("goal"));
        for (int i = 0; i < 12; i++) {
            messages.put(assistant("assistant step " + i + " " + repeat("x", 80)));
            messages.put(user("user step " + i + " " + repeat("y", 80)));
        }
        messages.put(assistant("final"));

        JSONArray result = AgentContextBudget.fit(messages, new JSONArray(),
                4_000, 1_000, "");
        String deterministic = AgentContextBudget.summaryText(result);
        assertTrue(deterministic.length() > 0);

        AgentContextBudget.replaceSummary(result, "структурная сводка");
        assertTrue(containsText(result, "структурная сводка"));
    }

    @Test
    public void transcriptContainsConversationAndSkipsSystem() throws Exception {
        JSONArray messages = new JSONArray();
        messages.put(system("secret system prompt"));
        messages.put(user("hello"));
        messages.put(assistantCall("call_1", "terminal_exec", "{\"command\":\"pwd\"}"));
        messages.put(tool("call_1", "result text"));

        String transcript = AgentContextBudget.transcript(messages, 4_000);

        assertTrue(transcript.contains("hello"));
        assertTrue(transcript.contains("terminal_exec"));
        assertTrue(transcript.contains("result text"));
        assertFalse(transcript.contains("secret system prompt"));
    }

    @Test
    public void contextPercentUsesShareOfUsableBudget() {
        int limit = AgentContextBudget.limitForPercent(32_000, 4_000, 70);
        assertEquals(17_850, AgentContextBudget.budget(limit, 4_000));
    }

    @Test
    public void imageTokenEstimateDoesNotCountBase64AsText() throws Exception {
        JSONArray messages = new JSONArray();
        messages.put(system("system"));
        JSONObject user = new JSONObject();
        user.put("role", "user");
        JSONArray content = new JSONArray();
        JSONObject text = new JSONObject();
        text.put("type", "text");
        text.put("text", "what is this");
        content.put(text);
        JSONObject image = new JSONObject();
        image.put("type", "image_url");
        JSONObject url = new JSONObject();
        url.put("url", "data:image/jpeg;base64," + repeat("A", 200_000));
        image.put("image_url", url);
        content.put(image);
        user.put("content", content);
        messages.put(user);

        int estimate = AgentContextBudget.estimate(messages, new JSONArray());
        assertTrue("estimate=" + estimate, estimate < 10_000);
    }

    private static boolean containsText(JSONArray messages, String needle) {
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) continue;
            if (message.optString("content", "").contains(needle)) return true;
        }
        return false;
    }

    private static JSONObject system(String text) throws Exception {
        JSONObject message = new JSONObject();
        message.put("role", "system");
        message.put("content", text);
        return message;
    }

    private static JSONObject user(String text) throws Exception {
        JSONObject message = new JSONObject();
        message.put("role", "user");
        message.put("content", text);
        return message;
    }

    private static JSONObject assistant(String text) throws Exception {
        JSONObject message = new JSONObject();
        message.put("role", "assistant");
        message.put("content", text);
        return message;
    }

    private static JSONObject assistantCall(String id, String name, String args)
            throws Exception {
        JSONObject function = new JSONObject();
        function.put("name", name);
        function.put("arguments", args);
        JSONObject call = new JSONObject();
        call.put("id", id);
        call.put("type", "function");
        call.put("function", function);
        JSONArray calls = new JSONArray();
        calls.put(call);
        JSONObject message = new JSONObject();
        message.put("role", "assistant");
        message.put("content", JSONObject.NULL);
        message.put("tool_calls", calls);
        return message;
    }

    private static JSONObject tool(String id, String text) throws Exception {
        JSONObject message = new JSONObject();
        message.put("role", "tool");
        message.put("tool_call_id", id);
        message.put("content", text);
        return message;
    }

    private static String repeat(String value, int count) {
        StringBuilder out = new StringBuilder(value.length() * count);
        for (int i = 0; i < count; i++) out.append(value);
        return out.toString();
    }
}
