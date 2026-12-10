package com.opencode.voice;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Extracts readable text from .docx without third-party libraries. */
public final class DocxReader {
    private static final int MAX_XML_BYTES = 20 * 1024 * 1024;

    private DocxReader() {
    }

    public static boolean isDocx(String name, String mime) {
        String lowerName = name == null ? "" : name.toLowerCase(Locale.ROOT);
        String lowerMime = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        return lowerMime.contains("wordprocessingml")
                || lowerName.endsWith(".docx")
                || lowerName.endsWith(".docm");
    }

    public static boolean isLegacyDoc(String name, String mime) {
        String lowerName = name == null ? "" : name.toLowerCase(Locale.ROOT);
        String lowerMime = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        return "application/msword".equals(lowerMime) || lowerName.endsWith(".doc");
    }

    public static String extract(InputStream input, int maxChars) throws Exception {
        if (input == null) throw new Exception("пустой файл");
        byte[] document = null;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName() == null ? "" : entry.getName();
                if (!"word/document.xml".equals(name)
                        && !name.endsWith("/word/document.xml")) {
                    continue;
                }
                document = readEntry(zip);
                break;
            }
        }
        if (document == null || document.length == 0) {
            throw new Exception("в DOCX не найден word/document.xml");
        }
        return parseDocument(document, maxChars);
    }

    public static String extract(byte[] data, int maxChars) throws Exception {
        if (data == null || data.length == 0) throw new Exception("пустой файл");
        return extract(new ByteArrayInputStream(data), maxChars);
    }

    private static byte[] readEntry(InputStream input) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) > 0) {
            total += read;
            if (total > MAX_XML_BYTES) throw new Exception("document.xml слишком большой");
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static String parseDocument(byte[] data, int maxChars) throws Exception {
        int limit = Math.max(1_000, maxChars);
        StringBuilder out = new StringBuilder();
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(new ByteArrayInputStream(data), StandardCharsets.UTF_8.name());
        boolean inText = false;
        int event;
        while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String name = localName(parser.getName());
                if ("t".equals(name)) {
                    inText = true;
                } else if ("tab".equals(name)) {
                    append(out, "\t", limit);
                } else if ("br".equals(name) || "cr".equals(name)) {
                    append(out, "\n", limit);
                }
            } else if (event == XmlPullParser.TEXT && inText) {
                append(out, parser.getText(), limit);
            } else if (event == XmlPullParser.END_TAG) {
                String name = localName(parser.getName());
                if ("t".equals(name)) {
                    inText = false;
                } else if ("p".equals(name)) {
                    append(out, "\n", limit);
                } else if ("tc".equals(name)) {
                    append(out, " | ", limit);
                } else if ("tr".equals(name)) {
                    append(out, "\n", limit);
                }
            }
            if (out.length() >= limit) break;
        }
        String text = out.toString()
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
        if (out.length() >= limit) {
            text += "\n…[текст DOCX обрезан]";
        }
        return text;
    }

    private static String localName(String name) {
        if (name == null) return "";
        int colon = name.lastIndexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    private static void append(StringBuilder out, String value, int limit) {
        if (value == null || value.isEmpty() || out.length() >= limit) return;
        int remaining = limit - out.length();
        out.append(value.length() <= remaining ? value : value.substring(0, remaining));
    }
}
