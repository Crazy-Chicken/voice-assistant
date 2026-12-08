package com.opencode.voice;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Small agent loop: asks the model, executes MCP tools, feeds results back and
 * repeats until the model returns a final text answer.
 */
public final class AgentEngine {
    public interface Listener {
        void onStatus(String text);
    }

    private AgentEngine() {
    }

    public static OpenCodeClient.Result run(Context context, String apiKey, String baseUrl,
                                            String model, JSONArray messages, String sessionId,
                                            float temperature, int maxSteps,
                                            Listener listener) throws Exception {
        McpManager mcp = new McpManager(context);
        if (listener != null) listener.onStatus("Готовлю инструменты...");
        JSONArray tools = mcp.toolsForEnabled();
        int promptTokens = 0;
        int completionTokens = 0;
        int totalTokens = 0;
        int toolCalls = 0;
        int steps = Math.max(1, Math.min(10, maxSteps));
        String lastText = "";

        for (int step = 0; step < steps; step++) {
            OpenCodeClient.Result result = OpenCodeClient.chat(
                    apiKey, baseUrl, model, messages, sessionId, temperature, tools,
                    (attempt, attempts, reason) -> {
                        if (listener != null) {
                            listener.onStatus("Повторная попытка " + attempt + "/" + attempts + "...");
                        }
                    });
            promptTokens += result.promptTokens;
            completionTokens += result.completionTokens;
            totalTokens += result.totalTokens;
            toolCalls += result.toolCallsCount;
            if (!result.text.isEmpty()) lastText = result.text;

            if (result.toolCallsCount == 0 || result.toolCalls == null) {
                result.promptTokens = promptTokens;
                result.completionTokens = completionTokens;
                result.totalTokens = totalTokens;
                result.toolCallsCount = toolCalls;
                if (result.text.isEmpty()) result.text = lastText;
                return result;
            }

            JSONObject assistant = new JSONObject();
            assistant.put("role", "assistant");
            assistant.put("content", result.rawMessage == null
                    ? JSONObject.NULL : result.rawMessage.opt("content"));
            assistant.put("tool_calls", result.toolCalls);
            messages.put(assistant);

            for (int i = 0; i < result.toolCalls.length(); i++) {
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
                if (listener != null) listener.onStatus("Использую инструмент: " + name);
                String output = mcp.callTool(name, args);
                if (output.length() > 8000) {
                    output = output.substring(0, 8000) + "\n...[обрезано]";
                }
                JSONObject toolMessage = new JSONObject();
                toolMessage.put("role", "tool");
                toolMessage.put("tool_call_id", id);
                toolMessage.put("content", output);
                messages.put(toolMessage);
            }
        }

        OpenCodeClient.Result result = new OpenCodeClient.Result();
        result.text = lastText.isEmpty()
                ? "Не удалось завершить запрос за отведённое число шагов."
                : lastText;
        result.model = OpenCodeClient.apiModel(model);
        result.promptTokens = promptTokens;
        result.completionTokens = completionTokens;
        result.totalTokens = totalTokens;
        result.toolCallsCount = toolCalls;
        return result;
    }
}
