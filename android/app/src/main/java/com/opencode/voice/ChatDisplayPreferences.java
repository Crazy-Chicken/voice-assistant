package com.opencode.voice;

import android.content.Context;

/** Chat display preferences (agent execution details visibility). */
public final class ChatDisplayPreferences {
    public static final String PREF_AGENT_DETAILS = "showAgentDetails";
    public static final boolean DEFAULT_AGENT_DETAILS = true;

    private ChatDisplayPreferences() {
    }

    public static boolean showAgentDetails(Context context) {
        if (context == null) return DEFAULT_AGENT_DETAILS;
        return context.getApplicationContext()
                .getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .getBoolean(PREF_AGENT_DETAILS, DEFAULT_AGENT_DETAILS);
    }

    public static void setShowAgentDetails(Context context, boolean show) {
        if (context == null) return;
        context.getApplicationContext()
                .getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_AGENT_DETAILS, show).apply();
    }
}
