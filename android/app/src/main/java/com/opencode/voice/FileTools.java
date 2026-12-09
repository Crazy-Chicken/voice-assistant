package com.opencode.voice;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import androidx.documentfile.provider.DocumentFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Local file access for the built-in file tool. Search covers MediaStore and
 * folders explicitly granted by the user through the system folder picker.
 */
public final class FileTools {
    public static final long MAX_SEND_BYTES = 200L * 1024L * 1024L;
    public static final long MAX_INLINE_READ_BYTES = 256L * 1024L;
    private static final String PREFS = "opencode_voice_files";
    private static final String KEY_ROOTS = "roots";

    public static class FoundFile {
        public String uri;
        public String name;
        public String mime;
        public long size;
        public long dateAdded;
        public String source;
    }

    public static class WriteInfo {
        public String uri;
        public String name;
        public String backupId = "";
        public String diff = "";
        public long size;
        public boolean created;
    }

    public static class BackupInfo {
        public String id;
        public String uri;
        public String name;
        public String mime;
        public String treeUri = "";
        public long createdAt;
        public long size;
    }

    private FileTools() {
    }

    public static List<String> roots(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<String> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs.getString(KEY_ROOTS, "[]"));
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, "");
                if (!value.isEmpty() && !result.contains(value)) result.add(value);
            }
        } catch (Exception ignored) {
            // no roots yet
        }
        return result;
    }

    public static void addRoot(Context context, Uri uri, int takeFlags) {
        if (uri == null) return;
        try {
            context.getContentResolver().takePersistableUriPermission(uri,
                    takeFlags & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
        } catch (Exception ignored) {
            // Some providers do not support persistable grants.
        }
        List<String> roots = roots(context);
        String value = uri.toString();
        if (!roots.contains(value)) roots.add(value);
        saveRoots(context, roots);
    }

    public static void removeRoot(Context context, String uri) {
        List<String> roots = roots(context);
        roots.remove(uri);
        saveRoots(context, roots);
        try {
            context.getContentResolver().releasePersistableUriPermission(Uri.parse(uri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {
            // the provider may not have a persistable grant
        }
    }

    private static void saveRoots(Context context, List<String> roots) {
        JSONArray array = new JSONArray();
        for (String root : roots) array.put(root);
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ROOTS, array.toString()).apply();
    }

    public static List<FoundFile> search(Context context, String query, int limit) {
        return search(context, query, limit, "name");
    }

    public static List<FoundFile> search(Context context, String query, int limit, String sort) {
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int max = Math.max(1, Math.min(20, limit));
        int fetch = Math.max(max * 5, max);
        String mode = sort == null ? "" : sort.trim().toLowerCase(Locale.ROOT);
        if (!"newest".equals(mode) && !"oldest".equals(mode)) mode = "name";
        List<FoundFile> result = new ArrayList<>();
        LinkedHashMap<String, Boolean> seen = new LinkedHashMap<>();
        searchMediaStore(context, needle, fetch, result, seen, mode);
        for (String root : roots(context)) {
            if (result.size() >= fetch) break;
            searchTree(context, Uri.parse(root), needle, fetch, result, seen);
        }
        if ("newest".equals(mode)) {
            result.sort((left, right) -> Long.compare(right.dateAdded, left.dateAdded));
        } else if ("oldest".equals(mode)) {
            result.sort((left, right) -> Long.compare(left.dateAdded, right.dateAdded));
        } else {
            result.sort((left, right) -> String.CASE_INSENSITIVE_ORDER
                    .compare(left.name == null ? "" : left.name,
                            right.name == null ? "" : right.name));
        }
        if (result.size() > max) {
            return new ArrayList<>(result.subList(0, max));
        }
        return result;
    }

    /**
     * Returns recent images sorted by MediaStore DATE_ADDED. If
     * screenshotsOnly is true, the query first looks for screenshot names or
     * the Screenshots relative path.
     */
    public static List<FoundFile> latestImages(Context context, boolean screenshotsOnly,
                                               int limit) {
        int max = Math.max(1, Math.min(10, limit));
        List<FoundFile> result = queryImages(context, screenshotsOnly, max);
        if (result.isEmpty() && screenshotsOnly) {
            result = queryImages(context, false, max);
        }
        return result;
    }

    private static List<FoundFile> queryImages(Context context, boolean screenshotsOnly,
                                               int max) {
        List<FoundFile> result = new ArrayList<>();
        Uri collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] projection = {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.RELATIVE_PATH
        };
        String selection = null;
        String[] args = null;
        if (screenshotsOnly) {
            selection = "(" + MediaStore.Images.Media.DISPLAY_NAME + " LIKE ? OR "
                    + MediaStore.Images.Media.DISPLAY_NAME + " LIKE ? OR "
                    + MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?)";
            args = new String[]{"%Screenshot%", "%screen%", "%Screenshot%"};
        }
        try (Cursor cursor = context.getContentResolver().query(
                collection, projection, selection, args,
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (cursor == null) return result;
            int idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID);
            int nameColumn = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME);
            int mimeColumn = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE);
            int sizeColumn = cursor.getColumnIndex(MediaStore.Images.Media.SIZE);
            int dateColumn = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED);
            while (cursor.moveToNext() && result.size() < max) {
                FoundFile file = new FoundFile();
                long id = cursor.getLong(idColumn);
                String name = nameColumn >= 0 ? cursor.getString(nameColumn) : "image";
                file.uri = ContentUris.withAppendedId(collection, id).toString();
                file.name = name == null || name.isEmpty() ? "image" : name;
                file.mime = mimeColumn >= 0 && !cursor.isNull(mimeColumn)
                        ? cursor.getString(mimeColumn) : "image/*";
                file.size = sizeColumn >= 0 ? cursor.getLong(sizeColumn) : 0;
                file.dateAdded = dateColumn >= 0 ? cursor.getLong(dateColumn) : 0;
                file.source = screenshotsOnly ? "Скриншот" : "Изображение";
                result.add(file);
            }
        } catch (Exception ignored) {
            // permission missing or provider unavailable
        }
        return result;
    }

    private static void searchMediaStore(Context context, String needle, int max,
                                         List<FoundFile> result,
                                         LinkedHashMap<String, Boolean> seen,
                                         String sortMode) {
        Uri collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
        String[] projection = {
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_ADDED
        };
        String selection = MediaStore.Files.FileColumns.DISPLAY_NAME + " LIKE ?";
        String[] args = {"%" + needle + "%"};
        String order;
        if ("newest".equals(sortMode)) {
            order = MediaStore.Files.FileColumns.DATE_ADDED + " DESC";
        } else if ("oldest".equals(sortMode)) {
            order = MediaStore.Files.FileColumns.DATE_ADDED + " ASC";
        } else {
            order = MediaStore.Files.FileColumns.DISPLAY_NAME + " ASC";
        }
        try (Cursor cursor = context.getContentResolver().query(
                collection, projection, selection, args, order)) {
            if (cursor == null) return;
            int idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID);
            int nameColumn = cursor.getColumnIndexOrThrow(
                    MediaStore.Files.FileColumns.DISPLAY_NAME);
            int mimeColumn = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE);
            int sizeColumn = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE);
            int dateColumn = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_ADDED);
            while (cursor.moveToNext() && result.size() < max) {
                long id = cursor.getLong(idColumn);
                String name = cursor.getString(nameColumn);
                if (name == null || name.isEmpty()) continue;
                Uri uri = ContentUris.withAppendedId(collection, id);
                String key = uri.toString();
                if (seen.containsKey(key)) continue;
                seen.put(key, true);
                FoundFile file = new FoundFile();
                file.uri = key;
                file.name = name;
                file.mime = mimeColumn >= 0 && !cursor.isNull(mimeColumn)
                        ? cursor.getString(mimeColumn) : "application/octet-stream";
                file.size = sizeColumn >= 0 ? cursor.getLong(sizeColumn) : 0;
                file.dateAdded = dateColumn >= 0 ? cursor.getLong(dateColumn) : 0;
                file.source = "Медиатека";
                result.add(file);
            }
        } catch (Exception ignored) {
            // MediaStore may not expose non-media files on newer Android.
        }
    }

    private static void searchTree(Context context, Uri rootUri, String needle, int max,
                                   List<FoundFile> result, LinkedHashMap<String, Boolean> seen) {
        try {
            DocumentFile root = DocumentFile.fromTreeUri(context, rootUri);
            if (root == null || !root.isDirectory()) return;
            ArrayDeque<DocumentFile> queue = new ArrayDeque<>();
            queue.add(root);
            int visited = 0;
            while (!queue.isEmpty() && result.size() < max && visited < 5000) {
                DocumentFile file = queue.removeFirst();
                visited++;
                if (file.isDirectory()) {
                    DocumentFile[] children = file.listFiles();
                    if (children != null) {
                        for (DocumentFile child : children) {
                            if (child != null) queue.add(child);
                        }
                    }
                    continue;
                }
                String name = file.getName();
                if (name == null || !name.toLowerCase(Locale.ROOT).contains(needle)) continue;
                String uri = file.getUri().toString();
                if (seen.containsKey(uri)) continue;
                seen.put(uri, true);
                FoundFile found = new FoundFile();
                found.uri = uri;
                found.name = name;
                found.mime = file.getType();
                if (found.mime == null || found.mime.isEmpty()) {
                    found.mime = "application/octet-stream";
                }
                found.size = file.length();
                found.dateAdded = file.lastModified();
                found.source = "Папка доступа";
                result.add(found);
            }
        } catch (Exception ignored) {
            // revoked or unavailable tree
        }
    }

    public static String readText(Context context, String uriString) {
        uriString = normalizeMediaUri(uriString);
        Uri uri = Uri.parse(uriString);
        ContentResolver resolver = context.getContentResolver();
        String name = displayName(context, uri);
        String mime = resolver.getType(uri);
        if (mime == null || mime.isEmpty()) {
            mime = guessMime(name);
        }
        if (!isTextMime(mime, name)) {
            return "Файл не текстовый: " + name + " (" + mime + ").\n"
                    + "Его можно отправить в чат через device_file_send_to_chat.";
        }
        try (InputStream is = resolver.openInputStream(uri)) {
            if (is == null) throw new IllegalStateException("не удалось открыть файл");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            long total = 0;
            int read;
            boolean truncated = false;
            while ((read = is.read(buffer)) > 0) {
                total += read;
                if (total > MAX_INLINE_READ_BYTES) {
                    truncated = true;
                    break;
                }
                out.write(buffer, 0, read);
            }
            if (truncated) {
                return "TOOL_TOO_LARGE: " + name + " (" + humanSize(total) + ")";
            }
            String text = new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            return "Файл: " + name + " (" + mime + ", "
                    + humanSize(total) + ")\n\n" + text;
        } catch (Exception e) {
            return "TOOL_ERROR: не удалось прочитать " + name + ": " + e.getMessage();
        }
    }

    public static VisionAttachment readImage(Context context, String uriString) throws Exception {
        uriString = normalizeMediaUri(uriString);
        Uri uri = Uri.parse(uriString);
        String mime = context.getContentResolver().getType(uri);
        if (mime == null || !mime.toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw new Exception("файл не является изображением");
        }
        long size = sizeOf(context, uri);
        if (size > 12L * 1024L * 1024L) {
            throw new Exception("изображение больше 12 МБ");
        }
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new Exception("нет доступа к изображению");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            long total = 0;
            while ((read = is.read(buffer)) > 0) {
                total += read;
                if (total > 12L * 1024L * 1024L) {
                    throw new Exception("изображение больше 12 МБ");
                }
                out.write(buffer, 0, read);
            }
            return new VisionAttachment(displayName(context, uri), mime, out.toByteArray());
        }
    }

    public static ChatAttachment sendToChat(Context context, String uriString) throws Exception {
        uriString = normalizeMediaUri(uriString);
        Uri uri = Uri.parse(uriString);
        String name = displayName(context, uri);
        String mime = context.getContentResolver().getType(uri);
        if (mime == null || mime.isEmpty()) mime = "application/octet-stream";
        long size = sizeOf(context, uri);
        if (size > MAX_SEND_BYTES) {
            throw new Exception("Файл больше " + humanSize(MAX_SEND_BYTES));
        }
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new Exception("нет доступа к файлу");
        }
        return new ChatAttachment(uri.toString(), name, mime);
    }

    private static String displayName(Context context, Uri uri) {
        String name = "";
        try (Cursor cursor = context.getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (Exception ignored) {
            // fall back below
        }
        if (name == null || name.isEmpty()) name = uri.getLastPathSegment();
        return name == null || name.isEmpty() ? "file" : name;
    }

    public static long sizeOf(Context context, String uriString) {
        return sizeOf(context, Uri.parse(normalizeMediaUri(uriString)));
    }

    private static long sizeOf(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(
                uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getLong(0);
            }
        } catch (Exception ignored) {
            // unknown size; the stream check is best effort
        }
        return 0;
    }

    private static boolean isTextMime(String mime, String name) {
        if (mime != null) {
            String value = mime.toLowerCase(Locale.ROOT);
            if (value.startsWith("text/") || value.contains("json")
                    || value.contains("xml") || value.contains("javascript")
                    || value.contains("yaml") || value.contains("csv")) {
                return true;
            }
        }
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".json")
                || lower.endsWith(".csv") || lower.endsWith(".xml") || lower.endsWith(".log")
                || lower.endsWith(".yaml") || lower.endsWith(".yml") || lower.endsWith(".ini");
    }

    private static String guessMime(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".txt") || lower.endsWith(".log")) return "text/plain";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".csv")) return "text/csv";
        if (lower.endsWith(".md")) return "text/markdown";
        if (lower.endsWith(".xml")) return "text/xml";
        return "application/octet-stream";
    }

    public static String normalizeMediaUri(String uriString) {
        try {
            Uri uri = Uri.parse(uriString);
            if (!"com.android.providers.media.documents".equals(uri.getAuthority())) {
                return uriString;
            }
            String last = uri.getLastPathSegment();
            if (last == null) return uriString;
            String id = Uri.decode(last);
            int colon = id.indexOf(':');
            if (colon <= 0) return uriString;
            String type = id.substring(0, colon);
            String value = id.substring(colon + 1);
            if (!value.matches("\\d+")) return uriString;
            long mediaId = Long.parseLong(value);
            if ("video".equals(type)) {
                return ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mediaId).toString();
            }
            if ("image".equals(type)) {
                return ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, mediaId).toString();
            }
            if ("audio".equals(type)) {
                return ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId).toString();
            }
        } catch (Exception ignored) {
            // keep the original URI
        }
        return uriString;
    }

    public static String readEditableText(Context context, String uriString) throws Exception {
        uriString = normalizeMediaUri(uriString);
        Uri uri = Uri.parse(uriString);
        String name = displayName(context, uri);
        String mime = context.getContentResolver().getType(uri);
        if (mime == null || mime.isEmpty()) mime = guessMime(name);
        if (!isTextMime(mime, name)) {
            throw new Exception("файл не текстовый: " + name + " (" + mime + ")");
        }
        long size = sizeOf(context, uri);
        if (size > MAX_INLINE_READ_BYTES) {
            throw new Exception("файл слишком большой для редактора: "
                    + humanSize(size) + " (лимит " + humanSize(MAX_INLINE_READ_BYTES) + ")");
        }
        byte[] data = readBytes(context, uri, MAX_INLINE_READ_BYTES);
        return new String(data, java.nio.charset.StandardCharsets.UTF_8);
    }

    public static boolean isTextUri(Context context, String uriString) {
        try {
            Uri uri = Uri.parse(normalizeMediaUri(uriString));
            String name = displayName(context, uri);
            String mime = context.getContentResolver().getType(uri);
            if (mime == null || mime.isEmpty()) mime = guessMime(name);
            return isTextMime(mime, name);
        } catch (Exception ignored) {
            return false;
        }
    }

    public static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " Б";
        if (bytes < 1024 * 1024) {
            return String.format(Locale.getDefault(), "%.1f КБ", bytes / 1024.0);
        }
        return String.format(Locale.getDefault(), "%.1f МБ", bytes / (1024.0 * 1024.0));
    }

    // ----- Agent write operations -----------------------------------------

    private static final long MAX_BACKUP_BYTES = 10L * 1024L * 1024L;
    private static final long MAX_WRITE_BYTES = 2L * 1024L * 1024L;
    private static final int MAX_BACKUPS = 30;
    private static final String BACKUP_DIR = "agent_backups";

    public static String describeRoots(Context context) {
        List<String> roots = roots(context);
        if (roots.isEmpty()) {
            return "Папки доступа не добавлены. Пользователь может добавить папку в "
                    + "«Настройки → Инструменты → Файлы на телефоне → Папки доступа».";
        }
        StringBuilder out = new StringBuilder("Папки, доступные агенту:");
        for (String root : roots) {
            out.append("\n- ").append(Uri.decode(root))
                    .append(" · ").append(rootAccess(context, root))
                    .append("\nfolder_uri: ").append(root);
        }
        return out.toString();
    }

    public static String rootAccess(Context context, String uriString) {
        try {
            DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(uriString));
            if (root == null || !root.isDirectory()) return "недоступна";
            boolean read = root.canRead();
            boolean write = root.canWrite();
            if (read && write) return "чтение и запись";
            if (read) return "только чтение";
            return "нет доступа";
        } catch (Exception e) {
            return "ошибка доступа";
        }
    }

    /**
     * Accepts an exact tree URI, a decoded path (Download/Telegram) or a
     * document URI and maps it to one of the granted SAF roots. If only one
     * root exists, it is used as a safe fallback for model-generated paths.
     */
    public static String resolveRoot(Context context, String input) {
        String value = input == null ? "" : input.trim();
        List<String> roots = roots(context);
        if (roots.isEmpty() || value.isEmpty()) return "";
        String decoded = Uri.decode(value);
        for (String root : roots) {
            String rootDecoded = Uri.decode(root);
            if (root.equals(value) || rootDecoded.equals(decoded)) return root;
        }
        for (String root : roots) {
            String rootDecoded = Uri.decode(root).replaceAll("/+$", "");
            String normalized = decoded.replaceAll("/+$", "");
            if (normalized.startsWith("content://") && normalized.contains("/document/")) {
                String docId = normalized.substring(normalized.lastIndexOf("/document/") + 10);
                String treeId = rootDecoded.contains("/tree/")
                        ? rootDecoded.substring(rootDecoded.indexOf("/tree/") + 6) : "";
                if (!treeId.isEmpty() && (docId.equals(treeId)
                        || treeId.startsWith(docId + "/"))) {
                    return root;
                }
            }
            String path = normalized;
            if (path.startsWith("content://")) {
                int tree = path.indexOf("/tree/");
                if (tree >= 0) path = path.substring(tree + 6);
                int document = path.indexOf("/document/");
                if (document >= 0) path = path.substring(0, document);
            }
            if (!path.isEmpty() && (rootDecoded.endsWith("/" + path)
                    || path.endsWith("/" + rootDecoded)
                    || rootDecoded.equals(path))) {
                return root;
            }
        }
        if (roots.size() == 1) return roots.get(0);
        return "";
    }

    public static String describeBackups(Context context) {
        List<BackupInfo> backups = listBackups(context);
        if (backups.isEmpty()) return "Резервных копий нет.";
        StringBuilder out = new StringBuilder("Резервные копии (новые сверху):");
        int limit = Math.min(20, backups.size());
        for (int i = 0; i < limit; i++) {
            BackupInfo info = backups.get(i);
            out.append("\n- ").append(info.id)
                    .append(" · ").append(info.name)
                    .append(" · ").append(humanSize(info.size))
                    .append(" · ").append(info.uri);
        }
        return out.toString();
    }

    public static String describeChange(Context context, String tool, JSONObject args) {        try {
            if ("device_file_create".equals(tool)) {
                String folder = args.optString("folder_uri", "").trim();
                String name = args.optString("name", "").trim();
                String content = args.optString("content", "");
                if (name.isEmpty()) return "";
                StringBuilder out = new StringBuilder();
                out.append("Новый файл: ").append(name)
                        .append("\nПапка: ").append(Uri.decode(folder))
                        .append("\nРазмер: ").append(humanSize(
                                content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length));
                if (!content.isEmpty()) {
                    out.append("\n\n").append(truncate(content, 700));
                }
                return out.toString();
            }
            if ("device_file_copy".equals(tool) || "device_file_move".equals(tool)) {
                String uri = args.optString("uri", "").trim();
                String folder = args.optString("folder_uri", "").trim();
                if (uri.isEmpty()) return "";
                String name = args.optString("name", "").trim();
                String sourceName = displayName(context, Uri.parse(uri));
                if (name.isEmpty()) name = sourceName;
                return ("device_file_move".equals(tool) ? "Переместить" : "Скопировать")
                        + ": " + sourceName + " (" + humanSize(sizeOf(context, uri)) + ")"
                        + "\nВ папку: " + Uri.decode(folder)
                        + "\nНовое имя: " + name
                        + ("device_file_move".equals(tool)
                        ? "\nИсточник будет удалён после успешного копирования." : "");
            }
            if ("device_file_write".equals(tool)) {
                String uri = args.optString("uri", "").trim();
                String content = args.optString("content", "");
                if (uri.isEmpty()) return "";
                String name = displayName(context, Uri.parse(uri));
                String oldText = readTextValue(context, Uri.parse(uri),
                        MAX_INLINE_READ_BYTES);
                return "Файл: " + name + "\n" + diffSummary(oldText, content);
            }
            if ("device_file_delete".equals(tool)) {
                String uri = args.optString("uri", "").trim();
                if (uri.isEmpty()) return "";
                String name = displayName(context, Uri.parse(uri));
                long size = sizeOf(context, uri);
                return "Файл: " + name + " (" + humanSize(size) + ")\n"
                        + "Будет создана резервная копия в приложении, затем файл удалён.";
            }
            if ("device_file_restore".equals(tool)) {
                String id = args.optString("backup_id", "").trim();
                BackupInfo info = loadBackup(context, id);
                if (info == null) return "Резервная копия " + id + " не найдена.";
                return "Восстановить: " + info.name + " (" + humanSize(info.size) + ")\n"
                        + "Цель: " + info.uri;
            }
        } catch (Exception ignored) {
            // best effort preview
        }
        return "";
    }

    public static String fullDiffForTool(Context context, String tool, JSONObject args) {
        try {
            if ("device_file_write".equals(tool)) {
                String uri = args.optString("uri", "").trim();
                String content = args.optString("content", "");
                if (uri.isEmpty()) return "";
                String old = readTextValue(context, Uri.parse(uri), MAX_INLINE_READ_BYTES);
                if (old == null) {
                    return "Текущее содержимое недоступно для полного diff "
                            + "(файл большой или не текстовый).";
                }
                return fullDiff(old, content);
            }
            if ("device_file_create".equals(tool)) {
                return fullDiff("", args.optString("content", ""));
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "";
    }

    public static String fullDiff(String oldText, String newText) {
        String oldValue = oldText == null ? "" : oldText;
        String newValue = newText == null ? "" : newText;
        String[] oldLines = oldValue.split("\n", -1);
        String[] newLines = newValue.split("\n", -1);
        int min = Math.min(oldLines.length, newLines.length);
        int prefix = 0;
        while (prefix < min && oldLines[prefix].equals(newLines[prefix])) prefix++;
        int suffix = 0;
        while (suffix < min - prefix
                && oldLines[oldLines.length - 1 - suffix].equals(
                newLines[newLines.length - 1 - suffix])) {
            suffix++;
        }
        if (prefix == oldLines.length && prefix == newLines.length) {
            return "Изменений нет.";
        }
        StringBuilder out = new StringBuilder();
        out.append("--- было\n+++ стало\n");
        int before = Math.min(3, prefix);
        for (int i = prefix - before; i < prefix; i++) {
            out.append("  ").append(i + 1).append(" | ").append(oldLines[i]).append('\n');
        }
        int oldEnd = oldLines.length - suffix;
        for (int i = prefix; i < oldEnd; i++) {
            out.append("- ").append(i + 1).append(" | ").append(oldLines[i]).append('\n');
        }
        int newEnd = newLines.length - suffix;
        for (int i = prefix; i < newEnd; i++) {
            out.append("+ ").append(i + 1).append(" | ").append(newLines[i]).append('\n');
        }
        int after = Math.min(3, suffix);
        for (int i = 0; i < after; i++) {
            int oldIndex = oldEnd + i;
            int newIndex = newEnd + i;
            out.append("  ").append(newIndex + 1).append(" | ")
                    .append(oldLines[oldIndex]).append('\n');
        }
        if (out.length() > 60_000) {
            return out.substring(0, 60_000) + "\n… diff обрезан";
        }
        return out.toString();
    }

    public static WriteInfo createText(Context context, String folderUriString,
                                       String name, String content) throws Exception {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty()) throw new Exception("не указано имя файла");
        if (cleanName.contains("/") || cleanName.contains("\\")) {
            throw new Exception("имя файла не должно содержать путь");
        }
        validateContent(content);
        String resolvedRoot = resolveRoot(context, folderUriString);
        if (resolvedRoot.isEmpty()) {
            throw new Exception("папка не найдена среди разрешённых. Сначала вызовите "
                    + "device_file_roots и передайте folder_uri оттуда без изменений.");
        }
        Uri folderUri = Uri.parse(resolvedRoot);
        DocumentFile folder = DocumentFile.fromTreeUri(context, folderUri);
        if (folder == null || !folder.isDirectory()) {
            throw new Exception("папка недоступна; выберите её в настройках файлов");
        }
        if (!folder.canWrite()) {
            throw new Exception("папка добавлена только для чтения. Удалите её в "
                    + "«Настройки → Инструменты → Файлы на телефоне → Папки доступа» "
                    + "и добавьте заново, разрешив запись.");
        }
        if (folder.findFile(cleanName) != null) {
            throw new Exception("файл уже существует; используйте device_file_write");
        }
        String mime = guessMime(cleanName);
        DocumentFile file = folder.createFile(mime, cleanName);
        if (file == null) {
            throw new Exception("не удалось создать файл. Проверьте, что папка добавлена "
                    + "с разрешением на запись: удалите её в настройках файлов и добавьте заново.");
        }
        try {
            writeBytesToUri(context, file.getUri(),
                    content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            try {
                file.delete();
            } catch (Exception ignored) {
                // best effort cleanup
            }
            throw e;
        }
        WriteInfo info = new WriteInfo();
        info.uri = file.getUri().toString();
        info.name = file.getName() == null ? cleanName : file.getName();
        info.size = content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        info.created = true;
        info.diff = diffSummary(null, content);
        return info;
    }

    public static WriteInfo copyFile(Context context, String sourceUriString,
                                     String folderUriString, String newName,
                                     boolean move) throws Exception {
        String sourceValue = normalizeMediaUri(sourceUriString);
        Uri source = Uri.parse(sourceValue);
        String sourceName = displayName(context, source);
        String targetName = newName == null ? "" : newName.trim();
        if (targetName.isEmpty()) targetName = sourceName;
        if (targetName.contains("/") || targetName.contains("\\")) {
            throw new Exception("имя файла не должно содержать путь");
        }
        String resolvedRoot = resolveRoot(context, folderUriString);
        if (resolvedRoot.isEmpty()) {
            throw new Exception("папка не найдена среди разрешённых. Сначала вызовите "
                    + "device_file_roots и передайте folder_uri оттуда без изменений.");
        }
        DocumentFile folder = DocumentFile.fromTreeUri(context, Uri.parse(resolvedRoot));
        if (folder == null || !folder.isDirectory()) {
            throw new Exception("папка недоступна; выберите её в настройках файлов");
        }
        if (!folder.canWrite()) {
            throw new Exception("папка добавлена только для чтения. Удалите её в настройках "
                    + "файлов и добавьте заново с разрешением записи.");
        }
        if (folder.findFile(targetName) != null) {
            throw new Exception("файл с таким именем уже существует в целевой папке");
        }
        String mime = context.getContentResolver().getType(source);
        if (mime == null || mime.isEmpty()) mime = guessMime(targetName);
        DocumentFile target = folder.createFile(mime, targetName);
        if (target == null) {
            throw new Exception("не удалось создать целевой файл; проверьте разрешение на запись");
        }
        long total = 0;
        try (InputStream in = context.getContentResolver().openInputStream(source);
             OutputStream out = context.getContentResolver().openOutputStream(target.getUri(), "w")) {
            if (in == null || out == null) throw new Exception("не удалось открыть файл");
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                total += read;
            }
            out.flush();
        } catch (Exception e) {
            try {
                target.delete();
            } catch (Exception ignored) {
                // best effort cleanup
            }
            throw e;
        }
        WriteInfo info = new WriteInfo();
        info.uri = target.getUri().toString();
        info.name = target.getName() == null ? targetName : target.getName();
        info.size = total;
        info.created = true;
        info.diff = (move ? "Перемещено" : "Скопировано") + " из " + sourceName;
        if (move) {
            boolean deleted = false;
            try {
                DocumentFile sourceDoc = DocumentFile.fromSingleUri(context, source);
                deleted = sourceDoc != null && sourceDoc.delete();
            } catch (Exception ignored) {
                // try the content resolver below
            }
            if (!deleted) {
                try {
                    deleted = context.getContentResolver().delete(source, null, null) > 0;
                } catch (Exception ignored) {
                    // provider does not allow delete
                }
            }
            if (!deleted) {
                throw new Exception("файл скопирован, но источник удалить не удалось: "
                        + sourceName + ". Копия: " + info.uri);
            }
        }
        return info;
    }

    public static WriteInfo moveFile(Context context, String sourceUriString,
                                     String folderUriString, String newName) throws Exception {
        return copyFile(context, sourceUriString, folderUriString, newName, true);
    }

    public static WriteInfo writeText(Context context, String uriString,
                                      String content) throws Exception {
        validateContent(content);
        Uri uri = Uri.parse(uriString);
        String name = displayName(context, uri);
        String mime = context.getContentResolver().getType(uri);
        if (mime == null || mime.isEmpty()) mime = guessMime(name);
        if (!isTextMime(mime, name)) {
            throw new Exception("файл не текстовый: " + name + " (" + mime + ")");
        }
        String oldText = readTextValue(context, uri, MAX_INLINE_READ_BYTES);
        BackupInfo backup = backupFile(context, uri);
        try {
            writeBytesToUri(context, uri,
                    content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            if (backup != null) {
                try {
                    restoreBackup(context, backup.id);
                } catch (Exception ignored) {
                    // original error is more useful
                }
            }
            throw e;
        }
        WriteInfo info = new WriteInfo();
        info.uri = uri.toString();
        info.name = name;
        info.backupId = backup == null ? "" : backup.id;
        info.size = content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        info.diff = diffSummary(oldText, content);
        return info;
    }

    public static BackupInfo deleteFile(Context context, String uriString) throws Exception {
        Uri uri = Uri.parse(uriString);
        DocumentFile file = DocumentFile.fromSingleUri(context, uri);
        if (file == null || !file.exists()) {
            throw new Exception("файл не найден или доступ отозван");
        }
        if (file.isDirectory()) {
            throw new Exception("удаление папок пока не поддерживается");
        }
        BackupInfo backup = backupFile(context, uri);
        if (!file.delete()) {
            throw new Exception("провайдер не разрешил удалить файл");
        }
        return backup;
    }

    public static WriteInfo restoreBackup(Context context, String backupId) throws Exception {
        BackupInfo info = loadBackup(context, backupId);
        if (info == null) throw new Exception("резервная копия не найдена");
        File bin = new File(backupDir(context), info.id + ".bin");
        if (!bin.exists()) throw new Exception("файл резервной копии повреждён");
        byte[] data = readFileBytes(bin);
        try {
            DocumentFile current = DocumentFile.fromSingleUri(context, Uri.parse(info.uri));
            if (current != null && current.exists() && current.length() > 0) {
                backupFile(context, Uri.parse(info.uri));
            }
        } catch (Exception ignored) {
            // the restore can still proceed
        }
        try {
            writeBytesToUri(context, Uri.parse(info.uri), data);
        } catch (Exception first) {
            DocumentFile parent = parentDocument(context, info);
            if (parent == null || !parent.isDirectory()) throw first;
            DocumentFile created = parent.createFile(info.mime, info.name);
            if (created == null) throw first;
            writeBytesToUri(context, created.getUri(), data);
            info.uri = created.getUri().toString();
        }
        WriteInfo result = new WriteInfo();
        result.uri = info.uri;
        result.name = info.name;
        result.size = data.length;
        result.backupId = info.id;
        result.diff = "Восстановлено из резервной копии "
                + info.id + " (" + humanSize(data.length) + ").";
        return result;
    }

    public static List<BackupInfo> listBackups(Context context) {
        List<BackupInfo> result = new ArrayList<>();
        File dir = backupDir(context);
        File[] files = dir.listFiles();
        if (files == null) return result;
        for (File file : files) {
            String name = file.getName();
            if (!name.endsWith(".json")) continue;
            String id = name.substring(0, name.length() - 5);
            BackupInfo info = loadBackup(context, id);
            if (info != null) result.add(info);
        }
        result.sort(Comparator.comparingLong((BackupInfo b) -> b.createdAt).reversed());
        return result;
    }

    private static BackupInfo backupFile(Context context, Uri uri) throws Exception {
        String name = displayName(context, uri);
        String mime = context.getContentResolver().getType(uri);
        if (mime == null || mime.isEmpty()) mime = guessMime(name);
        byte[] data = readBytes(context, uri, MAX_BACKUP_BYTES);
        String id = "bak_" + System.currentTimeMillis() + "_"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        File dir = backupDir(context);
        try (FileOutputStream out = new FileOutputStream(new File(dir, id + ".bin"))) {
            out.write(data);
        }
        BackupInfo info = new BackupInfo();
        info.id = id;
        info.uri = uri.toString();
        info.name = name;
        info.mime = mime;
        info.treeUri = treeUriOf(info.uri);
        info.createdAt = System.currentTimeMillis();
        info.size = data.length;
        JSONObject meta = new JSONObject();
        meta.put("id", id);
        meta.put("uri", info.uri);
        meta.put("name", info.name);
        meta.put("mime", info.mime);
        meta.put("treeUri", info.treeUri);
        meta.put("createdAt", info.createdAt);
        meta.put("size", info.size);
        try (FileOutputStream out = new FileOutputStream(new File(dir, id + ".json"))) {
            out.write(meta.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        pruneBackups(context);
        return info;
    }

    private static BackupInfo loadBackup(Context context, String backupId) {
        if (backupId == null || backupId.isEmpty()) return null;
        String id = backupId.replaceAll("[^a-zA-Z0-9_-]", "");
        File file = new File(backupDir(context), id + ".json");
        if (!file.exists()) return null;
        try {
            byte[] data = readFileBytes(file);
            JSONObject object = new JSONObject(new String(data,
                    java.nio.charset.StandardCharsets.UTF_8));
            BackupInfo info = new BackupInfo();
            info.id = object.optString("id", id);
            info.uri = object.optString("uri", "");
            info.name = object.optString("name", "file");
            info.mime = object.optString("mime", "application/octet-stream");
            info.treeUri = object.optString("treeUri", "");
            info.createdAt = object.optLong("createdAt", 0);
            info.size = object.optLong("size", 0);
            return info.uri.isEmpty() ? null : info;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static DocumentFile parentDocument(Context context, BackupInfo info) {
        try {
            DocumentFile target = DocumentFile.fromSingleUri(context, Uri.parse(info.uri));
            if (target != null) {
                DocumentFile parent = target.getParentFile();
                if (parent != null && parent.isDirectory()) return parent;
            }
        } catch (Exception ignored) {
            // fall back to stored tree URI
        }
        if (!info.treeUri.isEmpty()) {
            try {
                DocumentFile tree = DocumentFile.fromTreeUri(context, Uri.parse(info.treeUri));
                if (tree != null && tree.isDirectory()) return tree;
            } catch (Exception ignored) {
                // unavailable
            }
        }
        return null;
    }

    private static void pruneBackups(Context context) {
        List<BackupInfo> backups = listBackups(context);
        if (backups.size() <= MAX_BACKUPS) return;
        File dir = backupDir(context);
        for (int i = MAX_BACKUPS; i < backups.size(); i++) {
            BackupInfo info = backups.get(i);
            try {
                new File(dir, info.id + ".bin").delete();
                new File(dir, info.id + ".json").delete();
            } catch (Exception ignored) {
                // best effort
            }
        }
    }

    private static void validateContent(String content) throws Exception {
        if (content == null) throw new Exception("не указано содержимое файла");
        long size = content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        if (size > MAX_WRITE_BYTES) {
            throw new Exception("текст больше " + humanSize(MAX_WRITE_BYTES));
        }
    }

    private static String diffSummary(String oldText, String newText) {
        String newValue = newText == null ? "" : newText;
        if (oldText == null) {
            return "Новое содержимое: " + humanSize(newValue.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8).length)
                    + ", строк: " + countLines(newValue);
        }
        String oldValue = oldText;
        String[] oldLines = oldValue.split("\n", -1);
        String[] newLines = newValue.split("\n", -1);
        int min = Math.min(oldLines.length, newLines.length);
        int prefix = 0;
        while (prefix < min && oldLines[prefix].equals(newLines[prefix])) prefix++;
        int suffix = 0;
        while (suffix < min - prefix
                && oldLines[oldLines.length - 1 - suffix].equals(
                newLines[newLines.length - 1 - suffix])) {
            suffix++;
        }
        int removed = oldLines.length - prefix - suffix;
        int added = newLines.length - prefix - suffix;
        StringBuilder out = new StringBuilder();
        out.append("Было/стало: ").append(oldLines.length).append(" → ")
                .append(newLines.length).append(" строк, изменения: -")
                .append(removed).append(" / +").append(added);
        if (removed == 0 && added == 0) {
            out.append("\nСодержимое не изменилось.");
            return out.toString();
        }
        int from = Math.max(0, prefix - 2);
        int oldTo = Math.min(oldLines.length, prefix + removed + 2);
        int newTo = Math.min(newLines.length, prefix + added + 2);
        out.append("\n--- было");
        for (int i = from; i < oldTo; i++) {
            out.append("\n- ").append(truncate(oldLines[i], 160));
        }
        out.append("\n+++ станет");
        for (int i = from; i < newTo; i++) {
            out.append("\n+ ").append(truncate(newLines[i], 160));
        }
        return truncate(out.toString(), 1400);
    }

    private static int countLines(String text) {
        if (text == null || text.isEmpty()) return 0;
        return text.split("\n", -1).length;
    }

    private static String readTextValue(Context context, Uri uri, long max) {
        try {
            String name = displayName(context, uri);
            String mime = context.getContentResolver().getType(uri);
            if (mime == null || mime.isEmpty()) mime = guessMime(name);
            if (!isTextMime(mime, name)) return null;
            long size = sizeOf(context, uri);
            if (size > max) return null;
            byte[] data = readBytes(context, uri, max);
            return new String(data, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static byte[] readBytes(Context context, Uri uri, long max) throws Exception {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new Exception("нет доступа к файлу");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            long total = 0;
            int read;
            while ((read = is.read(buffer)) > 0) {
                total += read;
                if (total > max) throw new Exception("файл больше " + humanSize(max));
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static void writeBytesToUri(Context context, Uri uri, byte[] data) throws Exception {
        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new Exception("не удалось открыть файл для записи");
            out.write(data);
            out.flush();
        }
    }

    private static byte[] readFileBytes(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private static File backupDir(Context context) {
        File dir = new File(context.getFilesDir(), BACKUP_DIR);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static String treeUriOf(String uri) {
        if (uri == null) return "";
        int index = uri.indexOf("/document/");
        return index > 0 ? uri.substring(0, index) : "";
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        if (value.length() <= max) return value;
        return value.substring(0, max) + "…";
    }
}
