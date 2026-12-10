package com.opencode.voice;

import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class DocumentIOTest {
    private final Context context = ApplicationProvider.getApplicationContext();

    @Test
    public void docxRoundTrip() throws Exception {
        String mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        byte[] bytes = DocumentIO.bytesFor(context, "test.docx", mime,
                "Привет DOCX\nВторой абзац");
        String text = DocumentIO.read(context, bytes, "test.docx", mime, 10_000);
        assertTrue(text.contains("Привет DOCX"));
        assertTrue(text.contains("Второй абзац"));
    }

    @Test
    public void xlsxRoundTrip() throws Exception {
        String mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        byte[] bytes = DocumentIO.bytesFor(context, "test.xlsx", mime,
                "| Город | Температура |\n|---|---|\n| Москва | -5 |");
        String text = DocumentIO.read(context, bytes, "test.xlsx", mime, 10_000);
        assertTrue(text.contains("Город"));
        assertTrue(text.contains("Москва"));
        assertTrue(text.contains("-5"));
    }

    @Test
    public void pdfRoundTrip() throws Exception {
        byte[] bytes = DocumentIO.bytesFor(context, "test.pdf", "application/pdf",
                "Hello PDF\nВторой абзац PDF");
        String text = DocumentIO.read(context, bytes, "test.pdf", "application/pdf", 10_000);
        assertTrue(text.contains("Hello PDF"));
        assertTrue(text.contains("PDF"));
    }

    @Test
    public void htmlAndRtfRoundTrip() throws Exception {
        byte[] html = DocumentIO.bytesFor(context, "test.html", "text/html",
                "Hello <b>HTML</b>");
        String htmlText = DocumentIO.read(context, html, "test.html", "text/html", 10_000);
        assertTrue(htmlText.contains("Hello"));
        byte[] rtf = DocumentIO.bytesFor(context, "test.rtf", "application/rtf",
                "Hello RTF");
        String rtfText = DocumentIO.read(context, rtf, "test.rtf", "application/rtf", 10_000);
        assertTrue(rtfText.contains("Hello RTF"));
    }
}
