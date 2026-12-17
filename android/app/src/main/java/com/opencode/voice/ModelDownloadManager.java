package com.opencode.voice;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Resumable, checksum-verified downloader for the offline Vosk, GigaAM,
 * Silero and Piper models. Runs on a background thread and keeps progress
 * available across Settings activity recreation.
 */
public final class ModelDownloadManager {
    public enum State { IDLE, RUNNING, EXTRACTING, FAILED }

    public interface Listener {
        void onModelDownloadChanged();
    }

    private static final ModelDownloadManager INSTANCE = new ModelDownloadManager();
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final long NOTIFY_INTERVAL_MS = 120L;
    private static final long MAX_ZIP_ENTRY_BYTES = 120L * 1024 * 1024;

    private final Object lock = new Object();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private volatile State state = State.IDLE;
    private volatile long progressBytes;
    private volatile long totalBytes;
    private volatile String currentLabel = "";
    private volatile String errorMessage = "";
    private volatile boolean running;
    private volatile boolean cancelRequested;
    private volatile boolean deleteAfterCancel;
    private volatile File currentPart;
    private long lastNotifyAt;

    private ModelDownloadManager() {
    }

    public static ModelDownloadManager get() {
        return INSTANCE;
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        if (listener != null) listeners.remove(listener);
    }

    public State getState() {
        return state;
    }

    public boolean isRunning() {
        return running;
    }

    public long getProgressBytes() {
        return progressBytes;
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public String getCurrentLabel() {
        return currentLabel;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public int getPercent() {
        long total = totalBytes;
        if (total <= 0L) return 0;
        long done = Math.max(0L, Math.min(total, progressBytes));
        return (int) (done * 100L / total);
    }

    public void start(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        synchronized (lock) {
            if (running) return;
            running = true;
            cancelRequested = false;
            deleteAfterCancel = false;
            errorMessage = "";
            progressBytes = 0L;
            totalBytes = 0L;
            currentLabel = "";
            currentPart = null;
            lastNotifyAt = 0L;
            state = State.RUNNING;
            Thread worker = new Thread(() -> runDownload(app), "model-download");
            worker.setDaemon(false);
            worker.start();
        }
        notifyChanged();
    }

    /** Stops an active download and removes only the unfinished current file. */
    public void cancel(Context context) {
        boolean stopped = false;
        synchronized (lock) {
            if (running) {
                cancelRequested = true;
                stopped = true;
            }
        }
        if (stopped) notifyChanged();
    }

    /**
     * Deletes downloaded models and all resume artifacts. If a download is
     * active it is cancelled first and cleanup runs as soon as it stops.
     */
    public void deleteAll(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        boolean active;
        synchronized (lock) {
            active = running;
            if (active) {
                cancelRequested = true;
                deleteAfterCancel = true;
            }
        }
        if (active) {
            notifyChanged();
            return;
        }
        LocalModels.deleteAll(app);
        synchronized (lock) {
            state = State.IDLE;
            progressBytes = 0L;
            totalBytes = 0L;
            currentLabel = "";
            errorMessage = "";
        }
        notifyChanged();
    }

    private void runDownload(Context app) {
        try {
            List<DownloadTask> tasks = buildTasks(app);
            long total = 0L;
            long done = 0L;
            for (DownloadTask task : tasks) {
                total += task.rawSize;
                done += task.partBytes;
            }
            totalBytes = total;
            progressBytes = done;
            notifyChanged();
            long[] progress = {done};
            for (DownloadTask task : tasks) {
                checkCancel();
                currentLabel = task.label;
                state = State.RUNNING;
                notifyChanged();
                File part = new File(LocalModels.downloadDir(app), task.partName);
                ensureParent(part);
                currentPart = part;
                downloadToPart(app, task, part, progress);
                currentPart = null;
                if (task.voskZip) {
                    state = State.EXTRACTING;
                    currentLabel = "Распаковка Vosk";
                    notifyChanged();
                    verifyFile(part, task.finalSize, task.sha256, "Vosk");
                    extractVoskZip(app, part);
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                } else {
                    if (task.piperPatch) {
                        appendPiperMetadata(part);
                    }
                    verifyFile(part, task.finalSize, task.sha256, task.label);
                    File target = LocalModels.targetFile(app, task.destRel);
                    moveFile(part, target);
                }
            }
            checkCancel();
            LocalModels.ensureAllAux(app);
            synchronized (lock) {
                state = State.IDLE;
                errorMessage = "";
                currentLabel = "";
                progressBytes = total;
            }
        } catch (CancelledException cancelled) {
            File part = currentPart;
            if (part != null) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
            LocalModels.deleteTree(new File(LocalModels.downloadDir(app), "vosk-extract.tmp"));
            boolean deleteAll;
            synchronized (lock) {
                deleteAll = deleteAfterCancel;
                deleteAfterCancel = false;
                state = State.IDLE;
                errorMessage = "";
                progressBytes = 0L;
                totalBytes = 0L;
                currentLabel = "";
            }
            if (deleteAll) LocalModels.deleteAll(app);
        } catch (Throwable error) {
            synchronized (lock) {
                state = State.FAILED;
                errorMessage = errorText(error);
                currentLabel = "";
            }
        } finally {
            currentPart = null;
            synchronized (lock) {
                running = false;
                cancelRequested = false;
            }
            notifyChanged();
        }
    }

    private static List<DownloadTask> buildTasks(Context app) {
        List<DownloadTask> tasks = new ArrayList<>();
        File downloadDir = LocalModels.downloadDir(app);
        if (!LocalModels.isVoskInstalled(app)) {
            String partName = ModelCatalog.VOSK.id + ".part";
            tasks.add(new DownloadTask(
                    "Vosk", ModelCatalog.VOSK.urls, partName,
                    ModelCatalog.VOSK.size, ModelCatalog.VOSK.size,
                    ModelCatalog.VOSK.sha256, null, false, true,
                    safeLength(new File(downloadDir, partName))));
        }
        for (ModelCatalog.FileAsset asset : ModelCatalog.GIGAAM) {
            if (verifiedTarget(app, asset)) continue;
            String partName = asset.id + ".part";
            tasks.add(new DownloadTask(
                    "GigaAM", asset.urls, partName,
                    asset.rawSize, asset.finalSize, asset.sha256,
                    asset.destRel, false, false,
                    safeLength(new File(downloadDir, partName))));
        }
        for (ModelCatalog.FileAsset asset : ModelCatalog.SILERO) {
            if (verifiedTarget(app, asset)) continue;
            String partName = asset.id + ".part";
            tasks.add(new DownloadTask(
                    "Silero", asset.urls, partName,
                    asset.rawSize, asset.finalSize, asset.sha256,
                    asset.destRel, false, false,
                    safeLength(new File(downloadDir, partName))));
        }
        for (ModelCatalog.FileAsset asset : ModelCatalog.PIPER) {
            if (verifiedTarget(app, asset)) continue;
            String partName = asset.id + ".part";
            tasks.add(new DownloadTask(
                    "Piper", asset.urls, partName,
                    asset.rawSize, asset.finalSize, asset.sha256,
                    asset.destRel, true, false,
                    safeLength(new File(downloadDir, partName))));
        }
        return tasks;
    }

    private static boolean verifiedTarget(Context app, ModelCatalog.FileAsset asset) {
        File target = LocalModels.targetFile(app, asset.destRel);
        if (!target.isFile()) return false;
        if (target.length() != asset.finalSize) return false;
        try {
            return asset.sha256.equalsIgnoreCase(sha256(target));
        } catch (Exception ignored) {
            return false;
        }
    }

    private static long safeLength(File file) {
        if (file == null || !file.isFile()) return 0L;
        return Math.max(0L, file.length());
    }

    private void downloadToPart(Context app, DownloadTask task, File part,
                                long[] progress) throws Exception {
        long rawSize = task.rawSize;
        long offset = part.isFile() ? part.length() : 0L;
        if (offset > rawSize) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            adjustProgress(progress, -task.partBytes);
            offset = 0L;
        }
        if (offset == rawSize) {
            // A complete resume file is verified by the caller after download.
            return;
        }
        int failures = 0;
        int maxFailures = Math.max(4, task.urls.length * 2);
        while (offset < rawSize) {
            checkCancel();
            String url = task.urls[failures % task.urls.length];
            HttpURLConnection connection = null;
            try {
                connection = openConnection(url, offset);
                int code = connection.getResponseCode();
                if (code == 416) {
                    throw new IOException("сервер отклонил диапазон загрузки");
                }
                if (code == 200 && offset > 0L) {
                    // Server ignored Range: restart this file from zero.
                    try (FileOutputStream ignored = new FileOutputStream(part, false)) {
                        // truncate
                    }
                    adjustProgress(progress, -offset);
                    offset = 0L;
                } else if (code != 200 && code != 206) {
                    throw new IOException("HTTP " + code);
                }
                boolean append = offset > 0L && code == 206;
                try (InputStream in = connection.getInputStream();
                     FileOutputStream out = new FileOutputStream(part, append)) {
                    byte[] buffer = new byte[128 * 1024];
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        checkCancel();
                        if (offset + read > rawSize) {
                            throw new IOException("сервер вернул лишние данные");
                        }
                        out.write(buffer, 0, read);
                        offset += read;
                        adjustProgress(progress, read);
                    }
                }
                if (offset < rawSize) {
                    throw new IOException("соединение прервано");
                }
                failures = 0;
            } catch (CancelledException cancelled) {
                throw cancelled;
            } catch (Exception error) {
                failures++;
                if (failures > maxFailures) {
                    throw new IOException("Не удалось скачать " + task.label + ": "
                            + errorText(error));
                }
                sleepBeforeRetry(500L * failures);
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
    }

    private HttpURLConnection openConnection(String url, long offset) throws IOException {
        URL current = new URL(url);
        for (int redirect = 0; redirect < 7; redirect++) {
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", "VoiceAssistant-Models/1");
            connection.setRequestProperty("Accept-Encoding", "identity");
            if (offset > 0L) {
                connection.setRequestProperty("Range", "bytes=" + offset + "-");
            }
            int code = connection.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.trim().isEmpty()) {
                    throw new IOException("редирект без адреса");
                }
                current = new URL(current, location);
                continue;
            }
            return connection;
        }
        throw new IOException("слишком много перенаправлений");
    }

    private void appendPiperMetadata(File part) throws IOException {
        long length = part.length();
        if (length != ModelCatalog.PIPER_RAW_SIZE) {
            throw new IOException("неожиданный размер модели Piper: " + length);
        }
        try (FileOutputStream out = new FileOutputStream(part, true)) {
            out.write(ModelCatalog.PIPER_ONNX_SUFFIX);
        }
    }

    private static void verifyFile(File file, long size, String expectedSha,
                                   String label) throws IOException {
        if (!file.isFile()) throw new IOException("файл " + label + " не найден");
        if (file.length() != size) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            throw new IOException("Неверный размер " + label + ": " + file.length()
                    + " вместо " + size);
        }
        String actual = sha256(file);
        if (!expectedSha.equalsIgnoreCase(actual)) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            throw new IOException("Проверка SHA-256 не пройдена для " + label);
        }
    }

    private void extractVoskZip(Context app, File zipFile)
            throws IOException, CancelledException {
        File downloadDir = LocalModels.downloadDir(app);
        File temp = new File(downloadDir, "vosk-extract.tmp");
        LocalModels.deleteTree(temp);
        if (!temp.mkdirs()) {
            throw new IOException("не удалось создать временную папку Vosk");
        }
        String prefix = ModelCatalog.VOSK.extractPrefix;
        String tempRoot = temp.getCanonicalPath();
        try (ZipInputStream zip = new ZipInputStream(
                new BufferedInputStream(new FileInputStream(zipFile)))) {
            ZipEntry entry;
            long totalExtracted = 0L;
            while ((entry = zip.getNextEntry()) != null) {
                checkCancel();
                String name = entry.getName().replace('\\', '/');
                while (name.startsWith("/")) name = name.substring(1);
                if (!name.startsWith(prefix)) continue;
                String relative = name.substring(prefix.length());
                if (relative.isEmpty()) continue;
                if (relative.contains("..")) {
                    throw new IOException("недопустимый путь в архиве Vosk");
                }
                File outFile = new File(temp, relative);
                String canonical = outFile.getCanonicalPath();
                if (!canonical.equals(tempRoot) && !canonical.startsWith(tempRoot + File.separator)) {
                    throw new IOException("недопустимый путь в архиве Vosk");
                }
                if (entry.isDirectory()) {
                    if (!outFile.exists() && !outFile.mkdirs()) {
                        throw new IOException("не удалось создать " + relative);
                    }
                    continue;
                }
                File parent = outFile.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("не удалось создать папку " + parent.getName());
                }
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(outFile))) {
                    byte[] buffer = new byte[128 * 1024];
                    int read;
                    while ((read = zip.read(buffer)) > 0) {
                        checkCancel();
                        totalExtracted += read;
                        if (totalExtracted > MAX_ZIP_ENTRY_BYTES) {
                            throw new IOException("архив Vosk слишком большой");
                        }
                        out.write(buffer, 0, read);
                    }
                }
            }
        } catch (IOException error) {
            LocalModels.deleteTree(temp);
            throw error;
        }
        if (!LocalModels.isVoskDirComplete(temp)) {
            LocalModels.deleteTree(temp);
            throw new IOException("в архиве Vosk отсутствуют нужные файлы");
        }
        File target = LocalModels.voskDir(app);
        File root = target.getParentFile();
        if (root == null || (!root.exists() && !root.mkdirs())) {
            LocalModels.deleteTree(temp);
            throw new IOException("не удалось создать папку Vosk");
        }
        LocalModels.deleteTree(target);
        if (!temp.renameTo(target)) {
            LocalModels.deleteTree(temp);
            throw new IOException("не удалось сохранить модель Vosk");
        }
    }

    private static void moveFile(File source, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("не удалось создать папку " + parent.getName());
        }
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        if (source.renameTo(target)) return;
        try (InputStream in = new FileInputStream(source);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[128 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
        //noinspection ResultOfMethodCallIgnored
        source.delete();
    }

    private static void ensureParent(File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("не удалось создать папку " + parent.getName());
        }
    }

    private void checkCancel() throws CancelledException {
        if (cancelRequested) throw new CancelledException();
    }

    private void sleepBeforeRetry(long millis) throws CancelledException {
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            checkCancel();
            try {
                Thread.sleep(100L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new CancelledException();
            }
        }
    }

    private void adjustProgress(long[] progress, long delta) {
        progress[0] = Math.max(0L, progress[0] + delta);
        progressBytes = progress[0];
        notifyProgress();
    }

    private void notifyProgress() {
        long now = System.currentTimeMillis();
        boolean atEnd = totalBytes > 0L && progressBytes >= totalBytes;
        if (atEnd || now - lastNotifyAt >= NOTIFY_INTERVAL_MS) {
            lastNotifyAt = now;
            notifyChanged();
        }
    }

    private void notifyChanged() {
        for (Listener listener : listeners) {
            try {
                listener.onModelDownloadChanged();
            } catch (Exception ignored) {
                // listener is best-effort
            }
        }
    }

    static String sha256(File file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (Exception error) {
            throw new IOException("SHA-256 недоступен");
        }
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[128 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) digest.update(buffer, 0, read);
        }
        byte[] hash = digest.digest();
        StringBuilder out = new StringBuilder(hash.length * 2);
        for (byte value : hash) {
            out.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        }
        return out.toString();
    }

    private static String errorText(Throwable error) {
        if (error == null) return "неизвестная ошибка";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return error.toString();
        return message;
    }

    private static final class DownloadTask {
        final String label;
        final String[] urls;
        final String partName;
        final long rawSize;
        final long finalSize;
        final String sha256;
        final String destRel;
        final boolean piperPatch;
        final boolean voskZip;
        final long partBytes;

        DownloadTask(String label, String[] urls, String partName, long rawSize,
                     long finalSize, String sha256, String destRel, boolean piperPatch,
                     boolean voskZip, long partBytes) {
            this.label = label;
            this.urls = urls;
            this.partName = partName;
            this.rawSize = rawSize;
            this.finalSize = finalSize;
            this.sha256 = sha256;
            this.destRel = destRel;
            this.piperPatch = piperPatch;
            this.voskZip = voskZip;
            this.partBytes = Math.min(Math.max(0L, partBytes), rawSize);
        }
    }

    private static final class CancelledException extends Exception {
        CancelledException() {
            super("cancelled");
        }
    }
}
