package com.opencode.voice;

/** User-facing policy for how strongly the agent should prefer the terminal. */
public enum ToolPreference {
    LOW("Низкий", "Терминал доступен, но без специального предпочтения"),
    MEDIUM("Средний", "Терминал первый в списке; модель получает рекомендацию для shell-задач"),
    HIGH("Высокий", "Терминал первый; простые device-status tools, которые он заменяет, скрываются"),
    TERMINAL_ONLY("Только терминал", "В registry остаются terminal_exec и artifact_read");

    public final String label;
    public final String description;

    ToolPreference(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public static ToolPreference fromStored(String value, ToolPreference fallback) {
        if (value == null || value.trim().isEmpty()) return fallback;
        try {
            return valueOf(value.trim());
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
