package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * User-configurable execution limits. Defaults match the previous hard-coded
 * safety nets; zero or negative stored values are normalized to safe ranges.
 */
public final class RunLimits {
    private static final String PREFS = "opencode_voice_limits";

    private static final String KEY_AGENT_TOKENS = "agent_max_tokens";
    private static final String KEY_AGENT_MINUTES = "agent_max_minutes";
    private static final String KEY_AGENT_COST = "agent_max_cost_usd";
    private static final String KEY_LOOP_REPEAT = "loop_repeat_limit";
    private static final String KEY_CHAT_STEPS = "chat_max_steps";
    private static final String KEY_CHAT_TOKENS = "chat_max_tokens";
    private static final String KEY_CHAT_MINUTES = "chat_max_minutes";
    private static final String KEY_SUBAGENT_TOKENS = "subagent_max_tokens";
    private static final String KEY_SUBAGENT_MINUTES = "subagent_max_minutes";
    private static final String KEY_SUBAGENT_COST = "subagent_max_cost_usd";
    private static final String KEY_SUBAGENT_LOOP = "subagent_loop_repeat_limit";
    private static final String KEY_CONTEXT_PERCENT = "context_compact_percent";
    private static final String KEY_CONTEXT_RECENT = "context_recent_tokens";

    public int agentMaxTokens = 1_000_000;
    public int agentMaxMinutes = 30;
    public float agentMaxCostUsd = 1.00f;
    public int loopRepeatLimit = 3;
    public int chatMaxSteps = 6;
    public int chatMaxTokens = 200_000;
    public int chatMaxMinutes = 10;
    public int subagentMaxTokens = 180_000;
    public int subagentMaxMinutes = 4;
    public float subagentMaxCostUsd = 1.00f;
    public int subagentLoopRepeatLimit = 3;
    public int contextCompactPercent = 70;
    public int contextRecentTokens = 15_000;

    public static RunLimits load(Context context) {
        RunLimits limits = new RunLimits();
        if (context == null) return limits;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        limits.agentMaxTokens = prefs.getInt(KEY_AGENT_TOKENS,
                limits.agentMaxTokens);
        limits.agentMaxMinutes = prefs.getInt(KEY_AGENT_MINUTES,
                limits.agentMaxMinutes);
        limits.agentMaxCostUsd = prefs.getFloat(KEY_AGENT_COST,
                limits.agentMaxCostUsd);
        limits.loopRepeatLimit = prefs.getInt(KEY_LOOP_REPEAT,
                limits.loopRepeatLimit);
        limits.chatMaxSteps = prefs.getInt(KEY_CHAT_STEPS,
                limits.chatMaxSteps);
        limits.chatMaxTokens = prefs.getInt(KEY_CHAT_TOKENS,
                limits.chatMaxTokens);
        limits.chatMaxMinutes = prefs.getInt(KEY_CHAT_MINUTES,
                limits.chatMaxMinutes);
        limits.subagentMaxTokens = prefs.getInt(KEY_SUBAGENT_TOKENS,
                limits.subagentMaxTokens);
        limits.subagentMaxMinutes = prefs.getInt(KEY_SUBAGENT_MINUTES,
                limits.subagentMaxMinutes);
        limits.subagentMaxCostUsd = prefs.getFloat(KEY_SUBAGENT_COST,
                limits.subagentMaxCostUsd);
        limits.subagentLoopRepeatLimit = prefs.getInt(KEY_SUBAGENT_LOOP,
                limits.subagentLoopRepeatLimit);
        limits.contextCompactPercent = prefs.getInt(KEY_CONTEXT_PERCENT,
                limits.contextCompactPercent);
        limits.contextRecentTokens = prefs.getInt(KEY_CONTEXT_RECENT,
                limits.contextRecentTokens);
        limits.normalize();
        return limits;
    }

    public void save(Context context) {
        normalize();
        if (context == null) return;
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_AGENT_TOKENS, agentMaxTokens)
                .putInt(KEY_AGENT_MINUTES, agentMaxMinutes)
                .putFloat(KEY_AGENT_COST, agentMaxCostUsd)
                .putInt(KEY_LOOP_REPEAT, loopRepeatLimit)
                .putInt(KEY_CHAT_STEPS, chatMaxSteps)
                .putInt(KEY_CHAT_TOKENS, chatMaxTokens)
                .putInt(KEY_CHAT_MINUTES, chatMaxMinutes)
                .putInt(KEY_SUBAGENT_TOKENS, subagentMaxTokens)
                .putInt(KEY_SUBAGENT_MINUTES, subagentMaxMinutes)
                .putFloat(KEY_SUBAGENT_COST, subagentMaxCostUsd)
                .putInt(KEY_SUBAGENT_LOOP, subagentLoopRepeatLimit)
                .putInt(KEY_CONTEXT_PERCENT, contextCompactPercent)
                .putInt(KEY_CONTEXT_RECENT, contextRecentTokens)
                .apply();
    }

    public void reset() {
        agentMaxTokens = 1_000_000;
        agentMaxMinutes = 30;
        agentMaxCostUsd = 1.00f;
        loopRepeatLimit = 3;
        chatMaxSteps = 6;
        chatMaxTokens = 200_000;
        chatMaxMinutes = 10;
        subagentMaxTokens = 180_000;
        subagentMaxMinutes = 4;
        subagentMaxCostUsd = 1.00f;
        subagentLoopRepeatLimit = 3;
        contextCompactPercent = 70;
        contextRecentTokens = 15_000;
    }

    public long agentMaxMs() {
        return agentMaxMinutes * 60_000L;
    }

    public long chatMaxMs() {
        return chatMaxMinutes * 60_000L;
    }

    public long subagentMaxMs() {
        return subagentMaxMinutes * 60_000L;
    }

    public void normalize() {
        agentMaxTokens = clamp(agentMaxTokens, 10_000, 50_000_000);
        agentMaxMinutes = clamp(agentMaxMinutes, 1, 240);
        if (Float.isNaN(agentMaxCostUsd) || Float.isInfinite(agentMaxCostUsd)) {
            agentMaxCostUsd = 1.00f;
        }
        agentMaxCostUsd = Math.max(0.01f, Math.min(100f, agentMaxCostUsd));
        loopRepeatLimit = clamp(loopRepeatLimit, 2, 10);
        chatMaxSteps = clamp(chatMaxSteps, 1, 100);
        chatMaxTokens = clamp(chatMaxTokens, 10_000, 10_000_000);
        chatMaxMinutes = clamp(chatMaxMinutes, 1, 120);
        subagentMaxTokens = clamp(subagentMaxTokens, 10_000, 10_000_000);
        subagentMaxMinutes = clamp(subagentMaxMinutes, 1, 120);
        if (Float.isNaN(subagentMaxCostUsd) || Float.isInfinite(subagentMaxCostUsd)) {
            subagentMaxCostUsd = 1.00f;
        }
        subagentMaxCostUsd = Math.max(0.01f,
                Math.min(100f, subagentMaxCostUsd));
        subagentLoopRepeatLimit = clamp(subagentLoopRepeatLimit, 2, 10);
        contextCompactPercent = clamp(contextCompactPercent, 50, 100);
        contextRecentTokens = clamp(contextRecentTokens, 4_000, 100_000);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
