package com.opencode.voice;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** A file attached to a chat message (persisted by URI, name and MIME type). */
public class ChatAttachment {
    public String uri;
    public String name;
    public String mime;

    public ChatAttachment(String uri, String name, String mime) {
        this.uri = uri == null ? "" : uri;
        this.name = name == null || name.isEmpty() ? "file" : name;
        this.mime = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;
    }

    public static JSONArray toJsonArray(List<ChatAttachment> attachments) {
        JSONArray array = new JSONArray();
        if (attachments == null) return array;
        for (ChatAttachment attachment : attachments) {
            if (attachment == null) continue;
            try {
                JSONObject item = new JSONObject();
                item.put("uri", attachment.uri == null ? "" : attachment.uri);
                item.put("name", attachment.name == null ? "" : attachment.name);
                item.put("mime", attachment.mime == null ? "" : attachment.mime);
                array.put(item);
            } catch (Exception ignored) {
                // skip malformed attachment
            }
        }
        return array;
    }

    public static ArrayList<ChatAttachment> fromJsonArray(JSONArray array) {
        ArrayList<ChatAttachment> result = new ArrayList<>();
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String uri = item.optString("uri", "");
            if (uri.isEmpty()) continue;
            result.add(new ChatAttachment(uri,
                    item.optString("name", "file"),
                    item.optString("mime", "application/octet-stream")));
        }
        return result;
    }
}
