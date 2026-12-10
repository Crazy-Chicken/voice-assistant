package com.opencode.voice;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;

/**
 * Keeps the full text of oversized tool results outside the model context and
 * exposes it through small, readable references.
 */
public final class ArtifactStore {
    private static final String DIR = "artifacts";
    private static final int MAX_FILES = 60;
    private static final int MAX_READ_CHARS = 12_000;

    private ArtifactStore() {
    }

    public static String save(Context context, String label, String content) {
        if (context == null || content == null || content.isEmpty()) return "";
        String id = "art_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        try {
            File dir = dir(context);
            if (!dir.exists() && !dir.mkdirs()) return "";
            File file = new File(dir, id + ".txt");
            try (OutputStreamWriter writer = new OutputStreamWriter(
                    new FileOutputStream(file), StandardCharsets.UTF_8)) {
                writer.write("label: " + (label == null ? "" : label) + "\n\n");
                writer.write(content);
            }
            prune(dir);
            return id;
        } catch (Exception ignored) {
            return "";
        }
    }

    public static String read(Context context, JSONObject args) {
        String id = args == null ? "" : args.optString("id", "").trim();
        if (id.isEmpty()) return "TOOL_ERROR: укажите id артефакта";
        if (!id.matches("[a-zA-Z0-9_-]+")) return "TOOL_ERROR: некорректный id артефакта";
        File file = new File(dir(context), id + ".txt");
        if (!file.exists()) return "TOOL_ERROR: артефакт не найден: " + id;
        try {
            String text = readAll(file);
            int offset = Math.max(0, args.optInt("offset", 0));
            int limit = args.optInt("max_chars", MAX_READ_CHARS);
            if (limit <= 0 || limit > MAX_READ_CHARS) limit = MAX_READ_CHARS;
            if (offset > text.length()) offset = text.length();
            int end = Math.min(text.length(), offset + limit);
            String chunk = text.substring(offset, end);
            StringBuilder out = new StringBuilder();
            out.append("Артефакт ").append(id)
                    .append(" | размер ").append(text.length()).append(" символов")
                    .append(" | фрагмент ").append(offset).append("–").append(end);
            if (end < text.length()) {
                out.append("\nПродолжение: artifact_read с id=").append(id)
                        .append(" и offset=").append(end);
            }
            out.append("\n\n").append(chunk);
            return out.toString();
        } catch (Exception e) {
            return "TOOL_ERROR: не удалось прочитать артефакт: " + e.getMessage();
        }
    }

    private static String readAll(File file) throws Exception {
        StringBuilder out = new StringBuilder();
        try (InputStreamReader reader = new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8)) {
            char[] buffer = new char[8_192];
            int read;
            while ((read = reader.read(buffer)) >= 0) {
                out.append(buffer, 0, read);
            }
        }
        return out.toString();
    }

    private static void prune(File dir) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".txt"));
        if (files == null || files.length <= MAX_FILES) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        int remove = files.length - MAX_FILES;
        for (int i = 0; i < remove; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    private static File dir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), DIR);
    }
}
