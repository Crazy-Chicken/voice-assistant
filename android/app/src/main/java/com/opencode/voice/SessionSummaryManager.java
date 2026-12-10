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
    private static final int MIN_MESSAGES = 12;
    private static final int KEEP_RECENT = 12;
    private static final int MIN_NEW_MESSAGES = 6;
    private static final int DEFAULT_CONTEXT = 32_000;
    private static final double COMPACT_RATIO = 0.55;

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
                summarize(app, chatStore, sessionId, false);
            } catch (Exception ignored) {
                // summary is best effort
            } finally {
                synchronized (RUNNING) {
                    RUNNING.remove(sessionId);
                }
            }
        });
    }

    /**
     * Manual /compact. Returns a user-facing result; may block, so call it off
     * the UI thread.
     */
    public static String compactNow(Context context, ChatStore chatStore, String sessionId) {
        if (chatStore == null || chatStore.get(sessionId) == null) {
            return "Диалог не найден.";
        }
        synchronized (RUNNING) {
            if (RUNNING.contains(sessionId)) return "Сжатие уже выполняется.";
            RUNNING.add(sessionId);
        }
        try {
            return summarize(context.getApplicationContext(), chatStore, sessionId, true);
        } catch (Exception e) {
            return "Не удалось сжать контекст: "
                    + (e.getMessage() == null ? e.toString() : e.getMessage());
        } finally {
            synchronized (RUNNING) {
                RUNNING.remove(sessionId);
            }
        }
    }

    private static String summarize(Context context, ChatStore chatStore, String sessionId,
                                    boolean force) throws Exception {
        ChatStore.Session session = chatStore.get(sessionId);
        if (session == null) return "Диалог не найден.";
        if (session.messages.size() < MIN_MESSAGES) {
            return force ? "Пока слишком мало сообщений для сжатия." : "";
        }
        ProviderStore.Provider provider = new ProviderStore(context).active();
        if (provider == null || provider.key == null || provider.key.trim().isEmpty()
                || ProviderClient.normalizeBaseUrl(provider.baseUrl).isEmpty()
                || ProviderClient.apiModel(provider).isEmpty()) {
            return force ? "Сжатие требует настроенного провайдера и ключа." : "";
        }
        int contextLimit = provider.contextLimit > 0
                ? provider.contextLimit : DEFAULT_CONTEXT;
        if (!force && estimateTokens(session.messages) < contextLimit * COMPACT_RATIO) return "";
        int end = session.messages.size() - KEEP_RECENT;
        if (end <= session.summaryUpTo) {
            return force ? "Свежая часть уже сжата, новых старых сообщений нет." : "";
        }
        if (!force && end - session.summaryUpTo < MIN_NEW_MESSAGES) return "";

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
        if (transcript.length() < 80) {
            return force ? "Недостаточно текста для сжатия." : "";
        }

        JSONArray request = new JSONArray();
        JSONObject system = new JSONObject();
        system.put("role", "system");
        system.put("content", "Сожми предыдущую часть диалога для памяти ассистента. "
                + "Верни структурированную сводку в Markdown:\n"
                + "## Цель\n## Решения\n## Завершено\n## Активно\n"
                + "## Блокеры\n## Файлы и артефакты\n## Следующий шаг\n"
                + "Сохрани факты, имена, пути и незавершённые задачи. Не добавляй вымысел. "
                + "Пиши кратко, до 3000 символов, без вступлений.");
        request.put(system);
        JSONObject user = new JSONObject();
        user.put("role", "user");
        user.put("content", transcript.toString());
        request.put(user);

        ProviderClient.Result result = ProviderClient.chat(provider, request, sessionId,
                0.2f, null, null);
        String summary = result.text == null ? "" : result.text.trim();
        if (summary.isEmpty()) {
            return force ? "Модель вернула пустую сводку." : "";
        }
        if (summary.length() > 6_000) summary = summary.substring(0, 6_000) + "…";
        chatStore.updateSummary(sessionId, summary, coveredUpTo);
        return "Контекст сжат: " + coveredUpTo + " из " + session.messages.size()
                + " сообщений, свежих оставлено " + Math.max(0, session.messages.size() - coveredUpTo) + ".";
    }

    private static long estimateTokens(List<ChatStore.Message> messages) {
        long total = 0;
        for (ChatStore.Message message : messages) {
            total += TokenEstimator.estimateWithOverhead(message.content);
        }
        return total;
    }
}
