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
 * or the step/token budget is exhausted.
 */
public final class AgentEngine {
    public interface Listener {
        void onStatus(String text);

        default void onRunChanged(AgentRunStore.Run run) {
        }

        default void onToken(String text) {
        }

        default void onTokenReset() {
        }
    }

    private AgentEngine() {
    }

    public static ProviderClient.Result run(Context context,
                                            ProviderStore.Provider provider,
                                            JSONArray messages, String sessionId,
                                            float temperature, int maxSteps,
                                            Listener listener) throws Exception {
        return runInternal(context, provider, messages, sessionId, temperature,
                maxSteps, null, null, null, listener, new AtomicBoolean(false), false);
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
                run, store, permissionPrompt, listener, cancelled, false);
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
        try {
            return runInternal(context, provider, messages, sessionId, temperature,
                    maxSteps, run, store, permissionPrompt, listener, cancelled, resume);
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
                                                     boolean resume) throws Exception {
        McpManager mcp = new McpManager(context);
        if (listener != null) listener.onStatus("Готовлю инструменты...");
        JSONArray tools = mcp.toolsForEnabled();
        boolean agent = agentRun != null && store != null;
        if (agent) {
            if (cancelled == null) cancelled = new AtomicBoolean(false);
            addAgentTools(tools);
            if ("plan".equals(agentRun.mode)) {
                tools = filterPlanTools(tools);
            }
            if (!resume) {
                appendAgentInstructions(messages, "plan".equals(agentRun.mode),
                        agentRun.goal);
            }
            agentRun.status = resume ? AgentRunStore.STATUS_RUNNING
                    : AgentRunStore.STATUS_PLANNING;
            agentRun.resumable = true;
            store.addEvent(agentRun, "status",
                    resume ? "Продолжаю задачу" : "Агент запущен");
            if (listener != null) listener.onRunChanged(agentRun);
        }
        int promptTokens = 0;
        int completionTokens = 0;
        int totalTokens = 0;
        int toolCalls = 0;
        int steps = agent
                ? Math.max(12, Math.min(20, maxSteps))
                : Math.max(1, Math.min(10, maxSteps));
        PermissionManager permissions = agent
                ? new PermissionManager(context, permissionPrompt,
                agentRun, store, cancelled)
                : null;
        String lastText = "";

        if (agent && !resume) {
            try {
                JSONArray planTools = new JSONArray();
                planTools.put(agentPlanTool());
                JSONObject forced = new JSONObject();
                forced.put("type", "function");
                JSONObject function = new JSONObject();
                function.put("name", "agent_update_plan");
                forced.put("function", function);
                ProviderClient.Result planning = ProviderClient.chat(
                        provider, messages, sessionId, temperature, planTools, null, forced);
                promptTokens += planning.promptTokens;
                completionTokens += planning.completionTokens;
                totalTokens += planning.totalTokens;
                if (planning.toolCalls != null && planning.toolCalls.length() > 0) {
                    JSONObject call = planning.toolCalls.optJSONObject(0);
                    JSONObject planFunction = call == null ? null : call.optJSONObject("function");
                    if (planFunction != null) {
                        JSONObject args = new JSONObject();
                        String raw = planFunction.optString("arguments", "{}");
                        try {
                            args = new JSONObject(raw.isEmpty() ? "{}" : raw);
                        } catch (Exception ignored) {
                            // empty plan is allowed
                        }
                        List<String> plan = parsePlan(args);
                        if (!plan.isEmpty()) {
                            agentRun.plan.clear();
                            agentRun.plan.addAll(plan);
                            agentRun.status = AgentRunStore.STATUS_RUNNING;
                            agentRun.steps = 1;
                            store.addEvent(agentRun, "plan", joinPlan(plan));
                        }
                    }
                    JSONObject assistant = new JSONObject();
                    assistant.put("role", "assistant");
                    assistant.put("content", planning.rawMessage == null
                            ? JSONObject.NULL : planning.rawMessage.opt("content"));
                    assistant.put("tool_calls", planning.toolCalls);
                    messages.put(assistant);
                    JSONObject planResult = new JSONObject();
                    String planText = joinPlan(agentRun.plan);
                    planResult.put("role", "tool");
                    JSONObject firstCall = planning.toolCalls.optJSONObject(0);
                    planResult.put("tool_call_id", firstCall == null
                            ? "plan" : firstCall.optString("id", "plan"));
                    planResult.put("content", "План сохранён:\n" + planText);
                    messages.put(planResult);
                    if (listener != null) listener.onRunChanged(agentRun);
                }
            } catch (Exception e) {
                store.addEvent(agentRun, "status",
                        "Планирование не удалось: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                if (listener != null) listener.onRunChanged(agentRun);
            }
        }
        if (agent) {
            AgentRunPersistence.save(context, agentRun, messages, provider,
                    temperature, maxSteps);
        }
        int baseSteps = agent ? (resume ? agentRun.steps : 0) : 0;

        for (int step = 0; step < steps; step++) {
            if (cancelled.get()) {
                return cancelledResult(context, provider, agentRun, store, listener);
            }
            if (agent) {
                agentRun.steps = baseSteps + step + 1;
                store.update(agentRun);
                AgentRunPersistence.save(context, agentRun, messages, provider,
                        temperature, maxSteps);
            }
            if (listener != null) listener.onStatus("Думаю...");
            if (listener != null) listener.onTokenReset();
            ProviderClient.Result result = ProviderClient.chatStream(
                    provider, messages, sessionId, temperature, tools,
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
                            promptTokens, completionTokens);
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

            JSONObject assistant = new JSONObject();
            assistant.put("role", "assistant");
            assistant.put("content", result.rawMessage == null
                    ? JSONObject.NULL : result.rawMessage.opt("content"));
            assistant.put("tool_calls", result.toolCalls);
            messages.put(assistant);

            boolean taskDone = false;
            String taskSummary = "";
            for (int i = 0; i < result.toolCalls.length(); i++) {
                if (cancelled.get()) {
                    return cancelledResult(context, provider, agentRun, store, listener);
                }
                JSONObject call = result.toolCalls.optJSONObject(i);
                if (call == null) continue;
                String id = call.optString("id", "call_" + System.nanoTime());
                JSONObject function = call.optJSONObject("function");
                if (function == null) continue;
                String name = function.optString("name", "");
                JSONObject args = new JSONObject();
                String rawArgs = function.optString("arguments", "{}");
                try {
                    args = new JSONObject(rawArgs.isEmpty() ? "{}" : rawArgs);
                } catch (Exception ignored) {
                    // the tool will report the missing arguments
                }

                if (agent && "agent_update_plan".equals(name)) {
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
                    continue;
                }
                if (agent && "agent_task_done".equals(name)) {
                    taskSummary = args.optString("summary",
                            args.optString("text", "")).trim();
                    taskDone = true;
                    break;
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
                String output;
                if (agent && "agent_spawn".equals(name)) {
                    output = runSubagent(context, provider, sessionId, temperature,
                            agentRun, store, args, permissionPrompt, listener, cancelled);
                } else if (agent && "agent_spawn_batch".equals(name)) {
                    output = runExploreBatch(context, provider, sessionId, temperature,
                            agentRun, store, args, listener, cancelled);
                } else if (agent && !permissions.ask(name, mcp.permissionKey(name), args)) {
                    output = "TOOL_ERROR: пользователь запретил инструмент \"" + name
                            + "\". Не повторяй его без новой команды пользователя.";
                } else {
                    output = mcp.callTool(name, args);
                }
                if (output.length() > 8000) {
                    output = output.substring(0, 8000) + "\n...[обрезано]";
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
            }

            if (taskDone) {
                ProviderClient.Result doneResult = new ProviderClient.Result();
                doneResult.text = taskSummary.isEmpty() ? lastText : taskSummary;
                doneResult.model = ProviderClient.apiModel(provider);
                doneResult.promptTokens = promptTokens;
                doneResult.completionTokens = completionTokens;
                doneResult.totalTokens = totalTokens;
                doneResult.toolCallsCount = toolCalls;
                doneResult.attachments = takeAttachments(mcp, agentRun);
                agentRun.promptTokens = promptTokens;
                agentRun.completionTokens = completionTokens;
                agentRun.totalTokens = totalTokens;
                agentRun.costUsd = totalCost(store, agentRun, provider,
                        promptTokens, completionTokens);
                doneResult.costUsd = agentRun.costUsd;
                agentRun.lastText = doneResult.text;
                agentRun.status = AgentRunStore.STATUS_DONE;
                agentRun.resumable = false;
                store.addEvent(agentRun, "assistant", doneResult.text);
                AgentRunPersistence.delete(context, agentRun.id);
                if (listener != null) listener.onRunChanged(agentRun);
                return doneResult;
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

        if (agent) {
            agentRun.promptTokens = promptTokens;
            agentRun.completionTokens = completionTokens;
            agentRun.totalTokens = totalTokens;
            agentRun.lastText = lastText;
            agentRun.status = AgentRunStore.STATUS_FAILED;
            agentRun.error = "Закончился лимит шагов";
            agentRun.resumable = false;
            store.addEvent(agentRun, "error", "Закончился лимит шагов");
            AgentRunPersistence.delete(context, agentRun.id);
            if (listener != null) listener.onRunChanged(agentRun);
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

    private static void addAgentTools(JSONArray tools) throws Exception {
        tools.put(agentPlanTool());
        tools.put(agentDoneTool());
        tools.put(agentSpawnTool());
        tools.put(agentSpawnBatchTool());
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
                + "writer — чтение и создание/перезапись текстовых файлов "
                + "(только в режиме Агент).");
        JSONArray typeValues = new JSONArray();
        typeValues.put("explore");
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

    private static JSONObject agentDoneTool() throws Exception {
        JSONObject doneProperties = new JSONObject();
        JSONObject summary = new JSONObject();
        summary.put("type", "string");
        summary.put("description", "Итог выполненной задачи для пользователя");
        doneProperties.put("summary", summary);
        JSONArray doneRequired = new JSONArray();
        doneRequired.put("summary");
        JSONObject doneParameters = new JSONObject();
        doneParameters.put("type", "object");
        doneParameters.put("properties", doneProperties);
        doneParameters.put("required", doneRequired);
        return toolObject("agent_task_done",
                "Завершить задачу, когда цель действительно достигнута. Передай краткий итог.",
                doneParameters);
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
                                                String goal) {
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
            first.put("content", base + "\n\n[РЕЖИМ АГЕНТА]\n" + mode + task
                    + "\n\nТвоё ПЕРВОЕ действие — вызов agent_update_plan с коротким планом "
                    + "из 2–7 шагов; не вызывай другие инструменты и не давай финальный "
                    + "ответ до этого. Затем выполняй шаги инструментами, проверяй результаты "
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
                    + "запустить agent_spawn type=explore с задачей; для создания или "
                    + "перезаписи отдельного текстового файла в режиме Агент используй "
                    + "agent_spawn type=writer с задачей и нужным контекстом. Для нескольких "
                    + "независимых read-only задач используй agent_spawn_batch до 3 помощников. "
                    + "Они вернут краткий итог. Не выводи промежуточные рассуждения и фразы "
                    + "вроде «сейчас составлю» или «следующее предложение»: выдавай сразу "
                    + "готовый результат. Когда цель достигнута, вызови agent_task_done с "
                    + "кратким итогом. Не выполняй лишних действий.");
        } catch (Exception ignored) {
            // keep original system prompt
        }
    }

    private static JSONArray filterPlanTools(JSONArray tools) {
        JSONArray filtered = new JSONArray();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.optJSONObject(i);
            if (tool == null) continue;
            JSONObject function = tool.optJSONObject("function");
            String name = function == null ? "" : function.optString("name", "");
            if (PLAN_TOOLS.contains(name)) filtered.put(tool);
        }
        return filtered;
    }

    private static final java.util.Set<String> PLAN_TOOLS = new java.util.HashSet<>(
            java.util.Arrays.asList(
                    "agent_update_plan",
                    "agent_task_done",
                    "agent_spawn",
                    "agent_spawn_batch",
                    "weather_get",
                    "web_search",
                    "currency_convert",
                    "get_current_location",
                    "device_file_search",
                    "device_file_read",
                    "device_file_roots",
                    "device_file_backups",
                    "device_video_analyze",
                    "device_video_frames"));

    private static final java.util.Set<String> SUBAGENT_TOOLS = new java.util.HashSet<>(
            java.util.Arrays.asList(
                    "weather_get",
                    "web_search",
                    "currency_convert",
                    "get_current_location",
                    "device_file_search",
                    "device_file_read",
                    "device_file_roots",
                    "device_file_backups",
                    "device_video_analyze",
                    "device_video_frames",
                    "device_battery_status",
                    "device_network_status",
                    "device_current_time"));

    private static final java.util.Set<String> WRITER_TOOLS = new java.util.HashSet<>(
            java.util.Arrays.asList(
                    "weather_get",
                    "web_search",
                    "currency_convert",
                    "get_current_location",
                    "device_file_search",
                    "device_file_read",
                    "device_file_roots",
                    "device_file_backups",
                    "device_video_analyze",
                    "device_video_frames",
                    "device_file_create",
                    "device_file_write",
                    "device_current_time"));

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
        if (!"explore".equals(type) && !"writer".equals(type)) {
            return "TOOL_ERROR: поддерживаются type=explore и type=writer";
        }
        if ("writer".equals(type) && !AgentRunStore.MODE_AGENT.equals(parent.mode)) {
            return "TOOL_ERROR: writer доступен только в режиме Агент";
        }
        String task = args.optString("task", "").trim();
        if (task.isEmpty()) return "TOOL_ERROR: укажите task для subagent";
        String extra = args.optString("context", "").trim();
        AgentRunStore.Run child = store.startChild(sessionId, parent.id, task, type);
        store.addEvent(child, "status", "Subagent " + type + " запущен");
        if (listener != null) listener.onRunChanged(parent);
        ProviderStore.Provider roleProvider =
                AgentRoleStore.providerFor(context, type, provider);
        store.addEvent(child, "status",
                "Модель: " + ProviderClient.displayModel(roleProvider));
        try {
            String summary = runSubagentLoop(context, roleProvider, sessionId, temperature,
                    child, store, task, extra, type, permissionPrompt, cancelled);
            if (cancelled != null && cancelled.get()) {
                child.status = AgentRunStore.STATUS_CANCELLED;
                child.lastText = "Задача отменена.";
                store.addEvent(child, "status", "Subagent остановлен");
                if (listener != null) listener.onRunChanged(parent);
                return "TOOL_ERROR: subagent остановлен";
            }
            if ("writer".equals(type) && child.artifacts.isEmpty()) {
                child.status = AgentRunStore.STATUS_FAILED;
                child.error = "writer завершил задачу без создания или изменения файла";
                child.lastText = summary;
                child.resumable = false;
                store.addEvent(child, "error", child.error);
                if (listener != null) listener.onRunChanged(parent);
                return "TOOL_ERROR: " + child.error
                        + ". Если пользователь просит файл, повтори задачу и обязательно "
                        + "вызови device_file_create или device_file_write.";
            }
            child.status = AgentRunStore.STATUS_DONE;
            child.lastText = summary;
            child.resumable = false;
            store.addEvent(child, "assistant", summary);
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
            if (listener != null) listener.onRunChanged(parent);
            return "TOOL_ERROR: subagent " + type + ": " + child.error;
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
            AgentRunStore.Run child = store.startChild(sessionId, parent.id, task, "explore");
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
                        String summary = runSubagentLoop(context, roleProvider, sessionId,
                                temperature, child, store, task, extra, "explore",
                                null, cancelled);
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
                        return summary;
                    } catch (Exception e) {
                        child.status = AgentRunStore.STATUS_FAILED;
                        child.error = e.getMessage() == null ? e.toString() : e.getMessage();
                        store.addEvent(child, "error", child.error);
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
        McpManager mcp = new McpManager(context);
        JSONArray tools = filterTools(mcp.toolsForEnabled(),
                writer ? WRITER_TOOLS : SUBAGENT_TOOLS);
        PermissionManager permissions = writer
                ? new PermissionManager(context, permissionPrompt, child, store, cancelled)
                : null;
        JSONArray messages = new JSONArray();
        JSONObject system = new JSONObject();
        system.put("role", "system");
        system.put("content", writer
                ? "Ты вспомогательный агент writer. Можешь искать и читать файлы, "
                + "анализировать видео, пользоваться поиском и создавать или перезаписывать "
                + "текстовые файлы в разрешённых SAF-папках. Перед созданием получи "
                + "folder_uri через device_file_roots и передай его без изменений. "
                + "Не удаляй, не перемещай и не отправляй файлы, не управляй музыкой и "
                + "не задавай вопросов пользователю. Любая запись требует подтверждения. "
                + "Если задача просит создать, записать или изменить файл, это обязательный "
                + "шаг: вызови device_file_create или device_file_write и только потом "
                + "заверши задачу. Не заканчивай одной текстовой сводкой без записи файла. "
                + "Верни краткий итог: что создано или изменено, имя файла и URI."
                : "Ты вспомогательный агент explore. Работай только с чтением: "
                + "погода, поиск, курсы, геолокация, поиск/чтение файлов, папки, "
                + "backup'ы, анализ видео, статус батареи/сети и текущее время. "
                + "Не создавай, не изменяй, не удаляй и не перемещай файлы, не управляй "
                + "музыкой, не отправляй вложения и не задавай вопросов пользователю. "
                + "Верни краткий фактический итог с путями URI и ссылками, если они важны.");
        messages.put(system);
        JSONObject user = new JSONObject();
        user.put("role", "user");
        user.put("content", task + (extra.isEmpty() ? "" : "\n\nКонтекст:\n" + extra));
        messages.put(user);

        String lastText = "";
        int maxSteps = 8;
        for (int step = 0; step < maxSteps; step++) {
            if (cancelled != null && cancelled.get()) return "Задача отменена.";
            child.steps = step + 1;
            store.update(child);
            ProviderClient.Result result = ProviderClient.chat(
                    provider, messages, sessionId, temperature, tools, null);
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
                String name = function.optString("name", "");
                String id = call.optString("id", "call_" + System.nanoTime());
                JSONObject args = new JSONObject();
                try {
                    String raw = function.optString("arguments", "{}");
                    args = new JSONObject(raw.isEmpty() ? "{}" : raw);
                } catch (Exception ignored) {
                    // tool will report bad args
                }
                store.addEvent(child, "tool", name);
                String output;
                if (permissions != null
                        && !permissions.ask(name, mcp.permissionKey(name), args)) {
                    output = "TOOL_ERROR: пользователь запретил инструмент \"" + name
                            + "\". Не повторяй его без новой команды пользователя.";
                } else {
                    output = mcp.callTool(name, args);
                }
                if (output.length() > 6000) {
                    output = output.substring(0, 6000) + "\n...[обрезано]";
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
                mcp.takeAttachments();
            }
            appendVisionImages(messages, mcp.takeVisionImages());
        }
        return lastText.isEmpty()
                ? "Subagent не успел завершить задачу за " + maxSteps + " шагов."
                : lastText;
    }

    private static JSONArray filterTools(JSONArray tools, java.util.Set<String> allowed) {
        JSONArray filtered = new JSONArray();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.optJSONObject(i);
            JSONObject function = tool == null ? null : tool.optJSONObject("function");
            String name = function == null ? "" : function.optString("name", "");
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
