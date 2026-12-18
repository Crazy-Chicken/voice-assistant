package com.opencode.voice;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Local durable store for sessions, messages, runs, events, artifacts and
 * checkpoints. The old SharedPreferences JSON remains as a one-time import and
 * compatibility backup; SQLite is the source of truth after migration.
 */
public final class AppDatabase extends SQLiteOpenHelper {
    private static final String DB = "opencode_voice.db";
    private static final int VERSION = 8;
    private static final java.util.Map<String, AppDatabase> INSTANCES =
            new java.util.concurrent.ConcurrentHashMap<>();

    private AppDatabase(Context context, String name) {
        super(context.getApplicationContext(), name, null, VERSION);
    }

    public static AppDatabase get(Context context) {
        return get(context, DB);
    }

    static AppDatabase get(Context context, String name) {
        String key = name == null || name.isEmpty() ? DB : name;
        AppDatabase existing = INSTANCES.get(key);
        if (existing != null) return existing;
        synchronized (AppDatabase.class) {
            existing = INSTANCES.get(key);
            if (existing == null) {
                existing = new AppDatabase(context, key);
                INSTANCES.put(key, existing);
            }
            return existing;
        }
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)");
        db.execSQL("CREATE TABLE sessions ("
                + "id TEXT PRIMARY KEY, position INTEGER NOT NULL,"
                + "title TEXT, preview TEXT, message_count INTEGER,"
                + "created_at INTEGER, updated_at INTEGER, loaded INTEGER,"
                + "summary TEXT, summary_up_to INTEGER,"
                + "hidden INTEGER NOT NULL DEFAULT 0, parent_session_id TEXT)");
        db.execSQL("CREATE TABLE messages ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL,"
                + "position INTEGER NOT NULL, role TEXT, content TEXT, created_at INTEGER,"
                + "attachment_uri TEXT, attachment_name TEXT, attachment_mime TEXT,"
                + "attachments_json TEXT, agent_run_id TEXT)");
        db.execSQL("CREATE INDEX idx_messages_session ON messages(session_id, position)");
        db.execSQL("CREATE TABLE runs ("
                + "id TEXT PRIMARY KEY, session_id TEXT, parent_run_id TEXT, agent_id TEXT,"
                + "goal TEXT, mode TEXT, status TEXT, last_text TEXT, error TEXT,"
                + "created_at INTEGER, updated_at INTEGER, steps INTEGER,"
                + "prompt_tokens INTEGER, completion_tokens INTEGER, total_tokens INTEGER,"
                + "cost_usd REAL, resumable INTEGER, plan_json TEXT)");
        db.execSQL("CREATE INDEX idx_runs_session ON runs(session_id, created_at)");
        db.execSQL("CREATE TABLE run_events ("
                + "seq INTEGER PRIMARY KEY AUTOINCREMENT, run_id TEXT NOT NULL,"
                + "type TEXT, text TEXT, at INTEGER)");
        db.execSQL("CREATE INDEX idx_run_events_run ON run_events(run_id, seq)");
        db.execSQL("CREATE TABLE artifacts ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, run_id TEXT NOT NULL,"
                + "name TEXT, uri TEXT, action TEXT, at INTEGER)");
        db.execSQL("CREATE INDEX idx_artifacts_run ON artifacts(run_id, id)");
        db.execSQL("CREATE TABLE checkpoints ("
                + "run_id TEXT PRIMARY KEY, payload TEXT NOT NULL, updated_at INTEGER)");
        createPermissionTables(db);
        createToolCallTable(db);
        createTerminalTable(db);
    }

    private static void createPermissionTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS grants ("
                + "tool TEXT PRIMARY KEY, granted INTEGER NOT NULL, at INTEGER)");
        db.execSQL("CREATE TABLE IF NOT EXISTS permission_rules ("
                + "position INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "action TEXT NOT NULL, resource TEXT NOT NULL, effect TEXT NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS permission_requests ("
                + "id TEXT PRIMARY KEY, run_id TEXT, session_id TEXT,"
                + "tool TEXT, action TEXT, resource TEXT, risk TEXT,"
                + "title TEXT, details TEXT, status TEXT,"
                + "created_at INTEGER, resolved_at INTEGER)");
        db.execSQL("CREATE TABLE IF NOT EXISTS question_requests ("
                + "id TEXT PRIMARY KEY, run_id TEXT, session_id TEXT,"
                + "question TEXT, options TEXT, answer TEXT, status TEXT,"
                + "created_at INTEGER, resolved_at INTEGER)");
    }

    private static void createToolCallTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tool_calls ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "run_id TEXT NOT NULL, name TEXT NOT NULL, args TEXT,"
                + "result_preview TEXT, status TEXT,"
                + "started_at INTEGER, finished_at INTEGER)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tool_calls_run"
                + " ON tool_calls(run_id, id)");
    }

    private static void createTerminalTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS terminal_runs ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "command TEXT NOT NULL, cwd TEXT, backend TEXT, status TEXT,"
                + "exit_code INTEGER, started_at INTEGER, finished_at INTEGER,"
                + "output_preview TEXT)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_terminal_runs_started"
                + " ON terminal_runs(started_at)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Migrations are additive: never drop user history.
        if (oldVersion < 2) createPermissionTables(db);
        if (oldVersion < 3) createToolCallTable(db);
        if (oldVersion < 4) {
            try {
                db.execSQL("ALTER TABLE sessions ADD COLUMN"
                        + " hidden INTEGER NOT NULL DEFAULT 0");
            } catch (Exception ignored) {
                // column already exists
            }
            try {
                db.execSQL("ALTER TABLE sessions ADD COLUMN parent_session_id TEXT");
            } catch (Exception ignored) {
                // column already exists
            }
        }
        if (oldVersion < 5) createPermissionTables(db);
        if (oldVersion < 6) createPermissionTables(db);
        if (oldVersion < 7) createTerminalTable(db);
        if (oldVersion < 8) {
            try {
                db.execSQL("ALTER TABLE messages ADD COLUMN attachments_json TEXT");
            } catch (Exception ignored) {
                // column already exists
            }
        }
    }

    public boolean isMigrated(String key) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT value FROM meta WHERE key=?", new String[]{key})) {
            return cursor.moveToFirst() && "1".equals(cursor.getString(0));
        } catch (Exception ignored) {
            return false;
        }
    }

    public void markMigrated(String key) {
        ContentValues values = new ContentValues();
        values.put("key", key);
        values.put("value", "1");
        getWritableDatabase().insertWithOnConflict("meta", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void saveSessions(List<ChatStore.Session> sessions) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("messages", null, null);
            db.delete("sessions", null, null);
            for (int i = 0; i < sessions.size(); i++) {
                ChatStore.Session session = sessions.get(i);
                ContentValues values = new ContentValues();
                values.put("id", session.id);
                values.put("position", i);
                values.put("title", session.title);
                values.put("preview", session.preview);
                values.put("message_count", session.messageCount);
                values.put("created_at", session.createdAt);
                values.put("updated_at", session.updatedAt);
                values.put("loaded", session.loaded ? 1 : 0);
                values.put("summary", session.summary);
                values.put("summary_up_to", session.summaryUpTo);
                values.put("hidden", session.hidden ? 1 : 0);
                values.put("parent_session_id", session.parentSessionId);
                db.insert("sessions", null, values);
                for (int j = 0; j < session.messages.size(); j++) {
                    ChatStore.Message message = session.messages.get(j);
                    ContentValues msg = new ContentValues();
                    msg.put("session_id", session.id);
                    msg.put("position", j);
                    msg.put("role", message.role);
                    msg.put("content", message.content);
                    msg.put("created_at", message.createdAt);
                    putMessageAttachments(msg, message);
                    msg.put("agent_run_id", message.agentRunId);
                    db.insert("messages", null, msg);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public List<ChatStore.Session> loadSessions() {
        List<ChatStore.Session> sessions = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT * FROM sessions ORDER BY position ASC", null)) {
            while (cursor.moveToNext()) {
                ChatStore.Session session = new ChatStore.Session(
                        read(cursor, "id"), read(cursor, "title"));
                session.preview = read(cursor, "preview");
                session.messageCount = readInt(cursor, "message_count");
                session.createdAt = readLong(cursor, "created_at");
                session.updatedAt = readLong(cursor, "updated_at");
                session.loaded = readInt(cursor, "loaded") != 0;
                session.summary = read(cursor, "summary");
                session.summaryUpTo = readInt(cursor, "summary_up_to");
                session.hidden = readInt(cursor, "hidden") != 0;
                session.parentSessionId = read(cursor, "parent_session_id");
                sessions.add(session);
            }
        } catch (Exception ignored) {
            return sessions;
        }
        for (ChatStore.Session session : sessions) {
            try (Cursor cursor = db.rawQuery(
                    "SELECT * FROM messages WHERE session_id=? ORDER BY position ASC",
                    new String[]{session.id})) {
                while (cursor.moveToNext()) {
                    session.messages.add(readMessage(cursor));
                }
            } catch (Exception ignored) {
                // keep the session metadata even if a message row is damaged
            }
        }
        return sessions;
    }

    public ChatStore.Session loadSession(String id) {
        if (id == null || id.isEmpty()) return null;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery("SELECT * FROM sessions WHERE id=?",
                new String[]{id})) {
            if (!cursor.moveToFirst()) return null;
            ChatStore.Session session = new ChatStore.Session(
                    read(cursor, "id"), read(cursor, "title"));
            session.preview = read(cursor, "preview");
            session.messageCount = readInt(cursor, "message_count");
            session.createdAt = readLong(cursor, "created_at");
            session.updatedAt = readLong(cursor, "updated_at");
            session.loaded = readInt(cursor, "loaded") != 0;
            session.summary = read(cursor, "summary");
            session.summaryUpTo = readInt(cursor, "summary_up_to");
            session.hidden = readInt(cursor, "hidden") != 0;
            session.parentSessionId = read(cursor, "parent_session_id");
            loadMessages(db, session);
            return session;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void loadMessages(SQLiteDatabase db, ChatStore.Session session) {
        try (Cursor cursor = db.rawQuery(
                "SELECT * FROM messages WHERE session_id=? ORDER BY position ASC",
                new String[]{session.id})) {
            while (cursor.moveToNext()) {
                session.messages.add(readMessage(cursor));
            }
        } catch (Exception ignored) {
            // keep the session metadata
        }
    }

    public void insertSession(ChatStore.Session session) {
        if (session == null || session.id == null || session.id.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = sessionInsertValues(session);
        values.put("position", nextSessionPosition(db));
        db.insertWithOnConflict("sessions", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Updates mutable session data without touching message_count or preview. */
    public void updateSessionMeta(ChatStore.Session session) {
        if (session == null || session.id == null || session.id.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("title", session.title);
        values.put("summary", session.summary == null ? "" : session.summary);
        values.put("summary_up_to", session.summaryUpTo);
        values.put("loaded", session.loaded ? 1 : 0);
        values.put("updated_at", session.updatedAt);
        values.put("hidden", session.hidden ? 1 : 0);
        values.put("parent_session_id",
                session.parentSessionId == null ? "" : session.parentSessionId);
        int rows = getWritableDatabase().update("sessions", values, "id=?",
                new String[]{session.id});
        if (rows == 0) insertSession(session);
    }

    public int appendMessage(String sessionId, ChatStore.Message message) {
        return insertMessageAt(sessionId, message, -1);
    }

    /** Inserts one message and returns the new message count for the session. */
    public int insertMessageAt(String sessionId, ChatStore.Message message, int index) {
        if (sessionId == null || sessionId.isEmpty() || message == null) return 0;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            int position;
            if (index < 0) {
                position = rawInt(db, "SELECT COALESCE(MAX(position), -1) + 1"
                        + " FROM messages WHERE session_id=?", sessionId);
            } else {
                position = Math.max(0, index);
                db.execSQL("UPDATE messages SET position=position+1"
                        + " WHERE session_id=? AND position>=?", new Object[]{sessionId, position});
            }
            ContentValues values = new ContentValues();
            values.put("session_id", sessionId);
            values.put("position", position);
            values.put("role", message.role);
            values.put("content", message.content);
            values.put("created_at", message.createdAt);
            putMessageAttachments(values, message);
            values.put("agent_run_id", message.agentRunId);
            db.insert("messages", null, values);
            int count = rawInt(db, "SELECT COUNT(*) FROM messages WHERE session_id=?",
                    sessionId);
            String preview = rawString(db, "SELECT content FROM messages"
                    + " WHERE session_id=? ORDER BY position DESC LIMIT 1", sessionId);
            db.execSQL("UPDATE sessions SET message_count=?, preview=?,"
                            + " updated_at=MAX(updated_at, ?) WHERE id=?",
                    new Object[]{count, clip(preview, 160),
                            Math.max(message.createdAt, System.currentTimeMillis()), sessionId});
            db.setTransactionSuccessful();
            return count;
        } catch (Exception ignored) {
            return 0;
        } finally {
            db.endTransaction();
        }
    }

    public void deleteChildSessions(String parentSessionId) {
        if (parentSessionId == null || parentSessionId.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("DELETE FROM messages WHERE session_id IN"
                            + " (SELECT id FROM sessions WHERE hidden=1 AND parent_session_id=?)",
                    new Object[]{parentSessionId});
            db.delete("sessions", "hidden=1 AND parent_session_id=?",
                    new String[]{parentSessionId});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Keeps hidden subagent transcripts bounded without touching user dialogs. */
    public void pruneHiddenSessions(int keep) {
        int limit = Math.max(10, keep);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            String stale = "hidden=1 AND id NOT IN (SELECT id FROM sessions"
                    + " WHERE hidden=1 ORDER BY updated_at DESC LIMIT " + limit + ")";
            db.execSQL("DELETE FROM messages WHERE session_id IN"
                    + " (SELECT id FROM sessions WHERE " + stale + ")");
            db.delete("sessions", stale, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void deleteSession(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("messages", "session_id=?", new String[]{sessionId});
            db.delete("sessions", "id=?", new String[]{sessionId});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static ContentValues sessionInsertValues(ChatStore.Session session) {
        ContentValues values = new ContentValues();
        values.put("id", session.id);
        values.put("title", session.title);
        values.put("preview", session.preview);
        values.put("message_count", session.messageCount);
        values.put("created_at", session.createdAt);
        values.put("updated_at", session.updatedAt);
        values.put("loaded", session.loaded ? 1 : 0);
        values.put("summary", session.summary == null ? "" : session.summary);
        values.put("summary_up_to", session.summaryUpTo);
        values.put("hidden", session.hidden ? 1 : 0);
        values.put("parent_session_id",
                session.parentSessionId == null ? "" : session.parentSessionId);
        return values;
    }

    private static int nextSessionPosition(SQLiteDatabase db) {
        return rawInt(db, "SELECT COALESCE(MAX(position), -1) + 1 FROM sessions", null);
    }

    private static int rawInt(SQLiteDatabase db, String sql, String arg) {
        try (Cursor cursor = arg == null ? db.rawQuery(sql, null)
                : db.rawQuery(sql, new String[]{arg})) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static String rawString(SQLiteDatabase db, String sql, String arg) {
        try (Cursor cursor = db.rawQuery(sql, new String[]{arg})) {
            return cursor.moveToFirst() && !cursor.isNull(0) ? cursor.getString(0) : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    public void saveRuns(List<AgentRunStore.Run> runs) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("run_events", null, null);
            db.delete("artifacts", null, null);
            db.delete("runs", null, null);
            for (AgentRunStore.Run run : runs) {
                ContentValues values = new ContentValues();
                values.put("id", run.id);
                values.put("session_id", run.sessionId);
                values.put("parent_run_id", run.parentRunId);
                values.put("agent_id", run.agentId);
                values.put("goal", run.goal);
                values.put("mode", run.mode);
                values.put("status", run.status);
                values.put("last_text", run.lastText);
                values.put("error", run.error);
                values.put("created_at", run.createdAt);
                values.put("updated_at", run.updatedAt);
                values.put("steps", run.steps);
                values.put("prompt_tokens", run.promptTokens);
                values.put("completion_tokens", run.completionTokens);
                values.put("total_tokens", run.totalTokens);
                values.put("cost_usd", run.costUsd);
                values.put("resumable", run.resumable ? 1 : 0);
                JSONArray plan = new JSONArray();
                for (String item : run.plan) plan.put(item);
                values.put("plan_json", plan.toString());
                db.insert("runs", null, values);
                for (AgentRunStore.Event event : run.events) {
                    ContentValues ev = new ContentValues();
                    ev.put("run_id", run.id);
                    ev.put("type", event.type);
                    ev.put("text", event.text);
                    ev.put("at", event.at);
                    db.insert("run_events", null, ev);
                }
                for (AgentRunStore.Artifact artifact : run.artifacts) {
                    ContentValues art = new ContentValues();
                    art.put("run_id", run.id);
                    art.put("name", artifact.name);
                    art.put("uri", artifact.uri);
                    art.put("action", artifact.action);
                    art.put("at", artifact.at);
                    db.insert("artifacts", null, art);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Runtime projection: upsert run rows, drop runs removed by the 50-run cap. */
    public void replaceRuns(List<AgentRunStore.Run> runs) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Set<String> ids = new HashSet<>();
            for (AgentRunStore.Run run : runs) ids.add(run.id);
            String placeholders = placeholders(ids.size());
            String[] args = ids.toArray(new String[0]);
            if (ids.isEmpty()) {
                db.delete("runs", null, null);
                db.delete("run_events", null, null);
                db.delete("artifacts", null, null);
            } else {
                db.delete("runs", "id NOT IN (" + placeholders + ")", args);
                db.delete("run_events", "run_id NOT IN (" + placeholders + ")", args);
                db.delete("artifacts", "run_id NOT IN (" + placeholders + ")", args);
            }
            for (AgentRunStore.Run run : runs) {
                db.insertWithOnConflict("runs", null, runValues(run),
                        SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void appendRunEvent(String runId, String type, String text, long at) {
        if (runId == null || runId.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("run_id", runId);
        values.put("type", type == null ? "info" : type);
        values.put("text", text == null ? "" : text);
        values.put("at", at <= 0 ? System.currentTimeMillis() : at);
        try {
            getWritableDatabase().insert("run_events", null, values);
        } catch (Exception ignored) {
            // event logging is best effort
        }
    }

    public void appendArtifact(String runId, String name, String uri, String action, long at) {
        if (runId == null || runId.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("run_id", runId);
        values.put("name", name == null ? "" : name);
        values.put("uri", uri == null ? "" : uri);
        values.put("action", action == null ? "" : action);
        values.put("at", at <= 0 ? System.currentTimeMillis() : at);
        try {
            getWritableDatabase().insert("artifacts", null, values);
        } catch (Exception ignored) {
            // artifact logging is best effort
        }
    }

    public void clearRunData(String runId) {
        if (runId == null || runId.isEmpty()) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.delete("run_events", "run_id=?", new String[]{runId});
            db.delete("artifacts", "run_id=?", new String[]{runId});
            db.delete("checkpoints", "run_id=?", new String[]{runId});
        } catch (Exception ignored) {
            // best effort
        }
    }

    private static String placeholders(int count) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) out.append(',');
            out.append('?');
        }
        return out.toString();
    }

    private static ContentValues runValues(AgentRunStore.Run run) {
        ContentValues values = new ContentValues();
        values.put("id", run.id);
        values.put("session_id", run.sessionId);
        values.put("parent_run_id", run.parentRunId);
        values.put("agent_id", run.agentId);
        values.put("goal", run.goal);
        values.put("mode", run.mode);
        values.put("status", run.status);
        values.put("last_text", run.lastText);
        values.put("error", run.error);
        values.put("created_at", run.createdAt);
        values.put("updated_at", run.updatedAt);
        values.put("steps", run.steps);
        values.put("prompt_tokens", run.promptTokens);
        values.put("completion_tokens", run.completionTokens);
        values.put("total_tokens", run.totalTokens);
        values.put("cost_usd", run.costUsd);
        values.put("resumable", run.resumable ? 1 : 0);
        JSONArray plan = new JSONArray();
        for (String item : run.plan) plan.put(item);
        values.put("plan_json", plan.toString());
        return values;
    }

    public List<AgentRunStore.Run> loadRuns() {
        List<AgentRunStore.Run> runs = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT * FROM runs ORDER BY created_at ASC", null)) {
            while (cursor.moveToNext()) {
                AgentRunStore.Run run = new AgentRunStore.Run();
                run.id = read(cursor, "id");
                run.sessionId = read(cursor, "session_id");
                run.parentRunId = read(cursor, "parent_run_id");
                run.agentId = read(cursor, "agent_id");
                run.goal = read(cursor, "goal");
                run.mode = read(cursor, "mode");
                run.status = read(cursor, "status");
                run.lastText = read(cursor, "last_text");
                run.error = read(cursor, "error");
                run.createdAt = readLong(cursor, "created_at");
                run.updatedAt = readLong(cursor, "updated_at");
                run.steps = readInt(cursor, "steps");
                run.promptTokens = readInt(cursor, "prompt_tokens");
                run.completionTokens = readInt(cursor, "completion_tokens");
                run.totalTokens = readInt(cursor, "total_tokens");
                run.costUsd = readDouble(cursor, "cost_usd");
                run.resumable = readInt(cursor, "resumable") != 0;
                try {
                    JSONArray plan = new JSONArray(read(cursor, "plan_json"));
                    for (int i = 0; i < plan.length(); i++) {
                        String item = plan.optString(i, "");
                        if (!item.isEmpty()) run.plan.add(item);
                    }
                } catch (Exception ignored) {
                    // empty plan
                }
                runs.add(run);
            }
        } catch (Exception ignored) {
            return runs;
        }
        for (AgentRunStore.Run run : runs) {
            try (Cursor cursor = db.rawQuery(
                    "SELECT * FROM run_events WHERE run_id=? ORDER BY seq ASC",
                    new String[]{run.id})) {
                while (cursor.moveToNext()) {
                    AgentRunStore.Event event = new AgentRunStore.Event();
                    event.type = read(cursor, "type");
                    event.text = read(cursor, "text");
                    event.at = readLong(cursor, "at");
                    run.events.add(event);
                }
            } catch (Exception ignored) {
                // keep the run even if events are damaged
            }
            try (Cursor cursor = db.rawQuery(
                    "SELECT * FROM artifacts WHERE run_id=? ORDER BY id ASC",
                    new String[]{run.id})) {
                while (cursor.moveToNext()) {
                    AgentRunStore.Artifact artifact = new AgentRunStore.Artifact();
                    artifact.name = read(cursor, "name");
                    artifact.uri = read(cursor, "uri");
                    artifact.action = read(cursor, "action");
                    artifact.at = readLong(cursor, "at");
                    run.artifacts.add(artifact);
                }
            } catch (Exception ignored) {
                // keep the run even if artifacts are damaged
            }
        }
        return runs;
    }

    public void beginQuestionRequest(String id, String runId, String sessionId,
                                        String question, String options) {
        if (id == null || id.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("id", id);
        values.put("run_id", runId == null ? "" : runId);
        values.put("session_id", sessionId == null ? "" : sessionId);
        values.put("question", clip(question, 2_000));
        values.put("options", clip(options, 2_000));
        values.put("answer", "");
        values.put("status", "pending");
        values.put("created_at", System.currentTimeMillis());
        values.put("resolved_at", 0);
        try {
            getWritableDatabase().insertWithOnConflict("question_requests", null,
                    values, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {
            // best effort
        }
    }

    public void finishQuestionRequest(String id, String status, String answer) {
        if (id == null || id.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("status", status == null ? "unknown" : status);
        values.put("answer", answer == null ? "" : answer);
        values.put("resolved_at", System.currentTimeMillis());
        try {
            getWritableDatabase().update("question_requests", values, "id=?",
                    new String[]{id});
        } catch (Exception ignored) {
            // best effort
        }
    }

    public void markStaleQuestionRequests() {
        ContentValues values = new ContentValues();
        values.put("status", "interrupted");
        values.put("resolved_at", System.currentTimeMillis());
        try {
            getWritableDatabase().update("question_requests", values, "status=?",
                    new String[]{"pending"});
        } catch (Exception ignored) {
            // best effort
        }
    }

    public List<AgentRunStore.ToolCall> loadToolCalls(String runId, int limit) {
        List<AgentRunStore.ToolCall> calls = new ArrayList<>();
        if (runId == null || runId.isEmpty()) return calls;
        int count = Math.max(1, Math.min(100, limit));
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT name, status, result_preview, started_at, finished_at"
                        + " FROM tool_calls WHERE run_id=? ORDER BY id DESC LIMIT " + count,
                new String[]{runId})) {
            while (cursor.moveToNext()) {
                AgentRunStore.ToolCall call = new AgentRunStore.ToolCall();
                call.name = read(cursor, "name");
                call.status = read(cursor, "status");
                call.resultPreview = read(cursor, "result_preview");
                call.startedAt = readLong(cursor, "started_at");
                call.finishedAt = readLong(cursor, "finished_at");
                calls.add(call);
            }
        } catch (Exception ignored) {
            // damaged table: no tool calls
        }
        java.util.Collections.reverse(calls);
        return calls;
    }

    public void beginPermissionRequest(String id, String runId, String sessionId,
                                         String tool, String action, String resource,
                                         String risk, String title, String details) {
        if (id == null || id.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("id", id);
        values.put("run_id", runId == null ? "" : runId);
        values.put("session_id", sessionId == null ? "" : sessionId);
        values.put("tool", tool == null ? "" : tool);
        values.put("action", action == null ? "" : action);
        values.put("resource", resource == null ? "" : resource);
        values.put("risk", risk == null ? "" : risk);
        values.put("title", title == null ? "" : title);
        values.put("details", clip(details, 2_000));
        values.put("status", "pending");
        values.put("created_at", System.currentTimeMillis());
        values.put("resolved_at", 0);
        try {
            getWritableDatabase().insertWithOnConflict("permission_requests", null,
                    values, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {
            // best effort
        }
    }

    public void finishPermissionRequest(String id, String status) {
        if (id == null || id.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("status", status == null ? "unknown" : status);
        values.put("resolved_at", System.currentTimeMillis());
        try {
            getWritableDatabase().update("permission_requests", values, "id=?",
                    new String[]{id});
        } catch (Exception ignored) {
            // best effort
        }
    }

    /** Pending prompts cannot be answered by a dead process. */
    public void markStalePermissionRequests() {
        ContentValues values = new ContentValues();
        values.put("status", "interrupted");
        values.put("resolved_at", System.currentTimeMillis());
        try {
            getWritableDatabase().update("permission_requests", values, "status=?",
                    new String[]{"pending"});
        } catch (Exception ignored) {
            // best effort
        }
    }

    public int interruptedPermissionCount() {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM permission_requests WHERE status=?",
                new String[]{"interrupted"})) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    public int interruptedPromptCount() {
        int count = 0;
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT (SELECT COUNT(*) FROM permission_requests WHERE status='interrupted')"
                        + " + (SELECT COUNT(*) FROM question_requests WHERE status='interrupted')",
                null)) {
            count = cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } catch (Exception ignored) {
            // damaged tables: no banner
        }
        return count;
    }

    public void dismissInterruptedPrompts() {
        ContentValues values = new ContentValues();
        values.put("status", "dismissed");
        values.put("resolved_at", System.currentTimeMillis());
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.update("permission_requests", values, "status=?",
                    new String[]{"interrupted"});
            db.update("question_requests", values, "status=?",
                    new String[]{"interrupted"});
        } catch (Exception ignored) {
            // best effort
        }
    }

    public java.util.Map<String, Boolean> loadGrants() {
        java.util.Map<String, Boolean> grants = new java.util.LinkedHashMap<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT tool, granted FROM grants ORDER BY tool", null)) {
            while (cursor.moveToNext()) {
                if (readInt(cursor, "granted") != 0) grants.put(read(cursor, "tool"), true);
            }
        } catch (Exception ignored) {
            // empty grants on a damaged table
        }
        return grants;
    }

    public void replaceGrants(java.util.Map<String, Boolean> grants) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("grants", null, null);
            long now = System.currentTimeMillis();
            if (grants != null) {
                for (java.util.Map.Entry<String, Boolean> entry : grants.entrySet()) {
                    if (entry.getKey() == null || !Boolean.TRUE.equals(entry.getValue())) {
                        continue;
                    }
                    ContentValues values = new ContentValues();
                    values.put("tool", entry.getKey());
                    values.put("granted", 1);
                    values.put("at", now);
                    db.insertWithOnConflict("grants", null, values,
                            SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public List<PermissionRule> loadRules() {
        List<PermissionRule> rules = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT action, resource, effect FROM permission_rules"
                        + " ORDER BY position ASC", null)) {
            while (cursor.moveToNext()) {
                rules.add(new PermissionRule(read(cursor, "action"),
                        read(cursor, "resource"), read(cursor, "effect")));
            }
        } catch (Exception ignored) {
            // empty rules on a damaged table
        }
        return rules;
    }

    public void replaceRules(List<PermissionRule> rules) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("permission_rules", null, null);
            if (rules != null) {
                for (PermissionRule rule : rules) {
                    ContentValues values = new ContentValues();
                    values.put("action", rule.action);
                    values.put("resource", rule.resource);
                    values.put("effect", rule.effect);
                    db.insert("permission_rules", null, values);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void clearRules() {
        try {
            getWritableDatabase().delete("permission_rules", null, null);
        } catch (Exception ignored) {
            // best effort
        }
    }

    public long beginToolCall(String runId, String name, String args, long startedAt) {
        if (runId == null || runId.isEmpty()) return 0;
        ContentValues values = new ContentValues();
        values.put("run_id", runId);
        values.put("name", name == null ? "" : name);
        values.put("args", clip(args, 4_000));
        values.put("result_preview", "");
        values.put("status", "started");
        values.put("started_at", startedAt);
        values.put("finished_at", 0);
        try {
            return getWritableDatabase().insert("tool_calls", null, values);
        } catch (Exception ignored) {
            return 0;
        }
    }

    public void finishToolCall(long id, String result, String status, long finishedAt) {
        if (id <= 0) return;
        ContentValues values = new ContentValues();
        values.put("result_preview", clip(result, 2_000));
        values.put("status", status == null ? "" : status);
        values.put("finished_at", finishedAt);
        try {
            getWritableDatabase().update("tool_calls", values, "id=?",
                    new String[]{String.valueOf(id)});
        } catch (Exception ignored) {
            // structured logging is best effort
        }
    }

    /** Called once after process start: started rows cannot have finished safely. */
    public void markStaleToolCalls() {
        ContentValues values = new ContentValues();
        values.put("status", "unknown");
        values.put("finished_at", System.currentTimeMillis());
        try {
            getWritableDatabase().update("tool_calls", values, "status=?",
                    new String[]{"started"});
        } catch (Exception ignored) {
            // best effort
        }
    }

    public long beginTerminalRun(String command, String cwd) {
        ContentValues values = new ContentValues();
        values.put("command", clip(command, 4_000));
        values.put("cwd", cwd == null ? "" : cwd);
        values.put("backend", "shizuku");
        values.put("status", "started");
        values.put("exit_code", 0);
        values.put("started_at", System.currentTimeMillis());
        values.put("finished_at", 0);
        values.put("output_preview", "");
        try {
            return getWritableDatabase().insert("terminal_runs", null, values);
        } catch (Exception ignored) {
            return 0;
        }
    }

    public void finishTerminalRun(long id, int exitCode, String status, String cwd) {
        if (id <= 0) return;
        ContentValues values = new ContentValues();
        values.put("status", status == null ? "unknown" : status);
        values.put("exit_code", exitCode);
        values.put("cwd", cwd == null ? "" : cwd);
        values.put("finished_at", System.currentTimeMillis());
        try {
            getWritableDatabase().update("terminal_runs", values, "id=?",
                    new String[]{String.valueOf(id)});
        } catch (Exception ignored) {
            // best effort
        }
    }

    public List<TerminalRun> loadTerminalRuns(int limit) {
        List<TerminalRun> runs = new ArrayList<>();
        int count = Math.max(1, Math.min(100, limit));
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT command, cwd, backend, status, exit_code, started_at,"
                        + " finished_at, output_preview FROM terminal_runs"
                        + " ORDER BY id DESC LIMIT " + count, null)) {
            while (cursor.moveToNext()) {
                TerminalRun run = new TerminalRun();
                run.command = read(cursor, "command");
                run.cwd = read(cursor, "cwd");
                run.backend = read(cursor, "backend");
                run.status = read(cursor, "status");
                run.exitCode = readInt(cursor, "exit_code");
                run.startedAt = readLong(cursor, "started_at");
                run.finishedAt = readLong(cursor, "finished_at");
                run.outputPreview = read(cursor, "output_preview");
                runs.add(run);
            }
        } catch (Exception ignored) {
            // damaged table: no terminal history
        }
        return runs;
    }

    public void clearTerminalRuns() {
        try {
            getWritableDatabase().delete("terminal_runs", null, null);
        } catch (Exception ignored) {
            // best effort
        }
    }

    private static String clip(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    public void saveCheckpoint(String runId, String payload) {
        if (runId == null || runId.isEmpty() || payload == null) return;
        ContentValues values = new ContentValues();
        values.put("run_id", runId);
        values.put("payload", payload);
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("checkpoints", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public String loadCheckpoint(String runId) {
        if (runId == null || runId.isEmpty()) return "";
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT payload FROM checkpoints WHERE run_id=?", new String[]{runId})) {
            return cursor.moveToFirst() ? cursor.getString(0) : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    public void deleteCheckpoint(String runId) {
        if (runId == null || runId.isEmpty()) return;
        try {
            getWritableDatabase().delete("checkpoints", "run_id=?", new String[]{runId});
        } catch (Exception ignored) {
            // best effort
        }
    }

    private static void putMessageAttachments(ContentValues values,
                                              ChatStore.Message message) {
        java.util.ArrayList<ChatAttachment> list = new java.util.ArrayList<>(message.attachments);
        if (list.isEmpty() && message.attachmentUri != null
                && !message.attachmentUri.isEmpty()) {
            list.add(new ChatAttachment(message.attachmentUri, message.attachmentName,
                    message.attachmentMime));
        }
        ChatAttachment first = list.isEmpty() ? null : list.get(0);
        values.put("attachment_uri", first == null ? "" : first.uri);
        values.put("attachment_name", first == null ? "" : first.name);
        values.put("attachment_mime", first == null ? "" : first.mime);
        values.put("attachments_json", ChatAttachment.toJsonArray(list).toString());
    }

    private static ChatStore.Message readMessage(Cursor cursor) {
        ChatStore.Message message = new ChatStore.Message(
                read(cursor, "role"), read(cursor, "content"),
                readLong(cursor, "created_at"));
        String legacyUri = read(cursor, "attachment_uri");
        if (!legacyUri.isEmpty()) {
            message.addAttachment(new ChatAttachment(legacyUri,
                    read(cursor, "attachment_name"), read(cursor, "attachment_mime")));
        }
        String json = read(cursor, "attachments_json");
        if (!json.isEmpty()) {
            try {
                JSONArray array = new JSONArray(json);
                if (array.length() > 0) {
                    message.setAttachments(ChatAttachment.fromJsonArray(array));
                }
            } catch (Exception ignored) {
                // keep legacy attachment fallback
            }
        }
        message.agentRunId = read(cursor, "agent_run_id");
        return message;
    }

    private static String read(Cursor cursor, String column) {
        int index = cursor.getColumnIndex(column);
        return index < 0 || cursor.isNull(index) ? "" : cursor.getString(index);
    }

    private static long readLong(Cursor cursor, String column) {
        int index = cursor.getColumnIndex(column);
        return index < 0 || cursor.isNull(index) ? 0 : cursor.getLong(index);
    }

    private static int readInt(Cursor cursor, String column) {
        int index = cursor.getColumnIndex(column);
        return index < 0 || cursor.isNull(index) ? 0 : cursor.getInt(index);
    }

    private static double readDouble(Cursor cursor, String column) {
        int index = cursor.getColumnIndex(column);
        return index < 0 || cursor.isNull(index) ? 0 : cursor.getDouble(index);
    }
}
