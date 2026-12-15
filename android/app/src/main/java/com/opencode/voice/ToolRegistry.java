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
        return from(mcp, null);
    }

    public static ToolRegistry from(McpManager mcp, TerminalManager terminal) {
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
        if (terminal != null && terminal.isEnabled()) {
            addTerminalTool(registry);
        }
        return registry;
    }

    private static void addTerminalTool(ToolRegistry registry) {
        try {
            JSONObject properties = new JSONObject();
            JSONObject command = new JSONObject();
            command.put("type", "string");
            command.put("description",
                    "Shell-скрипт для /system/bin/sh: одна или несколько команд "
                            + "через `;`, `&&`, новые строки, пайпы и redirects. "
                            + "Пользователь увидит его перед запуском.");
            properties.put("command", command);
            JSONObject cwd = new JSONObject();
            cwd.put("type", "string");
            cwd.put("description", "Рабочая папка; по умолчанию папка терминала приложения.");
            properties.put("cwd", cwd);
            JSONObject timeout = new JSONObject();
            timeout.put("type", "integer");
            timeout.put("description", "Таймаут в секундах, от 1 до 600; по умолчанию 120.");
            properties.put("timeout_sec", timeout);
            JSONObject description = new JSONObject();
            description.put("type", "string");
            description.put("description", "Короткое описание, зачем нужен скрипт.");
            properties.put("description", description);
            JSONObject schema = new JSONObject();
            schema.put("type", "object");
            schema.put("properties", properties);
            schema.put("required", new JSONArray().put("command"));
            registry.specs.put("terminal_exec", new ToolSpec(
                    "terminal_exec",
                    "Терминал (shell)",
                    "Выполнить shell-скрипт через Shizuku в UID 2000 (shell, не root). "
                            + "Можно передавать многострочный скрипт и цепочки: `;`, `&&`, "
                            + "`||`, пайпы, redirects, подстановки и циклы. Умеет почти всё, "
                            + "что доступно shell UID 2000: am, pm, cmd, settings, dumpsys, "
                            + "input tap/swipe/keyevent, uiautomator dump, screencap, файлы, "
                            + "пакеты, сеть, настройки. Для UI-автоматизации открывай "
                            + "приложение через `am start`, нажимай через `input tap`, "
                            + "состояние экрана снимай через device_ui_dump; объединяй "
                            + "действие и проверку в одной команде. Кириллицу и любой "
                            + "Unicode вводи через device_input_text; `input text` годится "
                            + "только для латиницы и цифр. Скриншот в рабочую папку: "
                            + "`screencap -p \"$PWD/shot.png\"`, затем device_file_read с "
                            + "file:// URI (без device_file_search). Ограничения: нет root, "
                            + "su/sudo запрещены, нет интерактивного TTY, часть системных "
                            + "API недоступна, вывод ограничен. Возвращает exit code, "
                            + "stdout, stderr и cwd.",
                    schema,
                    "terminal.exec",
                    PermissionManager.RISK_DESTRUCTIVE,
                    "terminal",
                    true,
                    false,
                    150_000L,
                    40_000));

            JSONObject uiSchema = new JSONObject();
            uiSchema.put("type", "object");
            uiSchema.put("properties", new JSONObject());
            registry.specs.put("device_ui_dump", new ToolSpec(
                    "device_ui_dump",
                    "UI-элементы экрана",
                    "Снять компактный снимок текущего экрана через uiautomator: "
                            + "видимые тексты, content-desc, поля ввода, bounds и готовую "
                            + "точку tap=X,Y. Используй для навигации и проверки UI вместо "
                            + "скриншотов и ручного разбора XML. Нажимай через terminal_exec "
                            + "`input tap X Y` по tap=X,Y (для clickable точка выбрана вне "
                            + "перекрывающих полей ввода); прокручивай через `input swipe`. "
                            + "Если приложение не отдаёт текст элементов (например, список "
                            + "чатов Telegram), сними ОДИН скриншот в рабочую папку "
                            + "(`screencap -p \"$PWD/shot.png\"`) и прочитай его через "
                            + "device_file_read с file:// URI; не делай повторные скриншоты "
                            + "одного и того же экрана. Строки таких списков приходят в "
                            + "UI-дамп как item#1…item#N сверху вниз: сопоставь строку со "
                            + "скриншотом и нажимай по tap нужного item#N, не угадывая "
                            + "координаты по картинке.",
                    uiSchema,
                    "terminal.exec",
                    PermissionManager.RISK_CONFIRM,
                    "terminal",
                    true,
                    true,
                    20_000L,
                    14_000));

            JSONObject textProperties = new JSONObject();
            JSONObject text = new JSONObject();
            text.put("type", "string");
            text.put("description", "Текст для ввода в активное поле; поддерживает кириллицу и Unicode.");
            textProperties.put("text", text);
            JSONObject textSchema = new JSONObject();
            textSchema.put("type", "object");
            textSchema.put("properties", textProperties);
            textSchema.put("required", new JSONArray().put("text"));
            registry.specs.put("device_input_text", new ToolSpec(
                    "device_input_text",
                    "Ввод текста",
                    "Ввести произвольный текст (включая кириллицу и эмодзи) в текущее "
                            + "сфокусированное поле ввода. Сначала нажми на поле через "
                            + "terminal_exec `input tap X Y`; затем вызови этот инструмент. "
                            + "Встроенная клавиатура приложения включается на время ввода, "
                            + "после чего возвращается прежняя. Сообщение не отправляет — "
                            + "нажми кнопку отправки отдельно.",
                    textSchema,
                    "terminal.exec",
                    PermissionManager.RISK_CONFIRM,
                    "terminal",
                    true,
                    false,
                    20_000L,
                    2_000));
        } catch (Exception ignored) {
            // optional tool
        }
    }

    public ToolSpec find(String name) {
        return name == null ? null : specs.get(name);
    }

    public List<ToolSpec> specs() {
        return new ArrayList<>(specs.values());
    }

    public JSONArray jsonTools() {
        return jsonTools(null, specs());
    }

    public JSONArray jsonTools(java.util.Set<String> allowed) {
        return jsonTools(allowed, specs());
    }

    public JSONArray jsonTools(java.util.Set<String> allowed,
                               List<ToolSpec> source) {
        JSONArray array = new JSONArray();
        if (source == null) return array;
        for (ToolSpec spec : source) {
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
        if ("terminal_exec".equals(name)) return 150_000L;
        if (name.startsWith("device_file_")) return 60_000L;
        if (name.startsWith("mcp_")) return 120_000L;
        return 120_000L;
    }
}
