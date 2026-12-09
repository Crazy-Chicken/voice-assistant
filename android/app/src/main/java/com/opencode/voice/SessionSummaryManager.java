package com.opencode.voice;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Refreshes a compact model-generated summary for older chat turns. It runs
 * asynchronously after a response and never blocks the current answer.
 */
public final class SessionSummaryManager {
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Set<String> RUNNING = new HashSet<>();
    private static final int MIN_MESSAGES = 30;
    private static final int KEEP_RECENT = 8;
    private static final int MIN_NEW_MESSAGES = 10;

    private SessionSummaryManager() {
    }

    public static void maybeSummarize(Context context, ChatStore chatStore, String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) return;
        synchronized (RUNNING) {
            if (RUNNING.contains(sessionId)) return;
            RUNNING.add(sessionId);
        }
        Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            try {
                summarize(app, chatStore, sessionId);
            } catch (Exception ignored) {
                // summary is best effort
            } finally {
                synchronized (RUNNING) {
                    RUNNING.remove(sessionId);
                }
            }
        });
    }

    private static void summarize(Context context, ChatStore chatStore, String sessionId)
            throws Exception {
        ChatStore.Session session = chatStore.get(sessionId);
        if (session == null || session.messages.size() < MIN_MESSAGES) return;
        int end = session.messages.size() - KEEP_RECENT;
        if (end <= session.summaryUpTo) return;
        if (end - session.summaryUpTo < MIN_NEW_MESSAGES) return;

        StringBuilder transcript = new StringBuilder();
        List<ChatStore.Message> messages = session.messages;
        int coveredUpTo = session.summaryUpTo;
        for (int i = session.summaryUpTo; i < end; i++) {
            ChatStore.Message message = messages.get(i);
            if (!"user".equals(message.role) && !"assistant".equals(message.role)) continue;
            String text = message.content == null ? "" : message.content
                    .replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) continue;
            if (text.length() > 700) text = text.substring(0, 700) + "…";
            transcript.append("user".equals(message.role) ? "Пользователь: " : "Ассистент: ")
                    .append(text).append('\n');
            coveredUpTo = i + 1;
            if (transcript.length() > 10_000) break;
        }
        if (transcript.length() < 80) return;

        ProviderStore.Provider provider = new ProviderStore(context).active();
        if (provider == null || provider.key == null || provider.key.trim().isEmpty()
                || ProviderClient.normalizeBaseUrl(provider.baseUrl).isEmpty()
                || ProviderClient.apiModel(provider).isEmpty()) {
            return;
        }

        JSONArray request = new JSONArray();
        JSONObject system = new JSONObject();
        system.put("role", "system");
        system.put("content", "Сожми предыдущую часть диалога для памяти ассистента. "
                + "Сохрани факты, решения, имена, пути файлов, незавершённые задачи и "
                + "важные предпочтения пользователя. Не добавляй вымысел. Пиши кратко, "
                + "до 2000 символов, без вступлений.");
        request.put(system);
        JSONObject user = new JSONObject();
        user.put("role", "user");
        user.put("content", transcript.toString());
        request.put(user);

        ProviderClient.Result result = ProviderClient.chat(provider, request, sessionId,
                0.2f, null, null);
        String summary = result.text == null ? "" : result.text.trim();
        if (summary.isEmpty()) return;
        if (summary.length() > 4_000) summary = summary.substring(0, 4_000) + "…";
        chatStore.updateSummary(sessionId, summary, coveredUpTo);
    }
}
