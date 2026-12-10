package com.opencode.voice;

/** Normalized result of one tool execution. */
public final class ToolResult {
    public final boolean ok;
    public final boolean denied;
    public final boolean truncated;
    public final String text;

    private ToolResult(boolean ok, boolean denied, boolean truncated, String text) {
        this.ok = ok;
        this.denied = denied;
        this.truncated = truncated;
        this.text = text == null ? "" : text;
    }

    public static ToolResult ok(String text) {
        return new ToolResult(true, false, false, text);
    }

    public static ToolResult error(String text) {
        return new ToolResult(false, false, false, text);
    }

    public static ToolResult denied(String text) {
        return new ToolResult(false, true, false, text);
    }

    public static ToolResult truncated(String text) {
        return new ToolResult(true, false, true, text);
    }

    public boolean isError() {
        return !ok;
    }
}
