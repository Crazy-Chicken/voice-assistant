package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Permission policy for agent tool calls.
 *
 * Read-only tools run without confirmation. Actions that send user data or come
 * from an unknown MCP server ask the user first. Destructive tools always ask
 * and cannot be remembered.
 */
public final class PermissionManager {
    public static final String RISK_SAFE = "safe";
    public static final String RISK_CONFIRM = "confirm";
    public static final String RISK_DESTRUCTIVE = "destructive";

    public static final String POLICY_DEFAULT = "default";
    public static final String POLICY_ALLOW = "allow";
    public static final String POLICY_ASK = "ask";
    public static final String POLICY_DENY = "deny";

    public static final String ACTION_ALLOW = "com.opencode.voice.permission.ALLOW";
    public static final String ACTION_ALWAYS = "com.opencode.voice.permission.ALWAYS";
    public static final String ACTION_DENY = "com.opencode.voice.permission.DENY";
    public static final String EXTRA_REQUEST_ID = "request_id";
    public static final String EXTRA_NOTIFICATION_ID = "notification_id";

    private static final Set<String> SAFE_TOOLS = new HashSet<>(Arrays.asList(
            "weather_get",
            "web_search",
            "currency_convert",
            "get_current_location",
            "device_file_search",
            "device_file_read",
            "device_latest_screenshot",
            "device_file_roots",
            "device_file_backups",
            "device_video_analyze",
            "device_video_frames",
            "device_music_control",
            "device_battery_status",
            "device_network_status",
            "device_current_time"));

    private static final Set<String> DESTRUCTIVE_TOOLS = new HashSet<>(Arrays.asList(
            "device_file_write",
            "device_file_edit",
            "device_file_delete",
            "device_file_move",
            "device_file_restore"));

    private static final ConcurrentHashMap<String, Callback> PENDING =
            new ConcurrentHashMap<>();
    private static final long TIMEOUT_MS = 90_000;
    private static final String PREFS = "opencode_voice_permissions";
    private static final String KEY_GRANTS = "grants";
    private static final String KEY_POLICIES = "policies";

    public interface Prompt {
        void ask(Request request, Callback callback);

        default void cancel(Request request) {
        }
    }

    public interface Callback {
        void resolve(boolean allow, boolean remember);
    }

    public static final class Request {
        public final String id;
        public final String tool;
        public final String risk;
        public final String title;
        public final String details;
        public final JSONObject arguments;

        private Request(String tool, String risk, String title,
                        String details, JSONObject arguments) {
            this.id = "perm_" + UUID.randomUUID().toString().replace("-", "");
            this.tool = tool;
            this.risk = risk;
            this.title = title;
            this.details = details;
            this.arguments = arguments;
        }

        public boolean isDestructive() {
            return RISK_DESTRUCTIVE.equals(risk);
        }
    }

    private final SharedPreferences prefs;
    private final Context context;
    private final Prompt prompt;
    private final AgentRunStore.Run run;
    private final AgentRunStore store;
    private final AtomicBoolean cancelled;
    private final Set<String> deniedTools = new HashSet<>();

    public PermissionManager(Context context, Prompt prompt,
                             AgentRunStore.Run run, AgentRunStore store,
                             AtomicBoolean cancelled) {
        this.context = context.getApplicationContext();
        this.prefs = this.context
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.prompt = prompt;
        this.run = run;
        this.store = store;
        this.cancelled = cancelled;
    }

    public static void register(String id, Callback callback) {
        if (id == null || callback == null) return;
        PENDING.put(id, callback);
    }

    public static void unregister(String id) {
        if (id != null) PENDING.remove(id);
    }

    public static void resolve(String id, boolean allow, boolean remember) {
        if (id == null) return;
        Callback callback = PENDING.remove(id);
        if (callback != null) callback.resolve(allow, remember);
    }

    public static int grantCount(Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_GRANTS, "");
        if (raw == null || raw.isEmpty()) return 0;
        try {
            JSONObject grants = new JSONObject(raw);
            int count = 0;
            java.util.Iterator<String> keys = grants.keys();
            while (keys.hasNext()) {
                if (grants.optBoolean(keys.next(), false)) count++;
            }
            return count;
        } catch (Exception ignored) {
            return 0;
        }
    }

    public static int grantCountForServer(Context context, String serverId) {
        if (serverId == null || serverId.isEmpty()) return 0;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_GRANTS, "");
        if (raw == null || raw.isEmpty()) return 0;
        String prefix = "mcp_" + serverId.replaceAll("[^a-zA-Z0-9_-]", "_") + "_";
        try {
            JSONObject grants = new JSONObject(raw);
            int count = 0;
            java.util.Iterator<String> keys = grants.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (grants.optBoolean(key, false) && grantBelongsToServer(key, serverId, prefix)) {
                    count++;
                }
            }
            return count;
        } catch (Exception ignored) {
            return 0;
        }
    }

    public static void clearGrantsForServer(Context context, String serverId) {
        if (serverId == null || serverId.isEmpty()) return;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_GRANTS, "");
        if (raw == null || raw.isEmpty()) return;
        String prefix = "mcp_" + serverId.replaceAll("[^a-zA-Z0-9_-]", "_") + "_";
        try {
            JSONObject grants = new JSONObject(raw);
            java.util.Iterator<String> keys = grants.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (grantBelongsToServer(key, serverId, prefix)) {
                    grants.remove(key);
                    keys = grants.keys();
                }
            }
            prefs.edit().putString(KEY_GRANTS, grants.toString()).apply();
        } catch (Exception ignored) {
            // best effort
        }
    }

    private static boolean grantBelongsToServer(String key, String serverId, String customPrefix) {
        if ("builtin_files".equals(serverId)) {
            return key.startsWith("device_file_") || "device_latest_screenshot".equals(key);
        }
        if ("builtin_music".equals(serverId)) return "device_music_control".equals(key);
        if ("builtin_location".equals(serverId)) return "get_current_location".equals(key);
        if ("builtin_weather".equals(serverId)) return "weather_get".equals(key);
        if ("builtin_search".equals(serverId)) return "web_search".equals(key);
        if ("builtin_currency".equals(serverId)) return "currency_convert".equals(key);
        return key.startsWith(customPrefix);
    }

    public static void clearGrants(Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().remove(KEY_GRANTS).apply();
    }

    public static String serverKey(String serverId) {
        return "server:" + (serverId == null ? "" : serverId);
    }

    public static String policyFor(Context context, String key) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_POLICIES, "");
        if (raw == null || raw.isEmpty() || key == null) return POLICY_DEFAULT;
        try {
            String value = new JSONObject(raw).optString(key, POLICY_DEFAULT);
            if (POLICY_ALLOW.equals(value) || POLICY_ASK.equals(value)
                    || POLICY_DENY.equals(value)) {
                return value;
            }
        } catch (Exception ignored) {
            // corrupted overrides fall back to defaults
        }
        return POLICY_DEFAULT;
    }

    public static void setPolicy(Context context, String key, String policy) {
        if (key == null || key.isEmpty()) return;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        JSONObject policies = new JSONObject();
        String raw = prefs.getString(KEY_POLICIES, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                policies = new JSONObject(raw);
            } catch (Exception ignored) {
                // reset corrupted overrides
            }
        }
        try {
            if (policy == null || POLICY_DEFAULT.equals(policy)) {
                policies.remove(key);
            } else {
                policies.put(key, policy);
            }
            prefs.edit().putString(KEY_POLICIES, policies.toString()).apply();
        } catch (Exception ignored) {
            // best effort
        }
    }

    public static String policyLabel(String policy) {
        if (POLICY_ALLOW.equals(policy)) return "Разрешать автоматически";
        if (POLICY_ASK.equals(policy)) return "Спрашивать подтверждение";
        if (POLICY_DENY.equals(policy)) return "Запрещать";
        return "По умолчанию";
    }

    public static String defaultBehaviorLabel(String tool) {
        String risk = riskOf(tool);
        if (RISK_SAFE.equals(risk)) return "автоматически";
        if (RISK_DESTRUCTIVE.equals(risk)) return "подтверждение всегда";
        return "с подтверждением";
    }

    public static boolean hasGrant(Context context, String tool) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_GRANTS, "");
        if (raw == null || raw.isEmpty() || tool == null) return false;
        try {
            return new JSONObject(raw).optBoolean(tool, false);
        } catch (Exception ignored) {
            return false;
        }
    }

    public static String riskOf(String tool) {
        if (tool == null) return RISK_CONFIRM;
        if (SAFE_TOOLS.contains(tool)) return RISK_SAFE;
        if (DESTRUCTIVE_TOOLS.contains(tool)) return RISK_DESTRUCTIVE;
        return RISK_CONFIRM;
    }

    public boolean ask(String tool, JSONObject arguments) {
        return ask(tool, tool, arguments);
    }

    public boolean ask(String tool, String policyKey, JSONObject arguments) {
        String risk = riskOf(tool);
        synchronized (this) {
            if (deniedTools.contains(tool)) return false;
        }
        String policy = policyFor(context, policyKey);
        if (POLICY_DENY.equals(policy)) {
            audit("error", "Запрещено настройкой: " + titleOf(tool));
            return false;
        }
        if (POLICY_ALLOW.equals(policy) && !RISK_DESTRUCTIVE.equals(risk)) {
            audit("permission", "Разрешено настройкой: " + titleOf(tool));
            return true;
        }
        if (POLICY_DEFAULT.equals(policy) && RISK_SAFE.equals(risk)) return true;
        if (!RISK_DESTRUCTIVE.equals(risk) && isGranted(tool)) {
            return true;
        }
        if (prompt == null) {
            audit("error", "Нет UI для подтверждения: " + toolOf(tool));
            return false;
        }

        Request request = new Request(tool, risk, titleOf(tool),
                detailsOf(tool, risk, arguments), arguments);
        CountDownLatch latch = new CountDownLatch(1);
        boolean[] allow = {false};
        boolean[] remember = {false};
        AtomicBoolean resolved = new AtomicBoolean(false);

        if (run != null && store != null) {
            run.status = AgentRunStore.STATUS_WAITING;
            store.addEvent(run, "permission", "Запрос: " + request.title);
        }

        prompt.ask(request, (granted, always) -> {
            if (!resolved.compareAndSet(false, true)) return;
            allow[0] = granted;
            remember[0] = always;
            latch.countDown();
        });

        boolean answered = false;
        try {
            while (!latch.await(200, TimeUnit.MILLISECONDS)) {
                if (cancelled != null && cancelled.get()) break;
            }
            answered = latch.getCount() == 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        if (!answered) {
            prompt.cancel(request);
            if (run != null && store != null) {
                run.status = AgentRunStore.STATUS_RUNNING;
                store.addEvent(run, "error",
                        "Подтверждение не получено: " + request.title);
            }
            return false;
        }

        if (run != null && store != null) {
            run.status = AgentRunStore.STATUS_RUNNING;
            store.addEvent(run, allow[0] ? "permission" : "error",
                    (allow[0] ? "Разрешено: " : "Запрещено: ") + request.title);
        }
        if (!allow[0]) {
            synchronized (this) {
                deniedTools.add(tool);
            }
            return false;
        }
        if (remember[0] && !request.isDestructive()) {
            grant(tool);
        }
        return true;
    }

    private void audit(String type, String text) {
        if (run != null && store != null) {
            store.addEvent(run, type, text);
        }
    }

    private synchronized boolean isGranted(String tool) {
        String raw = prefs.getString(KEY_GRANTS, "");
        if (raw == null || raw.isEmpty()) return false;
        try {
            return new JSONObject(raw).optBoolean(tool, false);
        } catch (Exception ignored) {
            return false;
        }
    }

    private synchronized void grant(String tool) {
        JSONObject grants = new JSONObject();
        String raw = prefs.getString(KEY_GRANTS, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                grants = new JSONObject(raw);
            } catch (Exception ignored) {
                // corrupted grants are reset
            }
        }
        try {
            grants.put(tool, true);
            prefs.edit().putString(KEY_GRANTS, grants.toString()).apply();
        } catch (Exception ignored) {
            // best effort
        }
    }

    private static String toolOf(String tool) {
        if (tool != null && tool.startsWith("mcp_")) {
            return "MCP " + tool.substring(4);
        }
        return tool == null ? "инструмент" : tool;
    }

    private static String titleOf(String tool) {
        if (tool == null) return "Инструмент";
        switch (tool) {
            case "weather_get": return "Погода";
            case "web_search": return "Поиск в интернете";
            case "currency_convert": return "Курсы валют";
            case "get_current_location": return "Геолокация";
            case "device_file_search": return "Поиск файлов";
            case "device_file_read": return "Чтение файла";
            case "device_latest_screenshot": return "Последний скриншот";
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
            case "device_add_calendar_event": return "Событие календаря";
            case "device_set_reminder": return "Напоминание";
            default:
                if (tool.startsWith("mcp_")) {
                    String name = tool.substring(4);
                    int split = name.indexOf('_');
                    if (split >= 0 && split + 1 < name.length()) {
                        name = name.substring(split + 1);
                    }
                    return "MCP: " + name;
                }
                return tool;
        }
    }

    private String detailsOf(String tool, String risk, JSONObject arguments) {
        StringBuilder out = new StringBuilder();
        out.append("Инструмент: ").append(toolOf(tool));
        boolean fileChange = "device_file_create".equals(tool)
                || "device_file_write".equals(tool)
                || "device_file_delete".equals(tool)
                || "device_file_restore".equals(tool)
                || "device_file_copy".equals(tool)
                || "device_file_move".equals(tool);
        if (!fileChange && arguments != null && arguments.length() > 0) {
            String args = arguments.toString();
            if (args.length() > 600) {
                args = args.substring(0, 600) + "…";
            }
            out.append("\nАргументы: ").append(args);
        }
        if (RISK_DESTRUCTIVE.equals(risk)) {
            out.append("\n\nЭто действие изменяет или удаляет данные. "
                    + "Приложение сначала создаст резервную копию, но подтверждение обязательно.");
        } else if (tool != null && tool.startsWith("mcp_")) {
            out.append("\n\nВнешний MCP-инструмент. Разрешайте, только если понимаете, что он делает.");
        } else if ("device_file_send_to_chat".equals(tool)) {
            out.append("\n\nСодержимое файла станет доступно модели и появится в чате.");
        }
        if (fileChange) {
            String preview = FileTools.describeChange(context, tool, arguments);
            if (!preview.isEmpty()) {
                out.append("\n\n").append(preview);
            }
        }
        return out.toString();
    }
}
