package com.opencode.voice;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * Snapshot of the tools visible for one run. It is built from the current
 * McpManager catalog, so existing implementations do not change while the
 * agent moves to a single registry.
 */
public final class ToolRegistry {
    private final LinkedHashMap<String, ToolSpec> specs = new LinkedHashMap<>();

    private ToolRegistry() {
    }

    public static ToolRegistry from(McpManager mcp) {
        ToolRegistry registry = new ToolRegistry();
        try {
            JSONArray tools = mcp.toolsForEnabled();
            for (int i = 0; i < tools.length(); i++) {
                JSONObject tool = tools.optJSONObject(i);
                if (tool == null) continue;
                JSONObject function = tool.optJSONObject("function");
                if (function == null) continue;
                String name = function.optString("name", "").trim();
                if (name.isEmpty()) continue;
                String description = function.optString("description", "");
                JSONObject schema = function.optJSONObject("parameters");
                if (schema == null) schema = new JSONObject();
                boolean mcpTool = name.toLowerCase(Locale.ROOT).startsWith("mcp_");
                String risk = ToolCatalog.riskOf(name);
                boolean voiceAllowed = !mcpTool && ToolCatalog.voiceAllowed(name);
                ToolSpec spec = new ToolSpec(
                        name,
                        ToolCatalog.titleOf(name),
                        description,
                        schema,
                        mcp.actionFor(name),
                        risk,
                        mcp.permissionKey(name),
                        voiceAllowed,
                        ToolCatalog.idempotent(name),
                        timeoutFor(name),
                        8_000);
                registry.specs.put(name, spec);
            }
        } catch (Exception ignored) {
            // A broken tool catalog must not prevent the agent from starting.
        }
        try {
            JSONObject properties = new JSONObject();
            JSONObject id = new JSONObject();
            id.put("type", "string");
            id.put("description", "id артефакта из пометки «artifact_read с id=…»");
            properties.put("id", id);
            JSONObject offset = new JSONObject();
            offset.put("type", "integer");
            offset.put("description", "Начальный символ, по умолчанию 0");
            properties.put("offset", offset);
            JSONObject maxChars = new JSONObject();
            maxChars.put("type", "integer");
            maxChars.put("description", "Сколько символов вернуть, максимум 12000");
            properties.put("max_chars", maxChars);
            JSONObject schema = new JSONObject();
            schema.put("type", "object");
            schema.put("properties", properties);
            schema.put("required", new JSONArray().put("id"));
            registry.specs.put("artifact_read", new ToolSpec(
                    "artifact_read",
                    "Чтение артефакта",
                    "Прочитать полный сохранённый результат инструмента по id. "
                            + "Используй offset из подсказки, чтобы продолжить чтение.",
                    schema,
                    "files.read",
                    PermissionManager.RISK_SAFE,
                    "artifact_read",
                    true,
                    true,
                    30_000L,
                    13_000));
        } catch (Exception ignored) {
            // The internal reader is optional; other tools still work.
        }
        return registry;
    }

    public ToolSpec find(String name) {
        return name == null ? null : specs.get(name);
    }

    public List<ToolSpec> specs() {
        return new ArrayList<>(specs.values());
    }

    public JSONArray jsonTools() {
        JSONArray array = new JSONArray();
        for (ToolSpec spec : specs.values()) {
            JSONObject tool = spec.toToolJson();
            if (tool.length() > 0) array.put(tool);
        }
        return array;
    }

    public JSONArray jsonTools(java.util.Set<String> allowed) {
        JSONArray array = new JSONArray();
        for (ToolSpec spec : specs.values()) {
            if (allowed != null && !allowed.contains(spec.name)) continue;
            JSONObject tool = spec.toToolJson();
            if (tool.length() > 0) array.put(tool);
        }
        return array;
    }

    public boolean contains(String name) {
        return name != null && specs.containsKey(name);
    }

    public int size() {
        return specs.size();
    }

    private static long timeoutFor(String name) {
        if (name == null) return 120_000L;
        if (name.startsWith("web_")) return 30_000L;
        if ("device_video_analyze".equals(name)
                || "device_video_frames".equals(name)) return 300_000L;
        if ("artifact_read".equals(name)) return 30_000L;
        if (name.startsWith("device_file_")) return 60_000L;
        if (name.startsWith("mcp_")) return 120_000L;
        return 120_000L;
    }
}
