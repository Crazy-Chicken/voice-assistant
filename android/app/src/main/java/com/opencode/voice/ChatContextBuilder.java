package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * Builds the model context with a compact local summary of older turns and
 * trimming for very large messages. This keeps long chats inside a reasonable
 * token budget without an extra summarization request.
 */
public final class ChatContextBuilder {
    private static final int MAX_RECENT_MESSAGES = 24;
    private static final int SUMMARY_MESSAGES = 20;
    private static final int MAX_MESSAGE_CHARS = 8_000;
    private static final int MAX_SUMMARY_CHARS = 4_500;
    private static final int DEFAULT_CONTEXT_LIMIT = 32_000;
    private static final int TOOL_RESERVE_TOKENS = 2_500;

    private ChatContextBuilder() {
    }

    public static JSONArray build(Context context, ChatStore chatStore,
                                  ProviderStore.Provider provider,
                                  String sessionId, Object lastUserContent,
                                  boolean voiceMode) {
        return build(context, chatStore, provider, sessionId, lastUserContent,
                voiceMode, false);
    }

    public static JSONArray build(Context context, ChatStore chatStore,
                                  ProviderStore.Provider provider,
                                  String sessionId, Object lastUserContent,
                                  boolean voiceMode, boolean freshContext) {
        ChatStore.Session session = chatStore.get(sessionId);
        if (session == null) return null;
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice",
                Context.MODE_PRIVATE);
        try {
            JSONArray messages = new JSONArray();
            JSONObject system = new JSONObject();
            system.put("role", "system");
            String systemText = Prompts.systemPrompt(
                    prefs.getString("responseStyle", "default"),
                    prefs.getString("customInstruction", ""),
                    voiceMode);
            system.put("content", systemText);
            messages.put(system);

            if (freshContext) {
                JSONObject message = new JSONObject();
                message.put("role", "user");
                message.put("content", lastUserContent == null
                        ? "" : lastUserContent);
                messages.put(message);
                return messages;
            }

            int contextLimit = provider != null && provider.contextLimit > 0
                    ? provider.contextLimit : DEFAULT_CONTEXT_LIMIT;
            int outputLimit = provider != null && provider.outputLimit > 0
                    ? Math.min(provider.outputLimit, 8_000) : 4_000;
            int budget = Math.max(4_000, contextLimit - outputLimit - TOOL_RESERVE_TOKENS);
            int used = estimateTokens(systemText) + 500;

            List<ChatStore.Message> history = session.messages;
            int recentStart = history.size();
            for (int i = history.size() - 1; i >= 0; i--) {
                ChatStore.Message item = history.get(i);
                if (!"user".equals(item.role) && !"assistant".equals(item.role)) continue;
                int tokens = 600;
                if (!(i == history.size() - 1 && lastUserContent != null)) {
                    tokens = estimateTokens(trim(item.content));
                }
                if (recentStart < history.size()
                        && used + tokens > budget - 1_200) {
                    break;
                }
                used += tokens;
                recentStart = i;
                if (history.size() - recentStart >= MAX_RECENT_MESSAGES) break;
            }
            if (recentStart >= history.size() && !history.isEmpty()) {
                recentStart = history.size() - 1;
            }

            String summary = session.summary == null ? "" : session.summary.trim();
            if (!summary.isEmpty()) {
                int summaryUpTo = Math.min(session.summaryUpTo, history.size());
                if (summaryUpTo > recentStart) recentStart = summaryUpTo;
                if (recentStart >= history.size() && !history.isEmpty()) {
                    recentStart = history.size() - 1;
                }
                JSONObject memory = new JSONObject();
                memory.put("role", "system");
                String memoryText = "Краткое резюме предыдущей части диалога "
                        + "(сжато моделью):\n" + summary;
                memory.put("content", memoryText);
                messages.put(memory);
                used += estimateTokens(memoryText);
            } else {
                summary = summarize(history, recentStart);
                if (!summary.isEmpty()) {
                    JSONObject memory = new JSONObject();
                    memory.put("role", "system");
                    String memoryText = "Краткий контекст предыдущей части диалога "
                            + "(сжато, может быть неполным):\n" + summary;
                    memory.put("content", memoryText);
                    messages.put(memory);
                    used += estimateTokens(memoryText);
                }
            }

            for (int i = recentStart; i < history.size(); i++) {
                ChatStore.Message item = history.get(i);
                if (!"user".equals(item.role) && !"assistant".equals(item.role)) continue;
                JSONObject message = new JSONObject();
                message.put("role", item.role);
                if (lastUserContent != null && i == history.size() - 1
                        && "user".equals(item.role)) {
                    message.put("content", lastUserContent);
                } else {
                    message.put("content", trim(item.content));
                }
                messages.put(message);
            }
            return messages;
        } catch (Exception e) {
            return null;
        }
    }

    private static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        return Math.max(1, text.length() / 3);
    }

    private static String summarize(List<ChatStore.Message> history, int endExclusive) {
        if (endExclusive <= 0) return "";
        int start = Math.max(0, endExclusive - SUMMARY_MESSAGES);
        StringBuilder out = new StringBuilder();
        for (int i = start; i < endExclusive; i++) {
            ChatStore.Message message = history.get(i);
            if (!"user".equals(message.role) && !"assistant".equals(message.role)) continue;
            String text = message.content == null ? "" : message.content
                    .replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) continue;
            if (text.length() > 260) text = text.substring(0, 260) + "…";
            out.append("user".equals(message.role) ? "Пользователь: " : "Ассистент: ")
                    .append(text).append('\n');
            if (out.length() >= MAX_SUMMARY_CHARS) break;
        }
        if (out.length() > MAX_SUMMARY_CHARS) {
            out.setLength(MAX_SUMMARY_CHARS);
            out.append("…");
        }
        return out.toString().trim();
    }

    private static String trim(String text) {
        String value = text == null ? "" : text;
        if (value.length() <= MAX_MESSAGE_CHARS) return value;
        int tail = 1_500;
        return value.substring(0, MAX_MESSAGE_CHARS - tail)
                + "\n…[часть сообщения обрезана для контекста]…\n"
                + value.substring(value.length() - tail);
    }
}
