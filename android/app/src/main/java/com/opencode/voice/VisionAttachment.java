package com.opencode.voice;

/** Image bytes to be inserted into the next model request as a vision input. */
public class VisionAttachment {
    public final String name;
    public final String mime;
    public final byte[] bytes;
    public final String prompt;
    public final int width;
    public final int height;
    public final long originalBytes;
    public final boolean resized;

    public VisionAttachment(String name, String mime, byte[] bytes) {
        this(name, mime, bytes, "");
    }

    public VisionAttachment(String name, String mime, byte[] bytes, String prompt) {
        this(name, mime, bytes, prompt, 0, 0,
                bytes == null ? 0 : bytes.length, false);
    }

    public VisionAttachment(String name, String mime, byte[] bytes, String prompt,
                            int width, int height, long originalBytes,
                            boolean resized) {
        this.name = name == null || name.isEmpty() ? "image" : name;
        this.mime = mime == null || mime.isEmpty() ? "image/jpeg" : mime;
        this.bytes = bytes;
        this.prompt = prompt == null ? "" : prompt;
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
        this.originalBytes = Math.max(0, originalBytes);
        this.resized = resized;
    }
}
