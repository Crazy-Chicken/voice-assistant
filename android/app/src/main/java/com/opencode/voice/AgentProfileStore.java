package com.opencode.voice;

import android.content.Context;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Built-in agent profiles. This is intentionally data, not a mode enum in the
 * runner; later the same shape can be loaded from assets/preferences.
 */
public final class AgentProfileStore {
    public static final String ASSISTANT = "assistant";
    public static final String PLANNER = "planner";
    public static final String EXECUTOR = "executor";
    public static final String EXPLORE = "explore";
    public static final String WRITER = "writer";
    public static final String RESEARCHER = "researcher";
    public static final String REVIEWER = "reviewer";

    private AgentProfileStore() {
    }

    public static AgentProfile get(Context context, String id) {
        return get(id);
    }

    public static AgentProfile get(String id) {
        String key = id == null || id.isEmpty() ? EXECUTOR : id;
        switch (key) {
            case PLANNER:
                return new AgentProfile(PLANNER, "План", "primary",
                        "Read-only планирование и исследование",
                        "Ты в режиме планирования. Разрешено только чтение и анализ. "
                                + "Не создавай, не изменяй, не удаляй и не перемещай файлы, "
                                + "не отправляй вложения и не управляй музыкой. Составь план "
                                + "и выполни read-only исследование; не притворяйся, что "
                                + "что-то изменил.",
                        "", 8, planTools(), true);
            case ASSISTANT:
                return new AgentProfile(ASSISTANT, "Ассистент", "primary",
                        "Быстрый голосовой и текстовый помощник",
                        "Ты голосовой ассистент. Отвечай коротко и по делу. "
                                + "Не выполняй destructive-действия без явного подтверждения.",
                        "", 8, safeTools(), true);
            case EXPLORE:
                return new AgentProfile(EXPLORE, "Explore", "subagent",
                        "Поиск и чтение без изменений",
                        "Ты вспомогательный агент explore. Работай только с чтением: "
                                + "погода, поиск, курсы, геолокация, поиск/чтение файлов, "
                                + "папки, backup'ы, анализ видео, статус батареи/сети и "
                                + "текущее время. Не создавай, не изменяй, не удаляй и не "
                                + "перемещай файлы, не управляй музыкой, не отправляй "
                                + "вложения и не задавай вопросов пользователю. Верни "
                                + "краткий фактический итог с путями URI и ссылками.",
                        "", 8, readOnlyTools(), true);
            case RESEARCHER:
                return new AgentProfile(RESEARCHER, "Researcher", "subagent",
                        "Веб-поиск, чтение и сводка",
                        "Ты исследователь. Ищи и читай источники, проверяй факты и "
                                + "возвращай краткий итог со ссылками. Не изменяй файлы.",
                        "", 10, readOnlyTools(), true);
            case REVIEWER:
                return new AgentProfile(REVIEWER, "Reviewer", "subagent",
                        "Проверка результата без изменений",
                        "Ты ревьюер. Проверь результат и перечисли конкретные проблемы "
                                + "по важности. Ничего не изменяй.",
                        "", 6, readOnlyTools(), true);
            case WRITER:
                return new AgentProfile(WRITER, "Writer", "subagent",
                        "Создание и перезапись текстовых файлов",
                        "Ты вспомогательный агент writer. Можешь искать и читать файлы, "
                                + "анализировать видео, пользоваться поиском и создавать или "
                                + "перезаписывать текстовые файлы в разрешённых SAF-папках. "
                                + "Перед созданием получи folder_uri через device_file_roots. "
                                + "Не удаляй, не перемещай и не отправляй файлы, не управляй "
                                + "музыкой и не задавай вопросов пользователю. Любая запись "
                                + "требует подтверждения. Если задача просит создать или "
                                + "изменить файл, обязательно вызови device_file_create или "
                                + "device_file_write. Верни имя файла и URI.",
                        "", 8, writerTools(), false);
            case EXECUTOR:
            default:
                return new AgentProfile(EXECUTOR, "Агент", "primary",
                        "План, инструменты и выполнение",
                        "Ты автономный агент на телефоне. Для сложных задач можешь "
                                + "обновлять план; для простых план не обязателен. "
                                + "Не выдумывай данные, проверяй результаты инструментов и "
                                + "не выполняй лишних dangerous-действий.",
                        "", 16, null, true);
        }
    }

    public static String profileIdForMode(String mode) {
        if (AgentRunStore.MODE_PLAN.equals(mode)) return PLANNER;
        if (AgentRunStore.MODE_CHAT.equals(mode)) return ASSISTANT;
        return EXECUTOR;
    }

    private static Set<String> planTools() {
        return set("weather_get", "web_search", "web_fetch", "currency_convert",
                "get_current_location", "device_file_search", "device_file_read",
                "device_file_roots", "device_file_backups", "device_video_analyze",
                "device_video_frames", "device_battery_status", "device_network_status",
                "device_current_time", "device_snapshot", "artifact_read",
                "agent_update_plan", "agent_spawn", "agent_spawn_batch",
                "agent_subagent_status", "agent_question");
    }

    private static Set<String> safeTools() {
        return set("weather_get", "web_search", "web_fetch", "currency_convert",
                "get_current_location", "device_file_search", "device_file_read",
                "device_file_roots", "device_file_backups", "device_video_analyze",
                "device_video_frames", "device_music_control", "device_battery_status",
                "device_network_status", "device_current_time", "device_snapshot", "artifact_read",
                "agent_question");
    }

    private static Set<String> readOnlyTools() {
        return set("weather_get", "web_search", "web_fetch", "currency_convert",
                "get_current_location", "device_file_search", "device_file_read",
                "device_file_roots", "device_file_backups", "device_video_analyze",
                "device_video_frames", "device_battery_status",
                "device_network_status", "device_current_time", "device_snapshot", "artifact_read");
    }

    private static Set<String> writerTools() {
        Set<String> tools = readOnlyTools();
        tools.add("device_file_create");
        tools.add("device_file_write");
        return tools;
    }

    private static Set<String> set(String... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }
}
