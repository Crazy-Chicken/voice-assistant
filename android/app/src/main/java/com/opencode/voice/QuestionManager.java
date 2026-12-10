package com.opencode.voice;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Asks the user a clarifying question and waits for an answer. Pending
 * questions are persisted so a process restart can mark them interrupted.
 */
public final class QuestionManager {
    public static final String ACTION_ANSWER = "com.opencode.voice.question.ANSWER";
    public static final String EXTRA_REQUEST_ID = "question_request_id";
    public static final String EXTRA_ANSWER = "question_answer";
    public static final String EXTRA_NOTIFICATION_ID = "question_notification_id";

    private static final ConcurrentHashMap<String, Callback> PENDING =
            new ConcurrentHashMap<>();
    private static final long TIMEOUT_MS = 180_000;

    public interface Prompt {
        void ask(Request request, Callback callback);

        default void cancel(Request request) {
        }
    }

    public interface Callback {
        void resolve(String answer);
    }

    public static final class Request {
        public final String id;
        public final String question;
        public final List<String> options;

        private Request(String question, List<String> options) {
            this.id = "q_" + UUID.randomUUID().toString().replace("-", "");
            this.question = question == null ? "" : question.trim();
            this.options = options == null ? new ArrayList<>() : new ArrayList<>(options);
        }
    }

    private QuestionManager() {
    }

    public static void register(String id, Callback callback) {
        if (id == null || callback == null) return;
        PENDING.put(id, callback);
    }

    public static void unregister(String id) {
        if (id != null) PENDING.remove(id);
    }

    public static void resolve(String id, String answer) {
        if (id == null) return;
        Callback callback = PENDING.remove(id);
        if (callback != null) callback.resolve(answer == null ? "" : answer);
    }

    public static String ask(Context context, Prompt prompt,
                             AgentRunStore.Run run, AgentRunStore store,
                             AtomicBoolean cancelled,
                             String question, List<String> options) {
        if (question == null || question.trim().isEmpty()) {
            return "TOOL_ERROR: пустой вопрос";
        }
        if (prompt == null) {
            return "TOOL_ERROR: вопрос недоступен без UI";
        }
        Request request = new Request(question, options);
        AppDatabase database = AppDatabase.get(context);
        database.beginQuestionRequest(request.id,
                run == null ? "" : run.id,
                run == null ? "" : run.sessionId,
                request.question, joinOptions(request.options));
        CountDownLatch latch = new CountDownLatch(1);
        String[] answer = {""};
        AtomicBoolean resolved = new AtomicBoolean(false);

        if (run != null && store != null) {
            run.status = AgentRunStore.STATUS_WAITING;
            store.addEvent(run, "question", request.question);
        }

        register(request.id, value -> {
            if (!resolved.compareAndSet(false, true)) return;
            answer[0] = value == null ? "" : value.trim();
            latch.countDown();
        });
        prompt.ask(request, value -> resolve(request.id, value));

        boolean answered = false;
        try {
            while (!latch.await(200, TimeUnit.MILLISECONDS)) {
                if (cancelled != null && cancelled.get()) break;
            }
            answered = latch.getCount() == 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        unregister(request.id);

        if (!answered) {
            String status = cancelled != null && cancelled.get()
                    ? "cancelled" : "timeout";
            database.finishQuestionRequest(request.id, status, "");
            prompt.cancel(request);
            if (run != null && store != null) {
                run.status = AgentRunStore.STATUS_RUNNING;
                store.addEvent(run, "error",
                        "Ответ на вопрос не получен: " + request.question);
            }
            return "TOOL_ERROR: пользователь не ответил на вопрос";
        }

        database.finishQuestionRequest(request.id, "answered", answer[0]);
        if (run != null && store != null) {
            run.status = AgentRunStore.STATUS_RUNNING;
            store.addEvent(run, "question", "Ответ: " + answer[0]);
        }
        if (answer[0].isEmpty()) {
            return "Пользователь не дал ответа.";
        }
        return "Ответ пользователя: " + answer[0];
    }

    private static String joinOptions(List<String> options) {
        if (options == null || options.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String option : options) {
            if (option == null || option.trim().isEmpty()) continue;
            if (out.length() > 0) out.append('\n');
            out.append(option.trim());
        }
        return out.toString();
    }
}
