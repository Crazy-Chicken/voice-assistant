package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.Html;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Local MCP server registry and tool executor.
 *
 * Built-in servers (weather, web search, currency) run directly against
 * public HTTP APIs. Custom servers use MCP JSON-RPC over streamable HTTP.
 */
public class McpManager {
    public static final String TYPE_WEATHER = "builtin_weather";
    public static final String TYPE_SEARCH = "builtin_search";
    public static final String TYPE_CURRENCY = "builtin_currency";
    public static final String TYPE_LOCATION = "builtin_location";
    public static final String TYPE_FILES = "builtin_files";
    public static final String TYPE_MUSIC = "builtin_music";
    public static final String TYPE_ACTIONS = "builtin_actions";
    public static final String TYPE_HTTP = "http";

    private static final String PREFS = "opencode_voice_mcp";
    private static final String KEY = "servers";

    public static class Server {
        public String id;
        public String name;
        public String type;
        public String url = "";
        public String token = "";
        public String description = "";
        public String auth = "";
        public String account = "";
        public boolean enabled = true;

        public boolean isBuiltin() {
            return TYPE_WEATHER.equals(type) || TYPE_SEARCH.equals(type)
                    || TYPE_CURRENCY.equals(type) || TYPE_LOCATION.equals(type)
                    || TYPE_FILES.equals(type) || TYPE_MUSIC.equals(type)
                    || TYPE_ACTIONS.equals(type);
        }

        public boolean isTool() {
            return TYPE_LOCATION.equals(type) || TYPE_FILES.equals(type)
                    || TYPE_MUSIC.equals(type) || TYPE_ACTIONS.equals(type);
        }

        public JSONObject toJson() {
            JSONObject object = new JSONObject();
            try {
                object.put("id", id);
                object.put("name", name);
                object.put("type", type);
                object.put("url", url == null ? "" : url);
                object.put("token", token == null || token.isEmpty()
                        ? "" : SecureKeyStore.encrypt(token));
                object.put("description", description == null ? "" : description);
                object.put("auth", auth == null ? "" : auth);
                object.put("account", account == null ? "" : account);
                object.put("enabled", enabled);
            } catch (Exception ignored) {
                // ignore
            }
            return object;
        }

        public static Server fromJson(JSONObject object) {
            Server server = new Server();
            server.id = object.optString("id", "");
            server.name = object.optString("name", "MCP");
            server.type = object.optString("type", TYPE_HTTP);
            server.url = object.optString("url", "");
            server.token = SecureKeyStore.decrypt(object.optString("token", ""));
            server.description = object.optString("description", "");
            server.auth = object.optString("auth", "");
            server.account = object.optString("account", "");
            server.enabled = object.optBoolean("enabled", true);
            return server;
        }
    }

    private static class ToolRef {
        Server server;
        String remoteName;
        String builtin;
    }

    private static class RemoteTool {
        String name;
        String description;
        JSONObject schema;
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final ArrayList<Server> servers = new ArrayList<>();
    private final Map<String, ToolRef> toolRefs = new LinkedHashMap<>();
    private final Map<String, List<RemoteTool>> remoteCache = new LinkedHashMap<>();
    private final Map<String, String> sessionIds = new LinkedHashMap<>();
    private final List<ChatAttachment> attachments = new ArrayList<>();
    private final List<VisionAttachment> visionImages = new ArrayList<>();
    private int requestId = 1;

    public McpManager(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public synchronized List<Server> list() {
        return new ArrayList<>(servers);
    }

    public synchronized Server get(String id) {
        for (Server server : servers) {
            if (server.id.equals(id)) return server;
        }
        return null;
    }

    public synchronized int enabledCount() {
        int count = 0;
        for (Server server : servers) if (server.enabled) count++;
        return count;
    }

    public synchronized List<ChatAttachment> takeAttachments() {
        List<ChatAttachment> copy = new ArrayList<>(attachments);
        attachments.clear();
        return copy;
    }

    public synchronized List<VisionAttachment> takeVisionImages() {
        List<VisionAttachment> copy = new ArrayList<>(visionImages);
        visionImages.clear();
        return copy;
    }

    public synchronized void add(Server server) {
        if (server.id == null || server.id.isEmpty()) {
            server.id = "mcp_" + System.currentTimeMillis();
        }
        servers.add(server);
        save();
    }

    public synchronized void update(Server server) {
        for (int i = 0; i < servers.size(); i++) {
            if (servers.get(i).id.equals(server.id)) {
                servers.set(i, server);
                save();
                return;
            }
        }
        add(server);
    }

    public synchronized void setEnabled(String id, boolean enabled) {
        Server server = get(id);
        if (server == null) return;
        server.enabled = enabled;
        save();
    }

    public synchronized void delete(String id) {
        servers.removeIf(server -> server.id.equals(id));
        remoteCache.remove(id);
        sessionIds.remove(id);
        save();
    }

    public synchronized JSONArray toolsForEnabled() {
        toolRefs.clear();
        JSONArray tools = new JSONArray();
        for (Server server : servers) {
            if (!server.enabled) continue;
            try {
                if (TYPE_WEATHER.equals(server.type)) {
                    addTool(tools, server, "weather_get",
                            "Узнать текущую погоду и прогноз по городу. Если город не указан, используется текущее местоположение (нужен включённый инструмент «Геолокация»).",
                            schema("city", "string", "Город, например Москва; можно не указывать для текущего местоположения", false,
                                    "days", "integer", "Сколько дней прогноза, 1–7", false));
                    toolRefs.put("weather_get", ref(server, "weather_get", TYPE_WEATHER));
                } else if (TYPE_LOCATION.equals(server.type)) {
                    addTool(tools, server, "get_current_location",
                            "Получить текущее местоположение: координаты, город и страну.",
                            schema());
                    toolRefs.put("get_current_location", ref(server, "get_current_location", TYPE_LOCATION));
                } else if (TYPE_FILES.equals(server.type)) {
                    addTool(tools, server, "device_file_search",
                            "Найти файлы на телефоне по имени, типу, папке и дате. "
                                    + "Возвращает метаданные: имя, размер, MIME, дату, "
                                    + "длительность/размеры, папку и URI. Фильтры можно "
                                    + "не указывать — вернутся самые свежие файлы. Для "
                                    + "последнего видео: kind=video, sort=newest, limit=1. "
                                    + "Для записи экрана: kind=screen_recording. Для "
                                    + "скриншота: kind=screenshot. Для чтения результата "
                                    + "используй device_file_read, для видео — "
                                    + "device_video_analyze. Не придумывай имена файлов.",
                            schema("query", "string",
                                            "Необязательная часть имени файла", false,
                                    "kind", "string",
                                            "any, image, video, audio, document, text, archive, apk, screenshot или screen_recording", false,
                                    "folder", "string",
                                            "Часть пути или имя папки: Download, Telegram, DCIM, Screenshots", false,
                                    "from", "string",
                                            "Начало периода: YYYY-MM-DD или YYYY-MM-DD HH:mm", false,
                                    "to", "string",
                                            "Конец периода (не включая): YYYY-MM-DD или YYYY-MM-DD HH:mm", false,
                                    "date_field", "string",
                                            "added (по умолчанию) или modified", false,
                                    "sort", "string",
                                            "newest (по умолчанию), oldest, name, size_desc или size_asc", false,
                                    "limit", "integer", "Максимум результатов, 1–50", false));
                    toolRefs.put("device_file_search",
                            ref(server, "device_file_search", TYPE_FILES));
                    addTool(tools, server, "device_video_analyze",
                            "Проанализировать видео или запись экрана: адаптивно выбрать ключевые кадры по всему видео (равномерное покрытие + смены сцен) и распознать речь встроенным локальным Vosk (или провайдерским STT, если он выбран и настроен). Используй этот инструмент для видео, а не device_file_read или device_file_send_to_chat.",
                            schema("uri", "string", "URI видео из device_file_search", true,
                                    "frames", "integer", "Максимум ключевых кадров, 3–24; по умолчанию 10", false));
                    toolRefs.put("device_video_analyze",
                            ref(server, "device_video_analyze", TYPE_FILES));
                    addTool(tools, server, "device_video_frames",
                            "Извлечь дополнительные кадры из видео в указанные моменты или из отрезка. Используй после device_video_analyze, если нужен детальный просмотр конкретных сцен.",
                            schema("uri", "string", "URI видео", true,
                                    "times", "string", "Моменты через запятую: секунды или mm:ss", false,
                                    "start", "string", "Начало отрезка, секунды или mm:ss", false,
                                    "end", "string", "Конец отрезка, секунды или mm:ss", false,
                                    "count", "integer", "Сколько кадров из отрезка, 1–12", false));
                    toolRefs.put("device_video_frames",
                            ref(server, "device_video_frames", TYPE_FILES));
                    addTool(tools, server, "device_file_read",
                            "Прочитать текст, DOCX, XLSX, PPTX, PDF, ODT/ODS/ODP, RTF, HTML "
                                    + "или передать изображение vision-модели по URI из "
                                    + "device_file_search либо по file:// URI из рабочей папки "
                                    + "терминала (например скриншот `screencap -p \"$PWD/shot.png\"`). "
                                    + "Для видео используй device_video_analyze. "
                                    + "Изображения по умолчанию передаются без сжатия; resize=true "
                                    + "используй только если пользователь прямо попросил уменьшить/сжать.",
                            schema("uri", "string",
                                            "content:// URI файла или file:// URI внутри рабочей папки терминала",
                                            true,
                                    "resize", "boolean",
                                    "Уменьшить изображение перед передачей; только по прямой просьбе пользователя", false));
                    toolRefs.put("device_file_read",
                            ref(server, "device_file_read", TYPE_FILES));
                    addTool(tools, server, "device_file_send_to_chat",
                            "Добавить найденный файл в текущий чат как вложение. Используй "
                                    + "только когда пользователь явно просит отправить файл; "
                                    + "не используй для анализа изображения. Для видео используй "
                                    + "device_video_analyze, для изображения — device_file_read.",
                            schema("uri", "string", "content:// URI файла", true));
                    toolRefs.put("device_file_send_to_chat",
                            ref(server, "device_file_send_to_chat", TYPE_FILES));
                    addTool(tools, server, "device_file_roots",
                            "Показать папки, к которым пользователь разрешил доступ для чтения и записи.",
                            schema());
                    toolRefs.put("device_file_roots",
                            ref(server, "device_file_roots", TYPE_FILES));
                    addTool(tools, server, "device_file_create",
                            "Создать текстовый файл, DOCX, XLSX, PDF, HTML или RTF в разрешённой папке. Сначала вызови device_file_roots и передай folder_uri оттуда без изменений; не заменяй /tree/ на /document/ и не придумывай путь. Для XLSX содержимое можно дать как Markdown-таблицу или TSV.",
                            schema("folder_uri", "string", "URI папки строго из device_file_roots", true,
                                    "name", "string", "Имя файла с расширением", true,
                                    "content", "string", "Полное текстовое содержимое", true));
                    toolRefs.put("device_file_create",
                            ref(server, "device_file_create", TYPE_FILES));
                    addTool(tools, server, "device_file_write",
                            "Перезаписать существующий файл: текст, DOCX, XLSX, PDF, HTML или RTF. Для офисных/PDF форматов содержимое пересобирается из текста, сложное форматирование не сохраняется. Перед записью создаётся резервная копия; destructive-действие требует подтверждения.",
                            schema("uri", "string", "URI существующего текстового файла", true,
                                    "content", "string", "Новое полное содержимое", true));
                    toolRefs.put("device_file_write",
                            ref(server, "device_file_write", TYPE_FILES));
                    addTool(tools, server, "device_file_delete",
                            "Удалить файл. Сначала создаётся резервная копия; destructive-действие требует подтверждения.",
                            schema("uri", "string", "URI файла", true));
                    toolRefs.put("device_file_delete",
                            ref(server, "device_file_delete", TYPE_FILES));
                    addTool(tools, server, "device_file_copy",
                            "Скопировать файл в разрешённую папку под новым именем. Целевая папка должна быть получена через device_file_roots.",
                            schema("uri", "string", "URI исходного файла", true,
                                    "folder_uri", "string", "URI целевой папки из device_file_roots", true,
                                    "name", "string", "Новое имя; по умолчанию имя источника", false));
                    toolRefs.put("device_file_copy",
                            ref(server, "device_file_copy", TYPE_FILES));
                    addTool(tools, server, "device_file_move",
                            "Переместить файл в разрешённую папку: скопировать, затем удалить источник. Destructive-действие требует подтверждения.",
                            schema("uri", "string", "URI исходного файла", true,
                                    "folder_uri", "string", "URI целевой папки из device_file_roots", true,
                                    "name", "string", "Новое имя; по умолчанию имя источника", false));
                    toolRefs.put("device_file_move",
                            ref(server, "device_file_move", TYPE_FILES));
                    addTool(tools, server, "device_file_restore",
                            "Восстановить файл из резервной копии приложения.",
                            schema("backup_id", "string", "ID из device_file_backups", true));
                    toolRefs.put("device_file_restore",
                            ref(server, "device_file_restore", TYPE_FILES));
                    addTool(tools, server, "device_file_backups",
                            "Показать резервные копии, созданные перед изменением или удалением файлов.",
                            schema());
                    toolRefs.put("device_file_backups",
                            ref(server, "device_file_backups", TYPE_FILES));
                } else if (TYPE_MUSIC.equals(server.type)) {
                    addTool(tools, server, "device_music_control",
                            "Управлять музыкой на телефоне: громкость, play/pause, "
                                    + "следующий/предыдущий трек и поиск композиции в "
                                    + "музыкальном приложении. Если приложений несколько, "
                                    + "Android предложит выбрать нужное.",
                            schema("action", "string",
                                    "volume_up, volume_down, set_volume, play_pause, next, previous, stop, search",
                                    true,
                                    "percent", "integer", "Громкость 0–100 для set_volume", false,
                                    "query", "string", "Поисковый запрос для search", false));
                    toolRefs.put("device_music_control",
                            ref(server, "device_music_control", TYPE_MUSIC));
                } else if (TYPE_ACTIONS.equals(server.type)) {
                    addTool(tools, server, "device_open_url",
                            "Открыть ссылку http/https в браузере.",
                            schema("url", "string", "URL", true));
                    toolRefs.put("device_open_url",
                            ref(server, "device_open_url", TYPE_ACTIONS));
                    addTool(tools, server, "device_open_app",
                            "Открыть установленное приложение по названию или package name.",
                            schema("app", "string", "Название приложения, например YouTube", true));
                    toolRefs.put("device_open_app",
                            ref(server, "device_open_app", TYPE_ACTIONS));
                    addTool(tools, server, "device_set_alarm",
                            "Установить будильник на ближайшее указанное время.",
                            schema("hour", "integer", "Час 0–23", true,
                                    "minute", "integer", "Минута 0–59", true,
                                    "message", "string", "Подпись будильника", false));
                    toolRefs.put("device_set_alarm",
                            ref(server, "device_set_alarm", TYPE_ACTIONS));
                    addTool(tools, server, "device_set_timer",
                            "Установить системный таймер обратного отсчёта. Не используй для "
                                    + "напоминаний с текстом: для них есть device_set_reminder.",
                            schema("seconds", "integer", "Длительность в секундах", true,
                                    "message", "string", "Подпись таймера", false));
                    toolRefs.put("device_set_timer",
                            ref(server, "device_set_timer", TYPE_ACTIONS));
                    addTool(tools, server, "device_share_text",
                            "Открыть системное окно «Поделиться» с текстом.",
                            schema("text", "string", "Текст для отправки", true));
                    toolRefs.put("device_share_text",
                            ref(server, "device_share_text", TYPE_ACTIONS));
                    addTool(tools, server, "device_notify",
                            "Показать локальное уведомление сейчас. Если пользователь просит "
                                    + "придумать текст, используй нейтральный текст и не "
                                    + "подставляй данные из предыдущих задач.",
                            schema("title", "string", "Заголовок", false,
                                    "text", "string", "Текст уведомления", true));
                    toolRefs.put("device_notify",
                            ref(server, "device_notify", TYPE_ACTIONS));
                    addTool(tools, server, "device_battery_status",
                            "Узнать уровень заряда и состояние батареи.",
                            schema());
                    toolRefs.put("device_battery_status",
                            ref(server, "device_battery_status", TYPE_ACTIONS));
                    addTool(tools, server, "device_network_status",
                            "Узнать тип активной сети и наличие интернета.",
                            schema());
                    toolRefs.put("device_network_status",
                            ref(server, "device_network_status", TYPE_ACTIONS));
                    addTool(tools, server, "device_current_time",
                            "Узнать текущую дату, время и часовой пояс.",
                            schema());
                    toolRefs.put("device_current_time",
                            ref(server, "device_current_time", TYPE_ACTIONS));
                    addTool(tools, server, "device_snapshot",
                            "Краткий снимок состояния телефона: батарея, сеть и текущее время.",
                            schema());
                    toolRefs.put("device_snapshot",
                            ref(server, "device_snapshot", TYPE_ACTIONS));
                    addTool(tools, server, "device_add_calendar_event",
                            "Открыть окно создания события календаря с заполненными названием, временем и описанием. Пользователь подтверждает сохранение.",
                            schema("title", "string", "Название события", true,
                                    "start", "string", "Начало в формате yyyy-MM-dd HH:mm", true,
                                    "duration_minutes", "integer", "Длительность в минутах", false,
                                    "description", "string", "Описание", false,
                                    "location", "string", "Место", false));
                    toolRefs.put("device_add_calendar_event",
                            ref(server, "device_add_calendar_event", TYPE_ACTIONS));
                    addTool(tools, server, "device_set_reminder",
                            "Поставить локальное напоминание с уведомлением и полным текстом. "
                                    + "Используй, когда просят «напомни через N секунд/минут» "
                                    + "или «уведоми в HH:mm»; укажи delay_seconds, "
                                    + "delay_minutes или time в формате HH:mm.",
                            schema("title", "string", "Заголовок напоминания", false,
                                    "text", "string", "Текст напоминания", true,
                                    "delay_seconds", "integer", "Через сколько секунд", false,
                                    "delay_minutes", "integer", "Через сколько минут", false,
                                    "time", "string", "Время HH:mm (ближайшее будущее)", false));
                    toolRefs.put("device_set_reminder",
                            ref(server, "device_set_reminder", TYPE_ACTIONS));
                } else if (TYPE_SEARCH.equals(server.type)) {
                    addTool(tools, server, "web_search",
                            "Найти информацию в интернете и вернуть ссылки с описанием.",
                            schema("query", "string", "Поисковый запрос", true,
                                    "limit", "integer", "Количество результатов, 1–8", false));
                    toolRefs.put("web_search", ref(server, "web_search", TYPE_SEARCH));
                    addTool(tools, server, "web_fetch",
                            "Открыть веб-страницу по http(s)-ссылке и вернуть читаемый текст.",
                            schema("url", "string", "Полная ссылка http:// или https://", true,
                                    "max_chars", "integer", "Лимит символов, 1000–20000", false));
                    toolRefs.put("web_fetch", ref(server, "web_fetch", TYPE_SEARCH));
                } else if (TYPE_CURRENCY.equals(server.type)) {
                    addTool(tools, server, "currency_convert",
                            "Узнать курс валюты и пересчитать сумму.",
                            schema("from", "string", "Исходная валюта, например USD", true,
                                    "to", "string", "Целевая валюта, например RUB", true,
                                    "amount", "number", "Сумма для пересчёта", false));
                    toolRefs.put("currency_convert", ref(server, "currency_convert", TYPE_CURRENCY));
                } else {
                    List<RemoteTool> remote = remoteTools(server);
                    for (RemoteTool tool : remote) {
                        String external = customToolName(server.id, tool.name);
                        tools.put(toolObject(external, tool.description, tool.schema));
                        toolRefs.put(external, ref(server, tool.name, ""));
                    }
                }
            } catch (Exception ignored) {
                // A broken server must not block the rest.
            }
        }
        return tools;
    }

    public synchronized String callTool(String name, JSONObject arguments) {
        ToolRef ref = toolRefs.get(name);
        if (ref == null) {
            return "TOOL_ERROR: инструмент \"" + name + "\" не найден";
        }
        try {
            if (TYPE_WEATHER.equals(ref.builtin)) return weather(arguments);
            if (TYPE_SEARCH.equals(ref.builtin)) {
                return "web_fetch".equals(ref.remoteName)
                        ? webFetch(arguments) : webSearch(arguments);
            }
            if (TYPE_CURRENCY.equals(ref.builtin)) return currency(arguments);
            if (TYPE_LOCATION.equals(ref.builtin)) return currentLocation();
            if (TYPE_FILES.equals(ref.builtin)) return files(ref, arguments);
            if (TYPE_MUSIC.equals(ref.builtin)) return music(arguments);
            if (TYPE_ACTIONS.equals(ref.builtin)) return actions(ref, arguments);
            return callRemote(ref.server, ref.remoteName, arguments);
        } catch (Exception e) {
            return "TOOL_ERROR: " + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** Namespaced action for custom MCP tools; built-ins keep ToolCatalog actions. */
    public synchronized String actionFor(String toolName) {
        ToolRef ref = toolRefs.get(toolName);
        if (ref != null && ref.server != null && ref.builtin != null
                && ref.builtin.isEmpty() && !ref.server.isBuiltin()) {
            return "mcp." + safeSegment(ref.server.id) + "." + safeSegment(ref.remoteName);
        }
        return ToolCatalog.actionOf(toolName);
    }

    /** Permission resource for a tool call. MCP resources are server/tool pairs. */
    public synchronized String resourceFor(String toolName, org.json.JSONObject args) {
        ToolRef ref = toolRefs.get(toolName);
        if (ref != null && ref.server != null && ref.builtin != null
                && ref.builtin.isEmpty() && !ref.server.isBuiltin()) {
            return "mcp:" + ref.server.id + "/" + ref.remoteName;
        }
        return ToolCatalog.resourceOf(toolName, args);
    }

    private static String safeSegment(String value) {
        if (value == null || value.isEmpty()) return "unknown";
        return value.replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    public static boolean isGoogleDrive(Server server) {
        return server != null && server.url != null
                && server.url.contains("drivemcp.googleapis.com");
    }

    /** Permission group for a tool: custom MCP tools share their server policy. */
    public synchronized String permissionKey(String toolName) {
        ToolRef ref = toolRefs.get(toolName);
        if (ref == null || ref.server == null) return toolName;
        return PermissionManager.serverKey(ref.server.id);
    }

    public synchronized String testServer(Server server) {
        try {
            if (server.isBuiltin()) {
                return "Встроенный сервер: " + server.name;
            }
            List<RemoteTool> tools = listRemoteTools(server);
            return "Доступно инструментов: " + tools.size();
        } catch (Exception e) {
            return "Ошибка: " + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private void load() {
        int version = prefs.getInt("defaultsVersion", 0);
        String raw = prefs.getString(KEY, null);
        boolean existed = raw != null;
        boolean migratedTokens = false;
        if (raw != null) {
            try {
                JSONArray array = new JSONArray(raw);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject object = array.optJSONObject(i);
                    if (object == null) continue;
                    String storedToken = object.optString("token", "");
                    if (!storedToken.isEmpty() && !storedToken.startsWith("v1:")) {
                        migratedTokens = true;
                    }
                    servers.add(Server.fromJson(object));
                }
            } catch (Exception ignored) {
                // fall through to defaults
            }
        }
        if (migratedTokens) save();
        boolean dedupedGoogle = dedupeGoogleDrive();
        if (!existed && servers.isEmpty()) {
            addDefaultServers();
        } else {
            if (version < 2 && !hasType(TYPE_LOCATION)) {
                servers.add(defaultServer("builtin_location", "Геолокация", TYPE_LOCATION,
                        "Текущее местоположение: координаты, город и страна."));
            }
            if (version < 3) {
                for (Server server : servers) {
                    if (TYPE_LOCATION.equals(server.type)) server.name = "Геолокация";
                }
                if (!hasType(TYPE_FILES)) {
                    Server files = defaultServer("builtin_files", "Файлы на телефоне", TYPE_FILES,
                            "Поиск и чтение файлов, отправка найденных файлов в чат.");
                    files.enabled = false;
                    servers.add(files);
                }
                if (!hasType(TYPE_MUSIC)) {
                    Server music = defaultServer("builtin_music", "Управление музыкой", TYPE_MUSIC,
                            "Громкость, play/pause, переключение треков, поиск в музыкальном приложении.");
                    music.enabled = false;
                    servers.add(music);
                }
            }
            if (version < 4 && !hasType(TYPE_ACTIONS)) {
                Server actions = defaultServer("builtin_actions", "Действия на телефоне",
                        TYPE_ACTIONS,
                        "Ссылки, приложения, будильник, таймер, «Поделиться», уведомления, батарея, сеть, время и календарь.");
                actions.enabled = false;
                servers.add(actions);
            }
            if (version < 6) {
                for (Server server : servers) {
                    if (TYPE_ACTIONS.equals(server.type)) {
                        server.description = "Ссылки, приложения, будильник, таймер, "
                                + "«Поделиться», уведомления, батарея, сеть, время, "
                                + "календарь и напоминания.";
                    }
                }
            }
        }
        if (!existed || version < 6 || dedupedGoogle) {
            prefs.edit().putInt("defaultsVersion", 6).apply();
            save();
        }
    }

    private void addDefaultServers() {
        servers.addAll(defaultServers());
    }

    /** Fresh copies of the built-in servers offered in the add-MCP picker. */
    public synchronized List<Server> defaultServers() {
        List<Server> result = new ArrayList<>();
        result.add(defaultServer("builtin_weather", "Погода", TYPE_WEATHER,
                "Прогноз погоды и температура по городу."));
        result.add(defaultServer("builtin_search", "Поиск в интернете", TYPE_SEARCH,
                "Поиск информации в интернете через DuckDuckGo."));
        result.add(defaultServer("builtin_currency", "Курсы валют", TYPE_CURRENCY,
                "Курсы валют и конвертация сумм."));
        result.add(defaultServer("builtin_location", "Геолокация", TYPE_LOCATION,
                "Текущее местоположение: координаты, город и страна."));
        Server files = defaultServer("builtin_files", "Файлы на телефоне", TYPE_FILES,
                "Поиск и чтение файлов, отправка найденных файлов в чат.");
        files.enabled = false;
        result.add(files);
        Server music = defaultServer("builtin_music", "Управление музыкой", TYPE_MUSIC,
                "Громкость, play/pause, переключение треков, поиск в музыкальном приложении.");
        music.enabled = false;
        result.add(music);
        Server actions = defaultServer("builtin_actions", "Действия на телефоне",
                TYPE_ACTIONS,
                "Ссылки, приложения, будильник, таймер, «Поделиться», уведомления, батарея, сеть, время, календарь и напоминания.");
        actions.enabled = false;
        result.add(actions);
        return result;
    }

    /** Keep one Google Drive server; older builds allowed duplicate URLs. */
    private boolean dedupeGoogleDrive() {
        Server keep = null;
        for (Server server : servers) {
            if (!isGoogleDrive(server)) continue;
            if (keep == null
                    || ("google".equals(server.auth) && !server.account.isEmpty()
                    && (!"google".equals(keep.auth) || keep.account.isEmpty()))) {
                keep = server;
            }
        }
        if (keep == null) return false;
        boolean removed = false;
        java.util.Iterator<Server> iterator = servers.iterator();
        while (iterator.hasNext()) {
            Server server = iterator.next();
            if (isGoogleDrive(server) && server != keep) {
                iterator.remove();
                removed = true;
            }
        }
        return removed;
    }

    public synchronized boolean hasServerId(String id) {
        if (id == null || id.isEmpty()) return false;
        for (Server server : servers) {
            if (id.equals(server.id)) return true;
        }
        return false;
    }

    public synchronized boolean hasUrl(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        String value = normalizeUrl(url);
        for (Server server : servers) {
            if (server.url != null && value.equalsIgnoreCase(normalizeUrl(server.url))) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeUrl(String url) {
        String value = url == null ? "" : url.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }

    private boolean hasType(String type) {
        for (Server server : servers) {
            if (type.equals(server.type)) return true;
        }
        return false;
    }

    private boolean hasEnabledType(String type) {
        for (Server server : servers) {
            if (type.equals(server.type) && server.enabled) return true;
        }
        return false;
    }

    private Server defaultServer(String id, String name, String type, String description) {
        Server server = new Server();
        server.id = id;
        server.name = name;
        server.type = type;
        server.description = description;
        server.enabled = true;
        return server;
    }

    private void save() {
        JSONArray array = new JSONArray();
        for (Server server : servers) array.put(server.toJson());
        prefs.edit().putString(KEY, array.toString()).apply();
    }

    private ToolRef ref(Server server, String remoteName, String builtin) {
        ToolRef ref = new ToolRef();
        ref.server = server;
        ref.remoteName = remoteName;
        ref.builtin = builtin;
        return ref;
    }

    private void addTool(JSONArray tools, Server server, String name, String description,
                         JSONObject parameters) throws Exception {
        tools.put(toolObject(name, description, parameters));
    }

    private JSONObject toolObject(String name, String description, JSONObject parameters) throws Exception {
        JSONObject function = new JSONObject();
        function.put("name", name);
        function.put("description", description == null ? "" : description);
        function.put("parameters", parameters == null ? schema() : parameters);
        JSONObject tool = new JSONObject();
        tool.put("type", "function");
        tool.put("function", function);
        return tool;
    }

    private JSONObject schema(Object... pairs) throws Exception {
        JSONObject properties = new JSONObject();
        JSONArray required = new JSONArray();
        for (int i = 0; i + 3 < pairs.length; i += 4) {
            String name = String.valueOf(pairs[i]);
            String type = String.valueOf(pairs[i + 1]);
            String description = String.valueOf(pairs[i + 2]);
            boolean isRequired = Boolean.parseBoolean(String.valueOf(pairs[i + 3]));
            JSONObject property = new JSONObject();
            property.put("type", type);
            property.put("description", description);
            properties.put(name, property);
            if (isRequired) required.put(name);
        }
        JSONObject object = new JSONObject();
        object.put("type", "object");
        object.put("properties", properties);
        object.put("required", required);
        return object;
    }

    private String customToolName(String serverId, String name) {
        String id = serverId.replaceAll("[^a-zA-Z0-9_-]", "_");
        String tool = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        String value = "mcp_" + id + "_" + tool;
        return value.length() > 60 ? value.substring(0, 60) : value;
    }

    // ----- Built-in tools -------------------------------------------------

    private String currentLocation() throws Exception {
        LocationProvider.Info info = LocationProvider.get(context, 12_000);
        return info.describe();
    }

    private String files(ToolRef ref, JSONObject args) throws Exception {
        if ("device_file_search".equals(ref.remoteName)) {
            FileTools.SearchFilter filter = new FileTools.SearchFilter();
            filter.query = args.optString("query", "").trim();
            filter.kind = args.optString("kind", "any").trim();
            filter.folder = args.optString("folder", "").trim();
            filter.from = args.optString("from", "").trim();
            filter.to = args.optString("to", "").trim();
            filter.dateField = args.optString("date_field", "added").trim();
            filter.sort = args.optString("sort", "newest").trim();
            filter.limit = Math.max(1, Math.min(50, args.optInt("limit", 10)));
            List<FileTools.FoundFile> found = FileTools.search(context, filter);
            List<String> roots = FileTools.roots(context);
            if (found.isEmpty()) {
                return "Ничего не найдено. Проверены: Медиатека"
                        + (roots.isEmpty() ? "; папки SAF не подключены"
                        : "; папок доступа: " + roots.size())
                        + ". Попробуй изменить kind/folder/query/даты. Для не-медиа "
                        + "файлов нужна папка доступа в настройках инструментов.";
            }
            StringBuilder out = new StringBuilder("Найденные файлы: ").append(found.size());
            for (int i = 0; i < found.size(); i++) {
                FileTools.FoundFile file = found.get(i);
                out.append("\n").append(i + 1).append(". ").append(file.name)
                        .append(" · ").append(FileTools.humanSize(file.size))
                        .append(" · ").append(file.mime);
                long date = file.dateAdded > 0 ? file.dateAdded : file.dateModified;
                String dateText = formatFileDate(date);
                if (!dateText.isEmpty()) out.append(" · ").append(dateText);
                if (file.durationMs > 0) {
                    out.append(" · ").append(formatVideoTime(file.durationMs));
                }
                if (file.width > 0 && file.height > 0) {
                    out.append(" · ").append(file.width).append("×").append(file.height);
                }
                out.append(" · ").append(file.source);
                if (file.folder != null && !file.folder.isEmpty()) {
                    out.append("\nПапка: ").append(file.folder);
                }
                out.append("\nURI: ").append(file.uri);
            }
            return out.toString();
        }
        if ("device_file_read".equals(ref.remoteName)) {
            String rawUri = args.optString("uri", "").trim();
            if (rawUri.isEmpty()) return "TOOL_ERROR: укажите uri";
            if (!FileTools.isAllowedDeviceFileUri(context, rawUri)) {
                return "TOOL_ERROR: file:// разрешён только для рабочей папки терминала";
            }
            String uri = FileTools.normalizeMediaUri(rawUri);
            String mime = FileTools.mimeOf(context, uri);
            if (mime.toLowerCase(Locale.ROOT).startsWith("image/")) {
                VisionAttachment image = FileTools.readImage(context, uri,
                        args.optBoolean("resize", false));
                visionImages.add(image);
                StringBuilder note = new StringBuilder();
                note.append("Изображение ").append(image.name)
                        .append(" передано модели для анализа");
                if (image.width > 0 && image.height > 0) {
                    note.append(" (").append(image.width).append("×")
                            .append(image.height);
                }
                if (image.originalBytes > 0 && image.bytes != null) {
                    note.append(", ").append(FileTools.humanSize(image.bytes.length));
                    if (image.resized) {
                        note.append(" после сжатия с ")
                                .append(FileTools.humanSize(image.originalBytes));
                    }
                }
                note.append(").");
                return note.toString();
            }
            if (mime.toLowerCase(Locale.ROOT).startsWith("video/")) {
                return "Это видеофайл. Содержимое видео не читается как текст. "
                        + "Вызови device_video_analyze с uri=" + uri
                        + ", чтобы извлечь кадры и распознать речь.";
            }
            long size = FileTools.sizeOf(context, uri);
            if (size > FileTools.MAX_INLINE_READ_BYTES) {
                return "Файл большой (" + FileTools.humanSize(size)
                        + "), поэтому приложен в чат как файл.\n" + attachFile(uri);
            }
            String text = FileTools.readText(context, uri);
            if (text.startsWith("TOOL_TOO_LARGE:")) {
                return "Файл большой, поэтому приложен в чат как файл.\n" + attachFile(uri);
            }
            return text;
        }
        if ("device_video_analyze".equals(ref.remoteName)) {
            String uri = FileTools.normalizeMediaUri(args.optString("uri", "").trim());
            if (uri.isEmpty()) return "TOOL_ERROR: укажите uri";
            int frames = args.optInt("frames", 10);
            VideoTools.Analysis analysis = VideoTools.analyze(context, uri, frames);
            visionImages.addAll(analysis.frames);
            StringBuilder out = new StringBuilder();
            out.append("Видео: ").append(analysis.name)
                    .append("\nДлительность: ").append(analysis.durationMs / 1000).append(" с")
                    .append("\nРазмер кадра: ").append(analysis.width).append("×")
                    .append(analysis.height)
                    .append("\nПередано кадров модели: ").append(analysis.frames.size());
            if (!analysis.frameTimes.isEmpty()) {
                out.append("\nМоменты кадров:");
                for (long time : analysis.frameTimes) {
                    out.append(" ").append(formatVideoTime(time));
                }
            }
            if (!analysis.transcript.isEmpty()) {
                out.append("\n\nИсточник расшифровки: ").append(analysis.sttSource)
                        .append("\nРасшифровка речи:\n").append(analysis.transcript);
            } else if (!analysis.audioNote.isEmpty()) {
                out.append("\n\nАудио: ").append(analysis.audioNote);
            }
            out.append("\n\nПроанализируй переданные кадры")
                    .append(analysis.transcript.isEmpty() ? "" : " и расшифровку речи")
                    .append(" и составь сводку. Кадры выбраны адаптивно по всему видео, "
                            + "но если нужен более детальный просмотр конкретного момента — "
                            + "вызови device_video_frames с times или start/end. Если "
                            + "пользователь просил файлы — сохрани их через device_file_create "
                            + "в разрешённой папке. Если нужно разделить визуальную и речевую "
                            + "сводку — сделай два файла.");
            return out.toString();
        }
        if ("device_video_frames".equals(ref.remoteName)) {
            String uri = FileTools.normalizeMediaUri(args.optString("uri", "").trim());
            if (uri.isEmpty()) return "TOOL_ERROR: укажите uri";
            VideoTools.FrameBatch batch = VideoTools.extractAtTimes(context, uri,
                    args.optString("times", ""),
                    args.optString("start", ""),
                    args.optString("end", ""),
                    args.optInt("count", 6));
            visionImages.addAll(batch.frames);
            StringBuilder out = new StringBuilder("Видео: ").append(batch.name)
                    .append("\nПередано дополнительных кадров: ").append(batch.frames.size())
                    .append("\nМоменты:");
            for (long time : batch.frameTimes) {
                out.append(" ").append(formatVideoTime(time));
            }
            out.append("\n\n").append(batch.note);
            return out.toString();
        }
        if ("device_file_send_to_chat".equals(ref.remoteName)) {
            String uri = FileTools.normalizeMediaUri(args.optString("uri", "").trim());
            if (uri.isEmpty()) return "TOOL_ERROR: укажите uri";
            String mime = context.getContentResolver().getType(android.net.Uri.parse(uri));
            String note = mime != null && mime.startsWith("video/")
                    ? " Видео приложено к чату, но его содержимое не передано модели; "
                    + "для анализа используй device_video_analyze."
                    : "";
            return "Файл добавлен в чат: " + attachFile(uri) + note;
        }
        if ("device_file_roots".equals(ref.remoteName)) {
            return FileTools.describeRoots(context);
        }
        if ("device_file_backups".equals(ref.remoteName)) {
            return FileTools.describeBackups(context);
        }
        if ("device_file_create".equals(ref.remoteName)) {
            String folder = args.optString("folder_uri", "").trim();
            if (folder.isEmpty()) folder = args.optString("root_uri", "").trim();
            if (folder.isEmpty()) folder = args.optString("uri", "").trim();
            String name = args.optString("name", "").trim();
            String content = args.optString("content", "");
            if (folder.isEmpty()) return "TOOL_ERROR: укажите folder_uri из device_file_roots";
            if (name.isEmpty()) return "TOOL_ERROR: укажите name";
            FileTools.WriteInfo info = FileTools.createText(context, folder, name, content);
            return "Создан файл: " + info.name
                    + "\nURI: " + info.uri
                    + "\nРазмер: " + FileTools.humanSize(info.size)
                    + "\n" + info.diff;
        }
        if ("device_file_write".equals(ref.remoteName)) {
            String uri = args.optString("uri", "").trim();
            String content = args.optString("content", "");
            if (uri.isEmpty()) return "TOOL_ERROR: укажите uri";
            FileTools.WriteInfo info = FileTools.writeText(context, uri, content);
            return "Файл обновлён: " + info.name
                    + "\nURI: " + info.uri
                    + "\nРазмер: " + FileTools.humanSize(info.size)
                    + (info.backupId.isEmpty() ? ""
                    : "\nРезервная копия: " + info.backupId)
                    + "\n" + info.diff;
        }
        if ("device_file_delete".equals(ref.remoteName)) {
            String uri = args.optString("uri", "").trim();
            if (uri.isEmpty()) return "TOOL_ERROR: укажите uri";
            FileTools.BackupInfo backup = FileTools.deleteFile(context, uri);
            return "Файл удалён: " + backup.name
                    + "\nРезервная копия: " + backup.id
                    + "\nВосстановить: device_file_restore с backup_id=" + backup.id;
        }
        if ("device_file_copy".equals(ref.remoteName)
                || "device_file_move".equals(ref.remoteName)) {
            String uri = args.optString("uri", "").trim();
            String folder = args.optString("folder_uri", "").trim();
            String name = args.optString("name", "").trim();
            if (uri.isEmpty()) return "TOOL_ERROR: укажите uri";
            if (folder.isEmpty()) return "TOOL_ERROR: укажите folder_uri из device_file_roots";
            boolean move = "device_file_move".equals(ref.remoteName);
            FileTools.WriteInfo info = FileTools.copyFile(context, uri, folder, name, move);
            return (move ? "Файл перемещён: " : "Файл скопирован: ") + info.name
                    + "\nURI: " + info.uri
                    + "\nРазмер: " + FileTools.humanSize(info.size)
                    + "\n" + info.diff;
        }
        if ("device_file_restore".equals(ref.remoteName)) {
            String id = args.optString("backup_id", "").trim();
            if (id.isEmpty()) return "TOOL_ERROR: укажите backup_id";
            FileTools.WriteInfo info = FileTools.restoreBackup(context, id);
            return "Файл восстановлен: " + info.name
                    + "\nURI: " + info.uri
                    + "\nРазмер: " + FileTools.humanSize(info.size)
                    + "\n" + info.diff;
        }
        return "TOOL_ERROR: неизвестный файловый инструмент";
    }

    private String attachFile(String uri) throws Exception {
        ChatAttachment attachment = FileTools.sendToChat(context, uri);
        attachments.add(attachment);
        return attachment.name;
    }

    private String formatVideoTime(long ms) {
        long total = Math.max(0, ms / 1000);
        return String.format(Locale.getDefault(), "%02d:%02d", total / 60, total % 60);
    }

    private String formatFileDate(long ms) {
        if (ms <= 0) return "";
        return new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                .format(new Date(ms));
    }

    private String music(JSONObject args) {
        return MusicController.control(context,
                args.optString("action", ""),
                args.optString("query", ""),
                args.optInt("percent", 50));
    }

    private String actions(ToolRef ref, JSONObject args) {
        try {
            switch (ref.remoteName) {
                case "device_open_url":
                    return DeviceTools.openUrl(context, args.optString("url", ""));
                case "device_open_app":
                    return DeviceTools.openApp(context, args.optString("app", ""));
                case "device_set_alarm":
                    return DeviceTools.setAlarm(context,
                            args.optInt("hour", -1), args.optInt("minute", -1),
                            args.optString("message", ""));
                case "device_set_timer":
                    return DeviceTools.setTimer(context,
                            args.optInt("seconds", 0), args.optString("message", ""));
                case "device_share_text":
                    return DeviceTools.shareText(context, args.optString("text", ""));
                case "device_notify":
                    return DeviceTools.notify(context, args.optString("title", ""),
                            args.optString("text", ""));
                case "device_battery_status":
                    return DeviceTools.batteryStatus(context);
                case "device_network_status":
                    return DeviceTools.networkStatus(context);
                case "device_current_time":
                    return DeviceTools.currentTime();
                case "device_snapshot":
                    return "Батарея:\n" + DeviceTools.batteryStatus(context)
                            + "\n\nСеть:\n" + DeviceTools.networkStatus(context)
                            + "\n\nВремя:\n" + DeviceTools.currentTime();
                case "device_add_calendar_event":
                    return DeviceTools.addCalendarEvent(context,
                            args.optString("title", ""),
                            args.optString("start", ""),
                            args.optInt("duration_minutes", 60),
                            args.optString("description", ""),
                            args.optString("location", ""));
                case "device_set_reminder":
                    return DeviceTools.setReminder(context,
                            args.optString("title", ""),
                            args.optString("text", ""),
                            args.optInt("delay_seconds", 0),
                            args.optInt("delay_minutes", 0),
                            args.optString("time", ""));
                default:
                    return "TOOL_ERROR: неизвестное действие";
            }
        } catch (Exception e) {
            return "TOOL_ERROR: " + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private String weather(JSONObject args) throws Exception {
        String city = args.optString("city", "").trim();
        int days = Math.max(1, Math.min(7, args.optInt("days", 3)));
        double lat;
        double lon;
        String name;
        String country;
        if (city.isEmpty()) {
            if (!hasEnabledType(TYPE_LOCATION)) {
                return "TOOL_ERROR: укажите город или включите инструмент «Геолокация»";
            }
            LocationProvider.Info location = LocationProvider.get(context, 12_000);
            lat = location.latitude;
            lon = location.longitude;
            name = location.city.isEmpty() ? "текущее местоположение" : location.city;
            country = location.country;
        } else {
            String geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name="
                    + urlEncode(city) + "&count=1&language=ru&format=json";
            JSONObject geo = getJson(geoUrl, null);
            JSONArray results = geo.optJSONArray("results");
            if (results == null || results.length() == 0) {
                return "Город не найден: " + city;
            }
            JSONObject place = results.optJSONObject(0);
            lat = place.optDouble("latitude");
            lon = place.optDouble("longitude");
            name = place.optString("name", city);
            country = place.optString("country", "");
        }
        String forecastUrl = "https://api.open-meteo.com/v1/forecast?latitude=" + lat
                + "&longitude=" + lon
                + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min"
                + "&timezone=auto&forecast_days=" + days;
        JSONObject forecast = getJson(forecastUrl, null);
        JSONObject current = forecast.optJSONObject("current");
        JSONObject daily = forecast.optJSONObject("daily");
        StringBuilder out = new StringBuilder();
        out.append("Погода: ").append(name);
        if (!country.isEmpty()) out.append(", ").append(country);
        if (current != null) {
            out.append("\nСейчас: ").append(current.optDouble("temperature_2m"))
                    .append(" °C, ощущается как ").append(current.optDouble("apparent_temperature"))
                    .append(" °C, ").append(weatherText(current.optInt("weather_code")))
                    .append(", влажность ").append(current.optInt("relative_humidity_2m"))
                    .append("%, ветер ").append(current.optDouble("wind_speed_10m")).append(" км/ч.");
        }
        if (daily != null) {
            JSONArray dates = daily.optJSONArray("time");
            JSONArray codes = daily.optJSONArray("weather_code");
            JSONArray max = daily.optJSONArray("temperature_2m_max");
            JSONArray min = daily.optJSONArray("temperature_2m_min");
            if (dates != null) {
                out.append("\nПрогноз:");
                for (int i = 0; i < dates.length(); i++) {
                    out.append("\n").append(dates.optString(i)).append(": ")
                            .append(min == null ? "?" : min.optDouble(i)).append("…")
                            .append(max == null ? "?" : max.optDouble(i)).append(" °C, ")
                            .append(codes == null ? "" : weatherText(codes.optInt(i)));
                }
            }
        }
        return out.toString();
    }

    private String webFetch(JSONObject args) throws Exception {
        String raw = args.optString("url", "").trim();
        if (raw.isEmpty()) return "TOOL_ERROR: укажите url";
        java.net.URI uri;
        try {
            uri = java.net.URI.create(raw);
        } catch (Exception e) {
            return "TOOL_ERROR: некорректная ссылка";
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return "TOOL_ERROR: поддерживаются только http и https";
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) return "TOOL_ERROR: в ссылке нет домена";
        if (privateHost(host)) {
            return "TOOL_ERROR: локальные и служебные адреса запрещены";
        }
        int maxChars = Math.max(1_000, Math.min(20_000, args.optInt("max_chars", 12_000)));
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 14) VoiceAssistant/0.1");
        headers.put("Accept", "text/html,application/xhtml+xml,text/plain,application/json");
        HttpRetry.Response response = safeFetch(raw, headers);
        if (response.code < 200 || response.code >= 300) {
            return "TOOL_ERROR: HTTP " + response.code;
        }
        String type = response.contentType == null ? "" : response.contentType.toLowerCase(Locale.ROOT);
        String body = response.text();
        if (body.length() > 500_000) body = body.substring(0, 500_000);
        String title = "";
        String text;
        if (type.contains("html") || body.trim().startsWith("<")) {
            body = body.replaceAll("(?is)<script\\b[^>]*>.*?</script>", " ")
                    .replaceAll("(?is)<style\\b[^>]*>.*?</style>", " ")
                    .replaceAll("(?is)<noscript\\b[^>]*>.*?</noscript>", " ");
            java.util.regex.Matcher titleMatcher = java.util.regex.Pattern.compile(
                    "<title[^>]*>(.*?)</title>",
                    java.util.regex.Pattern.CASE_INSENSITIVE
                            | java.util.regex.Pattern.DOTALL).matcher(body);
            if (titleMatcher.find()) title = stripHtml(titleMatcher.group(1));
            text = stripHtml(body);
        } else {
            text = body;
        }
        text = text.replaceAll("[ \\t\\x0B\\f\\r]+", " ")
                .replaceAll("\\n\\s*\\n\\s*\\n+", "\n\n")
                .trim();
        if (text.isEmpty()) return "Страница не содержит текста: " + raw;
        boolean truncated = false;
        if (text.length() > maxChars) {
            text = text.substring(0, maxChars);
            truncated = true;
        }
        StringBuilder out = new StringBuilder();
        out.append("URL: ").append(raw).append('\n');
        if (!title.isEmpty()) out.append("Заголовок: ").append(title).append('\n');
        out.append('\n').append(text);
        if (truncated) out.append("\n...[текст обрезан до ").append(maxChars)
                .append(" символов]");
        return out.toString();
    }

    private static HttpRetry.Response safeFetch(String raw,
                                                Map<String, String> headers)
            throws IOException {
        String current = raw;
        for (int redirect = 0; redirect < 6; redirect++) {
            java.net.URI uri;
            try {
                uri = java.net.URI.create(current);
            } catch (Exception e) {
                throw new IOException("некорректная ссылка");
            }
            String scheme = uri.getScheme() == null ? ""
                    : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new IOException("поддерживаются только http и https");
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) throw new IOException("в ссылке нет домена");
            if (privateHost(host)) throw new IOException("локальные адреса запрещены");

            HttpURLConnection connection = (HttpURLConnection) new URL(current).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(25_000);
            connection.setRequestMethod("GET");
            for (Map.Entry<String, String> header : headers.entrySet()) {
                connection.setRequestProperty(header.getKey(), header.getValue());
            }
            int code = connection.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.isEmpty()) {
                    throw new IOException("редирект без Location");
                }
                current = new URL(new URL(current), location).toString();
                continue;
            }
            InputStream stream = code >= 200 && code < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            byte[] body = readLimited(stream, 500_000);
            Map<String, String> responseHeaders = new LinkedHashMap<>();
            String contentType = connection.getContentType();
            responseHeaders.put("content-type", contentType == null ? "" : contentType);
            HttpRetry.Response response = new HttpRetry.Response(
                    code, body, contentType, responseHeaders);
            connection.disconnect();
            return response;
        }
        throw new IOException("слишком много редиректов");
    }

    private static byte[] readLimited(InputStream stream, int max) throws IOException {
        if (stream == null) return new byte[0];
        try (InputStream input = stream;
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) > 0) {
                int keep = Math.min(read, max - total);
                if (keep > 0) output.write(buffer, 0, keep);
                total += keep;
                if (total >= max) break;
            }
            return output.toByteArray();
        }
    }

    private static boolean privateHost(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(value) || value.endsWith(".localhost")
                || value.endsWith(".local") || value.endsWith(".internal")) {
            return true;
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (!publicAddress(address)) return true;
            }
        } catch (Exception ignored) {
            // DNS errors are reported by the connection attempt
        }
        return false;
    }

    private static boolean publicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xff;
            int second = bytes[1] & 0xff;
            if (first == 0 || first == 100 && second >= 64 && second <= 127
                    || first == 198 && (second == 18 || second == 19)) {
                return false;
            }
        } else if (bytes.length == 16) {
            int first = bytes[0] & 0xff;
            if ((first & 0xfe) == 0xfc) return false;
        }
        return true;
    }

    private String webSearch(JSONObject args) throws Exception {
        String query = args.optString("query", "").trim();
        if (query.isEmpty()) return "TOOL_ERROR: пустой поисковый запрос";
        int limit = Math.max(1, Math.min(8, args.optInt("limit", 5)));
        String url = "https://html.duckduckgo.com/html/?q=" + urlEncode(query);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 14) VoiceAssistant/0.1");
        headers.put("Accept", "text/html,application/xhtml+xml");
        HttpRetry.Response response = HttpRetry.execute(
                "GET", url, "", null, null, 15_000, 25_000, 2, headers, null);
        if (response.code != 200) {
            return fallbackSearch(query, limit);
        }
        String html = response.text();
        ArrayList<String> snippets = new ArrayList<>();
        java.util.regex.Pattern snippetPattern = java.util.regex.Pattern.compile(
                "class=\"result__snippet\"[^>]*>(.*?)</a>",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher snippetMatcher = snippetPattern.matcher(html);
        while (snippetMatcher.find() && snippets.size() < limit) {
            snippets.add(stripHtml(snippetMatcher.group(1)));
        }

        ArrayList<String[]> results = new ArrayList<>();
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                "<a[^>]+class=\"result__a\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher matcher = pattern.matcher(html);
        while (matcher.find() && results.size() < limit) {
            String link = cleanDdgUrl(matcher.group(1));
            String title = stripHtml(matcher.group(2));
            if (link.isEmpty() || title.isEmpty()) continue;
            int index = results.size();
            String snippet = index < snippets.size() ? snippets.get(index) : "";
            results.add(new String[]{title, link, snippet});
        }
        if (results.isEmpty()) return fallbackSearch(query, limit);
        StringBuilder out = new StringBuilder("Результаты поиска: ").append(query);
        for (int i = 0; i < results.size(); i++) {
            out.append("\n").append(i + 1).append(". ")
                    .append(results.get(i)[0]).append("\n")
                    .append(results.get(i)[1]);
            if (results.get(i).length > 2 && !results.get(i)[2].isEmpty()) {
                out.append("\n").append(results.get(i)[2]);
            }
        }
        return out.toString();
    }

    private String fallbackSearch(String query, int limit) throws Exception {
        String url = "https://api.duckduckgo.com/?q=" + urlEncode(query)
                + "&format=json&no_html=1&skip_disambig=1";
        JSONObject json = getJson(url, null);
        StringBuilder out = new StringBuilder("Результаты поиска: ").append(query);
        String abstractText = json.optString("AbstractText", "");
        if (!abstractText.isEmpty()) {
            out.append("\n").append(abstractText);
            String abstractUrl = json.optString("AbstractURL", "");
            if (!abstractUrl.isEmpty()) out.append("\n").append(abstractUrl);
        }
        JSONArray topics = json.optJSONArray("RelatedTopics");
        int count = 0;
        if (topics != null) {
            for (int i = 0; i < topics.length() && count < limit; i++) {
                JSONObject topic = topics.optJSONObject(i);
                if (topic == null) continue;
                String text = topic.optString("Text", "");
                String firstUrl = topic.optString("FirstURL", "");
                if (text.isEmpty()) continue;
                out.append("\n").append(++count).append(". ").append(text);
                if (!firstUrl.isEmpty()) out.append("\n").append(firstUrl);
            }
        }
        if (count == 0 && abstractText.isEmpty()) {
            out.append("\nНичего не найдено.");
        }
        return out.toString();
    }

    private String currency(JSONObject args) throws Exception {
        String from = args.optString("from", "USD").trim().toUpperCase(Locale.ROOT);
        String to = args.optString("to", "RUB").trim().toUpperCase(Locale.ROOT);
        double amount = args.optDouble("amount", 1);
        if (from.isEmpty() || to.isEmpty()) return "TOOL_ERROR: укажите валюты";
        JSONObject json = getJson("https://open.er-api.com/v6/latest/" + urlEncode(from), null);
        if (!"success".equalsIgnoreCase(json.optString("result", ""))) {
            return "TOOL_ERROR: не удалось получить курсы";
        }
        JSONObject rates = json.optJSONObject("rates");
        if (rates == null || !rates.has(to)) {
            return "TOOL_ERROR: валюта " + to + " не найдена";
        }
        double rate = rates.optDouble(to);
        double converted = amount * rate;
        return String.format(Locale.ROOT,
                "Курс %s → %s: %.4f. %.2f %s = %.2f %s.",
                from, to, rate, amount, from, converted, to);
    }

    private JSONObject getJson(String url, Map<String, String> headers) throws Exception {
        HttpRetry.Response response = HttpRetry.execute(
                "GET", url, "", null, null, 15_000, 30_000, 2, headers, null);
        if (response.code != 200) {
            throw new Exception("HTTP " + response.code);
        }
        return new JSONObject(response.text());
    }

    private String urlEncode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return value;
        }
    }

    private String stripHtml(String value) {
        if (value == null) return "";
        return Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString().trim();
    }

    private String cleanDdgUrl(String value) {
        if (value == null) return "";
        String link = value;
        int marker = link.indexOf("uddg=");
        if (marker >= 0) {
            link = link.substring(marker + 5);
            int amp = link.indexOf('&');
            if (amp >= 0) link = link.substring(0, amp);
            try {
                link = URLDecoder.decode(link, StandardCharsets.UTF_8.name());
            } catch (Exception ignored) {
                // keep raw
            }
        }
        if (link.startsWith("//")) link = "https:" + link;
        return link;
    }

    private String weatherText(int code) {
        switch (code) {
            case 0: return "ясно";
            case 1: case 2: return "малооблачно";
            case 3: return "облачно";
            case 45: case 48: return "туман";
            case 51: case 53: case 55: return "морось";
            case 56: case 57: return "ледяная морось";
            case 61: case 63: case 65: return "дождь";
            case 66: case 67: return "ледяной дождь";
            case 71: case 73: case 75: return "снег";
            case 77: return "снежные зёрна";
            case 80: case 81: case 82: return "ливень";
            case 85: case 86: return "снегопад";
            case 95: return "гроза";
            case 96: case 99: return "гроза с градом";
            default: return "погода без описания";
        }
    }

    // ----- Remote MCP (streamable HTTP JSON-RPC) ---------------------------

    private List<RemoteTool> remoteTools(Server server) throws Exception {
        List<RemoteTool> cached = remoteCache.get(server.id);
        if (cached != null) return cached;
        List<RemoteTool> tools = listRemoteTools(server);
        remoteCache.put(server.id, tools);
        return tools;
    }

    private List<RemoteTool> listRemoteTools(Server server) throws Exception {
        if (!TYPE_HTTP.equals(server.type) || server.url == null || server.url.isEmpty()) {
            throw new Exception("не указан URL MCP-сервера");
        }
        JSONObject initParams = new JSONObject();
        initParams.put("protocolVersion", "2024-11-05");
        initParams.put("capabilities", new JSONObject());
        JSONObject client = new JSONObject();
        client.put("name", "Voice Assistant");
        client.put("version", BuildConfig.VERSION_NAME);
        initParams.put("clientInfo", client);
        rpc(server, "initialize", initParams);
        try {
            rpcNotification(server, "notifications/initialized", new JSONObject());
        } catch (Exception ignored) {
            // some servers do not require this notification
        }
        JSONObject result = rpc(server, "tools/list", new JSONObject());
        JSONArray array = result == null ? null : result.optJSONArray("tools");
        List<RemoteTool> tools = new ArrayList<>();
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                RemoteTool tool = new RemoteTool();
                tool.name = item.optString("name", "");
                tool.description = item.optString("description", "");
                tool.schema = item.optJSONObject("inputSchema");
                if (!tool.name.isEmpty()) tools.add(tool);
            }
        }
        return tools;
    }

    private String callRemote(Server server, String name, JSONObject arguments) throws Exception {
        JSONObject params = new JSONObject();
        params.put("name", name);
        params.put("arguments", arguments == null ? new JSONObject() : arguments);
        JSONObject result = rpc(server, "tools/call", params);
        if (result == null) return "TOOL_ERROR: пустой ответ MCP";
        JSONArray content = result.optJSONArray("content");
        if (content != null) {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < content.length(); i++) {
                JSONObject part = content.optJSONObject(i);
                if (part == null) continue;
                String text = part.optString("text", "");
                if (!text.isEmpty()) {
                    if (out.length() > 0) out.append('\n');
                    out.append(text);
                }
            }
            if (out.length() > 0) return out.toString();
        }
        JSONObject structured = result.optJSONObject("structuredContent");
        if (structured != null) return structured.toString();
        return result.toString();
    }

    private JSONObject rpc(Server server, String method, JSONObject params) throws Exception {
        JSONObject body = new JSONObject();
        body.put("jsonrpc", "2.0");
        body.put("id", requestId++);
        body.put("method", method);
        body.put("params", params == null ? new JSONObject() : params);
        return rpcRequest(server, body);
    }

    private void rpcNotification(Server server, String method, JSONObject params) throws Exception {
        JSONObject body = new JSONObject();
        body.put("jsonrpc", "2.0");
        body.put("method", method);
        body.put("params", params == null ? new JSONObject() : params);
        rpcRequest(server, body);
    }

    private JSONObject rpcRequest(Server server, JSONObject body) throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Accept", "application/json, text/event-stream");
        headers.put("MCP-Protocol-Version", "2024-11-05");
        String bearer = server.token;
        if ("google".equals(server.auth)) {
            try {
                bearer = GoogleDriveAuth.token(context, server.account);
            } catch (Exception e) {
                throw new Exception("Google Drive: "
                        + (e.getMessage() == null ? "нужно подключить аккаунт" : e.getMessage()));
            }
        }
        if (bearer != null && !bearer.isEmpty()) {
            headers.put("Authorization", "Bearer " + bearer);
        }
        String session = sessionIds.get(server.id);
        if (session != null && !session.isEmpty()) {
            headers.put("Mcp-Session-Id", session);
        }
        HttpRetry.Response response = HttpRetry.execute(
                "POST", server.url, "", body.toString().getBytes(StandardCharsets.UTF_8),
                "application/json", 15_000, 30_000, 2, headers, null);
        String sessionHeader = response.headers.get("mcp-session-id");
        if (sessionHeader != null && !sessionHeader.isEmpty()) {
            sessionIds.put(server.id, sessionHeader);
        }
        String raw = response.text().trim();
        JSONObject json = null;
        if (!raw.isEmpty()) {
            try {
                json = raw.startsWith("event:") || raw.startsWith("data:")
                        ? parseSse(raw) : new JSONObject(raw);
            } catch (Exception ignored) {
                // The status error below will include the raw body.
            }
        }
        // Google Drive MCP currently returns HTTP 403 for a successful
        // tools/list response (valid JSON-RPC result in the body).
        boolean googleQuirk = response.code == 403 && json != null
                && json.has("result");
        if ((response.code < 200 || response.code >= 300) && !googleQuirk) {
            String detail = raw;
            if (detail.length() > 600) detail = detail.substring(0, 600) + "…";
            throw new Exception("MCP HTTP " + response.code
                    + (detail.isEmpty() ? "" : ": " + detail));
        }
        if (json == null) return new JSONObject();
        if (json.has("error")) {
            JSONObject error = json.optJSONObject("error");
            throw new Exception(error == null ? "MCP error" : error.optString("message", "MCP error"));
        }
        return json.optJSONObject("result");
    }

    private JSONObject parseSse(String raw) throws Exception {
        JSONObject last = new JSONObject();
        for (String line : raw.split("\\r?\\n")) {
            if (line.startsWith("data:")) {
                String data = line.substring(5).trim();
                if (!data.isEmpty() && !"[DONE]".equals(data)) {
                    last = new JSONObject(data);
                }
            }
        }
        return last;
    }
}
