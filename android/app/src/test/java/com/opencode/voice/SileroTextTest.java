package com.opencode.voice;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SileroTextTest {
    @Test
    public void normalizesNumbersTimeDatesAndPercent() {
        String time = SileroText.normalize("В 21:30 будет 2 книги и 5%");
        assertTrue(time, time.contains("двадцать один час тридцать минут"));
        assertTrue(time, time.contains("две книги"));
        assertTrue(time, time.contains("пять процентов"));

        String date = SileroText.normalize("05.12.2020");
        assertTrue(date, date.contains("пятое декабря"));
        assertTrue(date, date.contains("две тысячи двадцатого года"));

        String money = SileroText.normalize("около 3 км и 2 градуса");
        assertTrue(money, money.contains("три километров") || money.contains("трёх километров")
                || money.contains("три километра"));
        assertTrue(money, money.contains("два градуса"));

        String phone = SileroText.normalize("+7 012 345-06-78");
        assertTrue(phone, phone.contains("плюс семь"));
        assertTrue(phone, phone.contains("ноль"));
    }

    @Test
    public void cleansMarkdownAndTransliteratesLatin() {
        String text = SileroText.normalize("**Привет** [ссылка](https://example.com) API и Telegram!");
        assertFalse(text, text.contains("*"));
        assertFalse(text, text.contains("http"));
        assertTrue(text, text.contains("привет"));
        assertTrue(text, text.contains("ссылка"));
        assertTrue(text, text.contains("апи"));
        assertTrue(text, text.contains("телеграм"));
        assertTrue(text, text.endsWith("!"));
    }

    @Test
    public void leavesEmptyInputEmpty() {
        assertTrue(SileroText.normalize("   ... ---  ").isEmpty());
        assertTrue(SileroText.normalize(null).isEmpty());
    }
}
