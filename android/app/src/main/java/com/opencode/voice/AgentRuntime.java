package com.opencode.voice;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Process-wide executor for text agent runs. The foreground AgentService keeps
 * the process alive while the Activity is in the background.
 */
public final class AgentRuntime {
    public interface UiListener extends AgentEngine.Listener {
        default void onFinished(ProviderClient.Result result, String error) {
        }
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean CANCEL = new AtomicBoolean(false);
    private static volatile boolean running;
    private static volatile String activeRunId = "";
    private static volatile UiListener uiListener;

    private AgentRuntime() {
    }

    public static boolean isRunning() {
        return running;
    }

    public static String activeRunId() {
        return activeRunId;
    }

    public static void setUiListener(UiListener listener) {
        uiListener = listener;
    }

    public static void clearUiListener(UiListener listener) {
        if (uiListener == listener) uiListener = null;
    }

    public static void cancel() {
        CANCEL.set(true);
        AgentService.update("Останавливаю агента...");
    }

    public static boolean start(Context context,
                                ProviderStore.Provider provider,
                                JSONArray messages, String sessionId,
                                float temperature, int maxSteps,
                                AgentRunStore.Run run,
                                AgentRunStore store,
                                ChatStore chatStore,
                                PermissionManager.Prompt permissionPrompt,
                                UiListener listener,
                                boolean resume) {
        synchronized (AgentRuntime.class) {
            if (running) return false;
            running = true;
            CANCEL.set(false);
            activeRunId = run == null ? "" : run.id;
            uiListener = listener;
        }
        Context app = context.getApplicationContext();
        if (run != null) {
            AgentService.start(app, run.sessionId, run.goal);
        }
        EXECUTOR.execute(() -> runTask(app, provider, messages, sessionId, temperature,
                maxSteps, run, store, chatStore, permissionPrompt, resume));
        return true;
    }

    private static void runTask(Context context,
                                ProviderStore.Provider provider,
                                JSONArray messages, String sessionId,
                                float temperature, int maxSteps,
                                AgentRunStore.Run run,
                                AgentRunStore store,
                                ChatStore chatStore,
                                PermissionManager.Prompt permissionPrompt,
                                boolean resume) {
        AgentEngine.Listener engineListener = new AgentEngine.Listener() {
            @Override
            public void onStatus(String text) {
                AgentService.update(text);
                UiListener listener = uiListener;
                if (listener != null) listener.onStatus(text);
            }

            @Override
            public void onRunChanged(AgentRunStore.Run changed) {
                if (changed != null && changed.isActive()) {
                    AgentService.update("Агент: " + changed.steps + " шаг.");
                }
                UiListener listener = uiListener;
                if (listener != null) listener.onRunChanged(changed);
            }

            @Override
            public void onToken(String text) {
                UiListener listener = uiListener;
                if (listener != null) listener.onToken(text);
            }

            @Override
            public void onTokenReset() {
                UiListener listener = uiListener;
                if (listener != null) listener.onTokenReset();
            }
        };

        ProviderClient.Result result = null;
        String error = "";
        try {
            result = AgentEngine.runAgent(context, provider, messages, sessionId,
                    temperature, maxSteps, run, store, permissionPrompt,
                    engineListener, CANCEL, resume);
        } catch (Exception e) {
            error = ProviderClient.friendlyError(e, provider == null ? "" : provider.name);
        }

        final ProviderClient.Result finalResult = result;
        final String finalError = error;
        MAIN.post(() -> {
            if (run != null && chatStore != null) {
                if (finalResult != null && !finalResult.cancelled
                        && !CANCEL.get()) {
                    if (finalResult.attachments != null) {
                        for (ChatAttachment attachment : finalResult.attachments) {
                            chatStore.appendAttachment(sessionId, "user",
                                    "📎 " + attachment.name, attachment);
                        }
                    }
                    chatStore.append(sessionId, "assistant", finalResult.text, run.id);
                    SessionSummaryManager.maybeSummarize(context, chatStore, sessionId);
                    LocalStats.record(context, false,
                            ProviderClient.displayModel(provider),
                            finalResult, 0, true);
                } else if (finalResult != null && finalResult.cancelled) {
                    chatStore.append(sessionId, "assistant", "Задача остановлена.", run.id);
                } else {
                    String text = finalError.isEmpty()
                            ? "Не удалось выполнить задачу." : finalError;
                    chatStore.append(sessionId, "assistant",
                            "Не удалось выполнить задачу: " + text, run.id);
                    LocalStats.record(context, false,
                            ProviderClient.displayModel(provider), null, 0, false);
                }
            }
            if (finalResult != null && finalResult.cancelled) {
                AgentService.finish("Задача остановлена");
            } else if (!finalError.isEmpty()) {
                AgentService.finish("Ошибка: " + finalError);
            } else {
                AgentService.finish("Готово");
            }
            if (run != null) AgentRunPersistence.delete(context, run.id);
            running = false;
            activeRunId = "";
            UiListener listener = uiListener;
            if (listener != null) listener.onFinished(finalResult, finalError);
        });
    }
}
