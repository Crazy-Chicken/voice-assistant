package com.opencode.voice;

import org.json.JSONObject;

/**
 * One source of truth for tool classification. Schemas and executors remain in
 * McpManager; this class only describes how the agent/runtime treats a tool.
 */
public final class ToolCatalog {
    private ToolCatalog() {
    }

    public static String riskOf(String name) {
        if (name == null) return PermissionManager.RISK_CONFIRM;
        switch (name) {
            case "weather_get":
            case "web_search":
            case "web_fetch":
            case "currency_convert":
            case "get_current_location":
            case "device_file_search":
            case "device_file_read":
            case "device_file_roots":
            case "device_file_backups":
            case "device_video_analyze":
            case "device_video_frames":
            case "device_music_control":
            case "device_battery_status":
            case "device_network_status":
            case "device_current_time":
            case "device_snapshot":
            case "artifact_read":
                return PermissionManager.RISK_SAFE;
            case "device_file_write":
            case "device_file_edit":
            case "device_file_delete":
            case "device_file_move":
            case "device_file_restore":
            case "terminal_exec":
                return PermissionManager.RISK_DESTRUCTIVE;
            case "device_ui_dump":
            case "device_input_text":
                return PermissionManager.RISK_CONFIRM;
            default:
                return PermissionManager.RISK_CONFIRM;
        }
    }

    public static String actionOf(String name) {
        if (name == null) return "tool";
        if (name.startsWith("mcp_")) return "mcp";
        switch (name) {
            case "weather_get": return "weather.read";
            case "web_search": return "web.search";
            case "web_fetch": return "web.fetch";
            case "currency_convert": return "currency.read";
            case "get_current_location": return "location.read";
            case "device_file_search": return "files.search";
            case "device_file_read":
            case "artifact_read": return "files.read";
            case "device_file_roots": return "files.roots";
            case "device_file_backups": return "files.backups";
            case "device_file_create": return "files.create";
            case "device_file_write":
            case "device_file_edit": return "files.write";
            case "device_file_delete": return "files.delete";
            case "device_file_copy":
            case "device_file_move": return "files.move";
            case "device_file_restore": return "files.restore";
            case "device_file_send_to_chat": return "files.share";
            case "device_video_analyze":
            case "device_video_frames": return "media.video";
            case "device_music_control": return "music.control";
            case "device_open_url":
            case "device_open_app": return "device.open";
            case "device_set_alarm": return "device.alarm";
            case "device_set_timer":
            case "device_set_reminder": return "device.schedule";
            case "device_share_text": return "device.share";
            case "device_notify": return "device.notify";
            case "device_battery_status":
            case "device_network_status":
            case "device_current_time":
            case "device_snapshot": return "device.status";
            case "device_add_calendar_event": return "device.calendar";
            case "terminal_exec":
            case "device_ui_dump":
            case "device_input_text": return "terminal.exec";
            default: return name;
        }
    }

    /**
     * The resource a rule can match: a file path/URI, URL host, city, app
     * package, query or MCP tool name. Empty values become "*" so a rule still
     * has a stable shape.
     */
    public static String resourceOf(String name, JSONObject args) {
        if (name == null) return "*";
        if (name.startsWith("mcp_")) return name;
        switch (name) {
            case "device_file_search":
            case "device_file_read":
            case "device_file_roots":
            case "device_file_backups":
            case "device_file_send_to_chat":
            case "device_video_analyze":
            case "device_video_frames":
                return firstOf(args, "uri", "path", "query");
            case "device_file_create":
            case "device_file_write":
            case "device_file_edit":
            case "device_file_delete":
            case "device_file_restore":
                if ("device_file_create".equals(name)) {
                    String folder = firstNonEmpty(args, "folder_uri", "root_uri", "uri");
                    String fileName = firstNonEmpty(args, "name");
                    if (folder.isEmpty()) return "*";
                    return fileName.isEmpty() ? folder : folder + "/" + fileName;
                }
                return firstOf(args, "uri", "path");
            case "device_file_copy":
            case "device_file_move":
                return firstOf(args, "source", "from", "uri");
            case "web_fetch": return hostOf(firstOf(args, "url"));
            case "device_open_url": return hostOf(firstOf(args, "url"));
            case "device_open_app": return firstOf(args, "app");
            case "device_music_control": return firstOf(args, "app");
            case "weather_get":
            case "web_search":
            case "currency_convert":
            case "device_set_alarm":
            case "device_set_timer":
            case "device_set_reminder":
            case "device_notify":
            case "device_add_calendar_event":
            case "device_share_text":
            case "terminal_exec":
            case "device_ui_dump":
            case "device_input_text": return "shell";
            default: return "*";
        }
    }

    private static String firstOf(JSONObject args, String... keys) {
        if (args == null) return "*";
        for (String key : keys) {
            String value = args.optString(key, "").trim();
            if (!value.isEmpty()) return value;
        }
        return "*";
    }

    private static String firstNonEmpty(JSONObject args, String... keys) {
        if (args == null) return "";
        for (String key : keys) {
            String value = args.optString(key, "").trim();
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static String hostOf(String url) {
        if (url == null || url.isEmpty() || "*".equals(url)) return "*";
        try {
            java.net.URI uri = java.net.URI.create(url);
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) return host;
        } catch (Exception ignored) {
            // fall through to the raw value
        }
        return url;
    }

    public static String titleOf(String name) {
        if (name == null) return "Инструмент";
        if (name.startsWith("mcp_")) return "MCP " + name.substring(4);
        switch (name) {
            case "weather_get": return "Погода";
            case "web_search": return "Поиск в интернете";
            case "web_fetch": return "Чтение веб-страницы";
            case "currency_convert": return "Курсы валют";
            case "get_current_location": return "Геолокация";
            case "device_file_search": return "Поиск файлов";
            case "device_file_read": return "Чтение файла";
            case "artifact_read": return "Чтение артефакта";
            case "device_video_analyze": return "Анализ видео";
            case "device_video_frames": return "Дополнительные кадры видео";
            case "device_file_send_to_chat": return "Отправить файл в чат";
            case "device_file_roots": return "Папки доступа";
            case "device_file_create": return "Создание файла";
            case "device_file_write": return "Изменение файла";
            case "device_file_delete": return "Удаление файла";
            case "device_file_copy": return "Копирование файла";
            case "device_file_move": return "Перемещение файла";
            case "device_file_restore": return "Восстановление файла";
            case "device_file_backups": return "Резервные копии";
            case "device_music_control": return "Управление музыкой";
            case "device_open_url": return "Открытие ссылки";
            case "device_open_app": return "Открытие приложения";
            case "device_set_alarm": return "Будильник";
            case "device_set_timer": return "Таймер";
            case "device_share_text": return "Поделиться текстом";
            case "device_notify": return "Уведомление";
            case "device_battery_status": return "Батарея";
            case "device_network_status": return "Сеть";
            case "device_current_time": return "Текущее время";
            case "device_snapshot": return "Состояние телефона";
            case "device_add_calendar_event": return "Событие календаря";
            case "device_set_reminder": return "Напоминание";
            case "terminal_exec": return "Терминал (shell)";
            case "device_ui_dump": return "UI-элементы экрана";
            case "device_input_text": return "Ввод текста";
            default: return name;
        }
    }

    public static boolean voiceAllowed(String name) {
        return !PermissionManager.RISK_DESTRUCTIVE.equals(riskOf(name));
    }

    public static boolean idempotent(String name) {
        String risk = riskOf(name);
        return PermissionManager.RISK_SAFE.equals(risk);
    }
}
