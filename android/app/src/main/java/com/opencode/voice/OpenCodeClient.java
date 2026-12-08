package com.opencode.voice;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Direct client for the OpenCode Go OpenAI-compatible API.
 *
 * The app no longer needs a PC-side runtime: chat requests, session history,
 * statistics and speech recognition all live on the phone. Only model
 * inference happens in the cloud.
 */
public final class OpenCodeClient {
    public static final String DEFAULT_BASE_URL = "https://opencode.ai/inference/go/openai/v1";
    public static final String DEFAULT_MODEL = "deepseek-v4.1-flash";

    public static class ApiException extends Exception {
        public final int code;

        ApiException(int code, String message) {
            super(message);
            this.code = code;
        }

        public boolean isAuthError() {
            return code == 401 || code == 403;
        }
    }

    public static class Result {
        public String text;
        public String model;
        public int promptTokens;
        public int completionTokens;
        public int totalTokens;
        public int toolCallsCount;
        public JSONArray toolCalls;
        public JSONObject rawMessage;
    }

    public interface Progress {
        void onRetry(int attempt, int attempts, String reason);
    }

    private OpenCodeClient() {
    }

    public static String normalizeBaseUrl(String value) {
        String base = value == null ? "" : value.trim();
        if (base.isEmpty()) base = DEFAULT_BASE_URL;
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            base = "https://" + base;
        }
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.endsWith("/chat/completions")) {
            base = base.substring(0, base.length() - "/chat/completions".length());
        }
        return base;
    }

    public static String apiModel(String model) {
        String value = model == null ? "" : model.trim();
        if (value.isEmpty()) return DEFAULT_MODEL;
        int slash = value.indexOf('/');
        if (slash >= 0 && slash + 1 < value.length()) {
            value = value.substring(slash + 1);
        }
        return value;
    }

    public static String displayModel(String model) {
        String value = apiModel(model);
        return value.isEmpty() ? DEFAULT_MODEL : value;
    }

    public static List<String> listModels(String apiKey, String baseUrl) throws Exception {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException(401, "не указан ключ OpenCode");
        }
        String url = normalizeBaseUrl(baseUrl) + "/models";
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        HttpRetry.Response response = HttpRetry.execute(
                "GET", url, apiKey.trim(), null, null,
                15_000, 30_000, 2, headers, null);
        if (response.code != 200) {
            throw new ApiException(response.code, errorMessage(response.text()));
        }
        JSONObject json = new JSONObject(response.text());
        JSONArray data = json.optJSONArray("data");
        if (data == null) data = json.optJSONArray("models");
        List<String> models = new ArrayList<>();
        if (data != null) {
            for (int i = 0; i < data.length(); i++) {
                Object item = data.opt(i);
                String id;
                if (item instanceof String) {
                    id = (String) item;
                } else if (item instanceof JSONObject) {
                    id = ((JSONObject) item).optString("id", "");
                } else {
                    continue;
                }
                if (!id.isEmpty() && !models.contains(id)) models.add(id);
            }
        }
        return models;
    }

    public static Result chat(String apiKey, String baseUrl, String model,
                              JSONArray messages, String sessionId, float temperature,
                              Progress progress) throws Exception {
        return chat(apiKey, baseUrl, model, messages, sessionId, temperature, null, progress);
    }

    public static Result chat(String apiKey, String baseUrl, String model,
                              JSONArray messages, String sessionId, float temperature,
                              JSONArray tools, Progress progress) throws Exception {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException(401, "не указан ключ OpenCode");
        }
        if (messages == null || messages.length() == 0) {
            throw new ApiException(400, "пустой запрос");
        }
        String apiModel = apiModel(model);
        JSONObject body = new JSONObject();
        body.put("model", apiModel);
        body.put("messages", messages);
        body.put("stream", false);
        body.put("temperature", temperature);
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        if (sessionId != null && !sessionId.isEmpty()) {
            headers.put("x-opencode-session", sessionId);
        }
        String url = normalizeBaseUrl(baseUrl) + "/chat/completions";
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        Log.d("VoiceAssistant", "OpenCode request: " + url + " model=" + apiModel
                + " messages=" + messages.length() + " bytes=" + payload.length);
        HttpRetry.Response response = HttpRetry.execute(
                "POST", url, apiKey.trim(), payload,
                "application/json; charset=utf-8",
                15_000, 180_000, 3, headers,
                (attempt, attempts, reason) -> {
                    Log.d("VoiceAssistant", "OpenCode retry " + attempt + "/" + attempts
                            + " reason=" + reason);
                    if (progress != null) progress.onRetry(attempt, attempts, reason);
                });
        String raw = response.text();
        Log.d("VoiceAssistant", "OpenCode response: HTTP " + response.code
                + " bytes=" + raw.length());
        if (response.code != 200) {
            throw new ApiException(response.code, errorMessage(raw));
        }
        JSONObject json = new JSONObject(raw);
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            throw new ApiException(502, "OpenCode вернул пустой ответ");
        }
        JSONObject message = choices.optJSONObject(0) == null
                ? null : choices.optJSONObject(0).optJSONObject("message");
        if (message == null) {
            throw new ApiException(502, "OpenCode вернул ответ без сообщения");
        }
        Result result = new Result();
        result.rawMessage = message;
        result.text = contentText(message.opt("content")).trim();
        result.model = apiModel;
        result.toolCalls = message.optJSONArray("tool_calls");
        result.toolCallsCount = result.toolCalls == null ? 0 : result.toolCalls.length();
        JSONObject usage = json.optJSONObject("usage");
        if (usage != null) {
            result.promptTokens = usage.optInt("prompt_tokens", 0);
            result.completionTokens = usage.optInt("completion_tokens", 0);
            result.totalTokens = usage.optInt("total_tokens",
                    result.promptTokens + result.completionTokens);
        }
        if (result.text.isEmpty() && result.toolCallsCount == 0) {
            throw new ApiException(502, "OpenCode вернул пустой ответ");
        }
        return result;
    }

    private static String contentText(Object content) {
        if (content == null) return "";
        if (content instanceof String) return (String) content;
        if (content instanceof JSONArray) {
            StringBuilder out = new StringBuilder();
            JSONArray parts = (JSONArray) content;
            for (int i = 0; i < parts.length(); i++) {
                Object part = parts.opt(i);
                if (part instanceof String) {
                    out.append((String) part);
                } else if (part instanceof JSONObject) {
                    String text = ((JSONObject) part).optString("text", "");
                    if (!text.isEmpty()) {
                        if (out.length() > 0) out.append('\n');
                        out.append(text);
                    }
                }
            }
            return out.toString();
        }
        return String.valueOf(content);
    }

    public static String errorMessage(String raw) {
        if (raw == null) return "";
        String text = raw.trim();
        try {
            JSONObject json = new JSONObject(text);
            Object error = json.opt("error");
            if (error instanceof JSONObject) {
                String message = ((JSONObject) error).optString("message", "");
                if (!message.isEmpty()) return message;
            } else if (error instanceof String && !((String) error).isEmpty()) {
                return (String) error;
            }
            String message = json.optString("message", "");
            if (!message.isEmpty()) return message;
        } catch (Exception ignored) {
            // keep the raw body
        }
        if (text.length() > 300) text = text.substring(0, 300) + "…";
        return text;
    }

    public static String friendlyError(Exception error) {
        if (error instanceof ApiException) {
            ApiException api = (ApiException) error;
            String message = api.getMessage() == null ? "" : api.getMessage().trim();
            String lower = message.toLowerCase(Locale.ROOT);
            if (api.isAuthError() || lower.contains("unauthorized")
                    || lower.contains("invalid token")) {
                return "неверный ключ OpenCode — проверьте его в настройках";
            }
            if (api.code == 429) return "слишком много запросов, попробуйте через минуту";
            if (api.code >= 500) return "сервер OpenCode временно недоступен";
            if (!message.isEmpty()) return message;
            return "OpenCode вернул HTTP " + api.code;
        }
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "нет связи с OpenCode";
        }
        String lower = message.toLowerCase(Locale.ROOT);
        if (lower.contains("timeout") || lower.contains("timed out")) {
            return "OpenCode не ответил вовремя";
        }
        if (lower.contains("unable to resolve host") || lower.contains("unknownhost")) {
            return "нет интернета или OpenCode недоступен";
        }
        return message;
    }
}
