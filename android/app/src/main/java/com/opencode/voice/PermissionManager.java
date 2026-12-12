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

    public static final String PREF_VOICE_PROMPT = "voicePermissionPrompt";

    public static final String POLICY_DEFAULT = "default";
    public static final String POLICY_ALLOW = "allow";
    public static final String POLICY_ASK = "ask";
    public static final String POLICY_DENY = "deny";

    public static final String ACTION_ALLOW = "com.opencode.voice.permission.ALLOW";
    public static final String ACTION_ALWAYS = "com.opencode.voice.permission.ALWAYS";
    public static final String ACTION_SESSION = "com.opencode.voice.permission.SESSION";
    public static final String ACTION_DENY = "com.opencode.voice.permission.DENY";
    public static final String EXTRA_REQUEST_ID = "request_id";
    public static final String EXTRA_NOTIFICATION_ID = "notification_id";

    private static final ConcurrentHashMap<String, Callback> PENDING =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Boolean> TERMINAL_SESSION_ALLOWED =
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

        /** Allow only for the current agent run; never persisted. */
        default void resolveForSession() {
            resolve(true, false);
        }
    }

    public static final class Request {
        public final String id;
        public final String tool;
        public final String risk;
        public final String title;
        public final String details;
        public final String action;
        public final String resource;
        public final JSONObject arguments;

        private Request(String tool, String risk, String title, String details,
                        String action, String resource, JSONObject arguments) {
            this.id = "perm_" + UUID.randomUUID().toString().replace("-", "");
            this.tool = tool;
            this.risk = risk;
            this.title = title;
            this.details = details;
            this.action = action;
            this.resource = resource;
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

    public static void resolveForSession(String id) {
        if (id == null) return;
        Callback callback = PENDING.remove(id);
        if (callback != null) callback.resolveForSession();
    }

    public static int grantCount(Context context) {
        return grants(context).size();
    }

    public static int grantCountForServer(Context context, String serverId) {
        if (serverId == null || serverId.isEmpty()) return 0;
        String prefix = "mcp_" + serverId.replaceAll("[^a-zA-Z0-9_-]", "_") + "_";
        int count = 0;
        for (String key : grants(context).keySet()) {
            if (grantBelongsToServer(key, serverId, prefix)) count++;
        }
        return count;
    }

    public static void clearGrantsForServer(Context context, String serverId) {
        if (serverId == null || serverId.isEmpty()) return;
        String prefix = "mcp_" + serverId.replaceAll("[^a-zA-Z0-9_-]", "_") + "_";
        java.util.Map<String, Boolean> grants = grants(context);
        java.util.Iterator<String> keys = grants.keySet().iterator();
        while (keys.hasNext()) {
            if (grantBelongsToServer(keys.next(), serverId, prefix)) keys.remove();
        }
        saveGrants(context, grants);
    }

    private static boolean grantBelongsToServer(String key, String serverId, String customPrefix) {
        if ("builtin_files".equals(serverId)) {
            return key.startsWith("device_file_");
        }
        if ("builtin_music".equals(serverId)) return "device_music_control".equals(key);
        if ("builtin_location".equals(serverId)) return "get_current_location".equals(key);
        if ("builtin_weather".equals(serverId)) return "weather_get".equals(key);
        if ("builtin_search".equals(serverId)) {
            return "web_search".equals(key) || "web_fetch".equals(key);
        }
        if ("builtin_currency".equals(serverId)) return "currency_convert".equals(key);
        return key.startsWith(customPrefix);
    }

    public static void clearGrants(Context context) {
        AppDatabase.get(context).replaceGrants(new java.util.LinkedHashMap<>());
        AppDatabase.get(context).markMigrated("grants");
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_GRANTS).apply();
    }

    private static java.util.Map<String, Boolean> grants(Context context) {
        AppDatabase database = AppDatabase.get(context);
        if (!database.isMigrated("grants")) {
            java.util.Map<String, Boolean> imported = new java.util.LinkedHashMap<>();
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = prefs.getString(KEY_GRANTS, "");
            if (raw != null && !raw.isEmpty()) {
                try {
                    JSONObject object = new JSONObject(raw);
                    java.util.Iterator<String> keys = object.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        if (object.optBoolean(key, false)) imported.put(key, true);
                    }
                } catch (Exception ignored) {
                    // corrupted grants are treated as empty
                }
            }
            database.replaceGrants(imported);
            database.markMigrated("grants");
            return imported;
        }
        return database.loadGrants();
    }

    private static void saveGrants(Context context, java.util.Map<String, Boolean> grants) {
        AppDatabase.get(context).replaceGrants(grants);
        JSONObject object = new JSONObject();
        try {
            for (java.util.Map.Entry<String, Boolean> entry : grants.entrySet()) {
                if (Boolean.TRUE.equals(entry.getValue())) object.put(entry.getKey(), true);
            }
        } catch (Exception ignored) {
            // backup is best effort
        }
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_GRANTS, object.toString()).apply();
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
        if (tool == null) return false;
        return Boolean.TRUE.equals(grants(context).get(tool));
    }

    public static String riskOf(String tool) {
        return ToolCatalog.riskOf(tool);
    }

    public boolean ask(String tool, JSONObject arguments) {
        return ask(tool, tool, arguments);
    }

    public boolean ask(String tool, String policyKey, JSONObject arguments) {
        return ask(tool, policyKey, ToolCatalog.actionOf(tool),
                ToolCatalog.resourceOf(tool, arguments), arguments);
    }

    public boolean ask(String tool, String policyKey, String action, String resource,
                       JSONObject arguments) {
        String risk = riskOf(tool);
        synchronized (this) {
            if (deniedTools.contains(tool)) return false;
        }
        String ruleEffect = PermissionRuleStore.evaluate(context, action, resource);
        if (POLICY_DENY.equals(ruleEffect)) {
            audit("error", "Запрещено правилом: " + titleOf(tool));
            return false;
        }
        if (POLICY_ALLOW.equals(ruleEffect) && !RISK_DESTRUCTIVE.equals(risk)) {
            audit("permission", "Разрешено правилом: " + titleOf(tool));
            return true;
        }
        boolean forceAsk = POLICY_ASK.equals(ruleEffect);
        if (!forceAsk) {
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
        }
        if ("terminal_exec".equals(tool) && hasTerminalSessionGrant()) {
            audit("permission", "Разрешено в этой сессии: " + titleOf(tool));
            return true;
        }
        if (prompt == null) {
            audit("error", "Нет UI для подтверждения: " + toolOf(tool));
            return false;
        }

        Request request = new Request(tool, risk, titleOf(tool),
                detailsOf(tool, risk, action, resource, arguments),
                action, resource, arguments);
        AppDatabase.get(context).beginPermissionRequest(request.id,
                run == null ? "" : run.id,
                run == null ? "" : run.sessionId,
                tool, action, resource, risk, request.title, request.details);
        CountDownLatch latch = new CountDownLatch(1);
        boolean[] allow = {false};
        boolean[] remember = {false};
        boolean[] session = {false};
        AtomicBoolean resolved = new AtomicBoolean(false);

        if (run != null && store != null) {
            run.status = AgentRunStore.STATUS_WAITING;
            store.addEvent(run, "permission", "Запрос: " + request.title);
        }

        prompt.ask(request, new Callback() {
            @Override
            public void resolve(boolean granted, boolean always) {
                if (!resolved.compareAndSet(false, true)) return;
                allow[0] = granted;
                remember[0] = always;
                latch.countDown();
            }

            @Override
            public void resolveForSession() {
                if (!resolved.compareAndSet(false, true)) return;
                allow[0] = true;
                remember[0] = false;
                session[0] = true;
                latch.countDown();
            }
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
            AppDatabase.get(context).finishPermissionRequest(request.id,
                    cancelled != null && cancelled.get() ? "cancelled" : "timeout");
            prompt.cancel(request);
            if (run != null && store != null) {
                run.status = AgentRunStore.STATUS_RUNNING;
                store.addEvent(run, "error",
                        "Подтверждение не получено: " + request.title);
            }
            return false;
        }

        AppDatabase.get(context).finishPermissionRequest(request.id,
                allow[0] ? "allowed" : "denied");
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
        if (session[0] && "terminal_exec".equals(tool)) {
            grantTerminalForSession();
            audit("permission", "Разрешено в этой сессии: " + titleOf(tool));
        }
        if (remember[0] && !request.isDestructive()) {
            PermissionRuleStore.add(context, action, resource, POLICY_ALLOW);
        }
        return true;
    }

    private void audit(String type, String text) {
        if (run != null && store != null) {
            store.addEvent(run, type, text);
        }
    }

    private String sessionKey() {
        if (run != null && run.sessionId != null && !run.sessionId.isEmpty()) {
            return run.sessionId;
        }
        if (run != null && run.id != null && !run.id.isEmpty()) return "run:" + run.id;
        return "";
    }

    private boolean hasTerminalSessionGrant() {
        String key = sessionKey();
        return !key.isEmpty() && Boolean.TRUE.equals(TERMINAL_SESSION_ALLOWED.get(key));
    }

    private void grantTerminalForSession() {
        String key = sessionKey();
        if (!key.isEmpty()) TERMINAL_SESSION_ALLOWED.put(key, Boolean.TRUE);
    }

    /** Called when the developer terminal is disabled or the app resets it. */
    public static void clearTerminalSessionGrants() {
        TERMINAL_SESSION_ALLOWED.clear();
    }

    private boolean isGranted(String tool) {
        return hasGrant(context, tool);
    }

    private static String toolOf(String tool) {
        if (tool != null && tool.startsWith("mcp_")) {
            return "MCP " + tool.substring(4);
        }
        return tool == null ? "инструмент" : tool;
    }

    private static String titleOf(String tool) {
        return ToolCatalog.titleOf(tool);
    }

    private String detailsOf(String tool, String risk, String action, String resource,
                             JSONObject arguments) {
        StringBuilder out = new StringBuilder();
        out.append("Инструмент: ").append(toolOf(tool));
        out.append("\nДействие: ").append(action);
        out.append("\nРесурс: ").append(resource);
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
            if ("terminal_exec".equals(tool)) {
                out.append("\n\nКоманда выполняется от имени Android shell (UID 2000), "
                        + "не root. Она может изменить файлы, настройки или состояние "
                        + "приложений. Рабочая папка не ограничивает доступ. "
                        + "«Разрешить в этой сессии» отключит подтверждение для всех "
                        + "последующих terminal_exec команд в этой сессии, включая "
                        + "destructive-команды. После перезапуска приложения разрешение "
                        + "сбросится.");
            } else {
                out.append("\n\nЭто действие изменяет или удаляет данные. "
                        + "Приложение сначала создаст резервную копию, но подтверждение обязательно.");
            }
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
