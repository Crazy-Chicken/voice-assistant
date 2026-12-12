package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Local list of model providers. API keys are encrypted with Android Keystore
 * before being written to SharedPreferences.
 */
public class ProviderStore {
    private static final String PREFS = "opencode_voice";
    private static final String KEY_PROVIDERS = "providersJson";
    private static final String KEY_ACTIVE = "activeProviderId";

    public static class Provider {
        public String id = "";
        public String presetId = "custom";
        public String name = "";
        public String baseUrl = "";
        public String model = "";
        public String sessionHeader = "";
        public boolean supportsStt = false;
        public boolean supportsTts = false;
        public String sttModel = "";
        public String ttsModel = "";
        public String ttsVoice = "";
        public String key = "";
        public String modelName = "";
        public boolean modelConfigKnown = false;
        public boolean modelConfigChecked = false;
        public boolean supportsReasoning = false;
        public String reasoningEffortsJson = "[]";
        public int contextLimit = 0;
        public int outputLimit = 0;
        public boolean supportsTemperature = false;
        public boolean supportsTopP = false;
        public boolean supportsTopK = false;
        public String reasoningEffort = "";
        public float temperature = -1f;
        public float topP = 1f;
        public int topK = 0;
        public boolean priceKnown = false;
        public double inputPrice = 0;
        public double outputPrice = 0;
        public double cacheReadPrice = 0;

        public float effectiveTemperature(float fallback) {
            return temperature >= 0f ? temperature : fallback;
        }

        /** Context window used for request assembly when the catalog has no limit. */
        public int effectiveContextLimit() {
            return contextLimit > 0 ? contextLimit : 32_000;
        }

        /** Output cap reserved in the context budget and sent as max_tokens. */
        public int effectiveOutputLimit() {
            return outputLimit > 0 ? Math.min(outputLimit, 8_000) : 4_000;
        }

        public double estimateCost(long promptTokens, long completionTokens) {
            if (!priceKnown) return 0;
            return promptTokens / 1_000_000.0 * inputPrice
                    + completionTokens / 1_000_000.0 * outputPrice;
        }

        public List<String> reasoningEfforts() {
            List<String> efforts = new ArrayList<>();
            try {
                JSONArray array = new JSONArray(reasoningEffortsJson);
                for (int i = 0; i < array.length(); i++) {
                    String effort = array.optString(i, "");
                    if (!effort.isEmpty()) efforts.add(effort);
                }
            } catch (Exception ignored) {
                // no valid config
            }
            return efforts;
        }

        public void applyModelConfig(ProviderClient.ModelInfo info) {
            if (info == null) {
                clearModelConfig(true);
                return;
            }
            modelName = info.name == null ? "" : info.name;
            modelConfigKnown = info.configKnown;
            modelConfigChecked = true;
            supportsReasoning = info.reasoningSupported && !info.reasoningEfforts.isEmpty();
            reasoningEffortsJson = new JSONArray(info.reasoningEfforts).toString();
            supportsTemperature = info.supportsTemperature;
            supportsTopP = info.supportsTopP;
            supportsTopK = info.supportsTopK;
            contextLimit = info.contextLimit;
            outputLimit = info.outputLimit;
            priceKnown = info.priceKnown;
            inputPrice = info.inputPrice;
            outputPrice = info.outputPrice;
            cacheReadPrice = info.cacheReadPrice;
            if (!supportsReasoning || !info.reasoningEfforts.contains(reasoningEffort)) {
                reasoningEffort = "";
            }
        }

        public void clearModelConfig(boolean checked) {
            modelName = "";
            modelConfigKnown = false;
            modelConfigChecked = checked;
            supportsReasoning = false;
            reasoningEffortsJson = "[]";
            supportsTemperature = false;
            supportsTopP = false;
            supportsTopK = false;
            contextLimit = 0;
            outputLimit = 0;
            priceKnown = false;
            inputPrice = 0;
            outputPrice = 0;
            cacheReadPrice = 0;
            reasoningEffort = "";
        }

        public Provider copy() {
            Provider copy = new Provider();
            copy.id = id;
            copy.presetId = presetId;
            copy.name = name;
            copy.baseUrl = baseUrl;
            copy.model = model;
            copy.sessionHeader = sessionHeader;
            copy.supportsStt = supportsStt;
            copy.supportsTts = supportsTts;
            copy.sttModel = sttModel;
            copy.ttsModel = ttsModel;
            copy.ttsVoice = ttsVoice;
            copy.key = key;
            copy.modelName = modelName;
            copy.modelConfigKnown = modelConfigKnown;
            copy.modelConfigChecked = modelConfigChecked;
            copy.supportsReasoning = supportsReasoning;
            copy.reasoningEffortsJson = reasoningEffortsJson;
            copy.contextLimit = contextLimit;
            copy.outputLimit = outputLimit;
            copy.supportsTemperature = supportsTemperature;
            copy.supportsTopP = supportsTopP;
            copy.supportsTopK = supportsTopK;
            copy.reasoningEffort = reasoningEffort;
            copy.temperature = temperature;
            copy.topP = topP;
            copy.topK = topK;
            copy.priceKnown = priceKnown;
            copy.inputPrice = inputPrice;
            copy.outputPrice = outputPrice;
            copy.cacheReadPrice = cacheReadPrice;
            return copy;
        }

        public boolean hasKey() {
            return key != null && !key.trim().isEmpty();
        }

        public boolean cloudSttReady() {
            return supportsStt && hasKey()
                    && sttModel != null && !sttModel.trim().isEmpty()
                    && ProviderClient.normalizeBaseUrl(baseUrl).length() > 0;
        }

        public boolean cloudTtsReady() {
            return supportsTts && hasKey()
                    && ttsModel != null && !ttsModel.trim().isEmpty()
                    && ttsVoice != null && !ttsVoice.trim().isEmpty()
                    && ProviderClient.normalizeBaseUrl(baseUrl).length() > 0;
        }

        public JSONObject toJson(String encryptedKey) {
            JSONObject object = new JSONObject();
            try {
                object.put("id", id);
                object.put("presetId", presetId);
                object.put("name", name);
                object.put("baseUrl", baseUrl);
                object.put("model", model);
                object.put("sessionHeader", sessionHeader);
                object.put("supportsStt", supportsStt);
                object.put("supportsTts", supportsTts);
                object.put("sttModel", sttModel);
                object.put("ttsModel", ttsModel);
                object.put("ttsVoice", ttsVoice);
                object.put("modelName", modelName);
                object.put("modelConfigKnown", modelConfigKnown);
                object.put("modelConfigChecked", modelConfigChecked);
                object.put("supportsReasoning", supportsReasoning);
                object.put("reasoningEffortsJson", reasoningEffortsJson);
                object.put("supportsTemperature", supportsTemperature);
                object.put("supportsTopP", supportsTopP);
                object.put("supportsTopK", supportsTopK);
                object.put("contextLimit", contextLimit);
                object.put("outputLimit", outputLimit);
                object.put("priceKnown", priceKnown);
                object.put("inputPrice", inputPrice);
                object.put("outputPrice", outputPrice);
                object.put("cacheReadPrice", cacheReadPrice);
                object.put("reasoningEffort", reasoningEffort);
                object.put("temperature", temperature);
                object.put("topP", topP);
                object.put("topK", topK);
                object.put("key", encryptedKey == null ? "" : encryptedKey);
            } catch (Exception ignored) {
                // skip malformed provider
            }
            return object;
        }

        public static Provider fromJson(JSONObject object) {
            Provider provider = new Provider();
            provider.id = object.optString("id", "");
            provider.presetId = object.optString("presetId", "custom");
            provider.name = object.optString("name", "Provider");
            provider.baseUrl = object.optString("baseUrl", "");
            provider.model = object.optString("model", "");
            provider.sessionHeader = object.optString("sessionHeader", "");
            provider.supportsStt = object.optBoolean("supportsStt", false);
            provider.supportsTts = object.optBoolean("supportsTts", false);
            provider.sttModel = object.optString("sttModel", "");
            provider.ttsModel = object.optString("ttsModel", "");
            provider.ttsVoice = object.optString("ttsVoice", "");
            provider.modelName = object.optString("modelName", "");
            provider.modelConfigKnown = object.optBoolean("modelConfigKnown", false);
            provider.modelConfigChecked = object.optBoolean("modelConfigChecked", false);
            provider.supportsReasoning = object.optBoolean("supportsReasoning", false);
            provider.reasoningEffortsJson = object.optString("reasoningEffortsJson", "[]");
            provider.supportsTemperature = object.optBoolean("supportsTemperature", false);
            provider.supportsTopP = object.optBoolean("supportsTopP", false);
            provider.supportsTopK = object.optBoolean("supportsTopK", false);
            provider.contextLimit = object.optInt("contextLimit", 0);
            provider.outputLimit = object.optInt("outputLimit", 0);
            provider.priceKnown = object.optBoolean("priceKnown", false);
            provider.inputPrice = object.optDouble("inputPrice", 0);
            provider.outputPrice = object.optDouble("outputPrice", 0);
            provider.cacheReadPrice = object.optDouble("cacheReadPrice", 0);
            provider.reasoningEffort = object.optString("reasoningEffort", "");
            provider.temperature = (float) object.optDouble("temperature", -1d);
            provider.topP = (float) object.optDouble("topP", 1d);
            provider.topK = object.optInt("topK", 0);
            provider.key = SecureKeyStore.decrypt(object.optString("key", ""));
            return provider;
        }
    }

    private final SharedPreferences prefs;
    private final ArrayList<Provider> providers = new ArrayList<>();
    private String activeId = "";

    public ProviderStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public synchronized void reload() {
        providers.clear();
        activeId = "";
        load();
    }

    public synchronized List<Provider> list() {
        return new ArrayList<>(providers);
    }

    public synchronized Provider get(String id) {
        for (Provider provider : providers) {
            if (provider.id.equals(id)) return provider;
        }
        return null;
    }

    public synchronized Provider active() {
        Provider provider = get(activeId);
        if (provider != null) return provider;
        if (providers.isEmpty()) {
            Provider fallback = createFromPreset("opencode");
            fallback.id = "opencode";
            providers.add(fallback);
            activeId = fallback.id;
            save();
            return fallback;
        }
        activeId = providers.get(0).id;
        save();
        return providers.get(0);
    }

    public synchronized void setActive(String id) {
        if (get(id) == null) return;
        activeId = id;
        save();
    }

    public synchronized void add(Provider provider, boolean makeActive) {
        if (provider.id == null || provider.id.isEmpty()) {
            provider.id = newId(provider.presetId);
        }
        providers.add(provider);
        if (makeActive || activeId.isEmpty()) activeId = provider.id;
        save();
    }

    public synchronized void update(Provider provider) {
        for (int i = 0; i < providers.size(); i++) {
            if (providers.get(i).id.equals(provider.id)) {
                providers.set(i, provider);
                save();
                return;
            }
        }
        add(provider, true);
    }

    public synchronized void delete(String id) {
        providers.removeIf(provider -> provider.id.equals(id));
        if (id.equals(activeId)) {
            activeId = providers.isEmpty() ? "" : providers.get(0).id;
        }
        save();
    }

    public synchronized void save() {
        List<String> encryptedKeys = new ArrayList<>();
        for (Provider provider : providers) {
            if (!provider.hasKey()) {
                encryptedKeys.add("");
                continue;
            }
            String encrypted = SecureKeyStore.encrypt(provider.key);
            if (encrypted.isEmpty()) {
                Log.e("VoiceAssistant", "Provider key encryption failed; settings not saved");
                return;
            }
            encryptedKeys.add(encrypted);
        }
        JSONArray array = new JSONArray();
        for (int i = 0; i < providers.size(); i++) {
            array.put(providers.get(i).toJson(encryptedKeys.get(i)));
        }
        prefs.edit()
                .putString(KEY_PROVIDERS, array.toString())
                .putString(KEY_ACTIVE, activeId)
                .apply();
    }

    public synchronized Provider createFromPreset(String presetId) {
        ProviderPresets.Preset preset = ProviderPresets.find(presetId);
        Provider provider = new Provider();
        provider.id = "opencode".equals(preset.id) && get("opencode") == null
                ? "opencode" : newId(preset.id);
        provider.presetId = preset.id;
        provider.name = preset.name;
        provider.baseUrl = preset.baseUrl;
        provider.model = preset.defaultModel;
        provider.sessionHeader = preset.sessionHeader;
        provider.supportsStt = preset.supportsStt;
        provider.supportsTts = preset.supportsTts;
        provider.sttModel = preset.sttModel;
        provider.ttsModel = preset.ttsModel;
        provider.ttsVoice = preset.ttsVoice;
        return provider;
    }

    private String newId(String presetId) {
        String base = presetId == null || presetId.isEmpty() ? "custom" : presetId;
        return base + "_" + System.currentTimeMillis();
    }

    private void load() {
        String raw = prefs.getString(KEY_PROVIDERS, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                JSONArray array = new JSONArray(raw);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject object = array.optJSONObject(i);
                    if (object != null) providers.add(Provider.fromJson(object));
                }
            } catch (Exception ignored) {
                // fall through to migration/default
            }
        }
        activeId = prefs.getString(KEY_ACTIVE, "");

        if (providers.isEmpty()) {
            Provider legacy = createFromPreset("opencode");
            legacy.id = "opencode";
            legacy.name = "OpenCode Go";
            legacy.baseUrl = ProviderClient.normalizeBaseUrl(
                    prefs.getString("apiBaseUrl", legacy.baseUrl));
            if (legacy.baseUrl.isEmpty()) legacy.baseUrl = ProviderPresets.find("opencode").baseUrl;
            String oldModel = prefs.getString("model", "").trim();
            if (oldModel.isEmpty()) oldModel = legacy.model;
            if (oldModel.startsWith("opencode-go/")) {
                oldModel = oldModel.substring("opencode-go/".length());
            }
            legacy.model = oldModel;
            legacy.key = prefs.getString("apiKey", "");
            providers.add(legacy);
            activeId = legacy.id;
            save();
            // Remove the plaintext key only after Keystore confirmed that it
            // can encrypt it. If Keystore is temporarily unavailable, keep the
            // legacy value so the next launch can retry.
            if (!legacy.key.isEmpty() && !SecureKeyStore.encrypt(legacy.key).isEmpty()) {
                prefs.edit().remove("apiKey").apply();
            }
        }
        if (activeId.isEmpty() || get(activeId) == null) {
            activeId = providers.get(0).id;
            save();
        }
        recoverLegacyKey();
    }

    /**
     * Repairs a provider whose encrypted key could not be written by an older
     * build while the plaintext legacy key is still available.
     */
    private void recoverLegacyKey() {
        String plain = prefs.getString("apiKey", "").trim();
        if (plain.isEmpty()) return;
        Provider provider = get(activeId);
        if (provider == null || !"opencode".equals(provider.presetId)) return;
        if (provider.key != null && !provider.key.trim().isEmpty()) return;
        provider.key = plain;
        save();
        if (!SecureKeyStore.encrypt(plain).isEmpty()) {
            prefs.edit().remove("apiKey").apply();
        }
    }
}
