package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Durable state for an agent task: goal, plan, timeline and status. */
public class AgentRunStore {
    public static final String MODE_CHAT = "chat";
    public static final String MODE_PLAN = "plan";
    public static final String MODE_AGENT = "agent";

    public static final String STATUS_PLANNING = "planning";
    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_WAITING = "waiting_approval";
    public static final String STATUS_DONE = "done";
    public static final String STATUS_FAILED = "failed";
    public static final String STATUS_CANCELLED = "cancelled";
    public static final String STATUS_INTERRUPTED = "interrupted";

    public static class Event {
        public String type = "info";
        public String text = "";
        public long at = System.currentTimeMillis();
    }

    public static class Artifact {
        public String name = "";
        public String uri = "";
        public String action = "";
        public long at = System.currentTimeMillis();
    }

    public static class ToolCall {
        public String name = "";
        public String status = "";
        public String resultPreview = "";
        public long startedAt = 0;
        public long finishedAt = 0;
    }

    public static class Run {
        public String id = "";
        public String sessionId = "";
        public String parentRunId = "";
        public String agentId = "";
        public String goal = "";
        public String mode = "agent";
        public String status = STATUS_RUNNING;
        public String lastText = "";
        public String error = "";
        public long createdAt = System.currentTimeMillis();
        public long updatedAt = createdAt;
        public int steps = 0;
        public int promptTokens = 0;
        public int completionTokens = 0;
        public int totalTokens = 0;
        public double costUsd = 0;
        public boolean resumable = false;
        public final List<String> plan = new ArrayList<>();
        public final List<Event> events = new ArrayList<>();
        public final List<Artifact> artifacts = new ArrayList<>();

        public boolean isActive() {
            return STATUS_PLANNING.equals(status) || STATUS_RUNNING.equals(status)
                    || STATUS_WAITING.equals(status);
        }

        public boolean isSubagent() {
            return parentRunId != null && !parentRunId.isEmpty();
        }
    }

    private static final String PREFS = "opencode_voice_agent";
    private static final String KEY = "runs";
    private final SharedPreferences prefs;
    private final Context context;
    private final AppDatabase database;
    private final ArrayList<Run> runs = new ArrayList<>();

    public AgentRunStore(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        database = AppDatabase.get(this.context);
        load();
    }

    public synchronized void reload() {
        runs.clear();
        load();
    }

    public synchronized Run start(String sessionId, String goal, String mode) {
        return start(sessionId, goal, mode, "");
    }

    public synchronized Run start(String sessionId, String goal, String mode,
                                  String profileId) {
        for (Run existing : runs) {
            if (existing.isActive() && sessionId.equals(existing.sessionId)) {
                existing.status = STATUS_INTERRUPTED;
                existing.resumable = AgentRunPersistence.has(context, existing.id);
                existing.updatedAt = System.currentTimeMillis();
                addEvent(existing, "status", "Прервано новым запуском");
            }
        }
        Run run = new Run();
        run.id = "run_" + UUID.randomUUID().toString().replace("-", "");
        run.sessionId = sessionId == null ? "" : sessionId;
        run.agentId = profileId == null || profileId.isEmpty()
                ? AgentProfileStore.profileIdForMode(mode) : profileId;
        run.goal = goal == null ? "" : goal.trim();
        run.mode = mode == null || mode.isEmpty() ? "agent" : mode;
        run.status = STATUS_PLANNING;
        run.resumable = false;
        runs.add(run);
        save();
        return run;
    }

    public synchronized Run startChild(String sessionId, String parentRunId,
                                       String goal, String mode) {
        Run run = new Run();
        run.id = "run_" + UUID.randomUUID().toString().replace("-", "");
        run.sessionId = sessionId == null ? "" : sessionId;
        run.parentRunId = parentRunId == null ? "" : parentRunId;
        run.agentId = mode == null || mode.isEmpty() ? AgentProfileStore.EXPLORE : mode;
        run.goal = goal == null ? "" : goal.trim();
        run.mode = mode == null || mode.isEmpty() ? "explore" : mode;
        run.status = STATUS_RUNNING;
        run.resumable = false;
        runs.add(run);
        save();
        return run;
    }

    public synchronized Run get(String id) {
        for (Run run : runs) {
            if (run.id.equals(id)) return run;
        }
        return null;
    }

    public synchronized List<Run> list() {
        return new ArrayList<>(runs);
    }

    public synchronized Run latestForSession(String sessionId) {
        Run latest = null;
        for (Run run : runs) {
            if (!run.sessionId.equals(sessionId)) continue;
            if (run.isSubagent()) continue;
            if (latest == null || run.updatedAt > latest.updatedAt) latest = run;
        }
        return latest;
    }

    public synchronized List<Run> childrenOf(String parentRunId) {
        ArrayList<Run> result = new ArrayList<>();
        for (Run run : runs) {
            if (parentRunId != null && parentRunId.equals(run.parentRunId)) {
                result.add(run);
            }
        }
        return result;
    }

    public synchronized void update(Run run) {
        if (run == null) return;
        run.updatedAt = System.currentTimeMillis();
        for (int i = 0; i < runs.size(); i++) {
            if (runs.get(i).id.equals(run.id)) {
                runs.set(i, run);
                save();
                return;
            }
        }
        runs.add(run);
        save();
    }

    public synchronized void addEvent(Run run, String type, String text) {
        if (run == null) return;
        Event event = new Event();
        event.type = type == null ? "info" : type;
        event.text = text == null ? "" : text;
        event.at = System.currentTimeMillis();
        run.events.add(event);
        while (run.events.size() > 200) run.events.remove(0);
        run.updatedAt = event.at;
        AgentAuditLog.record(context, run.id, event.type, event.text);
        database.appendRunEvent(run.id, event.type, event.text, event.at);
        update(run);
    }

    public synchronized List<ToolCall> toolCalls(String runId) {
        return database.loadToolCalls(runId, 20);
    }

    public synchronized long beginToolCall(Run run, String name,
                                           org.json.JSONObject args, long startedAt) {
        if (run == null) return 0;
        return database.beginToolCall(run.id, name,
                args == null ? "" : args.toString(), startedAt);
    }

    public synchronized void finishToolCall(long id, String result, String status,
                                            long finishedAt) {
        database.finishToolCall(id, result, status, finishedAt);
    }

    public synchronized void addArtifact(Run run, String name, String uri, String action) {
        if (run == null || uri == null || uri.isEmpty()) return;
        for (Artifact artifact : run.artifacts) {
            if (uri.equals(artifact.uri) && action != null
                    && action.equals(artifact.action)) {
                return;
            }
        }
        Artifact artifact = new Artifact();
        artifact.name = name == null || name.isEmpty() ? "file" : name;
        artifact.uri = uri;
        artifact.action = action == null ? "" : action;
        artifact.at = System.currentTimeMillis();
        run.artifacts.add(artifact);
        while (run.artifacts.size() > 30) run.artifacts.remove(0);
        run.updatedAt = artifact.at;
        database.appendArtifact(run.id, artifact.name, artifact.uri,
                artifact.action, artifact.at);
        update(run);
    }

    /** Runs cannot survive process death; mark leftovers interrupted. */
    public synchronized void markInterrupted() {
        database.markStaleToolCalls();
        database.markStalePermissionRequests();
        database.markStaleQuestionRequests();
        boolean changed = false;
        for (Run run : runs) {
            if (run.isActive()) {
                run.status = STATUS_INTERRUPTED;
                run.resumable = AgentRunPersistence.has(context, run.id);
                run.updatedAt = System.currentTimeMillis();
                addEvent(run, "status", "Задача прервана перезапуском приложения");
                changed = true;
            }
        }
        if (changed) save();
    }

    public synchronized void reset(Run run) {
        if (run == null) return;
        run.plan.clear();
        run.events.clear();
        run.artifacts.clear();
        run.lastText = "";
        run.error = "";
        run.resumable = false;
        run.steps = 0;
        run.promptTokens = 0;
        run.completionTokens = 0;
        run.totalTokens = 0;
        run.costUsd = 0;
        database.clearRunData(run.id);
        update(run);
    }

    private void load() {
        if (database.isMigrated("runs")) {
            runs.addAll(database.loadRuns());
            return;
        }
        loadPrefs();
        try {
            database.saveRuns(runs);
        } catch (Exception ignored) {
            // prefs remain the fallback until SQLite is available
        }
        database.markMigrated("runs");
    }

    private void loadPrefs() {
        String raw = prefs.getString(KEY, "");
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                Run run = new Run();
                run.id = object.optString("id", "");
                run.sessionId = object.optString("sessionId", "");
                run.parentRunId = object.optString("parentRunId", "");
                run.agentId = object.optString("agentId",
                        AgentProfileStore.profileIdForMode(object.optString("mode", "agent")));
                run.goal = object.optString("goal", "");
                run.mode = object.optString("mode", "agent");
                run.status = object.optString("status", STATUS_RUNNING);
                run.lastText = object.optString("lastText", "");
                run.error = object.optString("error", "");
                run.createdAt = object.optLong("createdAt", run.createdAt);
                run.updatedAt = object.optLong("updatedAt", run.updatedAt);
                run.steps = object.optInt("steps", 0);
                run.promptTokens = object.optInt("promptTokens", 0);
                run.completionTokens = object.optInt("completionTokens", 0);
                run.totalTokens = object.optInt("totalTokens", 0);
                run.costUsd = object.optDouble("costUsd", 0);
                run.resumable = object.optBoolean("resumable", false);
                JSONArray plan = object.optJSONArray("plan");
                if (plan != null) {
                    for (int j = 0; j < plan.length(); j++) {
                        String item = plan.optString(j, "");
                        if (!item.isEmpty()) run.plan.add(item);
                    }
                }
                JSONArray events = object.optJSONArray("events");
                if (events != null) {
                    for (int j = 0; j < events.length(); j++) {
                        JSONObject item = events.optJSONObject(j);
                        if (item == null) continue;
                        Event event = new Event();
                        event.type = item.optString("type", "info");
                        event.text = item.optString("text", "");
                        event.at = item.optLong("at", 0);
                        run.events.add(event);
                    }
                }
                JSONArray artifacts = object.optJSONArray("artifacts");
                if (artifacts != null) {
                    for (int j = 0; j < artifacts.length(); j++) {
                        JSONObject item = artifacts.optJSONObject(j);
                        if (item == null) continue;
                        Artifact artifact = new Artifact();
                        artifact.name = item.optString("name", "file");
                        artifact.uri = item.optString("uri", "");
                        artifact.action = item.optString("action", "");
                        artifact.at = item.optLong("at", 0);
                        if (!artifact.uri.isEmpty()) run.artifacts.add(artifact);
                    }
                }
                if (!run.id.isEmpty()) runs.add(run);
            }
        } catch (Exception ignored) {
            // corrupted state is ignored
        }
    }

    private void save() {
        while (runs.size() > 50) runs.remove(0);
        try {
            database.replaceRuns(runs);
        } catch (Exception ignored) {
            // JSON backup below remains writable
        }
        JSONArray array = new JSONArray();
        for (Run run : runs) {
            try {
                JSONObject object = new JSONObject();
                object.put("id", run.id);
                object.put("sessionId", run.sessionId);
                object.put("parentRunId", run.parentRunId);
                object.put("agentId", run.agentId);
                object.put("goal", run.goal);
                object.put("mode", run.mode);
                object.put("status", run.status);
                object.put("lastText", run.lastText);
                object.put("error", run.error);
                object.put("createdAt", run.createdAt);
                object.put("updatedAt", run.updatedAt);
                object.put("steps", run.steps);
                object.put("promptTokens", run.promptTokens);
                object.put("completionTokens", run.completionTokens);
                object.put("totalTokens", run.totalTokens);
                object.put("costUsd", run.costUsd);
                object.put("resumable", run.resumable);
                JSONArray plan = new JSONArray();
                for (String item : run.plan) plan.put(item);
                object.put("plan", plan);
                JSONArray events = new JSONArray();
                for (Event event : run.events) {
                    JSONObject item = new JSONObject();
                    item.put("type", event.type);
                    item.put("text", event.text);
                    item.put("at", event.at);
                    events.put(item);
                }
                object.put("events", events);
                JSONArray artifacts = new JSONArray();
                for (Artifact artifact : run.artifacts) {
                    JSONObject item = new JSONObject();
                    item.put("name", artifact.name);
                    item.put("uri", artifact.uri);
                    item.put("action", artifact.action);
                    item.put("at", artifact.at);
                    artifacts.put(item);
                }
                object.put("artifacts", artifacts);
                array.put(object);
            } catch (Exception ignored) {
                // skip malformed run
            }
        }
        prefs.edit().putString(KEY, array.toString()).apply();
    }
}
