package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;

/**
 * Small theme registry: Material theme for widgets and a matching palette for
 * programmatically built views.
 */
public final class ThemeManager {
    public static final String PREFS = "opencode_voice";
    public static final String KEY = "themePreset";
    public static final String[] IDS = {
            "teal", "violet", "sunset", "mono", "oled", "emerald", "crimson", "ice"
    };
    public static final String[] LABELS = {
            "Бирюзовая", "Фиолетовая", "Закат", "Монохром",
            "OLED", "Изумрудная", "Кармин", "Лёд"
    };

    private ThemeManager() {
    }

    public static String current(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String value = prefs.getString(KEY, "teal");
        for (String id : IDS) {
            if (id.equals(value)) return value;
        }
        return "teal";
    }

    public static int themeRes(Context context) {
        switch (current(context)) {
            case "violet":
                return R.style.Theme_VoiceAssistant_Violet;
            case "sunset":
                return R.style.Theme_VoiceAssistant_Sunset;
            case "mono":
                return R.style.Theme_VoiceAssistant_Mono;
            case "oled":
                return R.style.Theme_VoiceAssistant_OLED;
            case "emerald":
                return R.style.Theme_VoiceAssistant_Emerald;
            case "crimson":
                return R.style.Theme_VoiceAssistant_Crimson;
            case "ice":
                return R.style.Theme_VoiceAssistant_Ice;
            default:
                return R.style.Theme_VoiceAssistant_Teal;
        }
    }

    public static String label(String id) {
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(id)) return LABELS[i];
        }
        return LABELS[0];
    }

    public static int color(Context context, int baseColorRes) {
        Palette p = palette(current(context));
        if (baseColorRes == R.color.bg) return p.bg;
        if (baseColorRes == R.color.bg_mid) return p.bgMid;
        if (baseColorRes == R.color.surface) return p.surface;
        if (baseColorRes == R.color.surface_high) return p.surfaceHigh;
        if (baseColorRes == R.color.primary) return p.primary;
        if (baseColorRes == R.color.primary_dim) return p.primaryDim;
        if (baseColorRes == R.color.on_primary) return p.onPrimary;
        if (baseColorRes == R.color.text) return p.text;
        if (baseColorRes == R.color.text_muted) return p.textMuted;
        if (baseColorRes == R.color.error) return p.error;
        if (baseColorRes == R.color.outline) return p.outline;
        return context.getColor(baseColorRes);
    }

    public static GradientDrawable background(Context context) {
        return backgroundFor(current(context));
    }

    public static GradientDrawable backgroundFor(String id) {
        Palette p = palette(id);
        return new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{p.bgMid, p.bg});
    }

    public static int previewBackground(String id) {
        return palette(id).bgMid;
    }

    public static int previewSurface(String id) {
        return palette(id).surface;
    }

    public static int previewPrimary(String id) {
        return palette(id).primary;
    }

    private static Palette palette(String id) {
        switch (id) {
            case "violet":
                return new Palette(
                        0xFF0B0818, 0xFF130E26, 0xFF1A1430, 0xFF241A42,
                        0xFFB79CFF, 0xFF8065D6, 0xFF170B33,
                        0xFFF1ECFF, 0xFFA79BC8, 0xFF3B2D5F, 0xFFFF6B8A);
            case "sunset":
                return new Palette(
                        0xFF180B0D, 0xFF241014, 0xFF2A151B, 0xFF3A1D24,
                        0xFFFF9F6E, 0xFFD96B45, 0xFF2B0E05,
                        0xFFFFF1EA, 0xFFD0A99D, 0xFF4C2B31, 0xFFFF6B6B);
            case "mono":
                return new Palette(
                        0xFF0D0F12, 0xFF15181C, 0xFF1B1F24, 0xFF252B33,
                        0xFFE8EEF9, 0xFFAAB4C0, 0xFF101214,
                        0xFFF2F5F8, 0xFF9AA5B1, 0xFF333B45, 0xFFFF6B6B);
            case "oled":
                return new Palette(
                        0xFF000000, 0xFF000000, 0xFF000000, 0xFF0A0C0F,
                        0xFF8BE9FD, 0xFF4FB3C8, 0xFF001318,
                        0xFFF5F7FA, 0xFF8A8F98, 0xFF22262B, 0xFFFF6B6B);
            case "emerald":
                return new Palette(
                        0xFF07130F, 0xFF0A1A14, 0xFF0D211A, 0xFF123027,
                        0xFF5CE1A4, 0xFF2FAE78, 0xFF042017,
                        0xFFECFFF6, 0xFF91B8A8, 0xFF1F3D31, 0xFFFF6B6B);
            case "crimson":
                return new Palette(
                        0xFF160A0E, 0xFF1D0D12, 0xFF241016, 0xFF32161F,
                        0xFFFF6B8A, 0xFFD94C6B, 0xFF2A0711,
                        0xFFFFF0F4, 0xFFC9A2AE, 0xFF4A2430, 0xFFFF6B6B);
            case "ice":
                return new Palette(
                        0xFF071018, 0xFF0A1621, 0xFF0D1C29, 0xFF12283A,
                        0xFF8FD8FF, 0xFF5AAAD6, 0xFF03131E,
                        0xFFECF8FF, 0xFF9AB8C9, 0xFF23384A, 0xFFFF6B6B);
            default:
                return new Palette(
                        0xFF0B1220, 0xFF0F1A2D, 0xFF141C2E, 0xFF1B2740,
                        0xFF4FD1C5, 0xFF2CB3A8, 0xFF05201D,
                        0xFFE8EEF9, 0xFF93A4BF, 0xFF2A3A55, 0xFFFF6B6B);
        }
    }

    private static final class Palette {
        final int bg;
        final int bgMid;
        final int surface;
        final int surfaceHigh;
        final int primary;
        final int primaryDim;
        final int onPrimary;
        final int text;
        final int textMuted;
        final int outline;
        final int error;

        Palette(int bg, int bgMid, int surface, int surfaceHigh, int primary, int primaryDim,
                int onPrimary, int text, int textMuted, int outline, int error) {
            this.bg = bg;
            this.bgMid = bgMid;
            this.surface = surface;
            this.surfaceHigh = surfaceHigh;
            this.primary = primary;
            this.primaryDim = primaryDim;
            this.onPrimary = onPrimary;
            this.text = text;
            this.textMuted = textMuted;
            this.outline = outline;
            this.error = error;
        }
    }
}
