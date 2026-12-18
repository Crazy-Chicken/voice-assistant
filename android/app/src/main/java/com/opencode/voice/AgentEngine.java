package com.opencode.voice;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Agent loop: model -> tools -> observations -> model until the goal is done
 * or the token/time/cost budget is exhausted.
 */
public final class AgentEngine {
    private static String stringField(JSONObject object, String key, String fallback) {
        if (object == null) return fallback;
        Object value = object.opt(key);
        return value instanceof String ? (String) value : fallback;
    }

    public interface Listener {
        void onStatus(String text);

        default void onRunChanged(AgentRunStore.Run run) {
        }

        default void onToken(String text) {
        }

        default void onTokenReset() {
        }
    }

    private static final ExecutorService BACKGROUND_EXECUTOR =
            Executors.newFixedThreadPool(2);
    private static final List<AtomicBoolean> BACKGROUND_CANCELS =
            java.util.Collections.synchronizedList(new ArrayList<>());
    private static final java.util.concurrent.atomic.AtomicInteger BACKGROUND_COUNT =
            new java.util.concurrent.atomic.AtomicInteger();
    // The primary agent runs until it finishes; defaults live in RunLimits and
    // can be changed in Settings → Лимиты. Chat and subagents keep their own
    // separately configurable bounds.

    private AgentEngine() {
    }

    public static boolean hasBackgroundWork() {
        return BACKGROUND_COUNT.get() > 0;
    }

    public static void cancelBackground() {
        synchronized (BACKGROUND_CANCELS) {
            for (AtomicBoolean flag : BACKGROUND_CANCELS) flag.set(true);
        }
    }

    private static void backgroundStarted(AtomicBoolean cancel) {
        BACKGROUND_CANCELS.add(cancel);
        BACKGROUND_COUNT.incrementAndGet();
        AgentService.update("Фоновые помощники: " + BACKGROUND_COUNT.get());
    }

    private static void backgroundFinished(AtomicBoolean cancel) {
        BACKGROUND_CANCELS.remove(cancel);
        int left = BACKGROUND_COUNT.decrementAndGet();
        if (left > 0) {
            AgentService.update("Фоновые помощники: " + left);
        } else if (!AgentRuntime.isRunning()) {
            AgentService.finish("Фоновые задачи завершены");
        } else {
            AgentService.update("Агент работает...");
        }
    }

    public static ProviderClient.Result run(Context context,
                                            ProviderStore.Provider provider,
                                            JSONArray messages, String sessionId,
                                            float temperature, int maxSteps,
                                            Listener listener) throws Exception {
        return runInternal(context, provider, messages, sessionId, temperature,
                maxSteps, null, null, null, listener, new AtomicBoolean(false), false, false);
    }

    public static ProviderClient.Result runAgent(Context context,
                                                 ProviderStore.Provider provider,
                                                 JSONArray messages, String sessionId,
                                                 float temperature, int maxSteps,
                                                 AgentRunStore.Run run,
                                                 AgentRunStore store,
                                                 PermissionManager.Prompt permissionPrompt,
                                                 Listener listener,
                                                 AtomicBoolean cancelled) throws Exception {
        return runAgent(context, provider, messages, sessionId, temperature, maxSteps,
                run, store, permissionPrompt, listener, cancelled, false, false);
    }

    public static ProviderClient.Result runAgent(Context context,
                                                 ProviderStore.Provider provider,
                                                 JSONArray messages, String sessionId,
                                                 float temperature, int maxSteps,
                                                 AgentRunStore.Run run,
                                                 AgentRunStore store,
                                                 PermissionManager.Prompt permissionPrompt,
                                                 Listener listener,
                                                 AtomicBoolean cancelled,
                                                 boolean resume) throws Exception {
        return runAgent(context, provider, messages, sessionId, temperature, maxSteps,
                run, store, permissionPrompt, listener, cancelled, resume, false);
    }

    public static ProviderClient.Result runAgent(Context context,
                                                 ProviderStore.Provider provider,
                                                 JSONArray messages, String sessionId,
                                                 float temperature, int maxSteps,
                                                 AgentRunStore.Run run,
                                                 AgentRunStore store,
                                                 PermissionManager.Prompt permissionPrompt,
                                                 Listener listener,
                                                 AtomicBoolean cancelled,
                                                 boolean resume,
                                                 boolean voice) throws Exception {
        try {
            return runInternal(context, provider, messages, sessionId, temperature,
                    maxSteps, run, store, permissionPrompt, listener, cancelled, resume, voice);
        } catch (Exception e) {
            if (run != null && store != null) {
                run.status = AgentRunStore.STATUS_FAILED;
                run.error = e.getMessage() == null ? e.toString() : e.getMessage();
                run.resumable = false;
                store.addEvent(run, "error", run.error);
                AgentRunPersistence.delete(context, run.id);
                if (listener != null) listener.onRunChanged(run);
            }
            throw e;
        }
    }

    private static ProviderClient.Result runInternal(Context context,
                                                     ProviderStore.Provider provider,
                                                     JSONArray messages, String sessionId,
                                                     float temperature, int maxSteps,
                                                     AgentRunStore.Run agentRun,
                                                     AgentRunStore store,
                                                     PermissionManager.Prompt permissionPrompt,
                                                     Listener listener,
                                                     AtomicBoolean cancelled,
                                                     boolean resume,
                                                     boolean voice) throws Exception {
        McpManager mcp = new McpManager(context);
        if (listener != null) listener.onStatus("Готовлю инструменты...");
        TerminalManager terminal = TerminalManager.get(context);
        boolean agent = agentRun != null && store != null;
        AgentProfile profile = AgentProfileStore.get(context,
                agent ? agentRun.agentId : AgentProfileStore.ASSISTANT);
        boolean terminalProfile = agent
                && AgentProfileStore.EXECUTOR.equals(profile.id)
                && terminal != null && terminal.isEnabled();
        ToolRegistry registry = terminalProfile
                ? ToolRegistry.from(mcp, terminal)
                : ToolRegistry.from(mcp);
        ToolPolicy.Result policy = terminalProfile
                ? ToolPolicy.resolve(registry, TerminalPreferences.preference(context),
                terminal != null && terminal.canUse())
                : ToolPolicy.resolve(registry, ToolPreference.LOW, false);
        JSONArray tools = registry.jsonTools(profile.allowedTools, policy.tools);
        if (agent) {
            if (cancelled == null) cancelled = new AtomicBoolean(false);
            addAgentTools(tools, profile);
            if (!resume) {
                appendAgentInstructions(messages, "plan".equals(agentRun.mode),
                        agentRun.goal, profile == null ? "" : profile.systemPrompt,
                        policy.hint, terminalProfile);
            }
            agentRun.status = resume ? AgentRunStore.STATUS_RUNNING
                    : AgentRunStore.STATUS_PLANNING;
            agentRun.resumable = true;
            store.addEvent(agentRun, "status",
                    resume ? "Продолжаю задачу" : "Агент запущен");
            if (listener != null) listener.onRunChanged(agentRun);
        }
        int promptTokens = agent && resume ? Math.max(0, agentRun.promptTokens) : 0;
        int completionTokens = agent && resume
                ? Math.max(0, agentRun.completionTokens) : 0;
        int totalTokens = agent && resume ? Math.max(0, agentRun.totalTokens) : 0;
        int toolCalls = 0;
        RunLimits limits = RunLimits.load(context);
        RunBudget agentBudget = RunBudget.agent(limits);
        RunBudget chatBudget = RunBudget.chat(limits);
        int chatSteps = Math.max(1, Math.min(100, limits.chatMaxSteps));
        long runStartedAt = System.currentTimeMillis();
        LoopGuard loopGuard = agent
                ? new LoopGuard(agentBudget.loopRepeatLimit) : null;
        int contextLimit = provider != null
                ? provider.effectiveContextLimit()
                : AgentContextBudget.DEFAULT_CONTEXT_LIMIT;
        int outputLimit = provider != null
                ? provider.effectiveOutputLimit()
                : AgentContextBudget.DEFAULT_OUTPUT_LIMIT;
        int requestContextLimit = AgentContextBudget.limitForPercent(
                contextLimit, outputLimit, limits.contextCompactPercent);
        int contextRecentTokens = limits.contextRecentTokens;
        boolean contextCompactionReported = false;
        if (agent && !resume) {
            store.addEvent(agentRun, "limits", agentBudget.toJson().toString());
        }
        PermissionManager permissions = agent
                ? new PermissionManager(context, permissionPrompt,
                agentRun, store, cancelled)
                : new PermissionManager(context, null, null, null, cancelled);
        ToolGateway gateway = new ToolGateway(context, mcp, permissions, terminal);
        String lastText = "";
        String lastCompactionInput = "";
        String modelCompactionSummary = "";
        int lastCompactionStep = -10;
        double compactionCostUsd = 0;

        if (agent && resume) {
            int repaired = repairIncompleteToolCalls(messages);
            if (repaired > 0) {
                store.addEvent(agentRun, "status",
                        "Восстановлены незавершённые tool calls: " + repaired);
            }
        }
        if (agent) {
            AgentRunPersistence.save(context, agentRun, messages, provider,
                    temperature, maxSteps);
        }
        int baseSteps = agent ? (resume ? agentRun.steps : 0) : 0;

        for (int step = 0; agent || step < chatSteps; step++) {
            if (agent) {
                double costUsd = totalCost(store, agentRun, provider,
                        promptTokens, completionTokens) + compactionCostUsd;
                if (budgetExceeded(runStartedAt, totalTokens, costUsd, agentBudget)) {
                    return finishAgentRun(context, provider, agentRun, store, listener,
                            messages, promptTokens, completionTokens, totalTokens,
                            toolCalls, mcp, compactionCostUsd,
                            "Исчерпан бюджет выполнения "
                                    + "(токены/время/стоимость), а не лимит шагов.", true);
                }
            } else if (chatBudgetExceeded(chatBudget, runStartedAt, totalTokens)) {
                return chatBudgetResult(provider, promptTokens, completionTokens,
                        totalTokens, toolCalls, mcp,
                        "Остановлено: исчерпан бюджет чата "
                                + "(шаги/токены/время).");
            }
            if (cancelled.get()) {
                return cancelledResult(context, provider, agentRun, store, listener);
            }
            if (agent) {
                agentRun.steps = baseSteps + step + 1;
                store.update(agentRun);
            }
            if (listener != null) listener.onStatus("Думаю...");
            if (listener != null) listener.onTokenReset();
            JSONArray requestMessages = AgentContextBudget.fit(messages, tools,
                    requestContextLimit, outputLimit,
                    agentRun == null ? "" : joinPlan(agentRun.plan), context,
                    contextRecentTokens);
            int requestBudget = AgentContextBudget.budget(
                    requestContextLimit, outputLimit);
            if (AgentContextBudget.estimate(requestMessages, tools) > requestBudget) {
                String overflow = "Остановлено: контекст не помещается в окно модели. "
                        + "Изображение или история слишком большие; попроси "
                        + "пользователя уменьшить изображение или начать новый диалог.";
                if (agent) {
                    return finishAgentRun(context, provider, agentRun, store, listener,
                            messages, promptTokens, completionTokens, totalTokens,
                            toolCalls, mcp, compactionCostUsd, overflow, false);
                }
                return chatBudgetResult(provider, promptTokens, completionTokens,
                        totalTokens, toolCalls, mcp, overflow);
            }
            if (agent && requestMessages != messages && !contextCompactionReported) {
                contextCompactionReported = true;
                store.addEvent(agentRun, "status",
                        "Контекст сокращён под лимит модели");
            }
            if (agent) {
                String deterministic = AgentContextBudget.summaryText(requestMessages);
                if (!deterministic.isEmpty()) {
                    String transcript = AgentContextBudget.transcript(messages, 12_000);
                    if (!transcript.isEmpty()
                            && !transcript.equals(lastCompactionInput)
                            && (lastCompactionInput.isEmpty()
                            || step - lastCompactionStep >= 2)) {
                        ProviderClient.Result compacted = CompactionService.summarize(
                                context, provider, modelCompactionSummary,
                                transcript, joinPlan(agentRun.plan), agentRun.goal);
                        lastCompactionInput = transcript;
                        lastCompactionStep = step;
                        if (compacted != null && compacted.text != null
                                && !compacted.text.trim().isEmpty()) {
                            modelCompactionSummary = compacted.text.trim();
                            totalTokens += compacted.totalTokens;
                            compactionCostUsd += compacted.costUsd;
                            store.addEvent(agentRun, "context",
                                    "Сводка контекста обновлена");
                        }
                    }
                    if (!modelCompactionSummary.isEmpty()
                            && transcript.equals(lastCompactionInput)) {
                        AgentContextBudget.replaceSummary(requestMessages,
                                modelCompactionSummary);
                    }
                }
            }
            ProviderClient.Result result = ProviderClient.chatStream(
                    provider, requestMessages, sessionId, temperature, tools,
                    (attempt, attempts, reason) -> {
                        if (listener != null) {
                            listener.onStatus("Повторная попытка " + attempt + "/" + attempts + "...");
                        }
                    }, null, text -> {
                        if (listener != null) listener.onToken(text);
                    });
            promptTokens += result.promptTokens;
            completionTokens += result.completionTokens;
            totalTokens += result.totalTokens;
            toolCalls += result.toolCallsCount;
            if (!result.text.isEmpty()) lastText = result.text;

            if (cancelled.get()) {
                return cancelledResult(context, provider, agentRun, store, listener);
            }

            if (result.toolCallsCount == 0 || result.toolCalls == null) {
                result.promptTokens = promptTokens;
                result.completionTokens = completionTokens;
                result.totalTokens = totalTokens;
                result.toolCallsCount = toolCalls;
                if (result.text.isEmpty()) result.text = lastText;
                if (agent) {
                    agentRun.promptTokens = promptTokens;
                    agentRun.completionTokens = completionTokens;
                    agentRun.totalTokens = totalTokens;
                    agentRun.costUsd = totalCost(store, agentRun, provider,
                            promptTokens, completionTokens) + compactionCostUsd;
                    result.costUsd = agentRun.costUsd;
                    agentRun.lastText = result.text;
                    agentRun.status = AgentRunStore.STATUS_DONE;
                    agentRun.resumable = false;
                    store.addEvent(agentRun, "assistant", result.text);
                    if (listener != null) listener.onRunChanged(agentRun);
                }
                result.attachments = takeAttachments(mcp, agentRun);
                if (agent) AgentRunPersistence.delete(context, agentRun.id);
                return result;
            }

            if (agent) {
                double costUsd = totalCost(store, agentRun, provider,
                        promptTokens, completionTokens) + compactionCostUsd;
                if (budgetExceeded(runStartedAt, totalTokens, costUsd, agentBudget)) {
                    return finishAgentRun(context, provider, agentRun, store, listener,
                            messages, promptTokens, completionTokens, totalTokens,
                            toolCalls, mcp, compactionCostUsd,
                            "Исчерпан бюджет выполнения "
                                    + "(токены/время/стоимость), а не лимит шагов.", true);
                }
            } else if (chatBudgetExceeded(chatBudget, runStartedAt, totalTokens)) {
                return chatBudgetResult(provider, promptTokens, completionTokens,
                        totalTokens, toolCalls, mcp,
                        "Остановлено: исчерпан бюджет чата "
                                + "(шаги/токены/время).");
            }

            JSONObject assistant = new JSONObject();
            assistant.put("role", "assistant");
            assistant.put("content", result.rawMessage == null
                    ? JSONObject.NULL : result.rawMessage.opt("content"));
            assistant.put("tool_calls", result.toolCalls);
            messages.put(assistant);

            for (int i = 0; i < result.toolCalls.length(); i++) {
                if (cancelled.get()) {
                    return cancelledResult(context, provider, agentRun, store, listener);
                }
                JSONObject call = result.toolCalls.optJSONObject(i);
                if (call == null) continue;
                String id = stringField(call, "id", "");
                if (id.isEmpty()) id = "call_" + System.nanoTime();
                JSONObject function = call.optJSONObject("function");
                if (function == null) continue;
                String name = stringField(function, "name", "");
                JSONObject args = new JSONObject();
                String rawArgs = stringField(function, "arguments", "{}");
                try {
                    args = new JSONObject(rawArgs.isEmpty() ? "{}" : rawArgs);
                } catch (Exception ignored) {
                    // the tool will report the missing arguments
                }

                ToolSpec toolSpec = registry.find(name);
                int repeatLimit = loopLimit(toolSpec, agentBudget.loopRepeatLimit);
                if (loopGuard != null
                        && loopGuard.observe(loopSignature(name, args), repeatLimit)) {
                    JSONObject stoppedCall = new JSONObject();
                    try {
                        stoppedCall.put("role", "tool");
                        stoppedCall.put("tool_call_id", id);
                        stoppedCall.put("content", "TOOL_ERROR: вызов не выполнен — "
                                + "обнаружено зацикливание.");
                        messages.put(stoppedCall);
                        for (int k = i + 1; k < result.toolCalls.length(); k++) {
                            JSONObject pending = result.toolCalls.optJSONObject(k);
                            if (pending == null) continue;
                            String pendingId = stringField(pending, "id", "");
                            if (pendingId.isEmpty()) continue;
                            JSONObject pendingResult = new JSONObject();
                            pendingResult.put("role", "tool");
                            pendingResult.put("tool_call_id", pendingId);
                            pendingResult.put("content", "TOOL_ERROR: вызов не выполнен — "
                                    + "run остановлен после обнаружения зацикливания.");
                            messages.put(pendingResult);
                        }
                    } catch (Exception ignored) {
                        // the summary will still use the existing messages
                    }
                    return finishAgentRun(context, provider, agentRun, store, listener,
                            messages, promptTokens, completionTokens, totalTokens,
                            toolCalls, mcp, compactionCostUsd,
                            "Обнаружено зацикливание — вызов "
                                    + name + " запрошен " + repeatLimit
                                    + " раза подряд.", true);
                }

                if (agent && internalAllowed(profile, "agent_update_plan")
                        && "agent_update_plan".equals(name)) {
                    List<String> plan = parsePlan(args);
                    agentRun.plan.clear();
                    agentRun.plan.addAll(plan);
                    agentRun.status = AgentRunStore.STATUS_RUNNING;
                    store.addEvent(agentRun, "plan", joinPlan(plan));
                    if (listener != null) listener.onRunChanged(agentRun);
                    JSONObject toolMessage = new JSONObject();
                    toolMessage.put("role", "tool");
                    toolMessage.put("tool_call_id", id);
                    toolMessage.put("content", "План сохранён: " + joinPlan(plan));
                    messages.put(toolMessage);
                    AgentRunPersistence.save(context, agentRun, messages, provider,
                            temperature, maxSteps);
                    continue;
                }
                if (listener != null) listener.onStatus("Использую инструмент: " + name);
                if (agent) {
                    String argsPreview = args.toString();
                    if (argsPreview.length() > 300) {
                        argsPreview = argsPreview.substring(0, 300) + "…";
                    }
                    store.addEvent(agentRun, "tool", name + " " + argsPreview);
                    agentRun.status = AgentRunStore.STATUS_RUNNING;
                    if (listener != null) listener.onRunChanged(agentRun);
                }
                long toolStartedAt = System.currentTimeMillis();
                long toolCallId = agent
                        ? store.beginToolCall(agentRun, name, args, toolStartedAt) : 0;
                String output;
                if (agent && internalAllowed(profile, "agent_spawn")
                        && "agent_spawn".equals(name)) {
                    output = runSubagent(context, provider, sessionId, temperature,
                            agentRun, store, args, permissionPrompt, listener, cancelled);
                } else if (agent && internalAllowed(profile, "agent_spawn_batch")
                        && "agent_spawn_batch".equals(name)) {
                    output = runExploreBatch(context, provider, sessionId, temperature,
                            agentRun, store, args, listener, cancelled);
                } else if (agent && internalAllowed(profile, "agent_subagent_status")
                        && "agent_subagent_status".equals(name)) {
                    output = subagentStatus(store, agentRun, args);
                } else if (agent && internalAllowed(profile, "agent_question")
                        && "agent_question".equals(name)) {
                    output = askUserQuestion(context, agentRun, store, args,
                            permissionPrompt, cancelled);
                } else {
                    if (toolSpec == null) {
                        output = "TOOL_ERROR: инструмент \"" + name + "\" не найден";
                    } else {
                        output = gateway.execute(toolSpec, args,
                                runStartedAt + (agent
                                        ? agentBudget.maxMs
                                        : chatBudget.maxMs)).text;
                    }
                }
                if (agent) {
                    String toolStatus = output.startsWith("TOOL_ERROR")
                            ? (output.contains("пользователь запретил") ? "denied" : "error")
                            : "ok";
                    store.finishToolCall(toolCallId, output, toolStatus,
                            System.currentTimeMillis());
                }
                if (output.length() > 16_000) {
                    output = output.substring(0, 16_000) + "\n...[обрезано]";
                }
                if (agent && !output.startsWith("TOOL_ERROR")) {
                    addFileArtifact(store, agentRun, name, output);
                }
                if (agent) {
                    String preview = output.length() > 240
                            ? output.substring(0, 240) + "…" : output;
                    store.addEvent(agentRun, output.startsWith("TOOL_ERROR")
                            ? "error" : "result", preview);
                    if (listener != null) listener.onRunChanged(agentRun);
                }
                JSONObject toolMessage = new JSONObject();
                toolMessage.put("role", "tool");
                toolMessage.put("tool_call_id", id);
                toolMessage.put("content", output);
                messages.put(toolMessage);
                if (agent) {
                    AgentRunPersistence.save(context, agentRun, messages, provider,
                            temperature, maxSteps);
                }
            }

            List<VisionAttachment> images = mcp.takeVisionImages();
            if (!images.isEmpty()) {
                JSONObject message = new JSONObject();
                message.put("role", "user");
                JSONArray content = new JSONArray();
                for (VisionAttachment image : images) {
                    if (image.bytes == null || image.bytes.length == 0) continue;
                    JSONObject textPart = new JSONObject();
                    textPart.put("type", "text");
                    textPart.put("text", image.prompt == null || image.prompt.isEmpty()
                            ? "Изображение из файла: " + image.name
                            + ". Опиши, что на нём изображено."
                            : image.prompt);
                    content.put(textPart);
                    JSONObject imagePart = new JSONObject();
                    imagePart.put("type", "image_url");
                    JSONObject imageUrl = new JSONObject();
                    imageUrl.put("url", "data:" + image.mime + ";base64,"
                            + Base64.encodeToString(image.bytes, Base64.NO_WRAP));
                    imagePart.put("image_url", imageUrl);
                    content.put(imagePart);
                }
                if (content.length() > 0) {
                    message.put("content", content);
                    messages.put(message);
                }
            }
            if (agent) {
                AgentRunPersistence.save(context, agentRun, messages, provider,
                        temperature, maxSteps);
            }
        }

        ProviderClient.Result result = new ProviderClient.Result();
        result.text = lastText.isEmpty()
                ? "Не удалось завершить запрос за отведённое число шагов."
                : lastText;
        result.model = ProviderClient.apiModel(provider);
        result.promptTokens = promptTokens;
        result.completionTokens = completionTokens;
        result.totalTokens = totalTokens;
        result.toolCallsCount = toolCalls;
        result.attachments = takeAttachments(mcp, agentRun);
        return result;
    }

    /**
     * After process death a checkpoint can contain an assistant tool_calls
     * message without all tool results. Fill the gaps with UNKNOWN so the model
     * never retries a side effect blindly.
     */
    private static int repairIncompleteToolCalls(JSONArray messages) {
        if (messages == null || messages.length() == 0) return 0;
        java.util.Set<String> answered = new java.util.HashSet<>();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message != null && "tool".equals(message.optString("role", ""))) {
                String id = message.optString("tool_call_id", "");
                if (!id.isEmpty()) answered.add(id);
            }
        }
        JSONArray repairedMessages = new JSONArray();
        int repaired = 0;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) continue;
            repairedMessages.put(message);
            if (!"assistant".equals(message.optString("role", ""))) continue;
            JSONArray calls = message.optJSONArray("tool_calls");
            if (calls == null) continue;
            for (int j = 0; j < calls.length(); j++) {
                JSONObject call = calls.optJSONObject(j);
                if (call == null) continue;
                String id = call.optString("id", "");
                if (id.isEmpty() || answered.contains(id)) continue;
                try {
                    JSONObject tool = new JSONObject();
                    tool.put("role", "tool");
                    tool.put("tool_call_id", id);
                    tool.put("content", "TOOL_ERROR: результат выполнения неизвестен "
                            + "после перезапуска приложения. Не повторяй действие вслепую; "
                            + "сначала проверь фактическое состояние (файл, календарь, "
                            + "уведомление, отправку) и только потом продолжай.");
                    repairedMessages.put(tool);
                    answered.add(id);
                    repaired++;
                } catch (Exception ignored) {
                    // skip malformed tool call
                }
            }
        }
        if (repaired > 0) {
            while (messages.length() > 0) messages.remove(messages.length() - 1);
            for (int i = 0; i < repairedMessages.length(); i++) {
                messages.put(repairedMessages.opt(i));
            }
        }
        return repaired;
    }

    private static ProviderClient.Result cancelledResult(Context context,
                                                         ProviderStore.Provider provider,
                                                         AgentRunStore.Run run,
                                                         AgentRunStore store,
                                                         Listener listener) {
        ProviderClient.Result result = new ProviderClient.Result();
        result.text = "Задача остановлена.";
        result.model = ProviderClient.apiModel(provider);
        result.cancelled = true;
        if (run != null && store != null) {
            run.status = AgentRunStore.STATUS_CANCELLED;
            run.lastText = result.text;
            run.resumable = false;
            store.addEvent(run, "status", result.text);
            AgentRunPersistence.delete(context, run.id);
            if (listener != null) listener.onRunChanged(run);
        }
        return result;
    }

    private static ProviderClient.Result finishAgentRun(Context context,
                                                        ProviderStore.Provider provider,
                                                        AgentRunStore.Run run,
                                                        AgentRunStore store,
                                                        Listener listener,
                                                        JSONArray messages,
                                                        int promptTokens,
                                                        int completionTokens,
                                                        int totalTokens,
                                                        int toolCalls,
                                                        McpManager mcp,
                                                        double compactionCostUsd,
                                                        String reason,
                                                        boolean summarize) {
        ProviderClient.Result summary = summarize
                ? summarizeAgentRun(context, provider, run, messages, reason) : null;
        String text = summary != null && summary.text != null
                && !summary.text.trim().isEmpty()
                ? summary.text.trim() : reason;
        int finalPrompt = promptTokens + (summary == null ? 0 : summary.promptTokens);
        int finalCompletion = completionTokens
                + (summary == null ? 0 : summary.completionTokens);
        int finalTotal = totalTokens + (summary == null ? 0 : summary.totalTokens);
        ProviderClient.Result result = new ProviderClient.Result();
        result.text = text;
        result.model = ProviderClient.apiModel(provider);
        result.promptTokens = finalPrompt;
        result.completionTokens = finalCompletion;
        result.totalTokens = finalTotal;
        result.toolCallsCount = toolCalls;
        result.costUsd = summary == null ? 0 : summary.costUsd;
        result.attachments = takeAttachments(mcp, run);
        if (run != null && store != null) {
            run.promptTokens = finalPrompt;
            run.completionTokens = finalCompletion;
            run.totalTokens = finalTotal;
            run.costUsd = totalCost(store, run, provider,
                    finalPrompt, finalCompletion) + compactionCostUsd;
            result.costUsd = run.costUsd;
            run.lastText = text;
            run.status = AgentRunStore.STATUS_FAILED;
            run.error = reason;
            run.resumable = false;
            store.addEvent(run, "error", reason);
            if (!text.equals(reason)) store.addEvent(run, "assistant", text);
            AgentRunPersistence.delete(context, run.id);
            if (listener != null) listener.onRunChanged(run);
        }
        return result;
    }

    /**
     * One final model turn without tools: the model gets a chance to explain
     * what was completed and what remains after a budget stop. Failure of this
     * turn must not hide the budget reason.
     */
    private static ProviderClient.Result summarizeAgentRun(Context context,
                                                           ProviderStore.Provider provider,
                                                           AgentRunStore.Run run,
                                                           JSONArray messages,
                                                           String reason) {
        if (provider == null || run == null || messages == null) return null;
        try {
            JSONArray fitted = AgentContextBudget.fit(messages, new JSONArray(),
                    provider.effectiveContextLimit(), provider.effectiveOutputLimit(),
                    joinPlan(run.plan), context);
            JSONArray request = new JSONArray(fitted.toString());
            JSONObject user = new JSONObject();
            user.put("role", "user");
            user.put("content", "Выполнение остановлено: " + reason + ". "
                    + "Сформулируй краткий итог: что уже сделано, что осталось, "
                    + "какие файлы/артефакты получены и какой следующий шаг. "
                    + "Не вызывай инструменты.");
            request.put(user);
            ProviderClient.Result result = ProviderClient.chat(provider, request,
                    run.sessionId, 0.2f, new JSONArray(), null);
            if (result == null || result.text == null
                    || result.text.trim().isEmpty()) {
                return null;
            }
            result.text = result.text.trim();
            if (result.text.length() > 6_000) {
                result.text = result.text.substring(0, 6_000) + "…";
            }
            return result;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static ProviderClient.Result chatBudgetResult(ProviderStore.Provider provider,
                                                          int promptTokens,
                                                          int completionTokens,
                                                          int totalTokens,
                                                          int toolCalls,
                                                          McpManager mcp,
                                                          String message) {
        ProviderClient.Result result = new ProviderClient.Result();
        result.text = message;
        result.model = ProviderClient.apiModel(provider);
        result.promptTokens = promptTokens;
        result.completionTokens = completionTokens;
        result.totalTokens = totalTokens;
        result.toolCallsCount = toolCalls;
        result.attachments = takeAttachments(mcp, null);
        return result;
    }

    private static boolean budgetExceeded(long startedAt, int totalTokens,
                                          double costUsd, RunBudget budget) {
        return budget.exceeded(startedAt, totalTokens, costUsd);
    }

    private static boolean chatBudgetExceeded(RunBudget budget, long startedAt,
                                              int totalTokens) {
        return budget.exceeded(startedAt, totalTokens, 0);
    }

    static final class LoopGuard {
        private static final int WINDOW_FACTOR = 3;
        private final int defaultLimit;
        private final java.util.ArrayDeque<String> recent =
                new java.util.ArrayDeque<>();
        private int repeats;

        LoopGuard(int limit) {
            this.defaultLimit = Math.max(2, limit);
        }

        boolean observe(String signature) {
            return observe(signature, defaultLimit);
        }

        boolean observe(String signature, int limit) {
            int effective = Math.max(2, limit);
            String current = signature == null ? "" : signature;
            recent.addLast(current);
            while (recent.size() > effective * WINDOW_FACTOR) {
                recent.removeFirst();
            }
            repeats = 0;
            for (String item : recent) {
                if (item.equals(current)) repeats++;
            }
            return repeats >= effective;
        }
    }

    private static String loopSignature(String name, JSONObject args) {
        try {
            JSONObject normalized = new JSONObject(
                    args == null ? "{}" : args.toString());
            normalized.remove("description");
            normalized.remove("reason");
            return name + "\u0000" + normalized;
        } catch (Exception ignored) {
            return name + "\u0000" + (args == null ? "{}" : args.toString());
        }
    }

    private static int loopLimit(ToolSpec spec, int configured) {
        if (spec != null && spec.idempotent) {
            return Math.min(20, Math.max(configured + 2, configured * 5));
        }
        return configured;
    }

    private static void addAgentTools(JSONArray tools, AgentProfile profile) throws Exception {
        if (internalAllowed(profile, "agent_update_plan")) tools.put(agentPlanTool());
        if (internalAllowed(profile, "agent_spawn")) tools.put(agentSpawnTool());
        if (internalAllowed(profile, "agent_spawn_batch")) tools.put(agentSpawnBatchTool());
        if (internalAllowed(profile, "agent_subagent_status")) {
            tools.put(agentSubagentStatusTool());
        }
        if (internalAllowed(profile, "agent_question")) tools.put(agentQuestionTool());
    }

    private static JSONObject agentQuestionTool() throws Exception {
        JSONObject properties = new JSONObject();
        JSONObject question = new JSONObject();
        question.put("type", "string");
        question.put("description", "Короткий вопрос пользователю");
        properties.put("question", question);
        JSONObject options = new JSONObject();
        options.put("type", "array");
        JSONObject item = new JSONObject();
        item.put("type", "string");
        options.put("items", item);
        options.put("description", "2–4 коротких варианта ответа, если они уместны");
        properties.put("options", options);
        JSONArray required = new JSONArray();
        required.put("question");
        JSONObject parameters = new JSONObject();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", required);
        return toolObject("agent_question",
                "Задать пользователю уточняющий вопрос и дождаться ответа. "
                        + "Используй только когда без ответа нельзя продолжить; "
                        + "лучше дать 2–4 коротких варианта.",
                parameters);
    }

    private static boolean internalAllowed(AgentProfile profile, String name) {
        return profile == null || profile.allowedTools == null
                || profile.allowedTools.contains(name);
    }

    private static JSONObject agentSubagentStatusTool() throws Exception {
        JSONObject properties = new JSONObject();
        JSONObject runId = new JSONObject();
        runId.put("type", "string");
        runId.put("description", "id фонового помощника; если не указан — все помощники текущей задачи");
        properties.put("run_id", runId);
        JSONObject parameters = new JSONObject();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        return toolObject("agent_subagent_status",
                "Проверить фоновых помощников: статус, шаги, токены и готовый итог.",
                parameters);
    }

    private static JSONObject agentSpawnBatchTool() throws Exception {
        JSONObject properties = new JSONObject();
        JSONObject tasks = new JSONObject();
        tasks.put("type", "array");
        tasks.put("description", "До 3 независимых read-only задач для параллельных explore-помощников");
        JSONObject item = new JSONObject();
        item.put("type", "object");
        JSONObject itemProperties = new JSONObject();
        JSONObject task = new JSONObject();
        task.put("type", "string");
        task.put("description", "Что сделать");
        itemProperties.put("task", task);
        JSONObject context = new JSONObject();
        context.put("type", "string");
        context.put("description", "Необязательный контекст");
        itemProperties.put("context", context);
        item.put("properties", itemProperties);
        JSONArray itemRequired = new JSONArray();
        itemRequired.put("task");
        item.put("required", itemRequired);
        tasks.put("items", item);
        properties.put("tasks", tasks);
        JSONArray required = new JSONArray();
        required.put("tasks");
        JSONObject parameters = new JSONObject();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", required);
        return toolObject("agent_spawn_batch",
                "Запустить до трёх read-only explore-помощников параллельно. "
                        + "Используй для независимых исследований; верни их итоги.",
                parameters);
    }

    private static JSONObject agentSpawnTool() throws Exception {
        JSONObject properties = new JSONObject();
        JSONObject type = new JSONObject();
        type.put("type", "string");
        type.put("description", "Тип помощника: explore — только чтение; "
                + "researcher — веб-поиск и сводка; reviewer — проверка результата; "
                + "writer — чтение и создание/перезапись текстовых файлов "
                + "(только в режиме Агент).");
        JSONArray typeValues = new JSONArray();
        typeValues.put("explore");
        typeValues.put("researcher");
        typeValues.put("reviewer");
        typeValues.put("writer");
        type.put("enum", typeValues);
        properties.put("type", type);
        JSONObject task = new JSONObject();
        task.put("type", "string");
        task.put("description", "Что именно должен сделать помощник");
        properties.put("task", task);
        JSONObject context = new JSONObject();
        context.put("type", "string");
        context.put("description", "Необязательный контекст: URI файлов, ссылки, факты");
        properties.put("context", context);
        JSONObject background = new JSONObject();
        background.put("type", "boolean");
        background.put("description", "Запустить в фоне и проверить позже через agent_subagent_status");
        properties.put("background", background);
        JSONArray required = new JSONArray();
        required.put("task");
        JSONObject parameters = new JSONObject();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", required);
        return toolObject("agent_spawn",
                "Запустить вспомогательного агента: explore для независимого read-only "
                        + "исследования или writer для создания/перезаписи текстового файла. "
                        + "writer доступен только в режиме Агент, изменения требуют "
                        + "подтверждения. Помощник вернёт краткий итог.",
                parameters);
    }

    private static JSONObject agentPlanTool() throws Exception {
        JSONObject planProperties = new JSONObject();
        JSONObject items = new JSONObject();
        items.put("type", "array");
        JSONObject itemSchema = new JSONObject();
        itemSchema.put("type", "string");
        items.put("items", itemSchema);
        items.put("description", "Пункты плана по порядку");
        planProperties.put("items", items);
        JSONArray planRequired = new JSONArray();
        planRequired.put("items");
        JSONObject planParameters = new JSONObject();
        planParameters.put("type", "object");
        planParameters.put("properties", planProperties);
        planParameters.put("required", planRequired);
        return toolObject("agent_update_plan",
                "Составить или обновить план выполнения задачи. Вызывай в начале работы и при изменении плана.",
                planParameters);
    }

    private static JSONObject toolObject(String name, String description,
                                         JSONObject parameters) throws Exception {
        JSONObject function = new JSONObject();
        function.put("name", name);
        function.put("description", description);
        function.put("parameters", parameters);
        JSONObject tool = new JSONObject();
        tool.put("type", "function");
        tool.put("function", function);
        return tool;
    }

    private static void appendAgentInstructions(JSONArray messages, boolean planMode,
                                                String goal, String profilePrompt,
                                                String policyHint,
                                                boolean terminalTools) {
        if (messages == null || messages.length() == 0) return;
        JSONObject first = messages.optJSONObject(0);
        if (first == null || !"system".equals(first.optString("role", ""))) return;
        String base = first.optString("content", "");
        first.remove("content");
        try {
            String mode = planMode
                    ? "Ты в РЕЖИМЕ ПЛАНИРОВАНИЯ. Разрешено только чтение и анализ: "
                    + "погода, поиск, курсы, геолокация, поиск/чтение файлов, список папок "
                    + "и backup'ов, анализ видео. НЕ создавай, не изменяй, не удаляй и не "
                    + "перемещай файлы, не управляй музыкой и не отправляй вложения. "
                    + "Составь план, выполни read-only исследование и в конце дай план "
                    + "действий или анализ. Не притворяйся, что что-то изменил. "
                    : "Ты выполняешь задачу на телефоне. ";
            String task = goal == null || goal.trim().isEmpty() ? ""
                    : "\n\nТЕКУЩАЯ ЗАДАЧА ПОЛЬЗОВАТЕЛЯ: " + goal.trim()
                    + "\nПлан и все действия должны относиться только к этой задаче. "
                    + "Не копируй план или действия из предыдущих сообщений.";
            String profileText = profilePrompt == null || profilePrompt.trim().isEmpty()
                    ? "" : "\n\n[ПРОФИЛЬ]\n" + profilePrompt.trim();
            String toolPolicyText = policyHint == null ? "" : policyHint;
            String screenToolsText = terminalTools
                    ? "\n\n[ЭКРАН И ВВОД]\nДля действий в других приложениях "
                    + "используй terminal_exec (`am start`, `input tap`, `input swipe`, "
                    + "`input keyevent`). Состояние экрана снимай через device_ui_dump: "
                    + "он возвращает тексты, content-desc, bounds и точку tap=X,Y для "
                    + "нажатия без скриншотов и ручного разбора XML. Для ввода кириллицы или любого текста нажми "
                    + "на поле и вызови device_input_text; `input text` годится только для "
                    + "латиницы и цифр. Скриншот нужен только если текста недостаточно: "
                    + "сохрани его в рабочую папку терминала `screencap -p \"$PWD/shot.png\"` "
                    + "и передай file:// URI в device_file_read, не ищи через "
                    + "device_file_search. Если device_ui_dump не показывает текст "
                    + "элементов (например, список чатов Telegram), достаточно одного "
                    + "скриншота на экран; строки списка видны в дампе как item#1…item#N "
                    + "сверху вниз — сопоставь с скриншотом и используй tap из нужного "
                    + "item#N, не угадывая координаты по картинке. Если несколько чатов с "
                    + "одинаковым именем, выбирай тот, что в нужной папке/разделе. Не делай "
                    + "скриншоты экранов, где нужные элементы уже есть в device_ui_dump, и "
                    + "не повторяй скриншоты без изменения экрана. Объединяй связанные "
                    + "shell-действия и проверку в одной команде, не делай лишних шагов."
                    : "";
            first.put("content", base + profileText + "\n\n[РЕЖИМ АГЕНТА]\n" + mode + task
                    + toolPolicyText + screenToolsText
                    + "\n\nДля сложной задачи можешь сначала вызвать agent_update_plan "
                    + "с коротким планом из 2–7 шагов; для простой задачи план не обязателен. "
                    + "Затем выполняй шаги инструментами, проверяй результаты "
                    + "и при необходимости обновляй план. Не выдумывай данные: если инструмент "
                    + "вернул ошибку, попробуй другой способ или честно сообщи о проблеме. "
                    + "Для создания и записи файлов сначала вызови device_file_roots и "
                    + "используй folder_uri из ответа без изменений: не заменяй /tree/ на "
                    + "/document/ и не придумывай путь. Для видео и записей экрана используй "
                    + "device_video_analyze, а не device_file_read или device_file_send_to_chat; "
                    + "если обзорных кадров недостаточно — запроси дополнительные через "
                    + "device_video_frames с конкретными моментами или отрезком. При поиске "
                    + "файлов не сортируй по дате без необходимости: если пользователь просит "
                    + "последний/самый свежий файл, передай sort=newest; если самый старый — "
                    + "sort=oldest. Для поиска файлов используй device_file_search с фильтрами "
                    + "kind/folder/from/to/sort; query необязателен. Для последнего видео: "
                    + "kind=video, sort=newest, limit=1; для записи экрана — "
                    + "kind=screen_recording; для скриншота — kind=screenshot. Чтобы увидеть "
                    + "изображение, найди файл и вызови device_file_read; для видео — "
                    + "device_video_analyze. Не придумывай имена файлов и не проси доступ к "
                    + "папкам, пока поиск не сообщил, что источник не проверен. Не отправляй "
                    + "изображение в чат только для анализа — device_file_read уже передаёт его "
                    + "модели. Если в текущем запросе "
                    + "нет прямой ссылки на предыдущий "
                    + "результат («это», «полученную сводку», «из него»), не используй данные, "
                    + "файлы, изображения и сводки предыдущих задач: для нового действия "
                    + "придумай нейтральный текст. Не создавай файлы и не отправляй вложения, "
                    + "если пользователь об этом не просил. Для напоминания с текстом через "
                    + "время используй device_set_reminder, а не device_set_timer. Если "
                    + "пользователь просит только найти файл, назвать имя/размер/дату или "
                    + "отправить его, не анализируй содержимое видео или изображения. Если "
                    + "инструмент уже вернул запрошенные данные, не вызывай дополнительные "
                    + "инструменты для проверки. Если нужно независимое read-only "
                    + "исследование, можешь "
                    + "запустить agent_spawn type=explore с задачей; для веб-исследования "
                    + "используй type=researcher, для проверки готового результата — "
                    + "type=reviewer; для создания или "
                    + "перезаписи отдельного текстового файла в режиме Агент используй "
                    + "agent_spawn type=writer с задачей и нужным контекстом. Для нескольких "
                    + "независимых read-only задач используй agent_spawn_batch до 3 помощников. "
                    + "Они вернут краткий итог. Не выводи промежуточные рассуждения и фразы "
                    + "вроде «сейчас составлю» или «следующее предложение»: выдавай сразу "
                    + "готовый результат. Когда цель достигнута, ответь финальным текстом "
                    + "без вызова инструментов. Не выполняй лишних действий.");
        } catch (Exception ignored) {
            // keep original system prompt
        }
    }

    private static String runSubagent(Context context,
                                      ProviderStore.Provider provider,
                                      String sessionId, float temperature,
                                      AgentRunStore.Run parent,
                                      AgentRunStore store,
                                      JSONObject args,
                                      PermissionManager.Prompt permissionPrompt,
                                      Listener listener,
                                      AtomicBoolean cancelled) {
        String type = args.optString("type", "explore").trim().toLowerCase(
                java.util.Locale.ROOT);
        if (type.isEmpty()) type = "explore";
        if (!"explore".equals(type) && !"researcher".equals(type)
                && !"reviewer".equals(type) && !"writer".equals(type)) {
            return "TOOL_ERROR: поддерживаются type=explore, researcher, reviewer и writer";
        }
        if ("writer".equals(type) && !AgentRunStore.MODE_AGENT.equals(parent.mode)) {
            return "TOOL_ERROR: writer доступен только в режиме Агент";
        }
        String profileError = subagentProfileError(context, parent, type);
        if (!profileError.isEmpty()) return profileError;
        String task = args.optString("task", "").trim();
        if (task.isEmpty()) return "TOOL_ERROR: укажите task для subagent";
        String extra = args.optString("context", "").trim();
        if (args.optBoolean("background", false)) {
            return startBackgroundSubagent(context, provider, sessionId, temperature,
                    parent, store, type, task, extra, permissionPrompt, listener);
        }
        ChatStore.Session childSession = createChildSession(context, sessionId, type,
                task, extra);
        AgentRunStore.Run child = store.startChild(childSession.id, parent.id, task, type);
        store.addEvent(child, "status", "Subagent " + type + " запущен");
        if (listener != null) listener.onRunChanged(parent);
        ProviderStore.Provider roleProvider =
                AgentRoleStore.providerFor(context, type, provider);
        store.addEvent(child, "status",
                "Модель: " + ProviderClient.displayModel(roleProvider));
        try {
            String summary = runSubagentLoop(context, roleProvider, child.sessionId,
                    temperature, child, store, task, extra, type, permissionPrompt, cancelled);
            if (cancelled != null && cancelled.get()) {
                child.status = AgentRunStore.STATUS_CANCELLED;
                child.lastText = "Задача отменена.";
                store.addEvent(child, "status", "Subagent остановлен");
                AgentRunPersistence.delete(context, child.id);
                recordChildMessage(context, child.sessionId, "Задача отменена.", child.id);
                if (listener != null) listener.onRunChanged(parent);
                return "TOOL_ERROR: subagent остановлен";
            }
            if ("writer".equals(type) && child.artifacts.isEmpty()) {
                child.status = AgentRunStore.STATUS_FAILED;
                child.error = "writer завершил задачу без создания или изменения файла";
                child.lastText = summary;
                child.resumable = false;
                store.addEvent(child, "error", child.error);
                AgentRunPersistence.delete(context, child.id);
                recordChildMessage(context, child.sessionId, "Ошибка: " + child.error,
                        child.id);
                if (listener != null) listener.onRunChanged(parent);
                return "TOOL_ERROR: " + child.error
                        + ". Если пользователь просит файл, повтори задачу и обязательно "
                        + "вызови device_file_create или device_file_write.";
            }
            child.status = AgentRunStore.STATUS_DONE;
            child.lastText = summary;
            child.resumable = false;
            store.addEvent(child, "assistant", summary);
            AgentRunPersistence.delete(context, child.id);
            recordChildMessage(context, child.sessionId, summary, child.id);
            if ("writer".equals(type)) {
                for (AgentRunStore.Artifact artifact : child.artifacts) {
                    store.addArtifact(parent, artifact.name, artifact.uri, artifact.action);
                }
            }
            if (listener != null) listener.onRunChanged(parent);
            return "Subagent " + type + " завершил задачу.\n" + summary;
        } catch (Exception e) {
            child.status = AgentRunStore.STATUS_FAILED;
            child.error = e.getMessage() == null ? e.toString() : e.getMessage();
            store.addEvent(child, "error", child.error);
            AgentRunPersistence.delete(context, child.id);
            recordChildMessage(context, child.sessionId, "Ошибка: " + child.error,
                    child.id);
            if (listener != null) listener.onRunChanged(parent);
            return "TOOL_ERROR: subagent " + type + ": " + child.error;
        }
    }

    private static String startBackgroundSubagent(Context context,
                                                  ProviderStore.Provider provider,
                                                  String sessionId, float temperature,
                                                  AgentRunStore.Run parent,
                                                  AgentRunStore store,
                                                  String type, String task, String extra,
                                                  PermissionManager.Prompt permissionPrompt,
                                                  Listener listener) {
        ChatStore.Session childSession = createChildSession(context, sessionId, type,
                task, extra);
        AgentRunStore.Run child = store.startChild(childSession.id, parent.id, task, type);
        store.addEvent(child, "status", "Фоновый subagent " + type + " запущен");
        if (listener != null) listener.onRunChanged(parent);
        ProviderStore.Provider roleProvider =
                AgentRoleStore.providerFor(context, type, provider);
        store.addEvent(child, "status",
                "Модель: " + ProviderClient.displayModel(roleProvider));
        AtomicBoolean childCancel = new AtomicBoolean(false);
        backgroundStarted(childCancel);
        BACKGROUND_EXECUTOR.execute(() -> {
            try {
                String summary = runSubagentLoop(context, roleProvider, child.sessionId,
                        temperature, child, store, task, extra, type,
                        "writer".equals(type) ? permissionPrompt : null, childCancel);
                if (childCancel.get()) {
                    child.status = AgentRunStore.STATUS_CANCELLED;
                    child.lastText = "Задача отменена.";
                    store.addEvent(child, "status", "Фоновый subagent остановлен");
                    AgentRunPersistence.delete(context, child.id);
                    recordChildMessage(context, child.sessionId, "Задача отменена.", child.id);
                } else if ("writer".equals(type) && child.artifacts.isEmpty()) {
                    child.status = AgentRunStore.STATUS_FAILED;
                    child.error = "writer завершил задачу без создания или изменения файла";
                    child.lastText = summary;
                    child.resumable = false;
                    store.addEvent(child, "error", child.error);
                    AgentRunPersistence.delete(context, child.id);
                    recordChildMessage(context, child.sessionId,
                            "Ошибка: " + child.error, child.id);
                } else {
                    child.status = AgentRunStore.STATUS_DONE;
                    child.lastText = summary;
                    child.resumable = false;
                    store.addEvent(child, "assistant", summary);
                    AgentRunPersistence.delete(context, child.id);
                    recordChildMessage(context, child.sessionId, summary, child.id);
                    if ("writer".equals(type)) {
                        for (AgentRunStore.Artifact artifact : child.artifacts) {
                            store.addArtifact(parent, artifact.name, artifact.uri,
                                    artifact.action);
                        }
                    }
                }
            } catch (Exception e) {
                child.status = AgentRunStore.STATUS_FAILED;
                child.error = e.getMessage() == null ? e.toString() : e.getMessage();
                store.addEvent(child, "error", child.error);
                AgentRunPersistence.delete(context, child.id);
                recordChildMessage(context, child.sessionId, "Ошибка: " + child.error,
                        child.id);
            } finally {
                backgroundFinished(childCancel);
                if (listener != null) listener.onRunChanged(parent);
            }
        });
        return "Фоновый помощник " + type + " запущен.\nrun_id: " + child.id
                + "\nПроверь результат через agent_subagent_status с этим run_id. "
                + "Не жди его синхронно и продолжай доступную работу.";
    }

    private static String subagentStatus(AgentRunStore store, AgentRunStore.Run parent,
                                         JSONObject args) {
        if (store == null || parent == null) return "TOOL_ERROR: нет активного запуска";
        String requested = args.optString("run_id", "").trim();
        List<AgentRunStore.Run> children = new ArrayList<>();
        if (!requested.isEmpty()) {
            AgentRunStore.Run child = store.get(requested);
            if (child == null) return "TOOL_ERROR: помощник не найден: " + requested;
            if (!parent.id.equals(child.parentRunId)) {
                return "TOOL_ERROR: этот помощник не принадлежит текущей задаче";
            }
            children.add(child);
        } else {
            children.addAll(store.childrenOf(parent.id));
        }
        if (children.isEmpty()) {
            return "Фоновых помощников у текущей задачи нет.";
        }
        StringBuilder out = new StringBuilder("Помощники текущей задачи:");
        for (AgentRunStore.Run child : children) {
            out.append("\n\nrun_id: ").append(child.id)
                    .append("\ntype: ").append(child.agentId)
                    .append("\nstatus: ").append(child.status)
                    .append("\nшаги: ").append(child.steps)
                    .append("\nтокены: ").append(child.totalTokens)
                    .append("\nзадача: ").append(child.goal);
            if (child.isActive()) {
                out.append("\nещё выполняется");
            } else if (AgentRunStore.STATUS_FAILED.equals(child.status)) {
                out.append("\nошибка: ").append(child.error);
            } else if (child.lastText != null && !child.lastText.isEmpty()) {
                out.append("\nитог:\n").append(child.lastText);
            }
            if (child.costUsd > 0) out.append("\nстоимость: $").append(child.costUsd);
        }
        return out.toString();
    }

    private static String subagentProfileError(Context context,
                                               AgentRunStore.Run parent,
                                               String type) {
        AgentProfile parentProfile = AgentProfileStore.get(context, parent.agentId);
        AgentProfile childProfile = AgentProfileStore.get(context, type);
        if (parentProfile.allowedTools == null) return "";
        for (String tool : childProfile.allowedTools) {
            if (!parentProfile.allowedTools.contains(tool)) {
                return "TOOL_ERROR: профиль " + parentProfile.name
                        + " не даёт помощнику " + childProfile.name
                        + " доступ к инструменту " + tool;
            }
        }
        return "";
    }

    private static String askUserQuestion(Context context, AgentRunStore.Run run,
                                           AgentRunStore store, JSONObject args,
                                           PermissionManager.Prompt prompt,
                                           AtomicBoolean cancelled) {
        QuestionManager.Prompt questionPrompt = prompt instanceof QuestionManager.Prompt
                ? (QuestionManager.Prompt) prompt : null;
        String question = args.optString("question", "").trim();
        List<String> options = new ArrayList<>();
        JSONArray array = args.optJSONArray("options");
        if (array != null) {
            for (int i = 0; i < array.length() && options.size() < 4; i++) {
                String value = array.optString(i, "").trim();
                if (!value.isEmpty()) options.add(value);
            }
        }
        return QuestionManager.ask(context, questionPrompt, run, store,
                cancelled, question, options);
    }

    private static ChatStore.Session createChildSession(Context context,
                                                        String parentSessionId,
                                                        String type, String task,
                                                        String extra) {
        ChatStore chat = new ChatStore(context);
        ChatStore.Session session = chat.createChild(parentSessionId,
                childTitle(type, task));
        chat.append(session.id, "user",
                task + (extra == null || extra.isEmpty() ? "" : "\n\nКонтекст:\n" + extra));
        return session;
    }

    private static String childTitle(String type, String task) {
        String text = task == null ? "" : task.replaceAll("\\s+", " ").trim();
        if (text.length() > 60) text = text.substring(0, 60) + "…";
        return "Помощник " + type + ": " + text;
    }

    private static void recordChildMessage(Context context, String sessionId,
                                           String text, String runId) {
        if (sessionId == null || sessionId.isEmpty() || text == null) return;
        try {
            new ChatStore(context).append(sessionId, "assistant", text, runId);
        } catch (Exception ignored) {
            // child transcript is best effort; the run events remain
        }
    }

    private static String runExploreBatch(Context context,
                                          ProviderStore.Provider provider,
                                          String sessionId, float temperature,
                                          AgentRunStore.Run parent,
                                          AgentRunStore store,
                                          JSONObject args,
                                          Listener listener,
                                          AtomicBoolean cancelled) {
        JSONArray tasks = args.optJSONArray("tasks");
        if (tasks == null || tasks.length() == 0) {
            return "TOOL_ERROR: укажите tasks для параллельных помощников";
        }
        int count = Math.min(3, tasks.length());
        final List<AgentRunStore.Run> children = new ArrayList<>();
        final List<String> taskTexts = new ArrayList<>();
        final List<String> contexts = new ArrayList<>();
        ChatStore childChat = new ChatStore(context);
        for (int i = 0; i < count; i++) {
            Object item = tasks.opt(i);
            String task = "";
            String extra = "";
            if (item instanceof JSONObject) {
                JSONObject object = (JSONObject) item;
                task = object.optString("task", "").trim();
                extra = object.optString("context", "").trim();
            } else if (item != null) {
                task = String.valueOf(item).trim();
            }
            if (task.isEmpty()) continue;
            ChatStore.Session childSession = childChat.createChild(sessionId,
                    childTitle("explore", task));
            childChat.append(childSession.id, "user",
                    task + (extra.isEmpty() ? "" : "\n\nКонтекст:\n" + extra));
            AgentRunStore.Run child = store.startChild(childSession.id, parent.id,
                    task, "explore");
            store.addEvent(child, "status", "Subagent explore запущен параллельно");
            children.add(child);
            taskTexts.add(task);
            contexts.add(extra);
        }
        if (children.isEmpty()) {
            return "TOOL_ERROR: не указано ни одной задачи";
        }
        if (listener != null) listener.onRunChanged(parent);
        final ProviderStore.Provider roleProvider =
                AgentRoleStore.providerFor(context, AgentRoleStore.ROLE_EXPLORE, provider);
        ExecutorService executor = Executors.newFixedThreadPool(children.size());
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < children.size(); i++) {
                final AgentRunStore.Run child = children.get(i);
                final String task = taskTexts.get(i);
                final String extra = contexts.get(i);
                futures.add(executor.submit(() -> {
                    try {
                        String summary = runSubagentLoop(context, roleProvider,
                                child.sessionId, temperature, child, store, task, extra,
                                "explore", null, cancelled);
                        if (cancelled != null && cancelled.get()) {
                            child.status = AgentRunStore.STATUS_CANCELLED;
                            child.lastText = "Задача отменена.";
                            store.addEvent(child, "status", "Subagent остановлен");
                        } else {
                            child.status = AgentRunStore.STATUS_DONE;
                            child.lastText = summary;
                            child.resumable = false;
                            store.addEvent(child, "assistant", summary);
                        }
                        AgentRunPersistence.delete(context, child.id);
                        return summary;
                    } catch (Exception e) {
                        child.status = AgentRunStore.STATUS_FAILED;
                        child.error = e.getMessage() == null ? e.toString() : e.getMessage();
                        store.addEvent(child, "error", child.error);
                        AgentRunPersistence.delete(context, child.id);
                        return "Ошибка помощника: " + child.error;
                    }
                }));
            }
            StringBuilder out = new StringBuilder("Параллельные помощники explore:");
            for (int i = 0; i < futures.size(); i++) {
                String summary;
                try {
                    summary = futures.get(i).get(180, TimeUnit.SECONDS);
                } catch (Exception e) {
                    futures.get(i).cancel(true);
                    AgentRunStore.Run child = children.get(i);
                    child.status = AgentRunStore.STATUS_FAILED;
                    child.error = "Таймаут или ошибка ожидания";
                    store.addEvent(child, "error", child.error);
                    summary = "Ошибка: " + child.error;
                }
                out.append("\n\n").append(i + 1).append(". ")
                        .append(taskTexts.get(i)).append("\n").append(summary);
                AgentRunStore.Run linked = children.get(i);
                childChat.append(linked.sessionId, "assistant", summary, linked.id);
            }
            return out.toString();
        } finally {
            executor.shutdownNow();
            if (listener != null) listener.onRunChanged(parent);
        }
    }

    private static String runSubagentLoop(Context context,
                                          ProviderStore.Provider provider,
                                          String sessionId, float temperature,
                                          AgentRunStore.Run child,
                                          AgentRunStore store,
                                          String task, String extra,
                                          String type,
                                          PermissionManager.Prompt permissionPrompt,
                                          AtomicBoolean cancelled) throws Exception {
        boolean writer = "writer".equals(type);
        AgentProfile profile = AgentProfileStore.get(context, type);
        McpManager mcp = new McpManager(context);
        ToolRegistry registry = ToolRegistry.from(mcp);
        JSONArray tools = registry.jsonTools(profile.allowedTools);
        PermissionManager permissions = new PermissionManager(context,
                writer ? permissionPrompt : null, child, store, cancelled);
        ToolGateway gateway = new ToolGateway(context, mcp, permissions);
        JSONArray messages = new JSONArray();
        JSONObject system = new JSONObject();
        system.put("role", "system");
        system.put("content", profile.systemPrompt);
        messages.put(system);
        JSONObject user = new JSONObject();
        user.put("role", "user");
        user.put("content", task + (extra.isEmpty() ? "" : "\n\nКонтекст:\n" + extra));
        messages.put(user);

        String lastText = "";
        RunLimits limits = RunLimits.load(context);
        RunBudget budget = RunBudget.subagent(limits);
        LoopGuard loopGuard = new LoopGuard(budget.loopRepeatLimit);
        long startedAt = System.currentTimeMillis();
        int step = 0;
        int requestContextLimit = AgentContextBudget.limitForPercent(
                provider.effectiveContextLimit(),
                provider.effectiveOutputLimit(),
                limits.contextCompactPercent);
        store.addEvent(child, "limits", budget.toJson().toString());
        AgentRunPersistence.save(context, child, messages, provider,
                temperature, 0);
        while (true) {
            if (cancelled != null && cancelled.get()) return "Задача отменена.";
            String budgetReason = subagentBudgetReason(budget, startedAt, child);
            if (!budgetReason.isEmpty()) {
                throw new IllegalStateException(budgetReason);
            }
            child.steps = ++step;
            child.resumable = true;
            store.update(child);
            AgentRunPersistence.save(context, child, messages, provider,
                    temperature, 0);
            JSONArray requestMessages = AgentContextBudget.fit(messages, tools,
                    requestContextLimit,
                    provider.effectiveOutputLimit(), "", context,
                    limits.contextRecentTokens);
            int requestBudget = AgentContextBudget.budget(
                    requestContextLimit, provider.effectiveOutputLimit());
            if (AgentContextBudget.estimate(requestMessages, tools) > requestBudget) {
                throw new IllegalStateException("Контекст subagent не помещается "
                        + "в окно модели; уменьши изображение или сократи контекст");
            }
            ProviderClient.Result result = ProviderClient.chat(
                    provider, requestMessages, sessionId, temperature, tools, null);
            child.promptTokens += result.promptTokens;
            child.completionTokens += result.completionTokens;
            child.totalTokens += result.totalTokens;
            child.costUsd += provider.estimateCost(result.promptTokens,
                    result.completionTokens);
            if (result.text != null && !result.text.trim().isEmpty()) {
                lastText = result.text.trim();
            }
            if (result.toolCallsCount == 0 || result.toolCalls == null) {
                return lastText.isEmpty() ? "Subagent не вернул текст." : lastText;
            }
            budgetReason = subagentBudgetReason(budget, startedAt, child);
            if (!budgetReason.isEmpty()) {
                throw new IllegalStateException(budgetReason);
            }
            JSONObject assistant = new JSONObject();
            assistant.put("role", "assistant");
            assistant.put("content", result.rawMessage == null
                    ? JSONObject.NULL : result.rawMessage.opt("content"));
            assistant.put("tool_calls", result.toolCalls);
            messages.put(assistant);

            for (int i = 0; i < result.toolCalls.length(); i++) {
                if (cancelled != null && cancelled.get()) return "Задача отменена.";
                JSONObject call = result.toolCalls.optJSONObject(i);
                if (call == null) continue;
                JSONObject function = call.optJSONObject("function");
                if (function == null) continue;
                String name = stringField(function, "name", "");
                String id = stringField(call, "id", "");
                if (id.isEmpty()) id = "call_" + System.nanoTime();
                JSONObject args = new JSONObject();
                try {
                    String raw = stringField(function, "arguments", "{}");
                    args = new JSONObject(raw.isEmpty() ? "{}" : raw);
                } catch (Exception ignored) {
                    // tool will report bad args
                }
                ToolSpec spec = registry.find(name);
                int repeatLimit = loopLimit(spec, budget.loopRepeatLimit);
                if (loopGuard.observe(loopSignature(name, args), repeatLimit)) {
                    throw new IllegalStateException("Обнаружено зацикливание — вызов "
                            + name + " запрошен " + repeatLimit
                            + " раза подряд.");
                }
                store.addEvent(child, "tool", name);
                long toolStartedAt = System.currentTimeMillis();
                long toolCallId = store.beginToolCall(child, name, args, toolStartedAt);
                String output = spec == null
                        ? "TOOL_ERROR: инструмент \"" + name + "\" не найден"
                        : gateway.execute(spec, args,
                        startedAt + budget.maxMs).text;
                String toolStatus = output.startsWith("TOOL_ERROR")
                        ? (output.contains("пользователь запретил") ? "denied" : "error")
                        : "ok";
                store.finishToolCall(toolCallId, output, toolStatus,
                        System.currentTimeMillis());
                if (output.length() > 16_000) {
                    output = output.substring(0, 16_000) + "\n...[обрезано]";
                }
                if (!output.startsWith("TOOL_ERROR")) {
                    addFileArtifact(store, child, name, output);
                }
                store.addEvent(child, output.startsWith("TOOL_ERROR") ? "error" : "result",
                        output.length() > 240 ? output.substring(0, 240) + "…" : output);
                JSONObject toolMessage = new JSONObject();
                toolMessage.put("role", "tool");
                toolMessage.put("tool_call_id", id);
                toolMessage.put("content", output);
                messages.put(toolMessage);
                AgentRunPersistence.save(context, child, messages, provider,
                        temperature, 0);
                mcp.takeAttachments();
            }
            appendVisionImages(messages, mcp.takeVisionImages());
            AgentRunPersistence.save(context, child, messages, provider,
                    temperature, 0);
        }
    }

    private static String subagentBudgetReason(RunBudget budget, long startedAt,
                                               AgentRunStore.Run child) {
        if (System.currentTimeMillis() - startedAt > budget.maxMs) {
            return "Достигнут лимит времени subagent ("
                    + (budget.maxMs / 60_000L) + " мин)";
        }
        if (child.totalTokens > budget.maxTokens) {
            return "Достигнут лимит токенов subagent ("
                    + budget.maxTokens + ")";
        }
        if (budget.maxCostUsd > 0 && child.costUsd > budget.maxCostUsd) {
            return "Достигнут лимит стоимости subagent ("
                    + String.format(java.util.Locale.US, "$%.2f",
                    budget.maxCostUsd) + ")";
        }
        return "";
    }

    private static JSONArray filterTools(JSONArray tools, java.util.Set<String> allowed) {
        JSONArray filtered = new JSONArray();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.optJSONObject(i);
            JSONObject function = tool == null ? null : tool.optJSONObject("function");
            String name = function == null ? "" : stringField(function, "name", "");
            if (allowed.contains(name)) filtered.put(tool);
        }
        return filtered;
    }

    private static void appendVisionImages(JSONArray messages,
                                           List<VisionAttachment> images) throws Exception {
        if (images == null || images.isEmpty()) return;
        JSONObject message = new JSONObject();
        message.put("role", "user");
        JSONArray content = new JSONArray();
        for (VisionAttachment image : images) {
            if (image.bytes == null || image.bytes.length == 0) continue;
            JSONObject textPart = new JSONObject();
            textPart.put("type", "text");
            textPart.put("text", image.prompt == null || image.prompt.isEmpty()
                    ? "Изображение из файла: " + image.name
                    + ". Опиши, что на нём изображено."
                    : image.prompt);
            content.put(textPart);
            JSONObject imagePart = new JSONObject();
            imagePart.put("type", "image_url");
            JSONObject imageUrl = new JSONObject();
            imageUrl.put("url", "data:" + image.mime + ";base64,"
                    + Base64.encodeToString(image.bytes, Base64.NO_WRAP));
            imagePart.put("image_url", imageUrl);
            content.put(imagePart);
        }
        if (content.length() > 0) {
            message.put("content", content);
            messages.put(message);
        }
    }

    private static List<ChatAttachment> takeAttachments(McpManager mcp,
                                                        AgentRunStore.Run run) {
        List<ChatAttachment> attachments = mcp.takeAttachments();
        if (run != null && AgentRunStore.MODE_PLAN.equals(run.mode)) {
            return new ArrayList<>();
        }
        return attachments;
    }

    private static double totalCost(AgentRunStore store, AgentRunStore.Run run,
                                    ProviderStore.Provider provider,
                                    int promptTokens, int completionTokens) {
        double cost = provider == null ? 0
                : provider.estimateCost(promptTokens, completionTokens);
        if (store != null && run != null) {
            for (AgentRunStore.Run child : store.childrenOf(run.id)) {
                cost += child.costUsd;
            }
        }
        return cost;
    }

    private static void addFileArtifact(AgentRunStore store, AgentRunStore.Run run,
                                        String tool, String output) {
        String action;
        switch (tool) {
            case "device_file_create": action = "создан"; break;
            case "device_file_write": action = "изменён"; break;
            case "device_file_copy": action = "скопирован"; break;
            case "device_file_move": action = "перемещён"; break;
            case "device_file_restore": action = "восстановлен"; break;
            default: return;
        }
        String uri = lineValue(output, "URI: ");
        if (uri.isEmpty()) return;
        String name = "";
        if ("device_file_create".equals(tool)) name = lineValue(output, "Создан файл: ");
        else if ("device_file_write".equals(tool)) name = lineValue(output, "Файл обновлён: ");
        else if ("device_file_copy".equals(tool)) name = lineValue(output, "Файл скопирован: ");
        else if ("device_file_move".equals(tool)) name = lineValue(output, "Файл перемещён: ");
        else if ("device_file_restore".equals(tool)) name = lineValue(output, "Файл восстановлен: ");
        if (name.isEmpty()) {
            String decoded = android.net.Uri.decode(uri);
            int slash = Math.max(decoded.lastIndexOf('/'), decoded.lastIndexOf(':'));
            name = slash >= 0 ? decoded.substring(slash + 1) : decoded;
        }
        store.addArtifact(run, name, uri, action);
    }

    private static String lineValue(String text, String prefix) {
        if (text == null) return "";
        for (String line : text.split("\\r?\\n")) {
            if (line.startsWith(prefix)) return line.substring(prefix.length()).trim();
        }
        return "";
    }

    private static List<String> parsePlan(JSONObject args) {
        List<String> plan = new ArrayList<>();
        JSONArray array = args.optJSONArray("items");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                String item = array.optString(i, "").trim();
                if (!item.isEmpty()) plan.add(item);
            }
        }
        if (plan.isEmpty()) {
            String raw = args.optString("items", "").trim();
            if (!raw.isEmpty()) {
                for (String line : raw.split("\\r?\\n")) {
                    String item = line.replaceFirst("^[-*\\d.\\s]+", "").trim();
                    if (!item.isEmpty()) plan.add(item);
                }
            }
        }
        return plan;
    }

    private static String joinPlan(List<String> plan) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < plan.size(); i++) {
            if (out.length() > 0) out.append('\n');
            out.append(i + 1).append(". ").append(plan.get(i));
        }
        return out.toString();
    }
}
