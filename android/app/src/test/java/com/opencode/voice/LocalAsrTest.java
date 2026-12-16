package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LocalAsrTest {
    @Test
    public void parsesVoskTextAndPartialJson() {
        assertEquals("привет мир",
                LocalAsr.textOf("{\"text\":\"  привет   мир \"}", "text"));
        assertEquals("привет",
                LocalAsr.textOf("{\"partial\":\"привет\"}", "partial"));
        assertEquals("", LocalAsr.textOf("not json", "text"));
        assertEquals("", LocalAsr.textOf(null, "text"));
        assertEquals("", LocalAsr.textOf("{}", "text"));
    }

    @Test
    public void appendsSegmentsWithSingleSpaces() {
        StringBuilder out = new StringBuilder();
        LocalAsr.appendText(out, "  привет  ");
        LocalAsr.appendText(out, "");
        LocalAsr.appendText(out, " мир\nкак дела ");
        assertEquals("привет мир как дела", out.toString());
    }

    @Test
    public void errorTextNeverEmpty() {
        assertTrue(LocalAsr.errorText(null).length() > 0);
        assertTrue(LocalAsr.errorText(new Exception()).length() > 0);
        assertEquals("нет модели", LocalAsr.errorText(new Exception("нет модели")));
    }
}
