package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Durable ordered rules for resource-aware permissions. SQLite is the source of truth. */
public final class PermissionRuleStore {
    private static final String PREFS = "opencode_voice_permissions";
    private static final String KEY_RULES = "rules";
    private static final String MIGRATED = "permission_rules";

    private PermissionRuleStore() {
    }

    public static synchronized List<PermissionRule> list(Context context) {
        AppDatabase database = AppDatabase.get(context);
        if (!database.isMigrated(MIGRATED)) {
            List<PermissionRule> imported = loadPrefs(context);
            database.replaceRules(imported);
            database.markMigrated(MIGRATED);
            return imported;
        }
        return database.loadRules();
    }

    public static synchronized void add(Context context, String action, String resource,
                                        String effect) {
        List<PermissionRule> rules = list(context);
        PermissionRule rule = new PermissionRule(action, resource, effect);
        for (int i = 0; i < rules.size(); i++) {
            PermissionRule existing = rules.get(i);
            if (existing.action.equals(rule.action) && existing.resource.equals(rule.resource)) {
                rules.set(i, rule);
                save(context, rules);
                return;
            }
        }
        rules.add(rule);
        save(context, rules);
    }

    public static synchronized void remove(Context context, int index) {
        List<PermissionRule> rules = list(context);
        if (index < 0 || index >= rules.size()) return;
        rules.remove(index);
        save(context, rules);
    }

    public static synchronized void clear(Context context) {
        AppDatabase.get(context).clearRules();
        AppDatabase.get(context).markMigrated(MIGRATED);
        prefs(context).edit().remove(KEY_RULES).apply();
    }

    /**
     * Returns the last matching effect, or null when no rule matches.
     */
    public static String evaluate(Context context, String action, String resource) {
        String result = null;
        for (PermissionRule rule : list(context)) {
            if (rule.matches(action, resource)) result = rule.effect;
        }
        return result;
    }

    public static int count(Context context) {
        return list(context).size();
    }

    private static void save(Context context, List<PermissionRule> rules) {
        AppDatabase.get(context).replaceRules(rules);
        JSONArray array = new JSONArray();
        for (PermissionRule rule : rules) {
            try {
                JSONObject object = new JSONObject();
                object.put("action", rule.action);
                object.put("resource", rule.resource);
                object.put("effect", rule.effect);
                array.put(object);
            } catch (Exception ignored) {
                // skip malformed rule
            }
        }
        prefs(context).edit().putString(KEY_RULES, array.toString()).apply();
    }

    private static List<PermissionRule> loadPrefs(Context context) {
        ArrayList<PermissionRule> result = new ArrayList<>();
        String raw = prefs(context).getString(KEY_RULES, "");
        if (raw == null || raw.isEmpty()) return result;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                result.add(new PermissionRule(
                        object.optString("action", "*"),
                        object.optString("resource", "*"),
                        object.optString("effect", PermissionManager.POLICY_ASK)));
            }
        } catch (Exception ignored) {
            // corrupted rules are treated as empty
        }
        return result;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
