package com.opencode.voice;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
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
    private static final CopyOnWriteArrayList<UiListener> PERSISTENT =
            new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<UiListener> RUN_LISTENERS =
            new CopyOnWriteArrayList<>();

    private AgentRuntime() {
    }

    public static boolean isRunning() {
        return running;
    }

    public static String activeRunId() {
        return activeRunId;
    }

    public static void setUiListener(UiListener listener) {
        if (listener != null) PERSISTENT.addIfAbsent(listener);
    }

    public static void clearUiListener(UiListener listener) {
        if (listener != null) PERSISTENT.remove(listener);
    }

    static int persistentListenerCountForTest() {
        return PERSISTENT.size();
    }

    static void clearPersistentListenersForTest() {
        PERSISTENT.clear();
    }

    private static Set<UiListener> listeners() {
        LinkedHashSet<UiListener> all = new LinkedHashSet<>(PERSISTENT);
        all.addAll(RUN_LISTENERS);
        return all;
    }

    private static void notifyStatus(String text) {
        for (UiListener listener : listeners()) listener.onStatus(text);
    }

    private static void notifyRunChanged(AgentRunStore.Run run) {
        for (UiListener listener : listeners()) listener.onRunChanged(run);
    }

    private static void notifyToken(String text) {
        for (UiListener listener : listeners()) listener.onToken(text);
    }

    private static void notifyTokenReset() {
        for (UiListener listener : listeners()) listener.onTokenReset();
    }

    private static void notifyFinished(ProviderClient.Result result, String error) {
        for (UiListener listener : listeners()) listener.onFinished(result, error);
    }

    public static void cancel() {
        CANCEL.set(true);
        AgentEngine.cancelBackground();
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
        return start(context, provider, messages, sessionId, temperature, maxSteps,
                run, store, chatStore, permissionPrompt, listener, resume, false, 0, true);
    }

    public static boolean startVoice(Context context,
                                     ProviderStore.Provider provider,
                                     JSONArray messages, String sessionId,
                                     float temperature, int maxSteps,
                                     AgentRunStore.Run run,
                                     AgentRunStore store,
                                     ChatStore chatStore,
                                     PermissionManager.Prompt permissionPrompt,
                                     UiListener listener,
                                     long audioMs) {
        return start(context, provider, messages, sessionId, temperature, maxSteps,
                run, store, chatStore, permissionPrompt, listener, false, true, audioMs, true);
    }

    /** Voice turn in an existing foreground service; do not start AgentService. */
    public static boolean startVoiceHeadless(Context context,
                                             ProviderStore.Provider provider,
                                             JSONArray messages, String sessionId,
                                             float temperature, int maxSteps,
                                             AgentRunStore.Run run,
                                             AgentRunStore store,
                                             ChatStore chatStore,
                                             PermissionManager.Prompt permissionPrompt,
                                             UiListener listener,
                                             long audioMs) {
        return start(context, provider, messages, sessionId, temperature, maxSteps,
                run, store, chatStore, permissionPrompt, listener, false, true, audioMs, false);
    }

    private static boolean start(Context context,
                                 ProviderStore.Provider provider,
                                 JSONArray messages, String sessionId,
                                 float temperature, int maxSteps,
                                 AgentRunStore.Run run,
                                 AgentRunStore store,
                                 ChatStore chatStore,
                                 PermissionManager.Prompt permissionPrompt,
                                 UiListener listener,
                                 boolean resume,
                                 boolean voice,
                                 long audioMs,
                                 boolean startService) {
        synchronized (AgentRuntime.class) {
            if (running) return false;
            running = true;
            CANCEL.set(false);
            activeRunId = run == null ? "" : run.id;
            RUN_LISTENERS.clear();
            if (listener != null) RUN_LISTENERS.add(listener);
        }
        Context app = context.getApplicationContext();
        if (run != null && startService) {
            AgentService.start(app, run.sessionId, run.goal);
        }
        EXECUTOR.execute(() -> runTask(app, provider, messages, sessionId, temperature,
                maxSteps, run, store, chatStore, permissionPrompt, listener,
                resume, voice, audioMs));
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
                                UiListener runListener,
                                boolean resume,
                                boolean voice,
                                long audioMs) {
        AgentEngine.Listener engineListener = new AgentEngine.Listener() {
            @Override
            public void onStatus(String text) {
                AgentService.update(text);
                notifyStatus(text);
            }

            @Override
            public void onRunChanged(AgentRunStore.Run changed) {
                if (changed != null && changed.isActive()) {
                    AgentService.update("Агент: " + changed.steps + " шаг.");
                }
                notifyRunChanged(changed);
            }

            @Override
            public void onToken(String text) {
                notifyToken(text);
            }

            @Override
            public void onTokenReset() {
                notifyTokenReset();
            }
        };

        ProviderClient.Result result = null;
        String error = "";
        try {
            result = AgentEngine.runAgent(context, provider, messages, sessionId,
                    temperature, maxSteps, run, store, permissionPrompt,
                    engineListener, CANCEL, resume, voice);
        } catch (Exception e) {
            error = ProviderClient.friendlyError(e, provider == null ? "" : provider.name);
        } finally {
            TerminalManager.get(context).closeAgentShell();
        }

        final ProviderClient.Result finalResult = result;
        final String finalError = error;
        MAIN.post(() -> {
            if (chatStore != null) {
                String runId = run == null ? "" : run.id;
                if (finalResult != null && !finalResult.cancelled
                        && !CANCEL.get()) {
                    if (finalResult.attachments != null) {
                        for (ChatAttachment attachment : finalResult.attachments) {
                            chatStore.appendAttachment(sessionId, "user",
                                    "📎 " + attachment.name, attachment);
                        }
                    }
                    chatStore.append(sessionId, "assistant", finalResult.text, runId);
                    SessionSummaryManager.maybeSummarize(context, chatStore, sessionId);
                    LocalStats.record(context, voice,
                            ProviderClient.displayModel(provider),
                            finalResult, audioMs, true);
                } else if (finalResult != null && finalResult.cancelled) {
                    chatStore.append(sessionId, "assistant", "Задача остановлена.", runId);
                } else {
                    String text = finalError.isEmpty()
                            ? "Не удалось выполнить задачу." : finalError;
                    chatStore.append(sessionId, "assistant",
                            "Не удалось выполнить задачу: " + text, runId);
                    LocalStats.record(context, voice,
                            ProviderClient.displayModel(provider), null, audioMs, false);
                }
            }
            if (finalResult != null && finalResult.cancelled) {
                AgentService.finish("Задача остановлена");
            } else if (!finalError.isEmpty()) {
                AgentService.finish("Ошибка: " + finalError);
            } else if (AgentEngine.hasBackgroundWork()) {
                AgentService.update("Фоновые помощники продолжают работу");
            } else {
                AgentService.finish("Готово");
            }
            if (run != null) AgentRunPersistence.delete(context, run.id);
            running = false;
            activeRunId = "";
            notifyFinished(finalResult, finalError);
            if (runListener != null) RUN_LISTENERS.remove(runListener);
        });
    }
}
