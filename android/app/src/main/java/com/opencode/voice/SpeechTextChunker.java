package com.opencode.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits an assistant response into sentence-sized chunks for local neural
 * speech synthesis while preserving the exact character range of every chunk
 * in the original text. This lets the subtitle ticker map audio playback
 * progress back to the displayed answer.
 */
public final class SpeechTextChunker {
    public static final int MAX_CHUNK_CHARS = 220;

    private static final Pattern MARKDOWN_LINK =
            Pattern.compile("!?\\[([^\\]]*)]\\(([^)]*)\\)");

    public static final class Chunk {
        public final int start;
        public final int end;
        public final String text;

        Chunk(int start, int end, String text) {
            this.start = start;
            this.end = end;
            this.text = text;
        }
    }

    private SpeechTextChunker() {
    }

    /**
     * Returns speakable chunks with original-string indices. Formatting
     * markers are replaced by spaces (never removed), so every character
     * keeps its original position for subtitle synchronization.
     */
    public static List<Chunk> split(String source) {
        List<Chunk> chunks = new ArrayList<>();
        if (source == null || source.trim().isEmpty()) return chunks;
        char[] clean = speakableChars(source);
        int length = clean.length;
        int pos = 0;
        while (pos < length) {
            while (pos < length && isBreakChar(clean[pos])) pos++;
            if (pos >= length) break;
            int start = pos;
            int hardLimit = Math.min(length, start + MAX_CHUNK_CHARS);
            int sentenceBoundary = -1;
            int softBoundary = -1;
            for (int i = start; i < hardLimit; i++) {
                char c = clean[i];
                if (c == '\n' || c == '\r' || c == '\t') {
                    sentenceBoundary = i;
                    break;
                }
                if (isSentenceEnd(c)) {
                    int end = i + 1;
                    while (end < length && end < hardLimit
                            && isClosingQuoteOrBracket(clean[end])) {
                        end++;
                    }
                    if (end >= length || isBreakChar(clean[end])) {
                        sentenceBoundary = end;
                        break;
                    }
                }
                if (c == ';' || c == ':' || c == ',' || c == '—' || c == '-') {
                    softBoundary = i + 1;
                }
            }
            int boundary;
            if (sentenceBoundary > start) {
                boundary = sentenceBoundary;
            } else if (start + MAX_CHUNK_CHARS < length) {
                int candidate = softBoundary > start
                        ? softBoundary : findSpaceBoundary(clean, start, hardLimit);
                boundary = candidate > start ? candidate : hardLimit;
            } else {
                boundary = length;
            }
            int end = boundary;
            while (start < end && Character.isWhitespace(clean[start])) start++;
            while (end > start && Character.isWhitespace(clean[end - 1])) end--;
            if (end > start && hasPronounceable(clean, start, end)) {
                char[] chunkChars = new char[end - start];
                System.arraycopy(clean, start, chunkChars, 0, chunkChars.length);
                for (int i = 0; i < chunkChars.length; i++) {
                    if (chunkChars[i] == '\n' || chunkChars[i] == '\r' || chunkChars[i] == '\t') {
                        chunkChars[i] = ' ';
                    }
                }
                chunks.add(new Chunk(start, end, new String(chunkChars)));
            }
            pos = Math.max(boundary, pos + 1);
        }
        return chunks;
    }

    /**
     * Builds a same-length speakable copy of the source text. Markdown markers
     * and link targets are replaced by spaces, keeping labels and prose.
     */
    static char[] speakableChars(String source) {
        char[] out = source.toCharArray();
        Matcher matcher = MARKDOWN_LINK.matcher(new String(out));
        while (matcher.find()) {
            for (int i = matcher.start(); i < matcher.start(1); i++) out[i] = ' ';
            for (int i = matcher.end(1); i < matcher.end(); i++) out[i] = ' ';
        }
        for (int i = 0; i < out.length; i++) {
            char c = out[i];
            if (c == '#' || c == '*' || c == '`' || c == '~' || c == '|' || c == '\\') {
                out[i] = ' ';
            }
        }
        // Markdown list bullets at line starts.
        for (int i = 0; i < out.length; i++) {
            if (out[i] != '-' && out[i] != '+') continue;
            boolean lineStart = i == 0 || out[i - 1] == ' ' || out[i - 1] == '\n';
            if (lineStart && i + 1 < out.length && out[i + 1] == ' ') {
                out[i] = ' ';
            }
        }
        return out;
    }

    private static int findSpaceBoundary(char[] chars, int start, int hardLimit) {
        for (int i = hardLimit - 1; i > start; i--) {
            if (Character.isWhitespace(chars[i])) return i;
        }
        return -1;
    }

    private static boolean hasPronounceable(char[] chars, int start, int end) {
        for (int i = start; i < end; i++) {
            if (Character.isLetterOrDigit(chars[i])) return true;
        }
        return false;
    }

    private static boolean isBreakChar(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r'
                || c == '\u00a0' || c == '\u202f';
    }

    private static boolean isSentenceEnd(char c) {
        return c == '.' || c == '!' || c == '?' || c == '…';
    }

    private static boolean isClosingQuoteOrBracket(char c) {
        return c == '"' || c == '\'' || c == '»' || c == '”'
                || c == ')' || c == ']';
    }
}
