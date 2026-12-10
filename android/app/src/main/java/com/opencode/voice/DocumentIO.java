package com.opencode.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.text.Html;
import android.util.Xml;

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Reads and writes common non-executable document formats without a full
 * office suite. Office/PDF edits regenerate the file from text: content is
 * preserved, complex formatting is not.
 */
public final class DocumentIO {
    public static final int MAX_READ_CHARS = 120_000;
    private static final int MAX_ZIP_ENTRY = 20 * 1024 * 1024;
    private static final int MAX_ZIP_TOTAL = 60 * 1024 * 1024;
    private static final String MIME_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String MIME_XLSX =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String MIME_PPTX =
            "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    private static final String MIME_PDF = "application/pdf";
    private static final String MIME_ODT = "application/vnd.oasis.opendocument.text";
    private static final String MIME_ODS = "application/vnd.oasis.opendocument.spreadsheet";
    private static final String MIME_ODP = "application/vnd.oasis.opendocument.presentation";
    private static final String MIME_RTF = "application/rtf";

    private DocumentIO() {
    }

    public static boolean isReadable(String name, String mime) {
        return !"unknown".equals(kind(name, mime));
    }

    public static boolean canCreateText(String name) {
        return "unknown".equals(kind(name, "")) && !isExecutableName(name);
    }

    private static boolean isExecutableName(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".exe") || lower.endsWith(".apk")
                || lower.endsWith(".so") || lower.endsWith(".dll")
                || lower.endsWith(".bin") || lower.endsWith(".bat")
                || lower.endsWith(".cmd") || lower.endsWith(".com")
                || lower.endsWith(".msi") || lower.endsWith(".jar")
                || lower.endsWith(".sh") || lower.endsWith(".ps1")
                || lower.endsWith(".app") || lower.endsWith(".deb")
                || lower.endsWith(".rpm");
    }

    public static boolean isWritable(String name, String mime) {
        String kind = kind(name, mime);
        return "docx".equals(kind) || "xlsx".equals(kind) || "pdf".equals(kind)
                || "html".equals(kind) || "rtf".equals(kind) || "text".equals(kind);
    }

    public static boolean isLegacyDoc(String name, String mime) {
        return "legacy_doc".equals(kind(name, mime));
    }

    public static String mimeForName(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".docx") || lower.endsWith(".docm")) return MIME_DOCX;
        if (lower.endsWith(".xlsx") || lower.endsWith(".xlsm")) return MIME_XLSX;
        if (lower.endsWith(".pptx") || lower.endsWith(".pptm")) return MIME_PPTX;
        if (lower.endsWith(".pdf")) return MIME_PDF;
        if (lower.endsWith(".odt")) return MIME_ODT;
        if (lower.endsWith(".ods")) return MIME_ODS;
        if (lower.endsWith(".odp")) return MIME_ODP;
        if (lower.endsWith(".rtf")) return MIME_RTF;
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".txt") || lower.endsWith(".log")) return "text/plain";
        if (lower.endsWith(".md")) return "text/markdown";
        if (lower.endsWith(".csv")) return "text/csv";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".xml")) return "text/xml";
        if (lower.endsWith(".yaml") || lower.endsWith(".yml")) return "text/yaml";
        if (lower.endsWith(".ini")) return "text/plain";
        if (lower.endsWith(".doc")) return "application/msword";
        return "application/octet-stream";
    }

    public static String read(Context context, Uri uri, String name, String mime,
                              int maxChars) throws Exception {
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new Exception("не удалось открыть файл");
            return read(context, input, name, mime, maxChars);
        }
    }

    public static String read(Context context, byte[] data, String name, String mime,
                              int maxChars) throws Exception {
        return read(context, new ByteArrayInputStream(data), name, mime, maxChars);
    }

    public static String read(Context context, InputStream input, String name, String mime,
                              int maxChars) throws Exception {
        String kind = kind(name, mime);
        switch (kind) {
            case "docx":
                return DocxReader.extract(input, maxChars);
            case "xlsx":
                return readXlsx(input, maxChars);
            case "pptx":
                return readPptx(input, maxChars);
            case "pdf":
                return readPdf(context, input, maxChars);
            case "odf":
                return readOdf(input, maxChars);
            case "rtf":
                return limit(readRtf(readBytes(input, MAX_ZIP_ENTRY)), maxChars);
            case "html":
                return limit(Html.fromHtml(new String(readBytes(input, MAX_ZIP_ENTRY),
                        StandardCharsets.UTF_8), Html.FROM_HTML_MODE_LEGACY).toString(), maxChars);
            case "text":
                return limit(new String(readBytes(input, MAX_ZIP_ENTRY),
                        StandardCharsets.UTF_8), maxChars);
            case "legacy_doc":
                throw new Exception("старый .doc не поддерживается; сохраните файл как .docx");
            default:
                throw new Exception("формат не поддерживается для чтения: " + mime);
        }
    }

    public static byte[] bytesFor(Context context, String name, String mime,
                                  String content) throws Exception {
        String kind = kind(name, mime);
        switch (kind) {
            case "docx":
                return writeDocx(content);
            case "xlsx":
                return writeXlsx(content);
            case "pdf":
                return writePdf(content);
            case "html":
                return writeHtml(content).getBytes(StandardCharsets.UTF_8);
            case "rtf":
                return writeRtf(content).getBytes(StandardCharsets.UTF_8);
            case "text":
                return content.getBytes(StandardCharsets.UTF_8);
            case "legacy_doc":
                throw new Exception("создание старого .doc не поддерживается; используйте .docx");
            default:
                throw new Exception("создание/запись формата пока не поддерживается: " + mime);
        }
    }

    private static String kind(String name, String mime) {
        String lowerName = name == null ? "" : name.toLowerCase(Locale.ROOT);
        String lowerMime = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        if (lowerMime.contains("wordprocessingml") || lowerName.endsWith(".docx")
                || lowerName.endsWith(".docm")) return "docx";
        if (lowerMime.contains("spreadsheetml") || lowerName.endsWith(".xlsx")
                || lowerName.endsWith(".xlsm")) return "xlsx";
        if (lowerMime.contains("presentationml") || lowerName.endsWith(".pptx")
                || lowerName.endsWith(".pptm")) return "pptx";
        if (lowerMime.contains("pdf") || lowerName.endsWith(".pdf")) return "pdf";
        if (lowerName.endsWith(".odt") || lowerName.endsWith(".ods")
                || lowerName.endsWith(".odp") || lowerMime.contains("opendocument")) return "odf";
        if (lowerMime.contains("rtf") || lowerName.endsWith(".rtf")) return "rtf";
        if (lowerMime.contains("html") || lowerName.endsWith(".html")
                || lowerName.endsWith(".htm")) return "html";
        if ("application/msword".equals(lowerMime) || lowerName.endsWith(".doc")) {
            return "legacy_doc";
        }
        if (lowerMime.startsWith("text/") || lowerMime.contains("json")
                || lowerMime.contains("xml") || lowerMime.contains("yaml")
                || lowerName.endsWith(".txt") || lowerName.endsWith(".md")
                || lowerName.endsWith(".csv") || lowerName.endsWith(".json")
                || lowerName.endsWith(".xml") || lowerName.endsWith(".yaml")
                || lowerName.endsWith(".yml") || lowerName.endsWith(".ini")
                || lowerName.endsWith(".log")) {
            return "text";
        }
        return "unknown";
    }

    private static String readPdf(Context context, InputStream input, int maxChars)
            throws Exception {
        PDFBoxResourceLoader.init(context.getApplicationContext());
        try (PDDocument document = PDDocument.load(input)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return limit(stripper.getText(document), maxChars);
        }
    }

    private static String readXlsx(InputStream input, int maxChars) throws Exception {
        Map<String, byte[]> zip = readZip(input);
        List<String> shared = new ArrayList<>();
        byte[] sharedXml = zip.get("xl/sharedStrings.xml");
        if (sharedXml != null) shared = readSharedStrings(sharedXml);
        List<String> sheetNames = readSheetNames(zip.get("xl/workbook.xml"));
        List<String> sheetFiles = new ArrayList<>();
        for (String entry : zip.keySet()) {
            if (entry.matches("xl/worksheets/sheet\\d+\\.xml")) sheetFiles.add(entry);
        }
        Collections.sort(sheetFiles, Comparator.comparingInt(DocumentIO::sheetNumber));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < sheetFiles.size(); i++) {
            String sheetName = i < sheetNames.size() ? sheetNames.get(i) : "Лист " + (i + 1);
            if (out.length() > 0) out.append("\n\n");
            out.append("[Лист: ").append(sheetName).append("]\n");
            appendLimited(out, readSheet(zip.get(sheetFiles.get(i)), shared), maxChars);
            if (out.length() >= maxChars) break;
        }
        return limit(out.toString(), maxChars);
    }

    private static List<String> readSharedStrings(byte[] xml) throws Exception {
        List<String> result = new ArrayList<>();
        XmlPullParser parser = parser(xml);
        boolean inSi = false;
        boolean inText = false;
        StringBuilder current = null;
        int event;
        while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
            String name = local(parser.getName());
            if (event == XmlPullParser.START_TAG) {
                if ("si".equals(name)) {
                    inSi = true;
                    current = new StringBuilder();
                } else if (inSi && "t".equals(name)) {
                    inText = true;
                }
            } else if (event == XmlPullParser.TEXT && inSi && inText) {
                if (current != null) current.append(parser.getText());
            } else if (event == XmlPullParser.END_TAG) {
                if ("t".equals(name)) {
                    inText = false;
                } else if ("si".equals(name)) {
                    result.add(current == null ? "" : current.toString());
                    current = null;
                    inSi = false;
                }
            }
        }
        return result;
    }

    private static List<String> readSheetNames(byte[] xml) throws Exception {
        List<String> names = new ArrayList<>();
        if (xml == null) return names;
        XmlPullParser parser = parser(xml);
        int event;
        while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && "sheet".equals(local(parser.getName()))) {
                String name = parser.getAttributeValue(null, "name");
                if (name != null && !name.isEmpty()) names.add(name);
            }
        }
        return names;
    }

    private static String readSheet(byte[] xml, List<String> shared) throws Exception {
        if (xml == null) return "";
        StringBuilder out = new StringBuilder();
        XmlPullParser parser = parser(xml);
        boolean inCell = false;
        boolean inValue = false;
        boolean inInline = false;
        String type = "";
        String ref = "";
        StringBuilder cell = new StringBuilder();
        int column = 0;
        boolean firstCell = true;
        int event;
        while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
            String name = local(parser.getName());
            if (event == XmlPullParser.START_TAG) {
                if ("row".equals(name)) {
                    column = 0;
                    firstCell = true;
                } else if ("c".equals(name)) {
                    inCell = true;
                    cell.setLength(0);
                    type = parser.getAttributeValue(null, "t");
                    ref = parser.getAttributeValue(null, "r");
                } else if ("v".equals(name) && inCell) {
                    inValue = true;
                } else if ("t".equals(name) && inCell) {
                    inInline = true;
                }
            } else if (event == XmlPullParser.TEXT && inCell && (inValue || inInline)) {
                cell.append(parser.getText());
            } else if (event == XmlPullParser.END_TAG) {
                if ("v".equals(name)) {
                    inValue = false;
                } else if ("t".equals(name)) {
                    inInline = false;
                } else if ("c".equals(name) && inCell) {
                    int target = columnIndex(ref);
                    if (!firstCell) out.append('\t');
                    while (column < target) {
                        out.append('\t');
                        column++;
                    }
                    String value = cell.toString();
                    if ("s".equals(type)) {
                        try {
                            int index = Integer.parseInt(value.trim());
                            value = index >= 0 && index < shared.size()
                                    ? shared.get(index) : value;
                        } catch (Exception ignored) {
                            // keep raw value
                        }
                    }
                    out.append(value);
                    column = target + 1;
                    firstCell = false;
                    inCell = false;
                } else if ("row".equals(name)) {
                    out.append('\n');
                }
            }
        }
        return out.toString();
    }

    private static String readPptx(InputStream input, int maxChars) throws Exception {
        Map<String, byte[]> zip = readZip(input);
        List<String> slides = new ArrayList<>();
        for (String entry : zip.keySet()) {
            if (entry.matches("ppt/slides/slide\\d+\\.xml")) slides.add(entry);
        }
        Collections.sort(slides, Comparator.comparingInt(DocumentIO::slideNumber));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < slides.size(); i++) {
            if (out.length() > 0) out.append("\n\n");
            out.append("[Слайд ").append(i + 1).append("]\n");
            appendLimited(out, readTextTags(zip.get(slides.get(i))), maxChars);
            if (out.length() >= maxChars) break;
        }
        return limit(out.toString(), maxChars);
    }

    private static String readOdf(InputStream input, int maxChars) throws Exception {
        Map<String, byte[]> zip = readZip(input);
        byte[] content = zip.get("content.xml");
        if (content == null) throw new Exception("в ODF не найден content.xml");
        StringBuilder out = new StringBuilder();
        XmlPullParser parser = parser(content);
        boolean inText = false;
        int event;
        while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
            String name = local(parser.getName());
            if (event == XmlPullParser.START_TAG) {
                if ("p".equals(name) || "h".equals(name) || "table-cell".equals(name)) {
                    inText = true;
                } else if ("tab".equals(name)) {
                    out.append('\t');
                } else if ("line-break".equals(name)) {
                    out.append('\n');
                }
            } else if (event == XmlPullParser.TEXT && inText) {
                out.append(parser.getText());
            } else if (event == XmlPullParser.END_TAG) {
                if ("p".equals(name) || "h".equals(name) || "table-row".equals(name)) {
                    out.append('\n');
                } else if ("table-cell".equals(name)) {
                    out.append('\t');
                }
                if ("p".equals(name) || "h".equals(name)) inText = false;
            }
            if (out.length() >= maxChars) break;
        }
        return limit(out.toString(), maxChars);
    }

    private static String readTextTags(byte[] xml) throws Exception {
        if (xml == null) return "";
        StringBuilder out = new StringBuilder();
        XmlPullParser parser = parser(xml);
        boolean inText = false;
        int event;
        while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
            String name = local(parser.getName());
            if (event == XmlPullParser.START_TAG && "t".equals(name)) {
                inText = true;
            } else if (event == XmlPullParser.TEXT && inText) {
                out.append(parser.getText());
            } else if (event == XmlPullParser.END_TAG) {
                if ("t".equals(name)) inText = false;
                if ("p".equals(name)) out.append('\n');
            }
        }
        return out.toString();
    }

    private static String readRtf(byte[] data) {
        String raw = new String(data, StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '{' || c == '}') continue;
            if (c != '\\') {
                out.append(c);
                continue;
            }
            int start = ++i;
            while (i < raw.length() && Character.isLetter(raw.charAt(i))) i++;
            String word = raw.substring(start, Math.min(i, raw.length()));
            while (i < raw.length() && (Character.isDigit(raw.charAt(i))
                    || raw.charAt(i) == ' ' || raw.charAt(i) == '-')) i++;
            if ("par".equals(word) || "line".equals(word)) out.append('\n');
            else if ("tab".equals(word)) out.append('\t');
            else if (i < raw.length() && raw.charAt(i) == '\'') {
                if (i + 2 < raw.length()) {
                    try {
                        int code = Integer.parseInt(raw.substring(i + 1, i + 3), 16);
                        out.append((char) code);
                        i += 2;
                    } catch (Exception ignored) {
                        // skip invalid escape
                    }
                }
            }
            i--;
        }
        return out.toString();
    }

    private static byte[] writeDocx(String content) throws Exception {
        String[] lines = content == null ? new String[0] : content.split("\\n", -1);
        StringBuilder body = new StringBuilder();
        for (String line : lines) {
            body.append("<w:p><w:r><w:t xml:space=\"preserve\">")
                    .append(escapeXml(line)).append("</w:t></w:r></w:p>");
        }
        String document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body>" + body + "</w:body></w:document>";
        String contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                + "</Types>";
        String rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                + "</Relationships>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            put(zip, "[Content_Types].xml", contentTypes);
            put(zip, "_rels/.rels", rels);
            put(zip, "word/document.xml", document);
        }
        return out.toByteArray();
    }

    private static byte[] writeXlsx(String content) throws Exception {
        List<List<String>> rows = parseRows(content);
        StringBuilder sheet = new StringBuilder();
        sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
                .append("<sheetData>");
        for (int r = 0; r < rows.size(); r++) {
            sheet.append("<row r=\"").append(r + 1).append("\">");
            List<String> row = rows.get(r);
            for (int c = 0; c < row.size(); c++) {
                String ref = columnName(c) + (r + 1);
                sheet.append("<c r=\"").append(ref)
                        .append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                        .append(escapeXml(row.get(c)))
                        .append("</t></is></c>");
            }
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");
        String workbook = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<sheets><sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>";
        String workbookRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "</Relationships>";
        String contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + "</Types>";
        String rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            put(zip, "[Content_Types].xml", contentTypes);
            put(zip, "_rels/.rels", rels);
            put(zip, "xl/workbook.xml", workbook);
            put(zip, "xl/_rels/workbook.xml.rels", workbookRels);
            put(zip, "xl/worksheets/sheet1.xml", sheet.toString());
        }
        return out.toByteArray();
    }

    private static byte[] writePdf(String content) throws Exception {
        PdfDocument pdf = new PdfDocument();
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(12f);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        int margin = 36;
        int lineHeight = 16;
        int pageWidth = 595;
        int pageHeight = 842;
        int pageNumber = 1;
        PdfDocument.Page page = pdf.startPage(
                new PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create());
        Canvas canvas = page.getCanvas();
        int y = margin;
        String[] paragraphs = content == null ? new String[0] : content.split("\\n", -1);
        for (String paragraph : paragraphs) {
            List<String> lines = wrap(paragraph, paint, pageWidth - margin * 2);
            for (String line : lines) {
                if (y + lineHeight > pageHeight - margin) {
                    pdf.finishPage(page);
                    pageNumber++;
                    page = pdf.startPage(new PdfDocument.PageInfo.Builder(
                            pageWidth, pageHeight, pageNumber).create());
                    canvas = page.getCanvas();
                    y = margin;
                }
                canvas.drawText(line, margin, y + 12, paint);
                y += lineHeight;
            }
        }
        pdf.finishPage(page);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pdf.writeTo(out);
        pdf.close();
        return out.toByteArray();
    }

    private static List<String> wrap(String text, Paint paint, int maxWidth) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            lines.add("");
            return lines;
        }
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            line.append(c);
            if (paint.measureText(line.toString()) > maxWidth) {
                line.setLength(line.length() - 1);
                lines.add(line.toString());
                line.setLength(0);
                line.append(c);
            }
        }
        lines.add(line.toString());
        return lines;
    }

    private static String writeHtml(String content) {
        String value = content == null ? "" : content;
        if (value.toLowerCase(Locale.ROOT).contains("<html")
                || value.toLowerCase(Locale.ROOT).contains("<body")) return value;
        return "<!doctype html><html><head><meta charset=\"utf-8\"></head><body><pre>"
                + escapeHtml(value) + "</pre></body></html>";
    }

    private static String writeRtf(String content) {
        StringBuilder out = new StringBuilder("{\\rtf1\\ansi\\deff0 ");
        String value = content == null ? "" : content;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '{' || c == '}') out.append('\\').append(c);
            else if (c == '\n') out.append("\\par\n");
            else if (c > 127) out.append("\\u").append((int) c).append('?');
            else out.append(c);
        }
        return out.append("}").toString();
    }

    private static List<List<String>> parseRows(String content) {
        List<List<String>> rows = new ArrayList<>();
        String[] lines = content == null ? new String[0] : content.split("\\n", -1);
        for (String line : lines) {
            String value = line;
            List<String> row = new ArrayList<>();
            if (value.trim().startsWith("|") && value.trim().endsWith("|")) {
                String[] cells = value.trim().substring(1, value.trim().length() - 1)
                        .split("\\|", -1);
                boolean separator = true;
                for (String cell : cells) {
                    String cellValue = cell.trim();
                    if (!cellValue.matches(":?-{2,}:?")) separator = false;
                    row.add(cellValue);
                }
                if (separator) continue;
            } else if (value.contains("\t")) {
                Collections.addAll(row, value.split("\\t", -1));
            } else {
                row.add(value);
            }
            rows.add(row);
        }
        if (rows.isEmpty()) rows.add(Collections.singletonList(""));
        return rows;
    }

    private static String columnName(int index) {
        StringBuilder name = new StringBuilder();
        int value = index + 1;
        while (value > 0) {
            int remainder = (value - 1) % 26;
            name.insert(0, (char) ('A' + remainder));
            value = (value - 1) / 26;
        }
        return name.toString();
    }

    private static int columnIndex(String ref) {
        if (ref == null) return 0;
        int value = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c < 'A' || c > 'Z') break;
            value = value * 26 + (c - 'A' + 1);
        }
        return Math.max(0, value - 1);
    }

    private static int sheetNumber(String entry) {
        Matcher matcher = Pattern.compile("(\\d+)\\.xml$").matcher(entry);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static int slideNumber(String entry) {
        return sheetNumber(entry);
    }

    private static Map<String, byte[]> readZip(InputStream input) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        int total = 0;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                byte[] data = readBytes(zip, MAX_ZIP_ENTRY);
                total += data.length;
                if (total > MAX_ZIP_TOTAL) throw new Exception("архив документа слишком большой");
                entries.put(entry.getName(), data);
            }
        }
        return entries;
    }

    private static byte[] readBytes(InputStream input, int max) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) > 0) {
            total += read;
            if (total > max) throw new Exception("часть документа слишком большая");
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static XmlPullParser parser(byte[] data) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(new ByteArrayInputStream(data), StandardCharsets.UTF_8.name());
        return parser;
    }

    private static String local(String name) {
        if (name == null) return "";
        int colon = name.lastIndexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    private static void appendLimited(StringBuilder out, String value, int max) {
        if (value == null || value.isEmpty()) return;
        int remaining = max - out.length();
        if (remaining <= 0) return;
        out.append(value.length() <= remaining ? value : value.substring(0, remaining));
    }

    private static String limit(String text, int max) {
        if (text == null) return "";
        if (text.length() <= max) return text.trim();
        return text.substring(0, max).trim() + "\n…[текст обрезан]";
    }

    private static void put(ZipOutputStream zip, String name, String content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String escapeXml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static String escapeHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}
