package com.opencode.voice;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.provider.DocumentsContract;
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
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Local file access for the built-in file tool. Search covers MediaStore and
 * folders explicitly granted by the user through the system folder picker.
 */
public final class FileTools {
    public static final long MAX_SEND_BYTES = 200L * 1024L * 1024L;
    public static final long MAX_INLINE_READ_BYTES = 256L * 1024L;
    private static final int MAX_VISION_EDGE = 1568;
    private static final long MAX_VISION_BYTES = 1_500_000L;
    private static final int[] VISION_JPEG_QUALITY = {88, 80, 70, 60};
    private static final String PREFS = "opencode_voice_files";
    private static final String KEY_ROOTS = "roots";

    public static class FoundFile {
        public String uri;
        public String name;
        public String mime;
        public long size;
        public long dateAdded;
        public long dateModified;
        public long durationMs;
        public int width;
        public int height;
        public String folder = "";
        public String source;
    }

    public static class SearchFilter {
        public String query = "";
        public String kind = "any";
        public String folder = "";
        public String from = "";
        public String to = "";
        public String dateField = "added";
        public String sort = "newest";
        public int limit = 10;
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

    public static List<FoundFile> search(Context context, SearchFilter filter) {
        SearchFilter f = filter == null ? new SearchFilter() : filter;
        String kind = normalizeKind(f.kind);
        String sort = normalizeSort(f.sort);
        int max = Math.max(1, Math.min(50, f.limit));
        int fetch = Math.max(max * 2, max);
        long fromMs = parseDate(f.from, false);
        long toMs = parseDate(f.to, true);
        String needle = f.query == null ? "" : f.query.trim();
        String folder = normalizeFolder(f.folder);
        List<FoundFile> result = new ArrayList<>();
        LinkedHashMap<String, Boolean> seen = new LinkedHashMap<>();
        queryMediaStore(context, f, kind, needle, folder, fromMs, toMs,
                sort, max, result, seen);
        for (String root : roots(context)) {
            if (result.size() >= fetch) break;
            searchTreeFiltered(context, Uri.parse(root), f, kind, needle, folder,
                    fromMs, toMs, sort, max, result, seen);
        }
        sortResults(result, sort, "modified".equalsIgnoreCase(f.dateField));
        if (result.size() > max) {
            return new ArrayList<>(result.subList(0, max));
        }
        return result;
    }

    private static void queryMediaStore(Context context, SearchFilter filter,
                                        String kind, String needle, String folder,
                                        long fromMs, long toMs, String sort,
                                        int fetch, List<FoundFile> result,
                                        LinkedHashMap<String, Boolean> seen) {
        boolean video = "video".equals(kind) || "screen_recording".equals(kind);
        boolean image = "image".equals(kind) || "screenshot".equals(kind);
        boolean audio = "audio".equals(kind);
        Uri collection = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : image ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                : audio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
        List<String> projection = new ArrayList<>();
        projection.add(MediaStore.MediaColumns._ID);
        projection.add(MediaStore.MediaColumns.DISPLAY_NAME);
        projection.add(MediaStore.MediaColumns.MIME_TYPE);
        projection.add(MediaStore.MediaColumns.SIZE);
        projection.add(MediaStore.MediaColumns.DATE_ADDED);
        projection.add(MediaStore.MediaColumns.DATE_MODIFIED);
        projection.add(MediaStore.MediaColumns.RELATIVE_PATH);
        if (video) {
            projection.add(MediaStore.Video.VideoColumns.DURATION);
            projection.add(MediaStore.Video.VideoColumns.WIDTH);
            projection.add(MediaStore.Video.VideoColumns.HEIGHT);
        } else if (image) {
            projection.add(MediaStore.Images.ImageColumns.WIDTH);
            projection.add(MediaStore.Images.ImageColumns.HEIGHT);
        } else if (audio) {
            projection.add(MediaStore.Audio.AudioColumns.DURATION);
        }

        String needleLower = needle.toLowerCase(Locale.ROOT);
        boolean unicodeQuery = !needle.isEmpty() && !isAscii(needle);
        List<String> parts = new ArrayList<>();
        List<String> args = new ArrayList<>();
        parts.add(MediaStore.MediaColumns.IS_PENDING + "=0");
        if (!needle.isEmpty() && !unicodeQuery) {
            parts.add(MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? ESCAPE '\\'");
            args.add("%" + escapeLike(needle) + "%");
        }
        if (!folder.isEmpty()) {
            String escaped = escapeLike(folder);
            parts.add("(" + MediaStore.MediaColumns.RELATIVE_PATH + " = ? OR "
                    + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? ESCAPE '\\' OR "
                    + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? ESCAPE '\\' OR "
                    + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? ESCAPE '\\')");
            args.add(folder);
            args.add("%/" + escaped + "/%");
            args.add(escaped + "/%");
            args.add("%/" + escaped);
        }
        if (fromMs >= 0) {
            parts.add(dateColumn(filter) + " >= ?");
            args.add(String.valueOf(fromMs / 1000L));
        }
        if (toMs >= 0) {
            parts.add(dateColumn(filter) + " < ?");
            args.add(String.valueOf(toMs / 1000L));
        }
        String kindSelection = kindSelection(kind);
        if (!kindSelection.isEmpty()) {
            parts.add(kindSelection);
            for (String value : kindArgs(kind)) args.add(value);
        }
        String selection = String.join(" AND ", parts);
        String order;
        if ("oldest".equals(sort)) {
            order = dateColumn(filter) + " ASC";
        } else if ("name".equals(sort)) {
            order = MediaStore.MediaColumns.DISPLAY_NAME + " ASC";
        } else if ("size_desc".equals(sort)) {
            order = MediaStore.MediaColumns.SIZE + " DESC";
        } else if ("size_asc".equals(sort)) {
            order = MediaStore.MediaColumns.SIZE + " ASC";
        } else {
            order = dateColumn(filter) + " DESC";
        }
        try (Cursor cursor = context.getContentResolver().query(collection,
                projection.toArray(new String[0]), selection,
                args.isEmpty() ? null : args.toArray(new String[0]),
                order)) {
            if (cursor == null) return;
            int idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID);
            int nameColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
            int mimeColumn = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE);
            int sizeColumn = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE);
            int addedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED);
            int modifiedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
            int pathColumn = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH);
            int durationColumn = -1;
            if (video) {
                durationColumn = cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION);
            } else if (audio) {
                durationColumn = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.DURATION);
            }
            int widthColumn = -1;
            if (video) {
                widthColumn = cursor.getColumnIndex(MediaStore.Video.VideoColumns.WIDTH);
            } else if (image) {
                widthColumn = cursor.getColumnIndex(MediaStore.Images.ImageColumns.WIDTH);
            }
            int heightColumn = -1;
            if (video) {
                heightColumn = cursor.getColumnIndex(MediaStore.Video.VideoColumns.HEIGHT);
            } else if (image) {
                heightColumn = cursor.getColumnIndex(MediaStore.Images.ImageColumns.HEIGHT);
            }
            while (cursor.moveToNext()) {
                String name = nameColumn >= 0 ? cursor.getString(nameColumn) : "";
                if (name == null || name.isEmpty()) continue;
                if (unicodeQuery && !name.toLowerCase(Locale.ROOT).contains(needleLower)) {
                    continue;
                }
                long id = cursor.getLong(idColumn);
                long size = sizeColumn >= 0 ? cursor.getLong(sizeColumn) : 0;
                String key = name.toLowerCase(Locale.ROOT) + "|" + size;
                if (seen.containsKey(key)) continue;
                seen.put(key, true);
                FoundFile file = new FoundFile();
                file.uri = ContentUris.withAppendedId(collection, id).toString();
                file.name = name;
                file.mime = mimeColumn >= 0 && !cursor.isNull(mimeColumn)
                        ? cursor.getString(mimeColumn) : "application/octet-stream";
                file.size = size;
                file.dateAdded = addedColumn >= 0 ? cursor.getLong(addedColumn) * 1000L : 0;
                file.dateModified = modifiedColumn >= 0
                        ? cursor.getLong(modifiedColumn) * 1000L : 0;
                String path = pathColumn >= 0 && !cursor.isNull(pathColumn)
                        ? cursor.getString(pathColumn) : "";
                file.folder = path == null ? "" : path.replaceAll("/+$", "");
                if (durationColumn >= 0) file.durationMs = cursor.getLong(durationColumn);
                if (widthColumn >= 0) file.width = cursor.getInt(widthColumn);
                if (heightColumn >= 0) file.height = cursor.getInt(heightColumn);
                file.source = "Медиатека";
                result.add(file);
                if (result.size() >= fetch) break;
            }
        } catch (Exception ignored) {
            // provider unavailable or permission missing
        }
    }

    private static String dateColumn(SearchFilter filter) {
        return "modified".equalsIgnoreCase(filter.dateField)
                ? MediaStore.MediaColumns.DATE_MODIFIED
                : MediaStore.MediaColumns.DATE_ADDED;
    }

    private static String normalizeKind(String value) {
        String kind = value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replace(' ', '_').replace('-', '_');
        switch (kind) {
            case "image":
            case "photo":
            case "picture":
                return "image";
            case "video":
                return "video";
            case "audio":
            case "music":
                return "audio";
            case "document":
            case "doc":
            case "pdf":
                return "document";
            case "text":
                return "text";
            case "archive":
            case "zip":
                return "archive";
            case "apk":
                return "apk";
            case "screenshot":
            case "screenshots":
                return "screenshot";
            case "screen_recording":
            case "screenrecordings":
                return "screen_recording";
            default:
                return "any";
        }
    }

    private static String normalizeSort(String value) {
        String sort = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        switch (sort) {
            case "oldest":
            case "name":
            case "size_desc":
            case "size_asc":
                return sort;
            default:
                return "newest";
        }
    }

    private static String kindSelection(String kind) {
        switch (kind) {
            case "screenshot":
                return "(" + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'image/%' AND ("
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                        + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?))";
            case "screen_recording":
                return "(" + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'video/%' AND ("
                        + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? OR "
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?))";
            case "document":
                return "(" + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'text/%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'application/pdf%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'application/msword%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'application/vnd.openxmlformats%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'application/vnd.ms-%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'application/rtf%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'text/csv%')";
            case "text":
                return "(" + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'text/%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'application/json%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'application/xml%')";
            case "archive":
                return "(" + MediaStore.MediaColumns.MIME_TYPE + " LIKE '%zip%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE '%rar%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE '%7z%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE '%tar%' OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " LIKE '%gzip%')";
            case "apk":
                return MediaStore.MediaColumns.MIME_TYPE
                        + "='application/vnd.android.package-archive'";
            default:
                return "";
        }
    }

    private static List<String> kindArgs(String kind) {
        List<String> args = new ArrayList<>();
        if ("screenshot".equals(kind)) {
            args.add("%Screenshot%");
            args.add("%Скриншот%");
            args.add("%Screenshots%");
        } else if ("screen_recording".equals(kind)) {
            args.add("%Screen recordings%");
            args.add("%Screen_Recording%");
            args.add("%Screen Recorder%");
            args.add("%Screenrecorder%");
            args.add("%Screen Capture%");
            args.add("%Screen_record%");
            args.add("%Screen_Touch_Recording%");
            args.add("%Запись экрана%");
        }
        return args;
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static boolean isAscii(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) > 0x7F) return false;
        }
        return true;
    }

    private static long parseDate(String value, boolean endOfDay) {
        if (value == null || value.trim().isEmpty()) return -1;
        String text = value.trim().replace('T', ' ');
        if (text.endsWith("Z")) text = text.substring(0, text.length() - 1);
        String[] patterns = {"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd"};
        for (String pattern : patterns) {
            try {
                SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
                format.setLenient(false);
                format.setTimeZone(TimeZone.getDefault());
                Date date = format.parse(text);
                if (date == null) continue;
                long ms = date.getTime();
                if (endOfDay && pattern.equals("yyyy-MM-dd")) ms += 24L * 60L * 60L * 1000L;
                return ms;
            } catch (Exception ignored) {
                // try next format
            }
        }
        return -1;
    }

    private static final String[] SAF_PROJECTION = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
    };

    private static void searchTreeFiltered(Context context, Uri rootUri,
                                           SearchFilter filter, String kind,
                                           String needle, String folder,
                                           long fromMs, long toMs, String sort,
                                           int fetch, List<FoundFile> result,
                                           LinkedHashMap<String, Boolean> seen) {
        try {
            DocumentFile root = DocumentFile.fromTreeUri(context, rootUri);
            if (root == null || !root.isDirectory()) return;
            String rootDocId = DocumentsContract.getTreeDocumentId(rootUri);
            ArrayDeque<String> dirs = new ArrayDeque<>();
            Set<String> queued = new LinkedHashSet<>();
            dirs.add(rootDocId);
            queued.add(rootDocId);
            int visited = 0;
            String needleLower = needle.toLowerCase(Locale.ROOT);
            while (!dirs.isEmpty() && result.size() < fetch && visited < 5000) {
                String parentId = dirs.removeFirst();
                Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                        rootUri, parentId);
                try (Cursor cursor = context.getContentResolver().query(childrenUri,
                        SAF_PROJECTION, null, null, null)) {
                    if (cursor == null) continue;
                    int idColumn = cursor.getColumnIndex(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID);
                    int nameColumn = cursor.getColumnIndex(
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                    int mimeColumn = cursor.getColumnIndex(
                            DocumentsContract.Document.COLUMN_MIME_TYPE);
                    int modifiedColumn = cursor.getColumnIndex(
                            DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                    int sizeColumn = cursor.getColumnIndex(
                            DocumentsContract.Document.COLUMN_SIZE);
                    if (idColumn < 0) continue;
                    while (cursor.moveToNext() && result.size() < fetch
                            && visited < 5000) {
                        String docId = cursor.isNull(idColumn)
                                ? "" : cursor.getString(idColumn);
                        if (docId == null || docId.isEmpty()) continue;
                        visited++;
                        String mime = mimeColumn >= 0 && !cursor.isNull(mimeColumn)
                                ? cursor.getString(mimeColumn) : "";
                        if (mime == null) mime = "";
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                            if (queued.add(docId)) dirs.addLast(docId);
                            continue;
                        }
                        String name = nameColumn >= 0 && !cursor.isNull(nameColumn)
                                ? cursor.getString(nameColumn) : "";
                        if (name == null || name.isEmpty()) continue;
                        String lowerName = name.toLowerCase(Locale.ROOT);
                        if (!needle.isEmpty() && !lowerName.contains(needleLower)) {
                            continue;
                        }
                        String resolvedMime = mime.isEmpty() ? guessMime(name) : mime;
                        Uri docUri = DocumentsContract.buildDocumentUriUsingTree(
                                rootUri, docId);
                        String decodedPath = Uri.decode(docUri.toString());
                        String lowerPath = decodedPath.toLowerCase(Locale.ROOT);
                        if (!folder.isEmpty() && !folderMatchesPath(folder, decodedPath)) {
                            continue;
                        }
                        if (!kindMatches(kind, lowerName, lowerPath, resolvedMime)) {
                            continue;
                        }
                        long modified = modifiedColumn >= 0
                                && !cursor.isNull(modifiedColumn)
                                ? cursor.getLong(modifiedColumn) : 0;
                        // SAF has no separate created date; use lastModified
                        // for both date filters.
                        long date = modified;
                        if (fromMs >= 0 && (date <= 0 || date < fromMs)) continue;
                        if (toMs >= 0 && (date <= 0 || date >= toMs)) continue;
                        long size = sizeColumn >= 0 && !cursor.isNull(sizeColumn)
                                ? cursor.getLong(sizeColumn) : 0;
                        String key = lowerName + "|" + size;
                        if (seen.containsKey(key)) continue;
                        seen.put(key, true);
                        FoundFile found = new FoundFile();
                        found.uri = docUri.toString();
                        found.name = name;
                        found.mime = resolvedMime;
                        found.size = size;
                        found.dateAdded = modified;
                        found.dateModified = modified;
                        found.folder = relativeFolder(decodedPath);
                        found.source = "Папка доступа";
                        result.add(found);
                    }
                }
            }
        } catch (Exception ignored) {
            // revoked or unavailable tree
        }
    }

    private static boolean kindMatches(String kind, String lowerName, String lowerPath,
                                       String mime) {
        String type = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        switch (kind) {
            case "video":
                return type.startsWith("video/");
            case "audio":
                return type.startsWith("audio/");
            case "image":
                return type.startsWith("image/");
            case "screenshot":
                return type.startsWith("image/")
                        && (lowerName.contains("screenshot")
                        || lowerName.contains("скриншот")
                        || lowerName.contains("screen_shot")
                        || lowerPath.contains("screenshots")
                        || lowerPath.contains("скриншот"));
            case "screen_recording":
                return type.startsWith("video/")
                        && isScreenRecordingName(lowerName, lowerPath);
            case "text":
                return type.startsWith("text/") || type.contains("json")
                        || type.contains("xml");
            case "document":
                return type.startsWith("text/") || type.contains("pdf")
                        || type.contains("word") || type.contains("document")
                        || type.contains("sheet") || type.contains("presentation")
                        || type.contains("opendocument") || type.contains("rtf")
                        || type.contains("csv");
            case "archive":
                return type.contains("zip") || type.contains("rar")
                        || type.contains("7z") || type.contains("tar")
                        || type.contains("gzip");
            case "apk":
                return type.contains("android.package-archive")
                        || lowerName.endsWith(".apk");
            default:
                return true;
        }
    }

    private static String normalizeFolder(String value) {
        String folder = value == null ? "" : value.trim().replace('\\', '/');
        folder = folder.replaceAll("/+", "/");
        if (folder.startsWith("/")) folder = folder.substring(1);
        while (folder.endsWith("/") && folder.length() > 1) {
            folder = folder.substring(0, folder.length() - 1);
        }
        return folder;
    }

    private static boolean folderMatchesPath(String folder, String decodedPath) {
        String target = folder.toLowerCase(Locale.ROOT);
        String path = decodedPath == null ? "" : decodedPath.toLowerCase(Locale.ROOT);
        return path.contains("/" + target + "/")
                || path.endsWith("/" + target)
                || path.contains(":" + target + "/")
                || path.contains(target + "/");
    }

    private static String relativeFolder(String decodedUri) {
        if (decodedUri == null || decodedUri.isEmpty()) return "";
        String marker = "/document/";
        int index = decodedUri.lastIndexOf(marker);
        if (index >= 0) {
            String rest = decodedUri.substring(index + marker.length());
            int slash = rest.lastIndexOf('/');
            if (slash > 0) rest = rest.substring(0, slash);
            int colon = rest.indexOf(':');
            if (colon >= 0) rest = rest.substring(colon + 1);
            return rest;
        }
        int slash = decodedUri.lastIndexOf('/');
        return slash > 0 ? decodedUri.substring(0, slash) : "";
    }

    private static boolean isScreenRecordingName(String lowerName, String lowerPath) {
        String[] patterns = {
                "screen_recording", "screen recording", "screen_recorder",
                "screenrecorder", "screen capture", "screen_record",
                "screen_touch_recording", "запись экрана", "screen records"
        };
        for (String pattern : patterns) {
            if (lowerName.contains(pattern) || lowerPath.contains(pattern)) return true;
        }
        return false;
    }

    private static void sortResults(List<FoundFile> result, String sort,
                                    boolean modified) {
        if ("oldest".equals(sort)) {
            result.sort((a, b) -> Long.compare(dateOf(a, modified), dateOf(b, modified)));
        } else if ("name".equals(sort)) {
            result.sort((a, b) -> String.CASE_INSENSITIVE_ORDER
                    .compare(a.name == null ? "" : a.name,
                            b.name == null ? "" : b.name));
        } else if ("size_desc".equals(sort)) {
            result.sort((a, b) -> Long.compare(b.size, a.size));
        } else if ("size_asc".equals(sort)) {
            result.sort((a, b) -> Long.compare(a.size, b.size));
        } else {
            result.sort((a, b) -> Long.compare(dateOf(b, modified), dateOf(a, modified)));
        }
    }

    private static long dateOf(FoundFile file, boolean modified) {
        long value = modified ? file.dateModified : file.dateAdded;
        return value > 0 ? value : file.dateModified;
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
        if (DocumentIO.isLegacyDoc(name, mime)) {
            return "Файл .doc не поддерживается. Сохраните его как .docx и повторите.";
        }
        if (DocumentIO.isReadable(name, mime)) {
            try (InputStream is = resolver.openInputStream(uri)) {
                String text = DocumentIO.read(context, is, name, mime, DocumentIO.MAX_READ_CHARS);
                return "Файл: " + name + " (" + mime + ")\n\n" + text;
            } catch (Exception e) {
                return "TOOL_ERROR: не удалось прочитать " + name
                        + ": " + (e.getMessage() == null ? e.toString() : e.getMessage());
            }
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
        return readImage(context, uriString, false);
    }

    public static VisionAttachment readImage(Context context, String uriString,
                                             boolean resize) throws Exception {
        uriString = normalizeMediaUri(uriString);
        Uri uri = Uri.parse(uriString);
        String name = displayName(context, uri);
        String mime = context.getContentResolver().getType(uri);
        if (mime == null || mime.isEmpty()) mime = imageMimeFromName(name);
        if (mime == null || !mime.toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw new Exception("файл не является изображением");
        }
        long originalSize = sizeOf(context, uri);
        if (originalSize <= 0 && "file".equalsIgnoreCase(uri.getScheme())) {
            try {
                File file = new File(uri.getPath() == null ? "" : uri.getPath());
                originalSize = file.length();
            } catch (Exception ignored) {
                // keep zero
            }
        }
        if (originalSize > 40L * 1024L * 1024L) {
            throw new Exception("изображение больше 40 МБ");
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new Exception("нет доступа к изображению");
            BitmapFactory.decodeStream(is, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new Exception("формат изображения не поддерживается: " + name);
        }
        if (!resize) {
            byte[] original = readBytes(context, uri, 40L * 1024L * 1024L);
            return new VisionAttachment(name, mime, original, "",
                    bounds.outWidth, bounds.outHeight, originalSize, false);
        }

        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2)
                >= MAX_VISION_EDGE) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new Exception("нет доступа к изображению");
            decoded = BitmapFactory.decodeStream(is, null, options);
        }
        if (decoded == null) {
            throw new Exception("не удалось декодировать изображение: " + name);
        }

        int orientation = readOrientation(context, uri);
        Bitmap oriented = applyOrientation(decoded, orientation);
        if (oriented != decoded) decoded.recycle();

        Bitmap scaled = scaleToVisionLimit(oriented);
        if (scaled != oriented) oriented.recycle();

        byte[] compressed = compressForVision(scaled);
        int width = scaled.getWidth();
        int height = scaled.getHeight();
        scaled.recycle();
        if (compressed == null || compressed.length == 0) {
            throw new Exception("не удалось сжать изображение: " + name);
        }
        boolean resized = compressed.length < originalSize
                || width != bounds.outWidth || height != bounds.outHeight;
        return new VisionAttachment(name, "image/jpeg", compressed, "",
                width, height, originalSize, resized);
    }

    private static String imageMimeFromName(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".bmp")) return "image/bmp";
        if (lower.endsWith(".heic") || lower.endsWith(".heif")) return "image/heic";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        return "";
    }

    private static int readOrientation(Context context, Uri uri) {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) return ExifInterface.ORIENTATION_NORMAL;
            ExifInterface exif = new ExifInterface(is);
            return exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
        } catch (Exception ignored) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private static Bitmap applyOrientation(Bitmap bitmap, int orientation) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.postRotate(90);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.postRotate(180);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.postRotate(270);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.postScale(1f, -1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.postRotate(90);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.postRotate(270);
                matrix.postScale(-1f, 1f);
                break;
            default:
                return bitmap;
        }
        try {
            Bitmap transformed = Bitmap.createBitmap(bitmap, 0, 0,
                    bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            return transformed == null ? bitmap : transformed;
        } catch (Exception ignored) {
            return bitmap;
        }
    }

    private static Bitmap scaleToVisionLimit(Bitmap bitmap) {
        int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (max <= MAX_VISION_EDGE) return bitmap;
        float scale = MAX_VISION_EDGE / (float) max;
        int width = Math.max(1, Math.round(bitmap.getWidth() * scale));
        int height = Math.max(1, Math.round(bitmap.getHeight() * scale));
        return Bitmap.createScaledBitmap(bitmap, width, height, true);
    }

    private static byte[] compressForVision(Bitmap bitmap) {
        Bitmap current = bitmap;
        int width = current.getWidth();
        int height = current.getHeight();
        for (int pass = 0; pass < 3; pass++) {
            Bitmap output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(output);
            canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(current, 0, 0, null);
            for (int quality : VISION_JPEG_QUALITY) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                output.compress(Bitmap.CompressFormat.JPEG, quality, out);
                byte[] bytes = out.toByteArray();
                if (bytes.length > 0 && bytes.length <= MAX_VISION_BYTES) {
                    output.recycle();
                    if (current != bitmap) current.recycle();
                    return bytes;
                }
            }
            output.recycle();
            width = Math.max(1, Math.round(width * 0.75f));
            height = Math.max(1, Math.round(height * 0.75f));
            Bitmap smaller = Bitmap.createScaledBitmap(current, width, height, true);
            if (current != bitmap) current.recycle();
            current = smaller;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        current.compress(Bitmap.CompressFormat.JPEG, 50, out);
        if (current != bitmap) current.recycle();
        return out.toByteArray();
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
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            String last = uri.getLastPathSegment();
            return last == null || last.isEmpty() ? "file" : last;
        }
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
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            String path = uri.getPath();
            if (path != null && !path.isEmpty()) {
                try {
                    File file = new File(path);
                    if (file.exists()) return file.length();
                } catch (Exception ignored) {
                    // fall back to zero
                }
            }
            return 0;
        }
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

    /**
     * device_file_read accepts the terminal workspace as local file:// URIs
     * (for screenshots and other files produced by the agent shell) while
     * keeping app-private files off-limits to the model.
     */
    public static boolean isAllowedDeviceFileUri(Context context, String uriString) {
        if (context == null || uriString == null) return false;
        Uri uri;
        try {
            uri = Uri.parse(uriString.trim());
        } catch (Exception ignored) {
            return false;
        }
        if (!"file".equalsIgnoreCase(uri.getScheme())) return true;
        String path = uri.getPath();
        if (path == null || path.isEmpty()) return false;
        try {
            String root = TerminalPreferences.workspace(context).getCanonicalPath();
            String canonical = new File(path).getCanonicalPath();
            return canonical.equals(root)
                    || canonical.startsWith(root + File.separator);
        } catch (Exception ignored) {
            return false;
        }
    }

    public static String mimeOf(Context context, String uriString) {
        if (context == null || uriString == null) return "";
        String normalized = normalizeMediaUri(uriString.trim());
        Uri uri = Uri.parse(normalized);
        String mime = null;
        try {
            mime = context.getContentResolver().getType(uri);
        } catch (Exception ignored) {
            // local files have no provider MIME
        }
        if (mime == null || mime.isEmpty()) {
            String name = displayName(context, uri);
            String imageMime = imageMimeFromName(name);
            mime = imageMime.isEmpty() ? guessMime(name) : imageMime;
        }
        return mime == null ? "" : mime;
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
        String documentMime = DocumentIO.mimeForName(name);
        if (!"application/octet-stream".equals(documentMime)) return documentMime;
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".txt") || lower.endsWith(".log")) return "text/plain";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".csv")) return "text/csv";
        if (lower.endsWith(".md")) return "text/markdown";
        if (lower.endsWith(".xml")) return "text/xml";
        if (lower.endsWith(".docx") || lower.endsWith(".docm")) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if (lower.endsWith(".doc")) return "application/msword";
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
        String mime = DocumentIO.mimeForName(cleanName);
        boolean structured = DocumentIO.isWritable(cleanName, mime);
        if (!structured && DocumentIO.canCreateText(cleanName)) {
            mime = "text/plain";
        }
        if (!structured && !"text/plain".equals(mime)) {
            throw new Exception("формат не поддерживается для создания: " + cleanName
                    + ". Используйте текст, DOCX, XLSX, PDF, HTML или RTF.");
        }
        byte[] data = structured
                ? DocumentIO.bytesFor(context, cleanName, mime, content)
                : content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        DocumentFile file = folder.createFile(mime, cleanName);
        if (file == null) {
            throw new Exception("не удалось создать файл. Проверьте, что папка добавлена "
                    + "с разрешением на запись: удалите её в настройках файлов и добавьте заново.");
        }
        try {
            writeBytesToUri(context, file.getUri(), data);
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
        info.size = data.length;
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
        if (!DocumentIO.isWritable(name, mime) && !isTextMime(mime, name)) {
            throw new Exception("формат не поддерживается для записи: " + name + " (" + mime + ")");
        }
        String oldText = readTextValue(context, uri, MAX_INLINE_READ_BYTES);
        byte[] data = DocumentIO.isWritable(name, mime)
                ? DocumentIO.bytesFor(context, name, mime, content)
                : content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        BackupInfo backup = backupFile(context, uri);
        try {
            writeBytesToUri(context, uri, data);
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
        info.size = data.length;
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
            if (DocumentIO.isReadable(name, mime)) {
                try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                    if (is == null) return null;
                    return DocumentIO.read(context, is, name, mime, (int) Math.min(max, 100_000));
                }
            }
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
