package com.opencode.voice;

import org.json.JSONObject;

/** Immutable metadata and model-facing schema for one tool. */
public final class ToolSpec {
    public final String name;
    public final String title;
    public final String description;
    public final JSONObject inputSchema;
    public final String action;
    public final String risk;
    public final String policyKey;
    public final boolean voiceAllowed;
    public final boolean idempotent;
    public final long timeoutMs;
    public final int maxOutputChars;

    public ToolSpec(String name, String title, String description,
                    JSONObject inputSchema, String action, String risk,
                    String policyKey, boolean voiceAllowed, boolean idempotent,
                    long timeoutMs, int maxOutputChars) {
        this.name = name == null ? "" : name;
        this.title = title == null ? this.name : title;
        this.description = description == null ? "" : description;
        this.inputSchema = inputSchema == null ? new JSONObject() : inputSchema;
        this.action = action == null ? this.name : action;
        this.risk = risk == null ? PermissionManager.RISK_CONFIRM : risk;
        this.policyKey = policyKey == null || policyKey.isEmpty() ? this.name : policyKey;
        this.voiceAllowed = voiceAllowed;
        this.idempotent = idempotent;
        this.timeoutMs = timeoutMs <= 0 ? 60_000 : timeoutMs;
        this.maxOutputChars = maxOutputChars <= 0 ? 8_000 : maxOutputChars;
    }

    public JSONObject toToolJson() {
        try {
            JSONObject function = new JSONObject();
            function.put("name", name);
            function.put("description", description);
            function.put("parameters", inputSchema);
            JSONObject tool = new JSONObject();
            tool.put("type", "function");
            tool.put("function", function);
            return tool;
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }
}
