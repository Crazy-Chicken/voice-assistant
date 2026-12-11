package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;

/** Local settings and the dedicated shell workspace for the developer terminal. */
public final class TerminalPreferences {
    private static final String PREFS = "opencode_voice_terminal";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PREFERENCE = "preference";
    private static final String LEGACY_KEY_TERMINAL_ONLY = "terminal_only";
    private static final String KEY_WARNING_ACCEPTED = "warning_accepted";
    private static final String KEY_LAST_CWD = "last_cwd";

    private TerminalPreferences() {
    }

    public static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static ToolPreference preference(Context context) {
        SharedPreferences preferences = prefs(context);
        String stored = preferences.getString(KEY_PREFERENCE, "");
        ToolPreference fallback = preferences.getBoolean(LEGACY_KEY_TERMINAL_ONLY, false)
                ? ToolPreference.TERMINAL_ONLY : ToolPreference.MEDIUM;
        ToolPreference result = ToolPreference.fromStored(stored, fallback);
        if (stored == null || stored.isEmpty()) {
            preferences.edit().putString(KEY_PREFERENCE, result.name())
                    .remove(LEGACY_KEY_TERMINAL_ONLY).apply();
        }
        return result;
    }

    public static void setPreference(Context context, ToolPreference preference) {
        ToolPreference value = preference == null ? ToolPreference.MEDIUM : preference;
        prefs(context).edit().putString(KEY_PREFERENCE, value.name())
                .remove(LEGACY_KEY_TERMINAL_ONLY).apply();
    }

    public static boolean hasAcceptedWarning(Context context) {
        return prefs(context).getBoolean(KEY_WARNING_ACCEPTED, false);
    }

    public static void acceptWarning(Context context) {
        prefs(context).edit().putBoolean(KEY_WARNING_ACCEPTED, true).apply();
    }

    public static String lastCwd(Context context) {
        return prefs(context).getString(KEY_LAST_CWD, "");
    }

    public static void setLastCwd(Context context, String cwd) {
        if (cwd != null && !cwd.trim().isEmpty()) {
            prefs(context).edit().putString(KEY_LAST_CWD, cwd.trim()).apply();
        }
    }

    /**
     * The terminal works in the app's external files directory. Shell can write
     * there on current Android releases; unlike app-private files, it is also a
     * real path that /system/bin/sh can use as cwd.
     */
    public static File workspace(Context context) {
        File base = context.getExternalFilesDir(null);
        if (base == null) base = context.getFilesDir();
        File dir = new File(base, "terminal");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static String workspacePath(Context context) {
        return workspace(context).getAbsolutePath();
    }
}
