package com.opencode.voice;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** Append-only audit log of agent events and permission decisions. */
public final class AgentAuditLog {
    private static final String FILE_NAME = "agent_audit.jsonl";
    private static final long MAX_BYTES = 512L * 1024L;

    private AgentAuditLog() {
    }

    public static synchronized void record(Context context, String runId,
                                           String type, String text) {
        try {
            File file = new File(context.getFilesDir(), FILE_NAME);
            if (file.length() > MAX_BYTES) {
                File old = new File(context.getFilesDir(), FILE_NAME + ".old");
                if (old.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    old.delete();
                }
                //noinspection ResultOfMethodCallIgnored
                file.renameTo(old);
            }
            JSONObject object = new JSONObject();
            object.put("at", System.currentTimeMillis());
            object.put("runId", runId == null ? "" : runId);
            object.put("type", type == null ? "info" : type);
            object.put("text", text == null ? "" : text);
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write((object.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
            // audit logging is best effort
        }
    }

    public static synchronized String read(Context context) {
        try {
            File file = new File(context.getFilesDir(), FILE_NAME);
            if (!file.exists()) return "Журнал пуст.";
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    try {
                        JSONObject object = new JSONObject(line);
                        String time = android.text.format.DateFormat.format(
                                "dd.MM HH:mm:ss", object.optLong("at", 0)).toString();
                        out.append("[").append(time).append("] ")
                                .append(object.optString("type", "info"))
                                .append(": ")
                                .append(object.optString("text", ""))
                                .append('\n');
                    } catch (Exception ignored) {
                        // skip malformed line
                    }
                }
            }
            return out.length() == 0 ? "Журнал пуст." : out.toString();
        } catch (Exception e) {
            return "Не удалось прочитать журнал: " + e.getMessage();
        }
    }

    public static synchronized void clear(Context context) {
        //noinspection ResultOfMethodCallIgnored
        new File(context.getFilesDir(), FILE_NAME).delete();
        //noinspection ResultOfMethodCallIgnored
        new File(context.getFilesDir(), FILE_NAME + ".old").delete();
    }
}
