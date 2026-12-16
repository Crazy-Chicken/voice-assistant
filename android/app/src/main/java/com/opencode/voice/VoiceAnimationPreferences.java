package com.opencode.voice;

import android.content.Context;

/** Persisted voice animation style shown around the orb and record button. */
public final class VoiceAnimationPreferences {
    public static final String PREF = "voiceAnimationStyle";

    public static final String[] IDS = {
            "rings", "halo", "ripple", "orbit", "pulse",
            "aurora", "plasma", "equalizer", "sonar", "particles"
    };
    public static final String[] NAMES = {
            "Плавные круги",
            "Дыхание и ореол",
            "Волны на воде",
            "Орбиты",
            "Пульс",
            "Аврора",
            "Плазма",
            "Эквалайзер",
            "Сонар",
            "Частицы"
    };
    public static final String[] DESCRIPTIONS = {
            "Мягкие волны вокруг сферы и кнопки. В покое едва заметно дышат, от голоса раскрываются и расходятся рябью.",
            "Широкий мягкий ореол и тонкие кольца. Медленно дышит в покое, от голоса ярче светится и расширяется.",
            "Как круги на воде. Даже в тишине плавно расходятся, а голос ускоряет и усиливает волны.",
            "Несколько наклонных орбит медленно вращаются вокруг центра и оживают от голоса.",
            "Ритмичный пульс колец и расходящиеся импульсы; голос ускоряет и усиливает биение.",
            "Разноцветные светящиеся ленты, плавно обтекающие сферу и кнопку.",
            "Жидкие перетекающие пятна-капли, которые колышутся и растут от голоса.",
            "Круговой эквалайзер из мягких округлых столбиков, повторяющий ритм речи.",
            "Вращающийся луч сонара и расходящиеся импульсы-пинги.",
            "Светящиеся частицы, вращающиеся вокруг центра по наклонным орбитам; голос разгоняет и разбрасывает их."
    };
    public static final int CLASSIC_COUNT = 5;
    public static final String DEFAULT = IDS[0];

    private VoiceAnimationPreferences() {
    }

    public static String get(Context context) {
        String value = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .getString(PREF, DEFAULT);
        return normalize(value);
    }

    public static void set(Context context, String style) {
        context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .edit().putString(PREF, normalize(style)).apply();
    }

    public static String normalize(String style) {
        return isValid(style) ? style : DEFAULT;
    }

    public static boolean isValid(String id) {
        return indexOf(id) >= 0;
    }

    public static int indexOf(String id) {
        if (id == null) return -1;
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(id)) return i;
        }
        return -1;
    }

    public static String idAt(int index) {
        int safe = Math.max(0, Math.min(IDS.length - 1, index));
        return IDS[safe];
    }

    public static String nameAt(int index) {
        int safe = Math.max(0, Math.min(NAMES.length - 1, index));
        return NAMES[safe];
    }

    public static String descriptionAt(int index) {
        int safe = Math.max(0, Math.min(DESCRIPTIONS.length - 1, index));
        return DESCRIPTIONS[safe];
    }

    public static String displayName(String id) {
        int index = indexOf(id);
        if (index < 0) index = 0;
        return (index + 1) + "/" + IDS.length + " · " + NAMES[index];
    }

    public static String groupLabel(int index) {
        return index < CLASSIC_COUNT ? "Классика" : "Эксперимент";
    }
}
