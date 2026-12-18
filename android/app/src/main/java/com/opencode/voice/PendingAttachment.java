package com.opencode.voice;

import android.net.Uri;

/** Temporary attachment selected in the chat composer before sending. */
public final class PendingAttachment {
    public byte[] bytes;
    public Uri uri;
    public String name = "";
    public String mime = "";
    public long size = 0;

    public PendingAttachment(Uri uri, String name, String mime, byte[] bytes, long size) {
        this.uri = uri;
        this.name = name == null || name.isEmpty() ? "file" : name;
        this.mime = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;
        this.bytes = bytes;
        this.size = size >= 0 ? size : (bytes == null ? 0 : bytes.length);
    }

    public ChatAttachment toChatAttachment() {
        return new ChatAttachment(uri == null ? "" : uri.toString(), name, mime);
    }
}
