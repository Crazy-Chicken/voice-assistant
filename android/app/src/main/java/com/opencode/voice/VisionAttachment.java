package com.opencode.voice;

/** Image bytes to be inserted into the next model request as a vision input. */
public class VisionAttachment {
    public final String name;
    public final String mime;
    public final byte[] bytes;
    public final String prompt;

    public VisionAttachment(String name, String mime, byte[] bytes) {
        this(name, mime, bytes, "");
    }

    public VisionAttachment(String name, String mime, byte[] bytes, String prompt) {
        this.name = name == null || name.isEmpty() ? "image" : name;
        this.mime = mime == null || mime.isEmpty() ? "image/jpeg" : mime;
        this.bytes = bytes;
        this.prompt = prompt == null ? "" : prompt;
    }
}
