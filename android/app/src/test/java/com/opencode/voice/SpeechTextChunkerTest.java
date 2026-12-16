package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class SpeechTextChunkerTest {
    @Test
    public void splitsSentencesAndPreservesSourceOffsets() {
        String source = "Привет! Как дела? Всё хорошо.";
        List<SpeechTextChunker.Chunk> chunks = SpeechTextChunker.split(source);
        assertEquals(3, chunks.size());
        assertEquals("Привет!", chunks.get(0).text);
        assertEquals("Как дела?", chunks.get(1).text);
        assertEquals("Всё хорошо.", chunks.get(2).text);
        for (SpeechTextChunker.Chunk chunk : chunks) {
            assertTrue(chunk.start >= 0);
            assertTrue(chunk.end > chunk.start);
            assertTrue(chunk.end <= source.length());
            assertEquals(chunk.end - chunk.start, chunk.text.length());
            assertEquals(source.substring(chunk.start, chunk.end).length(),
                    chunk.text.length());
        }
        assertTrue(chunks.get(0).end <= chunks.get(1).start);
        assertTrue(chunks.get(1).end <= chunks.get(2).start);
        assertEquals(source.length(), chunks.get(2).end);
    }

    @Test
    public void splitsLongTextIntoBoundedChunksWithoutLosingContent() {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            builder.append("Это длинное предложение номер ").append(i)
                    .append(" для проверки разбиения текста на части. ");
        }
        String source = builder.toString().trim();
        List<SpeechTextChunker.Chunk> chunks = SpeechTextChunker.split(source);
        assertTrue(chunks.size() > 3);
        for (SpeechTextChunker.Chunk chunk : chunks) {
            assertTrue("chunk too long: " + chunk.text.length(),
                    chunk.text.length() <= SpeechTextChunker.MAX_CHUNK_CHARS);
            assertFalse(chunk.text.trim().isEmpty());
            assertTrue(chunk.start >= 0 && chunk.end <= source.length());
            assertEquals(chunk.end - chunk.start, chunk.text.length());
        }
        int firstStart = chunks.get(0).start;
        int lastEnd = chunks.get(chunks.size() - 1).end;
        assertEquals(0, firstStart);
        assertEquals(source.length(), lastEnd);
        String joined = source;
        for (SpeechTextChunker.Chunk chunk : chunks) {
            assertTrue(joined.startsWith(chunk.text, chunk.start));
        }
    }

    @Test
    public void cleansMarkdownButKeepsCharacterPositions() {
        String source = "## Заголовок\n**Жирный** текст и [ссылка](https://example.com)\n- пункт списка";
        char[] clean = SpeechTextChunker.speakableChars(source);
        assertEquals(source.length(), clean.length);
        String text = new String(clean);
        assertFalse(text.contains("*"));
        assertFalse(text.contains("#"));
        assertFalse(text.contains("https"));
        assertFalse(text.contains("]("));
        assertTrue(text.contains("Жирный"));
        assertTrue(text.contains("текст"));
        assertTrue(text.contains("ссылка"));
        assertTrue(text.contains("пункт списка"));

        List<SpeechTextChunker.Chunk> chunks = SpeechTextChunker.split(source);
        assertTrue(chunks.size() >= 3);
        for (SpeechTextChunker.Chunk chunk : chunks) {
            assertFalse(chunk.text.contains("*"));
            assertFalse(chunk.text.contains("https"));
            assertTrue(chunk.start >= 0 && chunk.end <= source.length());
            assertEquals(chunk.end - chunk.start, chunk.text.length());
        }
    }

    @Test
    public void ignoresPunctuationOnlyText() {
        assertTrue(SpeechTextChunker.split("   ... --- !!!  ").isEmpty());
        assertTrue(SpeechTextChunker.split(null).isEmpty());
    }
}
