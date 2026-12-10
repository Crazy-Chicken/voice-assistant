package com.opencode.voice;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;

/** Persists the in-flight model messages so an interrupted run can resume. */
public final class AgentRunPersistence {
    public static class Snapshot {
        public JSONArray messages;
        public String providerId = "";
        public float temperature = 0.3f;
        public int maxSteps = 6;
        public int steps = 0;
    }

    private static final String DIR = "agent_runs";
    private static final int MAX_FILES = 20;
    private static final int MAX_CHARS = 8_000_000;

    private AgentRunPersistence() {
    }

    public static boolean save(Context context, AgentRunStore.Run run,
                               JSONArray messages, ProviderStore.Provider provider,
                               float temperature, int maxSteps) {
        if (run == null || messages == null || run.id.isEmpty()) return false;
        try {
            JSONObject root = new JSONObject();
            root.put("messages", messages);
            root.put("providerId", provider == null ? "" : provider.id);
            root.put("temperature", temperature);
            root.put("maxSteps", maxSteps);
            root.put("steps", run.steps);
            String raw = root.toString();
            if (raw.length() > MAX_CHARS) return false;
            AppDatabase.get(context).saveCheckpoint(run.id, raw);
            File dir = dir(context);
            File target = new File(dir, safeId(run.id) + ".json");
            File temp = new File(dir, safeId(run.id) + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(raw.getBytes(StandardCharsets.UTF_8));
            }
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            if (!temp.renameTo(target)) {
                copy(temp, target);
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
            prune(dir);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean has(Context context, String runId) {
        if (runId == null || runId.isEmpty()) return false;
        if (new File(dir(context), safeId(runId) + ".json").exists()) return true;
        return !AppDatabase.get(context).loadCheckpoint(runId).isEmpty();
    }

    public static Snapshot load(Context context, String runId) {
        if (runId == null || runId.isEmpty()) return null;
        File file = new File(dir(context), safeId(runId) + ".json");
        if (file.exists()) {
            try {
                StringBuilder raw = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        new FileInputStream(file), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) raw.append(line);
                }
                Snapshot snapshot = parse(raw.toString());
                if (snapshot != null) return snapshot;
            } catch (Exception ignored) {
                // fall through to the SQLite checkpoint
            }
        }
        return parse(AppDatabase.get(context).loadCheckpoint(runId));
    }

    private static Snapshot parse(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(raw);
            JSONArray messages = root.optJSONArray("messages");
            if (messages == null || messages.length() == 0) return null;
            Snapshot snapshot = new Snapshot();
            snapshot.messages = messages;
            snapshot.providerId = root.optString("providerId", "");
            snapshot.temperature = (float) root.optDouble("temperature", 0.3);
            snapshot.maxSteps = root.optInt("maxSteps", 6);
            snapshot.steps = root.optInt("steps", 0);
            return snapshot;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static void delete(Context context, String runId) {
        if (runId == null || runId.isEmpty()) return;
        File dir = dir(context);
        //noinspection ResultOfMethodCallIgnored
        new File(dir, safeId(runId) + ".json").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dir, safeId(runId) + ".tmp").delete();
        AppDatabase.get(context).deleteCheckpoint(runId);
    }

    private static File dir(Context context) {
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static String safeId(String id) {
        return id.replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    private static void prune(File dir) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null || files.length <= MAX_FILES) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (int i = 0; i < files.length - MAX_FILES; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    private static void copy(File source, File target) throws Exception {
        try (FileInputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
    }
}
