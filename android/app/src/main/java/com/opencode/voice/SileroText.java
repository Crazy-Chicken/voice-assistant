package com.opencode.voice;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Russian text preparation for the Silero TTS engine: markdown/URL cleanup,
 * numbers/dates/times/percentages, simple Latin transliteration and a light
 * stress/dictionary pass used before sending text to the model.
 */
public final class SileroText {
    private static final Pattern URL = Pattern.compile("(?i)https?://\\S+|www\\.\\S+");
    private static final Pattern EMAIL =
            Pattern.compile("(?i)[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}");
    private static final Pattern DATE =
            Pattern.compile("(?<!\\d)(\\d{1,2})[./](\\d{1,2})[./](\\d{2}|\\d{4})(?!\\d)");
    private static final Pattern TIME =
            Pattern.compile("(?<!\\d)([01]?\\d|2[0-3]):([0-5]\\d)(?!\\d)");
    private static final Pattern PERCENT =
            Pattern.compile("(-?\\d+(?:[.,]\\d+)?)\\s*%");
    private static final Pattern PHONE =
            Pattern.compile("(?<![\\d\\p{L}])(\\+?\\d[\\d\\s\\-()]{5,}\\d)(?![\\d\\p{L}])");
    private static final Pattern NUMBER =
            Pattern.compile("(?<![\\d\\p{L}])(-?)(\\d+(?:[.,]\\d+)?)");
    private static final Pattern LATIN = Pattern.compile("[A-Za-z]+(?:[-'][A-Za-z]+)*");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern CYRILLIC_WORD = Pattern.compile("[а-яё]+");

    private static final String[] MONTHS_GEN = {
            "января", "февраля", "марта", "апреля", "мая", "июня",
            "июля", "августа", "сентября", "октября", "ноября", "декабря"
    };
    private static final String[] DIGITS = {
            "ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять"
    };
    private static final Map<String, String> LATIN_WORDS = new HashMap<>();
    private static final Map<Character, String> LETTER_NAMES = new HashMap<>();

    static {
        LATIN_WORDS.put("api", "апи");
        LATIN_WORDS.put("ai", "эй ай");
        LATIN_WORDS.put("gpt", "джи пи ти");
        LATIN_WORDS.put("usb", "ю эс би");
        LATIN_WORDS.put("json", "джейсон");
        LATIN_WORDS.put("http", "аш ти ти пи");
        LATIN_WORDS.put("https", "аш ти ти пи эс");
        LATIN_WORDS.put("wifi", "вай фай");
        LATIN_WORDS.put("wi-fi", "вай фай");
        LATIN_WORDS.put("telegram", "телеграм");
        LATIN_WORDS.put("youtube", "ютуб");
        LATIN_WORDS.put("android", "андроид");
        LATIN_WORDS.put("assistant", "ассистент");
        LATIN_WORDS.put("voice", "войс");
        LATIN_WORDS.put("ok", "окей");
        LATIN_WORDS.put("okay", "окей");
        LATIN_WORDS.put("iphone", "айфон");
        LATIN_WORDS.put("ipad", "айпад");
        LATIN_WORDS.put("google", "гугл");
        LATIN_WORDS.put("android", "андроид");
        LATIN_WORDS.put("opencode", "опен код");
        // Russian letter names for uppercase abbreviations (А, Бэ, Вэ…).
        String letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        String[] names = {
                "а", "бэ", "цэ", "дэ", "е", "эф", "гэ", "аш", "и", "джей", "ка", "эль", "эм",
                "эн", "о", "пэ", "кю", "эр", "эс", "тэ", "у", "вэ", "дабл ю", "икс", "игрек", "зет"
        };
        for (int i = 0; i < letters.length(); i++) LETTER_NAMES.put(letters.charAt(i), names[i]);
    }

    private static final String[] HUNDREDS = {
            "", "сто", "двести", "триста", "четыреста", "пятьсот",
            "шестьсот", "семьсот", "восемьсот", "девятьсот"
    };
    private static final String[] TENS = {
            "", "", "двадцать", "тридцать", "сорок", "пятьдесят",
            "шестьдесят", "семьдесят", "восемьдесят", "девяносто"
    };
    private static final String[] TEENS = {
            "десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать",
            "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать"
    };
    private static final String[] UNITS_M = {
            "", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять"
    };
    private static final String[] UNITS_F = {
            "", "одна", "две", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять"
    };
    private static final String[] ORDINAL_UNITS = {
            "", "первый", "второй", "третий", "четвёртый", "пятый",
            "шестой", "седьмой", "восьмой", "девятый"
    };
    private static final String[] ORDINAL_TEENS = {
            "десятый", "одиннадцатый", "двенадцатый", "тринадцатый", "четырнадцатый",
            "пятнадцатый", "шестнадцатый", "семнадцатый", "восемнадцатый", "девятнадцатый"
    };
    private static final String[] ORDINAL_TENS = {
            "", "", "двадцатый", "тридцатый", "сороковой", "пятидесятый",
            "шестидесятый", "семидесятый", "восьмидесятый", "девяностый"
    };
    private static final String[] ORDINAL_HUNDREDS = {
            "", "сотый", "двухсотый", "трёхсотый", "четырёхсотый", "пятисотый",
            "шестисотый", "семисотый", "восьмисотый", "девятисотый"
    };

    private SileroText() {
    }

    public static String normalize(String input) {
        if (input == null) return "";
        String s = input.replace('\u00a0', ' ').replace('\u202f', ' ')
                .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        s = URL.matcher(s).replaceAll(" ссылка ");
        s = EMAIL.matcher(s).replaceAll(" почта ");
        s = s.replace('−', '-').replace('—', '–');
        s = s.replaceAll("[*_`~|#]", " ");

        s = replaceWith(DATE, s, m -> expandDate(m.group(1), m.group(2), m.group(3)));
        s = replaceWith(TIME, s, m -> expandTime(m.group(1), m.group(2)));
        s = replaceWith(PERCENT, s, m -> expandPercent(m.group(1)));
        s = replaceWith(PHONE, s, m -> expandPhone(m.group(1)));
        s = s.replaceAll("(?<=\\d)\\s*[-–—]\\s*(?=\\d)", " – ");
        final String numberSource = s;
        s = replaceWith(NUMBER, s, m -> {
            String sign = m.group(1);
            String digits = m.group(2);
            String after = numberSource.substring(Math.min(numberSource.length(), m.end()));
            boolean feminine = usesFeminineForm(digits, nextWord(after));
            String words = expandNumber(digits, feminine);
            return (sign == null || sign.isEmpty() ? "" : "минус ") + words;
        });
        s = s.replaceAll("(?i)\\b(?:°C|°С)\\b", " градусов цельсия ");
        s = s.replace("°C", " градусов цельсия ").replace("°С", " градусов цельсия ");
        s = s.replace("%", " процентов ").replace("₽", " рублей ")
                .replaceAll("(?i)\\bруб\\.", " рублей ")
                .replaceAll("(?i)\\bкм\\b", " километров ")
                .replaceAll("(?i)\\bкг\\b", " килограммов ");
        s = replaceWith(LATIN, s, m -> transliterate(m.group()));
        s = s.replace("+", " плюс ").replace("№", " номер ")
                .replace("&", " и ").replace("@", " собака ")
                .replace("=", " равно ").replace("/", " или ");
        s = s.replaceAll("[\\[\\](){}<>\"«»„“”‘’‹›]", " ");
        s = s.toLowerCase(Locale.ROOT);
        StringBuilder clean = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'а' && c <= 'я') || c == 'ё'
                    || (c >= '0' && c <= '9')
                    || c == ' ' || c == ',' || c == '.' || c == '!' || c == '?'
                    || c == ':' || c == ';' || c == '-' || c == '–' || c == '…') {
                clean.append(c);
            } else {
                clean.append(' ');
            }
        }
        s = SPACES.matcher(clean).replaceAll(" ").trim();
        s = s.replaceAll("\\s+([,.;:!?…])", "$1");
        if (s.isEmpty() || !s.matches(".*[а-яё].*")) return "";
        char last = s.charAt(s.length() - 1);
        if (last != '.' && last != '!' && last != '?' && last != '…') s += ".";
        return s;
    }

    private interface Replacer {
        String replace(Matcher matcher);
    }

    private static String replaceWith(Pattern pattern, String source, Replacer replacer) {
        Matcher matcher = pattern.matcher(source);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacer.replace(matcher)));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String nextWord(String after) {
        int i = 0;
        while (i < after.length() && !Character.isLetter(after.charAt(i))) i++;
        int start = i;
        while (i < after.length() && Character.isLetter(after.charAt(i))) i++;
        return after.substring(start, i).toLowerCase(Locale.ROOT);
    }

    private static boolean usesFeminineForm(String digits, String nextWord) {
        if (nextWord.isEmpty()) return false;
        String clean = digits.replace(',', '.').replaceFirst("\\.\\d+$", "");
        int value;
        try {
            value = Math.abs(Integer.parseInt(clean));
        } catch (Exception e) {
            return false;
        }
        int mod100 = value % 100;
        if (mod100 >= 5 && mod100 <= 20) return false;
        int mod10 = value % 10;
        if (mod10 == 1) {
            return nextWord.endsWith("а") || nextWord.endsWith("я");
        }
        if (mod10 >= 2 && mod10 <= 4) {
            return nextWord.endsWith("ы") || nextWord.endsWith("и");
        }
        return false;
    }

    private static String expandDate(String dayText, String monthText, String yearText) {
        int day = parseInt(dayText, 1);
        int month = parseInt(monthText, 1);
        int year = parseInt(yearText, 0);
        if (yearText.length() == 2) year += 2000;
        if (day < 1 || day > 31 || month < 1 || month > 12) return dayText + "." + monthText + "." + yearText;
        StringBuilder out = new StringBuilder();
        out.append(ordinal(day, "neuter")).append(' ');
        out.append(MONTHS_GEN[month - 1]);
        if (year > 0) {
            out.append(' ').append(yearOrdinalGenitive(year)).append(" года");
        }
        return out.toString();
    }

    private static String expandTime(String hourText, String minuteText) {
        int hour = parseInt(hourText, 0);
        int minute = parseInt(minuteText, 0);
        StringBuilder out = new StringBuilder();
        out.append(cardinal(hour, false)).append(' ').append(plural(hour, "час", "часа", "часов"));
        if (minute > 0) {
            out.append(' ').append(cardinal(minute, true)).append(' ')
                    .append(plural(minute, "минута", "минуты", "минут"));
        }
        return out.toString();
    }

    private static String expandPercent(String numberText) {
        boolean decimal = numberText.indexOf('.') >= 0 || numberText.indexOf(',') >= 0;
        String normalized = numberText.replace(',', '.');
        int intPart = 0;
        try {
            intPart = (int) Math.abs(Double.parseDouble(normalized));
        } catch (Exception ignored) {
            // keep default
        }
        String words = expandNumber(normalized, false);
        String form = decimal ? "процента" : plural(intPart, "процент", "процента", "процентов");
        return words + " " + form;
    }

    private static String expandPhone(String token) {
        String digits = token.replaceAll("\\D", "");
        if (digits.length() < 7) return token;
        StringBuilder out = new StringBuilder();
        if (token.trim().startsWith("+")) out.append("плюс ");
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0) out.append(' ');
            out.append(DIGITS[digits.charAt(i) - '0']);
        }
        return out.toString();
    }

    private static String expandNumber(String token, boolean feminine) {
        String normalized = token.replace(',', '.');
        int dot = normalized.indexOf('.');
        if (dot < 0) {
            long value;
            try {
                value = Long.parseLong(normalized);
            } catch (Exception e) {
                return token;
            }
            String digits = normalized.replaceFirst("^0+(?=\\d)", "");
            if (digits.length() >= 7) return expandPhone(digits);
            return cardinal(value, feminine);
        }
        String intText = normalized.substring(0, dot);
        String fracText = normalized.substring(dot + 1);
        long intPart;
        try {
            intPart = Long.parseLong(intText);
        } catch (Exception e) {
            return token;
        }
        StringBuilder out = new StringBuilder(cardinal(intPart, false)).append(" целых");
        if (!fracText.isEmpty() && !allZeroes(fracText)) {
            int frac = parseInt(fracText, 0);
            String unit;
            switch (fracText.length()) {
                case 1:
                    unit = "десятых";
                    break;
                case 2:
                    unit = "сотых";
                    break;
                default:
                    unit = "тысячных";
                    frac = parseInt(fracText.substring(0, 3), 0);
                    break;
            }
            out.append(' ').append(cardinal(frac, true)).append(' ').append(unit);
        }
        return out.toString();
    }

    private static boolean allZeroes(String text) {
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) != '0') return false;
        return true;
    }

    static String cardinal(long value, boolean feminine) {
        if (value == 0) return "ноль";
        if (value < 0) return "минус " + cardinal(-value, feminine);
        StringBuilder out = new StringBuilder();
        long millions = (value / 1_000_000L) % 1000L;
        if (millions > 0) {
            appendWord(out, triplet(millions, false));
            out.append(' ').append(plural(millions, "миллион", "миллиона", "миллионов"));
        }
        long thousands = (value / 1000L) % 1000L;
        if (thousands > 0) {
            appendWord(out, triplet(thousands, true));
            out.append(' ').append(plural(thousands, "тысяча", "тысячи", "тысяч"));
        }
        long rest = value % 1000L;
        if (rest > 0) {
            appendWord(out, triplet(rest, feminine));
        }
        return out.toString().trim();
    }

    private static void appendWord(StringBuilder out, String word) {
        if (word == null || word.isEmpty()) return;
        if (out.length() > 0) out.append(' ');
        out.append(word);
    }

    private static String triplet(long value, boolean feminine) {
        int n = (int) (value % 1000L);
        StringBuilder out = new StringBuilder();
        int hundreds = n / 100;
        if (hundreds > 0) out.append(HUNDREDS[hundreds]);
        int rest = n % 100;
        if (rest >= 10 && rest <= 19) {
            appendWord(out, TEENS[rest - 10]);
        } else {
            int tens = rest / 10;
            int units = rest % 10;
            if (tens > 0) appendWord(out, TENS[tens]);
            if (units > 0) appendWord(out, (feminine ? UNITS_F : UNITS_M)[units]);
        }
        return out.toString();
    }

    private static String ordinal(int n, String gender) {
        if (n <= 0) return gender.equals("genitive") ? "нулевого" : "нулевое";
        String raw;
        if (n < 10) {
            raw = ORDINAL_UNITS[n];
        } else if (n < 20) {
            raw = ORDINAL_TEENS[n - 10];
        } else if (n < 100) {
            int tens = n / 10;
            int units = n % 10;
            raw = units == 0 ? ORDINAL_TENS[tens] : TENS[tens] + " " + ORDINAL_UNITS[units];
        } else if (n < 1000) {
            int hundreds = n / 100;
            int rest = n % 100;
            raw = rest == 0 ? ORDINAL_HUNDREDS[hundreds]
                    : HUNDREDS[hundreds] + " " + ordinal(rest, "masculine");
        } else {
            int thousands = n / 1000;
            int rest = n % 1000;
            String prefix = cardinal(thousands, true) + " " + plural(thousands, "тысяча", "тысячи", "тысяч");
            raw = rest == 0 ? prefix : prefix + " " + ordinal(rest, "masculine");
        }
        return applyOrdinalGender(raw, gender);
    }

    private static String yearOrdinalGenitive(int year) {
        if (year >= 1000 && year < 10000) {
            int thousands = year / 1000;
            int rest = year % 1000;
            String prefix = cardinal(thousands, true) + " "
                    + plural(thousands, "тысяча", "тысячи", "тысяч");
            if (rest == 0) {
                return prefix;
            }
            return prefix + " " + ordinal(rest, "genitive");
        }
        return ordinal(year, "genitive");
    }

    private static String applyOrdinalGender(String raw, String gender) {
        if (!gender.equals("genitive") && !gender.equals("neuter")) return raw;
        int lastSpace = raw.lastIndexOf(' ');
        String prefix = lastSpace >= 0 ? raw.substring(0, lastSpace + 1) : "";
        String word = lastSpace >= 0 ? raw.substring(lastSpace + 1) : raw;
        if (gender.equals("genitive")) {
            if (word.endsWith("ый")) word = word.substring(0, word.length() - 2) + "ого";
            else if (word.endsWith("ий")) word = word.substring(0, word.length() - 2) + "его";
            else if (word.endsWith("ой")) word = word.substring(0, word.length() - 2) + "ого";
        } else {
            if (word.endsWith("ый")) word = word.substring(0, word.length() - 2) + "ое";
            else if (word.endsWith("ий")) word = word.substring(0, word.length() - 2) + "ье";
            else if (word.endsWith("ой")) word = word.substring(0, word.length() - 2) + "ое";
        }
        return prefix + word;
    }

    private static String plural(long n, String one, String few, String many) {
        long mod100 = Math.abs(n) % 100L;
        long mod10 = Math.abs(n) % 10L;
        if (mod100 >= 11 && mod100 <= 14) return many;
        if (mod10 == 1) return one;
        if (mod10 >= 2 && mod10 <= 4) return few;
        return many;
    }

    private static int parseInt(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    static String transliterate(String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        String common = LATIN_WORDS.get(lower);
        if (common != null) return common;
        boolean upperAbbrev = token.length() >= 2 && token.length() <= 5 && token.equals(token.toUpperCase(Locale.ROOT));
        if (upperAbbrev) {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < token.length(); i++) {
                String name = LETTER_NAMES.get(token.charAt(i));
                if (name == null) return genericTranslit(lower);
                if (out.length() > 0) out.append(' ');
                out.append(name);
            }
            return out.toString();
        }
        return genericTranslit(lower);
    }

    private static String genericTranslit(String word) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < word.length()) {
            String two = i + 1 < word.length() ? word.substring(i, i + 2) : "";
            String mapped = null;
            switch (two) {
                case "sh": mapped = "ш"; break;
                case "ch": mapped = "ч"; break;
                case "zh": mapped = "ж"; break;
                case "kh": mapped = "х"; break;
                case "ts": mapped = "ц"; break;
                case "ya": mapped = "я"; break;
                case "yu": mapped = "ю"; break;
                case "yo": mapped = "ё"; break;
                case "ye": mapped = "е"; break;
                case "ph": mapped = "ф"; break;
                case "th": mapped = "т"; break;
                case "ck": mapped = "к"; break;
                case "qu": mapped = "кв"; break;
                default: break;
            }
            if (mapped != null) {
                out.append(mapped);
                i += 2;
                continue;
            }
            char c = word.charAt(i++);
            out.append(translitChar(c));
        }
        return out.toString();
    }

    private static String translitChar(char c) {
        switch (c) {
            case 'a': return "а";
            case 'b': return "б";
            case 'c': return "к";
            case 'd': return "д";
            case 'e': return "е";
            case 'f': return "ф";
            case 'g': return "г";
            case 'h': return "х";
            case 'i': return "и";
            case 'j': return "дж";
            case 'k': return "к";
            case 'l': return "л";
            case 'm': return "м";
            case 'n': return "н";
            case 'o': return "о";
            case 'p': return "п";
            case 'q': return "к";
            case 'r': return "р";
            case 's': return "с";
            case 't': return "т";
            case 'u': return "у";
            case 'v': return "в";
            case 'w': return "в";
            case 'x': return "кс";
            case 'y': return "и";
            case 'z': return "з";
            case '-': return "-";
            case '\'': return "";
            default: return " ";
        }
    }

    /**
     * Accents a normalized Russian sentence. Instead of a full morphological
     * analyzer this uses the Silero stress model via {@code accentor} for words
     * with unknown stress, the model exception table and the correction
     * dictionaries. Calls {@code accentor} only once per batch of words.
     */
    public interface StressPredictor {
        /** Returns [stressRows, yoRows] with probabilities for the given words. */
        float[][][] predict(java.util.List<String> words) throws Exception;
    }

    public static String accent(String text, java.util.Map<String, int[]> exceptions,
                                java.util.Map<String, String> yoDict,
                                java.util.Map<String, String> stressDict,
                                StressPredictor predictor) throws Exception {
        if (text == null || text.isEmpty()) return "";
        Matcher matcher = CYRILLIC_WORD.matcher(text);
        java.util.List<int[]> spans = new java.util.ArrayList<>();
        java.util.List<String> words = new java.util.ArrayList<>();
        while (matcher.find()) {
            spans.add(new int[]{matcher.start(), matcher.end()});
            words.add(matcher.group());
        }
        if (words.isEmpty()) return text;
        String[] result = new String[words.size()];
        java.util.List<Integer> pending = new java.util.ArrayList<>();
        java.util.List<String> pendingWords = new java.util.ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (word.indexOf('ё') >= 0) {
                result[i] = stressYo(word);
            } else if (yoDict != null && yoDict.containsKey(word)) {
                result[i] = stressYo(yoDict.get(word));
            } else if (exceptions != null && exceptions.containsKey(word)) {
                int[] exc = exceptions.get(word);
                result[i] = exceptionWord(word, exc[0], exc[1]);
            } else {
                pending.add(i);
                pendingWords.add(word);
            }
        }
        if (!pending.isEmpty()) {
            float[][][] predicted = predictor.predict(pendingWords);
            float[][] stressRows = predicted[0];
            float[][] yoRows = predicted[1];
            for (int k = 0; k < pending.size(); k++) {
                int index = pending.get(k);
                String word = pendingWords.get(k);
                result[index] = accentByModel(word, stressRows[k], yoRows[k]);
            }
        }
        if (stressDict != null) {
            for (int i = 0; i < words.size(); i++) {
                String override = stressDict.get(words.get(i));
                if (override != null && !override.isEmpty()) result[i] = override;
            }
        }
        StringBuilder out = new StringBuilder(text.length() + words.size());
        int last = 0;
        for (int i = 0; i < spans.size(); i++) {
            int start = spans.get(i)[0];
            int end = spans.get(i)[1];
            out.append(text, last, start).append(result[i]);
            last = end;
        }
        out.append(text, last, text.length());
        return out.toString();
    }

    private static String stressYo(String word) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (c == 'ё') out.append('+');
            out.append(c);
        }
        return out.toString();
    }

    private static String exceptionWord(String word, int stressIndex, int yoIndex) {
        char[] chars = word.toCharArray();
        if (yoIndex >= 0 && yoIndex < chars.length && chars[yoIndex] == 'е') chars[yoIndex] = 'ё';
        int stress = Math.max(0, Math.min(chars.length - 1, stressIndex));
        return new String(chars, 0, stress) + "+" + new String(chars, stress, chars.length - stress);
    }

    private static String accentByModel(String word, float[] stressRow, float[] yoRow) {
        java.util.List<Integer> vowels = new java.util.ArrayList<>();
        java.util.List<Integer> yePositions = new java.util.ArrayList<>();
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (isVowel(c)) vowels.add(i);
            if (c == 'е') yePositions.add(i);
        }
        if (vowels.isEmpty()) return word;
        int stressIdx = 0;
        float best = -Float.MAX_VALUE;
        int limit = Math.min(vowels.size(), stressRow == null ? 1 : stressRow.length);
        for (int i = 0; i < limit; i++) {
            if (stressRow[i] > best) {
                best = stressRow[i];
                stressIdx = i;
            }
        }
        int stressChar = vowels.get(stressIdx);
        char[] chars = word.toCharArray();
        if (yoRow != null && yoRow.length > 1 && yePositions.size() > 0) {
            int yoBest = 0;
            float yoProb = -Float.MAX_VALUE;
            for (int i = 0; i < yoRow.length; i++) {
                if (yoRow[i] > yoProb) {
                    yoProb = yoRow[i];
                    yoBest = i;
                }
            }
            if (yoBest > 0 && yoProb > 0.5f && yoBest - 1 < yePositions.size()) {
                int yoChar = yePositions.get(yoBest - 1);
                if (yoChar == stressChar) chars[yoChar] = 'ё';
            }
        }
        return new String(chars, 0, stressChar) + "+"
                + new String(chars, stressChar, chars.length - stressChar);
    }

    private static boolean isVowel(char c) {
        return c == 'а' || c == 'о' || c == 'у' || c == 'ы' || c == 'э'
                || c == 'и' || c == 'е' || c == 'я' || c == 'ё' || c == 'ю';
    }
}
