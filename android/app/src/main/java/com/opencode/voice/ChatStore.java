package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Local, offline-first store of chat sessions. The app is the source of
 * truth: history, titles and messages stay on the phone.
 */
public class ChatStore {
    public static final String DEFAULT_TITLE = "Новый диалог";

    public static class Message {
        public String role;
        public String content;
        public long createdAt;
        public String attachmentUri = "";
        public String attachmentName = "";
        public String attachmentMime = "";
        public String agentRunId = "";

        public Message(String role, String content, long createdAt) {
            this.role = role;
            this.content = content;
            this.createdAt = createdAt;
        }

        public Message(String role, String content, long createdAt,
                       String attachmentUri, String attachmentName, String attachmentMime) {
            this(role, content, createdAt);
            this.attachmentUri = attachmentUri == null ? "" : attachmentUri;
            this.attachmentName = attachmentName == null ? "" : attachmentName;
            this.attachmentMime = attachmentMime == null ? "" : attachmentMime;
        }
    }

    public static class Session {
        public String id;
        public String title;
        public String preview;
        public int messageCount;
        public long createdAt;
        public long updatedAt;
        public boolean loaded;
        public String summary = "";
        public int summaryUpTo = 0;
        public final ArrayList<Message> messages = new ArrayList<>();

        public Session(String id, String title) {
            this.id = id;
            this.title = title == null || title.trim().isEmpty() ? DEFAULT_TITLE : title;
            this.createdAt = System.currentTimeMillis();
            this.updatedAt = this.createdAt;
            this.loaded = true;
        }
    }

    private static final String PREFS = "opencode_voice";
    private static final String KEY = "chatSessions";

    private final SharedPreferences prefs;
    private final ArrayList<Session> sessions = new ArrayList<>();

    public ChatStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public void reload() {
        sessions.clear();
        load();
    }

    public List<Session> list() {
        ArrayList<Session> copy = new ArrayList<>(sessions);
        copy.sort(Comparator.comparingLong((Session s) -> s.updatedAt).reversed());
        return copy;
    }

    public Session get(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Session session : sessions) {
            if (id.equals(session.id)) return session;
        }
        return null;
    }

    public Session create(String title) {
        Session session = new Session(newSessionId(), title);
        sessions.add(session);
        save();
        return session;
    }

    public Session ensure(String id) {
        Session session = get(id);
        if (session != null) return session;
        session = new Session(id == null || id.isEmpty() ? newSessionId() : id, DEFAULT_TITLE);
        sessions.add(session);
        save();
        return session;
    }

    public void append(String id, String role, String content) {
        append(id, role, content, "");
    }

    public void append(String id, String role, String content, String agentRunId) {
        Session session = ensure(id);
        Message message = new Message(role, content, System.currentTimeMillis());
        message.agentRunId = agentRunId == null ? "" : agentRunId;
        session.messages.add(message);
        session.messageCount = session.messages.size();
        session.preview = previewOf(content);
        session.updatedAt = System.currentTimeMillis();
        session.loaded = true;
        if (DEFAULT_TITLE.equals(session.title) && "user".equals(role)) {
            session.title = titleFromText(content);
        }
        save();
    }

    public boolean hasAssistantForRun(String sessionId, String runId) {
        if (runId == null || runId.isEmpty()) return false;
        Session session = get(sessionId);
        if (session == null) return false;
        for (Message message : session.messages) {
            if ("assistant".equals(message.role) && runId.equals(message.agentRunId)) {
                return true;
            }
        }
        return false;
    }

    public boolean hasAssistantNear(String sessionId, String content, long createdAt) {
        if (content == null || content.trim().isEmpty()) return false;
        Session session = get(sessionId);
        if (session == null) return false;
        String expected = content.trim();
        for (Message message : session.messages) {
            if (!"assistant".equals(message.role)) continue;
            if (message.content == null || !expected.equals(message.content.trim())) continue;
            if (Math.abs(message.createdAt - createdAt) <= 5L * 60L * 1000L) {
                return true;
            }
        }
        return false;
    }

    public void insertMessage(String id, String role, String content,
                              String agentRunId, long createdAt) {
        Session session = ensure(id);
        Message message = new Message(role, content,
                createdAt > 0 ? createdAt : System.currentTimeMillis());
        message.agentRunId = agentRunId == null ? "" : agentRunId;
        int index = session.messages.size();
        for (int i = 0; i < session.messages.size(); i++) {
            if (session.messages.get(i).createdAt > message.createdAt) {
                index = i;
                break;
            }
        }
        session.messages.add(index, message);
        session.messageCount = session.messages.size();
        if (index == session.messages.size() - 1) {
            session.preview = previewOf(content);
        }
        session.updatedAt = Math.max(session.updatedAt, message.createdAt);
        session.loaded = true;
        if (DEFAULT_TITLE.equals(session.title) && "user".equals(role)) {
            session.title = titleFromText(content);
        }
        save();
    }

    public void appendAttachment(String id, String role, String content,
                                 ChatAttachment attachment) {
        if (attachment == null) {
            append(id, role, content);
            return;
        }
        Session session = ensure(id);
        session.messages.add(new Message(role, content, System.currentTimeMillis(),
                attachment.uri, attachment.name, attachment.mime));
        session.messageCount = session.messages.size();
        session.preview = previewOf(content);
        session.updatedAt = System.currentTimeMillis();
        session.loaded = true;
        if (DEFAULT_TITLE.equals(session.title) && "user".equals(role)) {
            session.title = titleFromText(content);
        }
        save();
    }

    public void rename(String id, String title) {
        Session session = get(id);
        if (session == null) return;
        String value = title == null ? "" : title.trim();
        if (value.isEmpty()) return;
        session.title = value.length() > 120 ? value.substring(0, 120) : value;
        session.updatedAt = System.currentTimeMillis();
        save();
    }

    public void delete(String id) {
        sessions.removeIf(session -> session.id.equals(id));
        save();
    }

    public void updateTitle(String id, String title) {
        Session session = get(id);
        if (session == null) return;
        String value = title == null ? "" : title.trim();
        if (value.isEmpty()) return;
        session.title = value.length() > 120 ? value.substring(0, 120) : value;
        session.updatedAt = System.currentTimeMillis();
        save();
    }

    public void updateSummary(String id, String summary, int summaryUpTo) {
        Session session = get(id);
        if (session == null) return;
        session.summary = summary == null ? "" : summary.trim();
        session.summaryUpTo = Math.max(0, summaryUpTo);
        session.updatedAt = System.currentTimeMillis();
        save();
    }

    public static String newSessionId() {
        return "ses_" + UUID.randomUUID().toString().replace("-", "");
    }

    public static String titleFromText(String text) {
        String value = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        value = value.replaceFirst("^(?i)(пожалуйста|слушай|эй|окей|привет)[,!\\s]+", "");
        if (value.isEmpty()) return DEFAULT_TITLE;
        String first = value.split("[.!?…\\n]")[0].trim();
        if (first.isEmpty()) first = value;
        if (first.length() > 52) {
            first = first.substring(0, 52).replaceFirst("\\s+\\S*$", "").trim() + "…";
        }
        if (first.isEmpty()) return DEFAULT_TITLE;
        return Character.toUpperCase(first.charAt(0)) + first.substring(1);
    }

    private static String previewOf(String text) {
        if (text == null) return "";
        String value = text.replaceAll("\\s+", " ").trim();
        return value.length() > 160 ? value.substring(0, 160) + "…" : value;
    }

    private void load() {
        String raw = prefs.getString(KEY, "");
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                String id = object.optString("id", "");
                if (id.isEmpty()) continue;
                Session session = new Session(id, object.optString("title", DEFAULT_TITLE));
                session.preview = object.optString("preview", "");
                session.messageCount = object.optInt("messageCount", 0);
                session.createdAt = object.optLong("createdAt", session.createdAt);
                session.updatedAt = object.optLong("updatedAt", session.updatedAt);
                session.loaded = object.optBoolean("loaded", true);
                session.summary = object.optString("summary", "");
                session.summaryUpTo = object.optInt("summaryUpTo", 0);
                JSONArray messages = object.optJSONArray("messages");
                if (messages != null) {
                    for (int j = 0; j < messages.length(); j++) {
                        JSONObject message = messages.optJSONObject(j);
                        if (message == null) continue;
                        session.messages.add(new Message(
                                message.optString("role", ""),
                                message.optString("content", ""),
                                message.optLong("createdAt", 0),
                                message.optString("attachmentUri", ""),
                                message.optString("attachmentName", ""),
                                message.optString("attachmentMime", "")
                        ));
                        session.messages.get(session.messages.size() - 1).agentRunId =
                                message.optString("agentRunId", "");
                    }
                }
                sessions.add(session);
            }
        } catch (Exception ignored) {
            // corrupted cache: start with an empty list
        }
    }

    private void save() {
        JSONArray array = new JSONArray();
        for (Session session : sessions) {
            try {
                JSONObject object = new JSONObject();
                object.put("id", session.id);
                object.put("title", session.title);
                object.put("preview", session.preview);
                object.put("messageCount", session.messageCount);
                object.put("createdAt", session.createdAt);
                object.put("updatedAt", session.updatedAt);
                object.put("loaded", session.loaded);
                object.put("summary", session.summary == null ? "" : session.summary);
                object.put("summaryUpTo", session.summaryUpTo);
                JSONArray messages = new JSONArray();
                for (Message message : session.messages) {
                    JSONObject item = new JSONObject();
                    item.put("role", message.role);
                    item.put("content", message.content);
                    item.put("createdAt", message.createdAt);
                    if (message.attachmentUri != null && !message.attachmentUri.isEmpty()) {
                        item.put("attachmentUri", message.attachmentUri);
                        item.put("attachmentName", message.attachmentName);
                        item.put("attachmentMime", message.attachmentMime);
                    }
                    if (message.agentRunId != null && !message.agentRunId.isEmpty()) {
                        item.put("agentRunId", message.agentRunId);
                    }
                    messages.put(item);
                }
                object.put("messages", messages);
                array.put(object);
            } catch (Exception ignored) {
                // skip broken session
            }
        }
        prefs.edit().putString(KEY, array.toString()).apply();
    }
}
