package com.opencode.voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * OpenAI-compatible provider presets. The user can add several providers and
 * switch the active one; custom endpoints are supported as well.
 */
public final class ProviderPresets {
    public static class Preset {
        public final String id;
        public final String name;
        public final String baseUrl;
        public final String defaultModel;
        public final String sessionHeader;
        public final boolean supportsStt;
        public final boolean supportsTts;
        public final String sttModel;
        public final String ttsModel;
        public final String ttsVoice;
        public final String description;

        Preset(String id, String name, String baseUrl, String defaultModel,
               String sessionHeader, boolean supportsStt, boolean supportsTts,
               String sttModel, String ttsModel, String ttsVoice, String description) {
            this.id = id;
            this.name = name;
            this.baseUrl = baseUrl;
            this.defaultModel = defaultModel;
            this.sessionHeader = sessionHeader;
            this.supportsStt = supportsStt;
            this.supportsTts = supportsTts;
            this.sttModel = sttModel;
            this.ttsModel = ttsModel;
            this.ttsVoice = ttsVoice;
            this.description = description;
        }
    }

    private static final List<Preset> PRESETS = new ArrayList<>();
    private static final List<String> OPENAI_VOICES = Arrays.asList(
            "alloy", "ash", "ballad", "coral", "echo", "fable", "nova",
            "onyx", "sage", "shimmer", "verse", "marin", "cedar");

    static {
        PRESETS.add(new Preset("opencode", "OpenCode Go",
                "https://opencode.ai/inference/go/openai/v1",
                "deepseek-v4.1-flash", "x-opencode-session",
                false, false, "", "", "",
                "Основной провайдер по умолчанию."));
        PRESETS.add(new Preset("openai", "OpenAI",
                "https://api.openai.com/v1",
                "gpt-4.1-mini", "",
                true, true, "whisper-1", "gpt-4o-mini-tts", "alloy",
                "OpenAI Platform API: текст, изображения, Whisper STT и TTS."));
        PRESETS.add(new Preset("openrouter", "OpenRouter",
                "https://openrouter.ai/api/v1",
                "openai/gpt-4.1-mini", "",
                false, false, "", "", "",
                "Агрегатор моделей OpenAI-совместимого формата."));
        PRESETS.add(new Preset("groq", "Groq",
                "https://api.groq.com/openai/v1",
                "llama-3.3-70b-versatile", "",
                false, false, "", "", "",
                "Быстрый OpenAI-совместимый inference."));
        PRESETS.add(new Preset("mistral", "Mistral",
                "https://api.mistral.ai/v1",
                "mistral-small-latest", "",
                false, false, "", "", "",
                "OpenAI-совместимый endpoint Mistral."));
        PRESETS.add(new Preset("deepseek", "DeepSeek",
                "https://api.deepseek.com/v1",
                "deepseek-chat", "",
                false, false, "", "", "",
                "OpenAI-совместимый endpoint DeepSeek."));
        PRESETS.add(new Preset("together", "Together AI",
                "https://api.together.xyz/v1",
                "meta-llama/Llama-3.3-70B-Instruct-Turbo", "",
                false, false, "", "", "",
                "OpenAI-совместимый inference Together."));
        PRESETS.add(new Preset("custom", "Custom OpenAI-compatible",
                "", "", "",
                false, false, "", "", "",
                "Свой base URL, ключ и модель."));
    }

    private ProviderPresets() {
    }

    public static List<Preset> all() {
        return new ArrayList<>(PRESETS);
    }

    /**
     * Built-in voices for providers whose speech endpoint has a fixed voice
     * set but no discovery endpoint. OpenAI's /audio/speech accepts these
     * names across its TTS models.
     */
    public static List<String> ttsVoices(String presetId) {
        if ("openai".equals(presetId)) return new ArrayList<>(OPENAI_VOICES);
        return new ArrayList<>();
    }

    public static Preset find(String id) {
        for (Preset preset : PRESETS) {
            if (preset.id.equals(id)) return preset;
        }
        return PRESETS.get(PRESETS.size() - 1);
    }

    public static String defaultId() {
        return "opencode";
    }
}
