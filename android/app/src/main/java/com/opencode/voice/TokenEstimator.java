package com.opencode.voice;

/**
 * Small local token estimate. It is intentionally conservative: it never
 * returns fewer tokens than a word-based estimate, because overflowing a model
 * context is worse than leaving some free space.
 */
public final class TokenEstimator {
    private TokenEstimator() {
    }

    public static int estimate(String text) {
        if (text == null || text.isEmpty()) return 0;
        int tokens = 0;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (cjk(c)) {
                tokens++;
                i++;
                continue;
            }
            if (punctuation(c)) {
                tokens++;
                i++;
                continue;
            }
            int start = i;
            boolean cyrillic = false;
            boolean asciiWord = true;
            while (i < text.length()) {
                char value = text.charAt(i);
                if (Character.isWhitespace(value) || punctuation(value)) break;
                if (cyrillic(value)) cyrillic = true;
                if (value > 127) asciiWord = false;
                i++;
            }
            int length = Math.max(1, i - start);
            if (length <= 2) {
                tokens++;
            } else if (cyrillic) {
                tokens += Math.max(1, (length + 1) / 2);
            } else if (asciiWord && length > 40 && base64(text, start, i)) {
                tokens += Math.max(3, (length * 2) / 3);
            } else {
                tokens += Math.max(1, (length + 3) / 4);
            }
        }
        return Math.max(1, tokens);
    }

    public static int estimateWithOverhead(String text) {
        if (text == null || text.isEmpty()) return 0;
        return estimate(text) + 4;
    }

    private static boolean base64(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '+' || c == '/' || c == '=';
            if (!ok) return false;
        }
        return true;
    }

    private static boolean cyrillic(char c) {
        return (c >= 'А' && c <= 'я') || c == 'Ё' || c == 'ё'
                || c == 'І' || c == 'і' || c == 'Ї' || c == 'ї'
                || c == 'Є' || c == 'є' || c == 'Ґ' || c == 'ґ';
    }

    private static boolean cjk(char c) {
        return (c >= '\u4E00' && c <= '\u9FFF')
                || (c >= '\u3040' && c <= '\u30FF')
                || (c >= '\uAC00' && c <= '\uD7AF');
    }

    private static boolean punctuation(char c) {
        return "{}[]()<>.,;:!?/\\|@#$%^&*+=~`\"'«»—–…".indexOf(c) >= 0;
    }
}
