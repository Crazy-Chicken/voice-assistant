package com.opencode.voice;

/** A file that a tool asked to attach to the current chat. */
public class ChatAttachment {
    public String uri;
    public String name;
    public String mime;

    public ChatAttachment(String uri, String name, String mime) {
        this.uri = uri == null ? "" : uri;
        this.name = name == null || name.isEmpty() ? "file" : name;
        this.mime = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;
    }
}
