package com.opencode.voice;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
/**
 * Generic client for OpenAI-compatible providers.
 *
 * Only model inference, optional speech recognition and optional speech
 * synthesis leave the phone. History, statistics, tools and settings stay
 * local. Provider-specific headers are added only for providers that declare
 * them (currently OpenCode).
 */
public final class ProviderClient {
    private static final String TAG = "VoiceAssistant";
    private static final String CATALOG_BASE =
            "https://models.dev/experimental/v2.0/providers/";
    private static final Map<String, Map<String, ModelInfo>> CATALOG_CACHE =
            new LinkedHashMap<>();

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
        public double costUsd = 0;
        public boolean cancelled = false;
        public List<ChatAttachment> attachments = new ArrayList<>();
    }

    public interface StreamDelta {
        void onDelta(String text);
    }

    static class ToolCallBuilder {
        String id = "";
        final StringBuilder name = new StringBuilder();
        final StringBuilder arguments = new StringBuilder();
    }

    /**
     * Android's JSONObject.optString returns the literal "null" for JSON null.
     * Streaming tool_call deltas commonly contain null id/name/arguments fields
     * (only the first delta carries the tool name), so never treat JSON null as
     * text.
     */
    static String stringValue(JSONObject object, String key) {
        if (object == null || key == null) return "";
        Object value = object.opt(key);
        return value instanceof String ? (String) value : "";
    }

    static void mergeToolCallDelta(Map<Integer, ToolCallBuilder> toolCalls,
                                   JSONObject deltaObj) {
        if (toolCalls == null || deltaObj == null) return;
        JSONArray toolDeltas = deltaObj.optJSONArray("tool_calls");
        if (toolDeltas == null) return;
        for (int i = 0; i < toolDeltas.length(); i++) {
            JSONObject call = toolDeltas.optJSONObject(i);
            if (call == null) continue;
            int index = call.optInt("index", i);
            ToolCallBuilder builder = toolCalls.get(index);
            if (builder == null) {
                builder = new ToolCallBuilder();
                toolCalls.put(index, builder);
            }
            String id = stringValue(call, "id");
            if (!id.isEmpty()) builder.id = id;
            Object functionObj = call.opt("function");
            if (!(functionObj instanceof JSONObject)) continue;
            JSONObject function = (JSONObject) functionObj;
            String name = stringValue(function, "name");
            if (!name.isEmpty()) builder.name.append(name);
            String arguments = stringValue(function, "arguments");
            if (!arguments.isEmpty()) builder.arguments.append(arguments);
        }
    }

    /**
     * Capabilities returned by an OpenAI-compatible /models endpoint. Providers
     * that only return ids have configKnown=false, so the app hides model
     * parameters instead of guessing them.
     */
    public static class ModelInfo {
        public String id = "";
        public String name = "";
        public String type = "";
        public boolean configKnown = false;
        public boolean reasoningSupported = false;
        public List<String> reasoningEfforts = new ArrayList<>();
        public List<String> voices = new ArrayList<>();
        public boolean supportsTemperature = false;
        public boolean supportsTopP = false;
        public boolean supportsTopK = false;
        public boolean toolsSupported = false;
        public int contextLimit = 0;
        public int outputLimit = 0;
        public boolean priceKnown = false;
        public double inputPrice = 0;
        public double outputPrice = 0;
        public double cacheReadPrice = 0;

        public double blendedPrice() {
            if (!priceKnown) return Double.MAX_VALUE;
            return inputPrice + outputPrice;
        }

        public static ModelInfo fromJson(JSONObject object) {
            ModelInfo info = new ModelInfo();
            info.id = object.optString("id", "");
            info.name = object.optString("name", info.id);
            info.type = object.optString("type", "");
            JSONObject caps = object.optJSONObject("capabilities");
            if (caps != null) {
                info.configKnown = true;
                JSONObject reasoning = caps.optJSONObject("reasoning");
                if (reasoning != null) {
                    info.reasoningSupported = reasoning.optBoolean("supported", false);
                    JSONArray efforts = reasoning.optJSONArray("effort");
                    if (efforts != null) {
                        for (int i = 0; i < efforts.length(); i++) {
                            String effort = efforts.optString(i, "");
                            if (!effort.isEmpty()) info.reasoningEfforts.add(effort);
                        }
                    }
                }
                info.supportsTemperature = caps.optBoolean("temperature", false);
                info.supportsTopP = caps.optBoolean("top_p", false);
                info.supportsTopK = caps.optBoolean("top_k", false);
                JSONObject tools = caps.optJSONObject("tools");
                info.toolsSupported = tools != null && tools.optBoolean("supported", false);
                JSONArray voices = caps.optJSONArray("voices");
                if (voices == null) {
                    JSONObject audio = caps.optJSONObject("audio");
                    if (audio != null) voices = audio.optJSONArray("voices");
                }
                addVoices(info.voices, voices);
            }
            addVoices(info.voices, object.optJSONArray("voices"));
            JSONObject limit = object.optJSONObject("limit");
            if (limit != null) {
                info.contextLimit = limit.optInt("context", 0);
                info.outputLimit = limit.optInt("output", 0);
            }
            JSONObject cost = object.optJSONObject("cost");
            if (cost != null) {
                JSONObject text = cost.optJSONObject("text");
                if (text == null) text = cost;
                JSONObject input = text.optJSONObject("input");
                if (input != null) {
                    info.inputPrice = input.optDouble("price", 0);
                    JSONObject cache = input.optJSONObject("cache");
                    if (cache != null) info.cacheReadPrice = cache.optDouble("read", 0);
                }
                JSONObject output = text.optJSONObject("output");
                if (output != null) info.outputPrice = output.optDouble("price", 0);
                info.priceKnown = info.inputPrice > 0 || info.outputPrice > 0;
            }
            return info;
        }

        private static void addVoices(List<String> target, JSONArray array) {
            if (array == null) return;
            for (int i = 0; i < array.length(); i++) {
                Object item = array.opt(i);
                String voice = "";
                if (item instanceof String) {
                    voice = (String) item;
                } else if (item instanceof JSONObject) {
                    JSONObject object = (JSONObject) item;
                    voice = object.optString("id", object.optString("name", ""));
                }
                if (!voice.isEmpty() && !target.contains(voice)) target.add(voice);
            }
        }
    }

    public interface Progress {
        void onRetry(int attempt, int attempts, String reason);
    }

    private ProviderClient() {
    }

    public static String normalizeBaseUrl(String value) {
        String base = value == null ? "" : value.trim();
        if (base.isEmpty()) return "";
        String lower = base.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            base = "https://" + base;
        }
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.endsWith("/chat/completions")) {
            base = base.substring(0, base.length() - "/chat/completions".length());
        }
        if (base.endsWith("/audio/transcriptions") || base.endsWith("/audio/speech")) {
            int slash = base.lastIndexOf('/');
            slash = base.lastIndexOf('/', slash - 1);
            if (slash > 0) base = base.substring(0, slash);
        }
        return base;
    }

    /**
     * Returns the model id exactly as the provider expects it. OpenCode may
     * store historical ids with an "opencode-go/" prefix; other providers use
     * slashes as part of the real model name and must not be stripped.
     */
    public static String apiModel(ProviderStore.Provider provider) {
        String value = provider == null || provider.model == null ? "" : provider.model.trim();
        if (value.startsWith("opencode-go/")) {
            value = value.substring("opencode-go/".length());
        }
        return value;
    }

    public static String displayModel(ProviderStore.Provider provider) {
        String value = apiModel(provider);
        return value.isEmpty() ? "не выбрана" : value;
    }

    public static List<String> listModels(ProviderStore.Provider provider) throws Exception {
        List<String> models = new ArrayList<>();
        for (ModelInfo info : listModelInfo(provider)) {
            if (!info.id.isEmpty() && !models.contains(info.id)) models.add(info.id);
        }
        return models;
    }

    public static List<ModelInfo> listModelInfo(ProviderStore.Provider provider) throws Exception {
        requireKey(provider);
        String base = normalizeBaseUrl(provider.baseUrl);
        if (base.isEmpty()) {
            throw new ApiException(400, "не указан base URL провайдера");
        }
        String url = base + "/models";
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        HttpRetry.Response response = HttpRetry.execute(
                "GET", url, provider.key.trim(), null, null,
                15_000, 30_000, 2, headers, null);
        if (response.code != 200) {
            throw new ApiException(response.code, errorMessage(response.text()));
        }
        JSONObject json = new JSONObject(response.text());
        JSONArray data = json.optJSONArray("data");
        if (data == null) data = json.optJSONArray("models");
        List<ModelInfo> models = new ArrayList<>();
        if (data != null) {
            for (int i = 0; i < data.length(); i++) {
                Object item = data.opt(i);
                ModelInfo info;
                if (item instanceof String) {
                    info = new ModelInfo();
                    info.id = (String) item;
                    info.name = info.id;
                } else if (item instanceof JSONObject) {
                    info = ModelInfo.fromJson((JSONObject) item);
                } else {
                    continue;
                }
                if (info.id.isEmpty()) continue;
                boolean duplicate = false;
                for (ModelInfo existing : models) {
                    if (existing.id.equals(info.id)) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) models.add(info);
            }
        }
        enrichWithCatalog(provider, models);
        return models;
    }

    public static List<ModelInfo> listSpeechModels(ProviderStore.Provider provider,
                                                   boolean speechToText) throws Exception {
        List<ModelInfo> all = listModelInfo(provider);
        boolean hasTypedModels = false;
        for (ModelInfo info : all) {
            if (info.type != null && !info.type.isEmpty()) {
                hasTypedModels = true;
                break;
            }
        }
        List<ModelInfo> result = new ArrayList<>();
        for (ModelInfo info : all) {
            String type = info.type == null ? "" : info.type.toLowerCase(Locale.ROOT);
            if (hasTypedModels) {
                if (speechToText && "transcription".equals(type)) {
                    if (!info.id.toLowerCase(Locale.ROOT).contains("realtime")
                            && !info.id.toLowerCase(Locale.ROOT).contains("live")) {
                        result.add(info);
                    }
                } else if (!speechToText && "speech".equals(type)) {
                    result.add(info);
                }
            } else if (isSpeechModel(info, speechToText)) {
                result.add(info);
            }
        }
        return result;
    }

    private static boolean isSpeechModel(ModelInfo info, boolean speechToText) {
        String type = info.type == null ? "" : info.type.toLowerCase(Locale.ROOT);
        String id = info.id == null ? "" : info.id.toLowerCase(Locale.ROOT);
        if (speechToText) {
            if (id.contains("realtime") || id.contains("live")) return false;
            if ("transcription".equals(type)) return true;
            if (!type.isEmpty() && !"chat".equals(type)) return false;
            return id.contains("whisper") || id.contains("transcribe") || id.contains("stt");
        }
        if ("speech".equals(type)) return true;
        if (!type.isEmpty() && !"chat".equals(type)) return false;
        if (id.contains("tts")) return true;
        return id.contains("speech") && !id.contains("realtime") && !id.contains("transcribe");
    }

    private static void enrichWithCatalog(ProviderStore.Provider provider,
                                          List<ModelInfo> models) {
        String catalogId = catalogProviderId(provider.presetId);
        if (catalogId.isEmpty() || models.isEmpty()) return;
        Map<String, ModelInfo> catalog = catalog(catalogId);
        if (catalog.isEmpty()) return;
        for (ModelInfo info : models) {
            ModelInfo known = catalog.get(info.id);
            if (known == null) continue;
            if (!info.configKnown && known.configKnown) {
                info.configKnown = true;
                info.type = known.type;
                info.reasoningSupported = known.reasoningSupported;
                info.reasoningEfforts = new ArrayList<>(known.reasoningEfforts);
                info.voices = new ArrayList<>(known.voices);
                info.supportsTemperature = known.supportsTemperature;
                info.supportsTopP = known.supportsTopP;
                info.supportsTopK = known.supportsTopK;
                info.toolsSupported = known.toolsSupported;
                info.contextLimit = known.contextLimit;
                info.outputLimit = known.outputLimit;
            }
            if (!info.priceKnown && known.priceKnown) {
                info.priceKnown = true;
                info.inputPrice = known.inputPrice;
                info.outputPrice = known.outputPrice;
                info.cacheReadPrice = known.cacheReadPrice;
            }
            if (!info.toolsSupported && known.toolsSupported) {
                info.toolsSupported = true;
            }
            if ((info.name == null || info.name.isEmpty() || info.name.equals(info.id))
                    && known.name != null && !known.name.isEmpty()) {
                info.name = known.name;
            }
        }
    }

    public static boolean hasModelCatalog(ProviderStore.Provider provider) {
        return provider != null && !catalogProviderId(provider.presetId).isEmpty();
    }

    private static String catalogProviderId(String presetId) {
        if (presetId == null) return "";
        switch (presetId) {
            case "openai":
            case "groq":
            case "mistral":
            case "deepseek":
                return presetId;
            case "opencode":
                return "opencode-go";
            default:
                return "";
        }
    }

    private static synchronized Map<String, ModelInfo> catalog(String providerId) {
        Map<String, ModelInfo> cached = CATALOG_CACHE.get(providerId);
        if (cached != null) return cached;
        Map<String, ModelInfo> result = new LinkedHashMap<>();
        try {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Accept", "application/json");
            HttpRetry.Response response = HttpRetry.execute(
                    "GET", CATALOG_BASE + providerId + ".json", "",
                    null, null, 8_000, 15_000, 1, headers, null);
            if (response.code != 200) {
                Log.w(TAG, "Model catalog " + providerId + " HTTP " + response.code);
                return result;
            }
            JSONObject json = new JSONObject(response.text());
            JSONObject models = json.optJSONObject("models");
            if (models == null) return result;
            java.util.Iterator<String> keys = models.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject object = models.optJSONObject(key);
                if (object == null) continue;
                ModelInfo info = ModelInfo.fromJson(object);
                if (info.id.isEmpty()) info.id = key;
                result.put(key, info);
                result.put(info.id, info);
            }
            CATALOG_CACHE.put(providerId, result);
            return result;
        } catch (Exception e) {
            Log.w(TAG, "Model catalog " + providerId + " failed: " + e.getMessage());
            return result;
        }
    }

    public static Result chat(ProviderStore.Provider provider, JSONArray messages,
                              String sessionId, float temperature, JSONArray tools,
                              Progress progress) throws Exception {
        return chat(provider, messages, sessionId, temperature, tools, progress, null);
    }

    public static Result chat(ProviderStore.Provider provider, JSONArray messages,
                              String sessionId, float temperature, JSONArray tools,
                              Progress progress, Object toolChoice) throws Exception {
        requireKey(provider);
        if (messages == null || messages.length() == 0) {
            throw new ApiException(400, "пустой запрос");
        }
        String model = apiModel(provider);
        if (model.isEmpty()) {
            throw new ApiException(400, "не выбрана модель провайдера");
        }
        String base = normalizeBaseUrl(provider.baseUrl);
        if (base.isEmpty()) {
            throw new ApiException(400, "не указан base URL провайдера");
        }
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("messages", messages);
        body.put("stream", false);
        body.put("max_tokens", provider.effectiveOutputLimit());
        boolean temperatureUnsupported = provider.modelConfigKnown
                && !provider.supportsTemperature;
        if (!temperatureUnsupported) {
            body.put("temperature", provider.effectiveTemperature(temperature));
        }
        if (provider.modelConfigKnown) {
            if (provider.supportsTopP && provider.topP >= 0f && provider.topP <= 1f) {
                body.put("top_p", provider.topP);
            }
            if (provider.supportsTopK && provider.topK > 0) {
                body.put("top_k", provider.topK);
            }
        }
        if (provider.supportsReasoning
                && provider.reasoningEffort != null
                && !provider.reasoningEffort.trim().isEmpty()) {
            body.put("reasoning_effort", provider.reasoningEffort.trim());
        }
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools);
            body.put("tool_choice", toolChoice == null ? "auto" : toolChoice);
        }

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        String sessionHeader = provider.sessionHeader == null ? "" : provider.sessionHeader.trim();
        if (!sessionHeader.isEmpty() && sessionId != null && !sessionId.isEmpty()) {
            headers.put(sessionHeader, sessionId);
        }
        String url = base + "/chat/completions";
        HttpRetry.Response response = null;
        String raw = "";
        for (int attempt = 0; attempt < 4; attempt++) {
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            if (attempt == 0) {
                Log.d(TAG, "Provider request: " + url + " provider=" + provider.name
                        + " model=" + model + " messages=" + messages.length()
                        + " bytes=" + payload.length);
            }
            response = HttpRetry.execute(
                    "POST", url, provider.key.trim(), payload,
                    "application/json; charset=utf-8",
                    15_000, 180_000, 3, headers,
                    (attemptNo, attempts, reason) -> {
                        Log.d(TAG, "Provider retry " + attemptNo + "/" + attempts
                                + " reason=" + reason);
                        if (progress != null) progress.onRetry(attemptNo, attempts, reason);
                    });
            raw = response.text();
            if (response.code != 400) break;

            String lower = errorMessage(raw).toLowerCase(Locale.ROOT);
            String removable = "";
            if (body.has("max_tokens")
                    && (lower.contains("max_tokens")
                    || lower.contains("max_completion_tokens"))) {
                removable = "max_tokens";
            } else if (body.has("reasoning_effort") && lower.contains("reasoning_effort")) {
                removable = "reasoning_effort";
            } else if (body.has("temperature") && lower.contains("temperature")) {
                removable = "temperature";
            } else if (body.has("top_p") && lower.contains("top_p")) {
                removable = "top_p";
            } else if (body.has("top_k") && lower.contains("top_k")) {
                removable = "top_k";
            }
            if (removable.isEmpty()) break;
            body.remove(removable);
            Log.w(TAG, "Provider rejected " + removable + "; retrying without it");
        }
        Log.d(TAG, "Provider response: HTTP " + response.code + " bytes=" + raw.length());
        if (response.code != 200) {
            throw new ApiException(response.code, errorMessage(raw));
        }
        JSONObject json = new JSONObject(raw);
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            throw new ApiException(502, providerName(provider) + " вернул пустой ответ");
        }
        JSONObject message = choices.optJSONObject(0) == null
                ? null : choices.optJSONObject(0).optJSONObject("message");
        if (message == null) {
            throw new ApiException(502, providerName(provider) + " вернул ответ без сообщения");
        }
        Result result = new Result();
        result.rawMessage = message;
        result.text = contentText(message.opt("content")).trim();
        result.model = model;
        result.toolCalls = message.optJSONArray("tool_calls");
        result.toolCallsCount = result.toolCalls == null ? 0 : result.toolCalls.length();
        JSONObject usage = json.optJSONObject("usage");
        if (usage != null) {
            result.promptTokens = usage.optInt("prompt_tokens", 0);
            result.completionTokens = usage.optInt("completion_tokens", 0);
            result.totalTokens = usage.optInt("total_tokens",
                    result.promptTokens + result.completionTokens);
        }
        result.costUsd = provider.estimateCost(result.promptTokens,
                result.completionTokens);
        if (result.text.isEmpty() && result.toolCallsCount == 0) {
            throw new ApiException(502, providerName(provider) + " вернул пустой ответ");
        }
        return result;
    }

    public static Result chatStream(ProviderStore.Provider provider, JSONArray messages,
                                    String sessionId, float temperature, JSONArray tools,
                                    Progress progress, Object toolChoice,
                                    StreamDelta delta) throws Exception {
        final AtomicBoolean emitted = new AtomicBoolean(false);
        try {
            return chatStreamInternal(provider, messages, sessionId, temperature,
                    tools, toolChoice, text -> {
                        emitted.set(true);
                        if (delta != null) delta.onDelta(text);
                    });
        } catch (Exception e) {
            if (!emitted.get()) {
                Log.w(TAG, "Streaming failed, falling back to non-stream: "
                        + (e.getMessage() == null ? e.toString() : e.getMessage()));
                return chat(provider, messages, sessionId, temperature, tools,
                        progress, toolChoice);
            }
            throw e;
        }
    }

    private static Result chatStreamInternal(ProviderStore.Provider provider,
                                             JSONArray messages, String sessionId,
                                             float temperature, JSONArray tools,
                                             Object toolChoice,
                                             StreamDelta delta) throws Exception {
        requireKey(provider);
        if (messages == null || messages.length() == 0) {
            throw new ApiException(400, "пустой запрос");
        }
        String model = apiModel(provider);
        if (model.isEmpty()) throw new ApiException(400, "не выбрана модель провайдера");
        String base = normalizeBaseUrl(provider.baseUrl);
        if (base.isEmpty()) throw new ApiException(400, "не указан base URL провайдера");

        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("messages", messages);
        body.put("stream", true);
        body.put("max_tokens", provider.effectiveOutputLimit());
        boolean temperatureUnsupported = provider.modelConfigKnown
                && !provider.supportsTemperature;
        if (!temperatureUnsupported) {
            body.put("temperature", provider.effectiveTemperature(temperature));
        }
        if (provider.modelConfigKnown) {
            if (provider.supportsTopP && provider.topP >= 0f && provider.topP <= 1f) {
                body.put("top_p", provider.topP);
            }
            if (provider.supportsTopK && provider.topK > 0) {
                body.put("top_k", provider.topK);
            }
        }
        if (provider.supportsReasoning
                && provider.reasoningEffort != null
                && !provider.reasoningEffort.trim().isEmpty()) {
            body.put("reasoning_effort", provider.reasoningEffort.trim());
        }
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools);
            body.put("tool_choice", toolChoice == null ? "auto" : toolChoice);
        }

        String url = base + "/chat/completions";
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(180_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Accept", "text/event-stream");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + provider.key.trim());
            String sessionHeader = provider.sessionHeader == null
                    ? "" : provider.sessionHeader.trim();
            if (!sessionHeader.isEmpty() && sessionId != null && !sessionId.isEmpty()) {
                conn.setRequestProperty(sessionHeader, sessionId);
            }
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String error = new String(readAll(conn.getErrorStream()), StandardCharsets.UTF_8);
                throw new ApiException(code, errorMessage(error));
            }
            StringBuilder content = new StringBuilder();
            TreeMap<Integer, ToolCallBuilder> toolCalls = new TreeMap<>();
            JSONObject usage = null;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data:")) continue;
                    String data = line.substring(5).trim();
                    if (data.isEmpty()) continue;
                    if ("[DONE]".equals(data)) break;
                    JSONObject chunk;
                    try {
                        chunk = new JSONObject(data);
                    } catch (Exception ignored) {
                        continue;
                    }
                    if (chunk.optJSONObject("usage") != null) {
                        usage = chunk.optJSONObject("usage");
                    }
                    JSONArray choices = chunk.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) continue;
                    JSONObject choice = choices.optJSONObject(0);
                    if (choice == null) continue;
                    JSONObject deltaObj = choice.optJSONObject("delta");
                    if (deltaObj == null) continue;
                    Object contentObj = deltaObj.opt("content");
                    if (contentObj instanceof String) {
                        String piece = (String) contentObj;
                        if (!piece.isEmpty()) {
                            content.append(piece);
                            if (delta != null) delta.onDelta(piece);
                        }
                    }
                    mergeToolCallDelta(toolCalls, deltaObj);
                }
            }

            JSONObject message = new JSONObject();
            message.put("role", "assistant");
            if (content.length() == 0) {
                message.put("content", JSONObject.NULL);
            } else {
                message.put("content", content.toString());
            }
            JSONArray toolCallArray = new JSONArray();
            for (Map.Entry<Integer, ToolCallBuilder> entry : toolCalls.entrySet()) {
                ToolCallBuilder builder = entry.getValue();
                if (builder.name.length() == 0) continue;
                JSONObject function = new JSONObject();
                function.put("name", builder.name.toString());
                function.put("arguments", builder.arguments.toString());
                JSONObject call = new JSONObject();
                call.put("id", builder.id.isEmpty()
                        ? "call_" + entry.getKey() : builder.id);
                call.put("type", "function");
                call.put("function", function);
                toolCallArray.put(call);
            }
            if (toolCallArray.length() > 0) message.put("tool_calls", toolCallArray);

            Result result = new Result();
            result.rawMessage = message;
            result.text = content.toString().trim();
            result.model = model;
            result.toolCalls = toolCallArray.length() > 0 ? toolCallArray : null;
            result.toolCallsCount = toolCallArray.length();
            if (usage != null) {
                result.promptTokens = usage.optInt("prompt_tokens", 0);
                result.completionTokens = usage.optInt("completion_tokens", 0);
                result.totalTokens = usage.optInt("total_tokens",
                        result.promptTokens + result.completionTokens);
            } else {
                result.promptTokens = AgentContextBudget.estimateMessages(messages);
                result.completionTokens = estimateTokens(content.toString());
                result.totalTokens = result.promptTokens + result.completionTokens;
            }
            result.costUsd = provider.estimateCost(result.promptTokens,
                    result.completionTokens);
            if (result.text.isEmpty() && result.toolCallsCount == 0) {
                throw new ApiException(502,
                        providerName(provider) + " вернул пустой поток");
            }
            return result;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] readAll(InputStream stream) throws Exception {
        if (stream == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = stream.read(buffer)) > 0) out.write(buffer, 0, read);
        return out.toByteArray();
    }

    private static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        return Math.max(1, text.length() / 4);
    }

    public static JSONObject transcribe(ProviderStore.Provider provider, byte[] wav,
                                        String language) throws Exception {
        return transcribe(provider, wav, language, "speech.wav", "audio/wav");
    }

    public static JSONObject transcribe(ProviderStore.Provider provider, byte[] audio,
                                        String language, String filename,
                                        String mime) throws Exception {
        requireKey(provider);
        String model = provider.sttModel == null ? "" : provider.sttModel.trim();
        if (model.isEmpty()) throw new ApiException(400, "не выбрана модель распознавания");
        String base = normalizeBaseUrl(provider.baseUrl);
        if (base.isEmpty()) throw new ApiException(400, "не указан base URL провайдера");
        String boundary = "----VoiceAssistant" + System.nanoTime();
        byte[] body = multipartAudio(boundary, audio, model, language, filename, mime);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        HttpRetry.Response response = HttpRetry.execute(
                "POST", base + "/audio/transcriptions", provider.key.trim(), body,
                "multipart/form-data; boundary=" + boundary,
                15_000, 120_000, 2, headers, null);
        if (response.code != 200) {
            throw new ApiException(response.code, errorMessage(response.text()));
        }
        return new JSONObject(response.text());
    }

    public static byte[] synthesize(ProviderStore.Provider provider, String text,
                                    String format) throws Exception {
        requireKey(provider);
        String model = provider.ttsModel == null ? "" : provider.ttsModel.trim();
        String voice = provider.ttsVoice == null ? "" : provider.ttsVoice.trim();
        if (model.isEmpty()) throw new ApiException(400, "не выбрана модель озвучивания");
        String base = normalizeBaseUrl(provider.baseUrl);
        if (base.isEmpty()) throw new ApiException(400, "не указан base URL провайдера");
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("input", text);
        if (!voice.isEmpty()) body.put("voice", voice);
        body.put("response_format", format == null || format.isEmpty() ? "mp3" : format);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "audio/*");
        HttpRetry.Response response = HttpRetry.execute(
                "POST", base + "/audio/speech", provider.key.trim(),
                body.toString().getBytes(StandardCharsets.UTF_8),
                "application/json; charset=utf-8",
                15_000, 120_000, 2, headers, null);
        if (response.code != 200) {
            throw new ApiException(response.code, errorMessage(response.text()));
        }
        return response.body;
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

    public static String friendlyError(Exception error, String providerName) {
        String name = providerName == null || providerName.trim().isEmpty()
                ? "провайдер" : providerName.trim();
        if (error instanceof ApiException) {
            ApiException api = (ApiException) error;
            String message = api.getMessage() == null ? "" : api.getMessage().trim();
            String lower = message.toLowerCase(Locale.ROOT);
            if (api.code == 401 || lower.contains("unauthorized")
                    || lower.contains("invalid token")) {
                return "неверный ключ " + name + " — проверьте его в настройках";
            }
            if (api.code == 403) {
                if (lower.contains("unsupported_country")
                        || lower.contains("unsupported country")
                        || lower.contains("country, region, or territory")) {
                    return name + " недоступен из текущего региона/сети — проверьте VPN "
                            + "и раздельное туннелирование приложений";
                }
                return "доступ к " + name + " запрещён — проверьте ключ, проект или регион";
            }
            if (api.code == 429) return "слишком много запросов, попробуйте через минуту";
            if (api.code >= 500) return "сервер " + name + " временно недоступен";
            if (!message.isEmpty()) return message;
            return name + " вернул HTTP " + api.code;
        }
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "нет связи с " + name;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        if (lower.contains("timeout") || lower.contains("timed out")) {
            return name + " не ответил вовремя";
        }
        if (lower.contains("unable to resolve host") || lower.contains("unknownhost")) {
            return "нет интернета или " + name + " недоступен";
        }
        return message;
    }

    public static String providerName(ProviderStore.Provider provider) {
        if (provider == null) return "провайдер";
        String name = provider.name == null ? "" : provider.name.trim();
        return name.isEmpty() ? "провайдер" : name;
    }

    private static void requireKey(ProviderStore.Provider provider) throws ApiException {
        if (provider == null || provider.key == null || provider.key.trim().isEmpty()) {
            throw new ApiException(401, "не указан ключ провайдера");
        }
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

    private static byte[] multipartAudio(String boundary, byte[] audio, String model,
                                         String language, String filename, String mime)
            throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        writePart(out, boundary, "model", model);
        if (language != null && !language.isEmpty()) {
            writePart(out, boundary, "language", language);
        }
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"file\"; filename=\""
                + filename + "\"\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Type: " + mime + "\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(audio);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static void writePart(java.io.ByteArrayOutputStream out, String boundary,
                                  String name, String value) throws Exception {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write((value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }
}
