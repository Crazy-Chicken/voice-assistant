package com.opencode.voice;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Small HTTP helper with retries for transient transport/server failures.
 * Client errors (400/401/422) are returned as-is and never retried.
 */
public final class HttpRetry {
    public static class Response {
        public final int code;
        public final byte[] body;
        public final String contentType;
        public final Map<String, String> headers;

        Response(int code, byte[] body, String contentType, Map<String, String> headers) {
            this.code = code;
            this.body = body;
            this.contentType = contentType;
            this.headers = headers;
        }

        public String text() {
            return new String(body, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    public interface Progress {
        void onRetry(int attempt, int attempts, String reason);
    }

    private HttpRetry() {
    }

    public static Response execute(String method, String url, String token, byte[] body,
                                   String contentType, int connectTimeout, int readTimeout,
                                   int attempts, Progress progress) throws IOException {
        return execute(method, url, token, body, contentType, connectTimeout, readTimeout,
                attempts, null, progress);
    }

    public static Response execute(String method, String url, String token, byte[] body,
                                   String contentType, int connectTimeout, int readTimeout,
                                   int attempts, Map<String, String> extraHeaders,
                                   Progress progress) throws IOException {
        Exception last = null;
        int max = Math.max(1, attempts);
        for (int attempt = 1; attempt <= max; attempt++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod(method);
                conn.setConnectTimeout(connectTimeout);
                conn.setReadTimeout(readTimeout);
                if (!token.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + token);
                if (extraHeaders != null) {
                    for (Map.Entry<String, String> header : extraHeaders.entrySet()) {
                        if (header.getKey() != null && header.getValue() != null) {
                            conn.setRequestProperty(header.getKey(), header.getValue());
                        }
                    }
                }
                if (body != null) {
                    conn.setDoOutput(true);
                    if (contentType != null && !contentType.isEmpty()) {
                        conn.setRequestProperty("Content-Type", contentType);
                    }
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(body);
                    }
                }
                int code = conn.getResponseCode();
                InputStream stream = (code >= 200 && code < 300)
                        ? conn.getInputStream()
                        : conn.getErrorStream();
                byte[] data = readAll(stream);
                String responseType = conn.getContentType();
                Map<String, String> responseHeaders = new LinkedHashMap<>();
                for (Map.Entry<String, List<String>> entry : conn.getHeaderFields().entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null
                            || entry.getValue().isEmpty()) continue;
                    responseHeaders.put(entry.getKey().toLowerCase(Locale.ROOT),
                            entry.getValue().get(0));
                }
                String errorText = new String(data, java.nio.charset.StandardCharsets.UTF_8)
                        .toLowerCase(java.util.Locale.ROOT);
                boolean nonRetryable = errorText.contains("no speech recognized")
                        || errorText.contains("unauthorized")
                        || errorText.contains("invalid token")
                        || errorText.contains("text is required");
                boolean transientFailure = (code == 429 || code >= 500) && !nonRetryable;
                if (transientFailure && attempt < max) {
                    last = new IOException("HTTP " + code);
                    if (progress != null) {
                        progress.onRetry(attempt + 1, max, "HTTP " + code);
                    }
                    sleep(attempt);
                    continue;
                }
                return new Response(code, data, responseType, responseHeaders);
            } catch (IOException e) {
                last = e;
                if (attempt >= max) throw e;
                if (progress != null) {
                    progress.onRetry(attempt + 1, max, e.getMessage() == null ? e.toString() : e.getMessage());
                }
                sleep(attempt);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        if (last instanceof IOException) throw (IOException) last;
        throw new IOException(last == null ? "request failed" : last.getMessage());
    }

    private static void sleep(int attempt) {
        try {
            Thread.sleep(attempt == 1 ? 700L : 1800L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static byte[] readAll(InputStream is) throws IOException {
        if (is == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = is.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
}
