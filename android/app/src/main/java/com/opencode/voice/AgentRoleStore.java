package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-role model overrides for subagents. A role either points to one model or
 * keeps a small cached shortlist of priced tool-capable models and picks the
 * cheapest one at spawn time.
 */
public final class AgentRoleStore {
    public static final String ROLE_EXPLORE = "explore";
    public static final String ROLE_WRITER = "writer";
    public static final String ROLE_COMPACTION = "compaction";

    private static final String PREFS = "opencode_voice_agent_roles";
    private static final int MAX_AUTO_CANDIDATES = 12;

    public static class ModelConfig {
        public String providerId = "";
        public String model = "";
        public String modelName = "";
        public boolean configKnown = false;
        public boolean supportsReasoning = false;
        public String reasoningEffortsJson = "[]";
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

        public static ModelConfig fromInfo(String providerId, ProviderClient.ModelInfo info) {
            ModelConfig config = new ModelConfig();
            config.providerId = providerId == null ? "" : providerId;
            config.model = info == null ? "" : info.id;
            config.modelName = info == null ? "" : info.name;
            config.configKnown = info != null && info.configKnown;
            config.supportsReasoning = info != null && info.reasoningSupported;
            config.reasoningEffortsJson = info == null
                    ? "[]" : new JSONArray(info.reasoningEfforts).toString();
            config.supportsTemperature = info != null && info.supportsTemperature;
            config.supportsTopP = info != null && info.supportsTopP;
            config.supportsTopK = info != null && info.supportsTopK;
            config.toolsSupported = info != null && info.toolsSupported;
            config.contextLimit = info == null ? 0 : info.contextLimit;
            config.outputLimit = info == null ? 0 : info.outputLimit;
            config.priceKnown = info != null && info.priceKnown;
            config.inputPrice = info == null ? 0 : info.inputPrice;
            config.outputPrice = info == null ? 0 : info.outputPrice;
            config.cacheReadPrice = info == null ? 0 : info.cacheReadPrice;
            return config;
        }

        public double blendedPrice() {
            return inputPrice + outputPrice;
        }

        public JSONObject toJson() {
            JSONObject object = new JSONObject();
            try {
                object.put("providerId", providerId);
                object.put("model", model);
                object.put("modelName", modelName);
                object.put("configKnown", configKnown);
                object.put("supportsReasoning", supportsReasoning);
                object.put("reasoningEffortsJson", reasoningEffortsJson);
                object.put("supportsTemperature", supportsTemperature);
                object.put("supportsTopP", supportsTopP);
                object.put("supportsTopK", supportsTopK);
                object.put("toolsSupported", toolsSupported);
                object.put("contextLimit", contextLimit);
                object.put("outputLimit", outputLimit);
                object.put("priceKnown", priceKnown);
                object.put("inputPrice", inputPrice);
                object.put("outputPrice", outputPrice);
                object.put("cacheReadPrice", cacheReadPrice);
            } catch (Exception ignored) {
                // skip malformed value
            }
            return object;
        }

        public static ModelConfig fromJson(JSONObject object) {
            ModelConfig config = new ModelConfig();
            if (object == null) return config;
            config.providerId = object.optString("providerId", "");
            config.model = object.optString("model", "");
            config.modelName = object.optString("modelName", "");
            config.configKnown = object.optBoolean("configKnown", false);
            config.supportsReasoning = object.optBoolean("supportsReasoning", false);
            config.reasoningEffortsJson = object.optString("reasoningEffortsJson", "[]");
            config.supportsTemperature = object.optBoolean("supportsTemperature", false);
            config.supportsTopP = object.optBoolean("supportsTopP", false);
            config.supportsTopK = object.optBoolean("supportsTopK", false);
            config.toolsSupported = object.optBoolean("toolsSupported", false);
            config.contextLimit = object.optInt("contextLimit", 0);
            config.outputLimit = object.optInt("outputLimit", 0);
            config.priceKnown = object.optBoolean("priceKnown", false);
            config.inputPrice = object.optDouble("inputPrice", 0);
            config.outputPrice = object.optDouble("outputPrice", 0);
            config.cacheReadPrice = object.optDouble("cacheReadPrice", 0);
            return config;
        }
    }

    public static class RoleModel {
        public boolean auto = false;
        public final List<ModelConfig> candidates = new ArrayList<>();

        public ModelConfig pick() {
            if (candidates.isEmpty()) return null;
            if (!auto) return candidates.get(0);
            ModelConfig best = null;
            for (ModelConfig candidate : candidates) {
                if (candidate.model == null || candidate.model.isEmpty()) continue;
                if (best == null || candidate.blendedPrice() < best.blendedPrice()) {
                    best = candidate;
                }
            }
            return best;
        }

        public String label() {
            ModelConfig chosen = pick();
            if (chosen == null) return "как у агента";
            if (!auto) return chosen.model;
            return "авто: " + chosen.model + " (дешевле)";
        }

        public JSONObject toJson() {
            JSONObject object = new JSONObject();
            try {
                object.put("auto", auto);
                JSONArray array = new JSONArray();
                for (ModelConfig candidate : candidates) array.put(candidate.toJson());
                object.put("candidates", array);
            } catch (Exception ignored) {
                // skip malformed value
            }
            return object;
        }

        public static RoleModel fromJson(JSONObject object) {
            RoleModel model = new RoleModel();
            if (object == null) return model;
            model.auto = object.optBoolean("auto", false);
            JSONArray array = object.optJSONArray("candidates");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    ModelConfig config = ModelConfig.fromJson(array.optJSONObject(i));
                    if (config.model != null && !config.model.isEmpty()) {
                        model.candidates.add(config);
                    }
                }
            }
            return model;
        }
    }

    private AgentRoleStore() {
    }

    public static RoleModel get(Context context, String role) {
        if (context == null || role == null) return null;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(role, "");
        if (raw == null || raw.isEmpty()) return null;
        try {
            RoleModel model = RoleModel.fromJson(new JSONObject(raw));
            return model.candidates.isEmpty() ? null : model;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static void set(Context context, String role, RoleModel model) {
        if (context == null || role == null) return;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (model == null || model.candidates.isEmpty()) {
            prefs.edit().remove(role).apply();
            return;
        }
        prefs.edit().putString(role, model.toJson().toString()).apply();
    }

    public static void clear(Context context, String role) {
        if (context == null || role == null) return;
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(role).apply();
    }

    public static RoleModel manual(String providerId, ProviderClient.ModelInfo info) {
        RoleModel model = new RoleModel();
        model.auto = false;
        model.candidates.add(ModelConfig.fromInfo(providerId, info));
        return model;
    }

    public static RoleModel automatic(String providerId, List<ProviderClient.ModelInfo> infos) {
        return automatic(providerId, infos, true);
    }

    public static RoleModel automatic(String providerId,
                                      List<ProviderClient.ModelInfo> infos,
                                      boolean requireTools) {
        List<ProviderClient.ModelInfo> priced = new ArrayList<>();
        for (ProviderClient.ModelInfo info : infos) {
            if (info == null || info.id == null || info.id.isEmpty()) continue;
            if (!info.priceKnown || (requireTools && !info.toolsSupported)) continue;
            priced.add(info);
        }
        priced.sort((left, right) ->
                Double.compare(left.blendedPrice(), right.blendedPrice()));
        RoleModel model = new RoleModel();
        model.auto = true;
        int count = Math.min(MAX_AUTO_CANDIDATES, priced.size());
        for (int i = 0; i < count; i++) {
            model.candidates.add(ModelConfig.fromInfo(providerId, priced.get(i)));
        }
        return model;
    }

    /**
     * Returns a provider clone with the role model applied. Falls back to the
     * parent provider when the role is not configured or its provider is gone.
     */
    public static ProviderStore.Provider providerFor(Context context, String role,
                                                     ProviderStore.Provider fallback) {
        RoleModel roleModel = get(context, role);
        if (roleModel == null) return fallback;
        ModelConfig config = roleModel.pick();
        if (config == null || config.model == null || config.model.isEmpty()) {
            return fallback;
        }
        ProviderStore.Provider base = fallback;
        if (config.providerId != null && !config.providerId.isEmpty()) {
            ProviderStore.Provider stored = new ProviderStore(context).get(config.providerId);
            if (stored == null || !stored.hasKey()) return fallback;
            base = stored;
        }
        if (base == null) return fallback;
        ProviderStore.Provider provider = base.copy();
        provider.model = config.model;
        provider.modelName = config.modelName;
        provider.modelConfigKnown = config.configKnown;
        provider.modelConfigChecked = true;
        provider.supportsReasoning = config.supportsReasoning;
        provider.reasoningEffortsJson = config.reasoningEffortsJson;
        provider.supportsTemperature = config.supportsTemperature;
        provider.supportsTopP = config.supportsTopP;
        provider.supportsTopK = config.supportsTopK;
        provider.contextLimit = config.contextLimit;
        provider.outputLimit = config.outputLimit;
        provider.priceKnown = config.priceKnown;
        provider.inputPrice = config.inputPrice;
        provider.outputPrice = config.outputPrice;
        provider.cacheReadPrice = config.cacheReadPrice;
        if (!provider.supportsReasoning
                || !provider.reasoningEfforts().contains(provider.reasoningEffort)) {
            provider.reasoningEffort = "";
        }
        if (!provider.supportsTemperature) provider.temperature = -1f;
        if (!provider.supportsTopP) provider.topP = 1f;
        if (!provider.supportsTopK) provider.topK = 0;
        return provider;
    }
}
