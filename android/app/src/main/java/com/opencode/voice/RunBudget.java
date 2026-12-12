package com.opencode.voice;

import org.json.JSONObject;

/**
 * Immutable budget snapshot for one execution. RunLimits is only the settings
 * source; the loop receives this object so a later settings change cannot
 * mutate an active run and the effective limits can be recorded in the event
 * log.
 */
public final class RunBudget {
    public final String kind;
    public final int maxTokens;
    public final long maxMs;
    public final double maxCostUsd;
    public final int loopRepeatLimit;
    public final int contextCompactPercent;
    public final int contextRecentTokens;

    private RunBudget(String kind, int maxTokens, long maxMs,
                      double maxCostUsd, int loopRepeatLimit,
                      int contextCompactPercent, int contextRecentTokens) {
        this.kind = kind;
        this.maxTokens = maxTokens;
        this.maxMs = maxMs;
        this.maxCostUsd = maxCostUsd;
        this.loopRepeatLimit = loopRepeatLimit;
        this.contextCompactPercent = contextCompactPercent;
        this.contextRecentTokens = contextRecentTokens;
    }

    public static RunBudget agent(RunLimits limits) {
        return new RunBudget("agent", limits.agentMaxTokens,
                limits.agentMaxMs(), limits.agentMaxCostUsd,
                limits.loopRepeatLimit, limits.contextCompactPercent,
                limits.contextRecentTokens);
    }

    public static RunBudget chat(RunLimits limits) {
        return new RunBudget("chat", limits.chatMaxTokens,
                limits.chatMaxMs(), 0, 0, limits.contextCompactPercent,
                limits.contextRecentTokens);
    }

    public static RunBudget subagent(RunLimits limits) {
        return new RunBudget("subagent", limits.subagentMaxTokens,
                limits.subagentMaxMs(), limits.subagentMaxCostUsd,
                limits.subagentLoopRepeatLimit, limits.contextCompactPercent,
                limits.contextRecentTokens);
    }

    public boolean exceeded(long startedAt, int totalTokens, double costUsd) {
        return System.currentTimeMillis() - startedAt > maxMs
                || totalTokens > maxTokens
                || (maxCostUsd > 0 && costUsd > maxCostUsd);
    }

    public long remainingMs(long startedAt) {
        return Math.max(0, maxMs - (System.currentTimeMillis() - startedAt));
    }

    public JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("kind", kind);
            object.put("maxTokens", maxTokens);
            object.put("maxMinutes", maxMs / 60_000L);
            object.put("maxCostUsd", maxCostUsd);
            object.put("loopRepeatLimit", loopRepeatLimit);
            object.put("contextCompactPercent", contextCompactPercent);
            object.put("contextRecentTokens", contextRecentTokens);
        } catch (Exception ignored) {
            // event logging is best effort
        }
        return object;
    }
}
