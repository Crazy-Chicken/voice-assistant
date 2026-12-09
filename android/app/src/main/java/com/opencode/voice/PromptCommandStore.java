package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** User-defined prompt commands, triggered in chat with /name or from the menu. */
public class PromptCommandStore {
    public static class Command {
        public String id = "";
        public String name = "";
        public String description = "";
        public String prompt = "";
    }

    private static final String PREFS = "opencode_voice_commands";
    private static final String KEY = "commands";
    private final SharedPreferences prefs;
    private final ArrayList<Command> commands = new ArrayList<>();

    public PromptCommandStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public synchronized void reload() {
        commands.clear();
        load();
    }

    public static String validateName(String value) {
        String name = value == null ? "" : value.trim();
        while (name.startsWith("/")) name = name.substring(1).trim();
        if (name.isEmpty()) return "Введите имя команды";
        if (name.length() > 32) return "Имя команды длиннее 32 символов";
        if (name.contains(" ") || name.contains("\t") || name.contains("\n")) {
            return "Имя команды не должно содержать пробелы";
        }
        if (!name.matches("[\\p{L}\\p{N}_-]+")) {
            return "В имени команды можно использовать только буквы, цифры, _ и -";
        }
        return "";
    }

    public synchronized List<Command> list() {
        return new ArrayList<>(commands);
    }

    public synchronized Command find(String name) {
        if (name == null) return null;
        String needle = name.trim();
        if (needle.startsWith("/")) needle = needle.substring(1);
        for (Command command : commands) {
            if (command.name.equalsIgnoreCase(needle)) return command;
        }
        return null;
    }

    public synchronized void add(String name, String description, String prompt) {
        String error = validateName(name);
        if (!error.isEmpty()) return;
        Command command = new Command();
        command.id = "cmd_" + UUID.randomUUID().toString().replace("-", "");
        command.name = cleanName(name);
        command.description = cleanDescription(description);
        command.prompt = prompt == null ? "" : prompt.trim();
        if (command.prompt.isEmpty()) return;
        commands.add(command);
        save();
    }

    public synchronized void update(String id, String name, String description,
                                    String prompt) {
        String error = validateName(name);
        if (!error.isEmpty()) return;
        String newPrompt = prompt == null ? "" : prompt.trim();
        if (newPrompt.isEmpty()) return;
        for (Command command : commands) {
            if (!command.id.equals(id)) continue;
            command.name = cleanName(name);
            command.description = cleanDescription(description);
            command.prompt = newPrompt;
            save();
            return;
        }
    }

    public synchronized void delete(String id) {
        commands.removeIf(command -> command.id.equals(id));
        save();
    }

    private static String cleanName(String value) {
        String name = value == null ? "" : value.trim();
        while (name.startsWith("/")) name = name.substring(1).trim();
        return name;
    }

    private static String cleanDescription(String value) {
        String description = value == null ? "" : value.trim().replaceAll("\\s+", " ");
        return description.length() > 240 ? description.substring(0, 240) : description;
    }

    private void load() {
        String raw = prefs.getString(KEY, "");
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                Command command = new Command();
                command.id = object.optString("id", "");
                command.name = object.optString("name", "");
                command.description = object.optString("description", "");
                command.prompt = object.optString("prompt", "");
                if (!command.id.isEmpty() && !command.name.isEmpty()
                        && !command.prompt.isEmpty()
                        && validateName(command.name).isEmpty()) {
                    commands.add(command);
                }
            }
        } catch (Exception ignored) {
            // corrupted commands are ignored
        }
    }

    private void save() {
        JSONArray array = new JSONArray();
        for (Command command : commands) {
            try {
                JSONObject object = new JSONObject();
                object.put("id", command.id);
                object.put("name", command.name);
                object.put("description", command.description);
                object.put("prompt", command.prompt);
                array.put(object);
            } catch (Exception ignored) {
                // skip malformed command
            }
        }
        prefs.edit().putString(KEY, array.toString()).apply();
    }
}
