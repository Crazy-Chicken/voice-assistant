package com.opencode.voice;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fits the agent request into the provider context window without cutting
 * assistant tool_calls away from their tool results. The full messages array
 * stays in memory and in the checkpoint; only the request copy is compacted.
 */
final class AgentContextBudget {
    static final int DEFAULT_CONTEXT_LIMIT = 32_000;
    static final int DEFAULT_OUTPUT_LIMIT = 4_000;
    private static final int TOOL_RESERVE_TOKENS = 2_500;
    private static final int MIN_BUDGET_TOKENS = 1_000;
    private static final int MAX_RECENT_UNITS = 24;
    private static final int MIN_RECENT_UNITS = 3;
    private static final int TOOL_PREVIEW_CHARS = 700;
    private static final int TEXT_PREVIEW_CHARS = 1_200;
    private static final int SUMMARY_CHARS = 2_400;
    private static final int ESTIMATE_OVERHEAD = 500;
    private static final int IMAGE_TOKENS = 1_600;

    private AgentContextBudget() {
    }

    static JSONArray fit(JSONArray messages, JSONArray tools,
                         int contextLimit, int outputLimit, String plan) {
        return fit(messages, tools, contextLimit, outputLimit, plan, null,
                15_000);
    }

    static JSONArray fit(JSONArray messages, JSONArray tools,
                         int contextLimit, int outputLimit, String plan,
                         Context context) {
        return fit(messages, tools, contextLimit, outputLimit, plan, context,
                15_000);
    }

    static JSONArray fit(JSONArray messages, JSONArray tools,
                         int contextLimit, int outputLimit, String plan,
                         Context context, int recentTokens) {
        if (messages == null || messages.length() == 0) return new JSONArray();
        int budget = budget(contextLimit, outputLimit);
        if (estimate(messages, tools) <= budget) return messages;

        int systemEnd = 0;
        while (systemEnd < messages.length()) {
            JSONObject message = messages.optJSONObject(systemEnd);
            if (message == null || !"system".equals(message.optString("role", ""))) {
                break;
            }
            systemEnd++;
        }
        List<Unit> units = units(messages, systemEnd);
        if (units.isEmpty()) return messages;

        int goalIndex = firstUserUnit(units, messages);
        Set<Integer> kept = new HashSet<>();
        Set<Integer> pinned = new HashSet<>();
        Map<String, String> artifactCache = new HashMap<>();
        if (goalIndex >= 0) kept.add(goalIndex);
        int lastImageUnit = -1;
        for (int i = 0; i < units.size(); i++) {
            if (units.get(i).hasSystem) {
                kept.add(i);
                pinned.add(i);
            }
            if (unitHasImage(messages, units.get(i))) lastImageUnit = i;
        }
        if (lastImageUnit >= 0) {
            kept.add(lastImageUnit);
            pinned.add(lastImageUnit);
        }
        int targetTokens = Math.max(1_000, recentTokens);
        int recentStart = units.size();
        int recentBudget = 0;
        int recentCount = 0;
        for (int i = units.size() - 1; i >= 0
                && recentCount < MAX_RECENT_UNITS; i--) {
            int unitTokens = estimateUnit(messages, units.get(i));
            if (recentStart < units.size()
                    && recentBudget + unitTokens > targetTokens) {
                break;
            }
            recentBudget += unitTokens;
            recentStart = i;
            recentCount++;
        }
        if (recentStart >= units.size() && !units.isEmpty()) {
            recentStart = units.size() - 1;
        }
        for (int i = recentStart; i < units.size(); i++) {
            kept.add(i);
        }

        while (true) {
            JSONArray candidate = build(messages, systemEnd, units, kept, plan,
                    context, artifactCache);
            if (estimate(candidate, tools) <= budget) return candidate;

            int removable = oldestRemovable(kept, goalIndex, pinned, units.size());
            if (removable >= 0 && kept.size() > MIN_RECENT_UNITS) {
                kept.remove(removable);
                continue;
            }

            candidate = truncate(candidate, TOOL_PREVIEW_CHARS);
            if (estimate(candidate, tools) <= budget) return candidate;

            candidate = truncate(candidate, TEXT_PREVIEW_CHARS);
            return candidate;
        }
    }

    static int budget(int contextLimit, int outputLimit) {
        int context = contextLimit > 0 ? contextLimit : DEFAULT_CONTEXT_LIMIT;
        int output = outputLimit > 0
                ? Math.min(outputLimit, 8_000) : DEFAULT_OUTPUT_LIMIT;
        return Math.max(MIN_BUDGET_TOKENS,
                context - output - TOOL_RESERVE_TOKENS);
    }

    /** Context limit that makes budget() use only the given share of the usable window. */
    static int limitForPercent(int contextLimit, int outputLimit, int percent) {
        int context = contextLimit > 0 ? contextLimit : DEFAULT_CONTEXT_LIMIT;
        int output = outputLimit > 0
                ? Math.min(outputLimit, 8_000) : DEFAULT_OUTPUT_LIMIT;
        int usable = Math.max(MIN_BUDGET_TOKENS,
                context - output - TOOL_RESERVE_TOKENS);
        int share = Math.max(50, Math.min(100, percent));
        return output + TOOL_RESERVE_TOKENS + usable * share / 100;
    }

    static int estimate(JSONArray messages, JSONArray tools) {
        int total = estimateMessages(messages);
        if (tools != null && tools.length() > 0) {
            total += TokenEstimator.estimate(tools.toString());
        }
        return total + ESTIMATE_OVERHEAD;
    }

    static int estimateMessages(JSONArray messages) {
        if (messages == null) return 0;
        int total = 0;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) continue;
            total += 8;
            Object content = message.opt("content");
            if (content instanceof String) {
                total += TokenEstimator.estimate((String) content);
            } else if (content instanceof JSONArray) {
                JSONArray parts = (JSONArray) content;
                for (int j = 0; j < parts.length(); j++) {
                    JSONObject part = parts.optJSONObject(j);
                    if (part == null) continue;
                    if ("text".equals(part.optString("type", ""))) {
                        total += TokenEstimator.estimate(part.optString("text", ""));
                    } else if ("image_url".equals(part.optString("type", ""))) {
                        total += IMAGE_TOKENS;
                    }
                }
            }
            JSONArray calls = message.optJSONArray("tool_calls");
            if (calls != null) {
                for (int j = 0; j < calls.length(); j++) {
                    JSONObject call = calls.optJSONObject(j);
                    JSONObject function = call == null ? null
                            : call.optJSONObject("function");
                    if (function == null) continue;
                    total += TokenEstimator.estimate(function.optString("name", ""));
                    total += TokenEstimator.estimate(function.optString("arguments", ""));
                }
            }
        }
        return total;
    }

    /** Compact transcript of the whole run, used by the second-stage summarizer. */
    static String transcript(JSONArray messages, int maxChars) {
        if (messages == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < messages.length() && out.length() < maxChars; i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) continue;
            String role = message.optString("role", "");
            if ("system".equals(role)) continue;
            if ("assistant".equals(role)) {
                JSONArray calls = message.optJSONArray("tool_calls");
                if (calls != null) {
                    for (int j = 0; j < calls.length(); j++) {
                        JSONObject call = calls.optJSONObject(j);
                        JSONObject function = call == null ? null
                                : call.optJSONObject("function");
                        if (function == null) continue;
                        out.append("assistant call ")
                                .append(function.optString("name", "")).append(": ")
                                .append(preview(function.optString("arguments", ""), 220))
                                .append('\n');
                    }
                } else {
                    String text = contentText(message);
                    if (!text.isEmpty()) {
                        out.append("assistant: ").append(preview(text, 400)).append('\n');
                    }
                }
            } else if ("tool".equals(role)) {
                String text = contentText(message);
                if (!text.isEmpty()) {
                    out.append("tool ").append(message.optString("tool_call_id", ""))
                            .append(": ").append(preview(text, 400)).append('\n');
                }
            } else if ("user".equals(role)) {
                String text = contentText(message);
                if (!text.isEmpty()) {
                    out.append("user: ").append(preview(text, 400)).append('\n');
                }
            }
        }
        if (out.length() > maxChars) {
            out.setLength(maxChars);
            out.append('…');
        }
        return out.toString().trim();
    }

    /** The deterministic dropped-context summary, if present. */
    static String summaryText(JSONArray messages) {
        if (messages == null) return "";
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null || !"system".equals(message.optString("role", ""))) {
                continue;
            }
            String content = message.optString("content", "");
            if (content.startsWith("Сокращённые шаги")) return content;
        }
        return "";
    }

    /** Replaces the deterministic summary with a model-generated one. */
    static void replaceSummary(JSONArray messages, String summary) {
        if (messages == null || summary == null || summary.trim().isEmpty()) return;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null || !"system".equals(message.optString("role", ""))) {
                continue;
            }
            String content = message.optString("content", "");
            if (content.startsWith("Сокращённые шаги")) {
                try {
                    message.put("content", "Сводка ранее выполненных шагов "
                            + "(сжата отдельной моделью):\n" + summary.trim());
                } catch (Exception ignored) {
                    // keep deterministic summary
                }
                return;
            }
        }
    }

    private static JSONArray build(JSONArray messages, int systemEnd,
                                   List<Unit> units, Set<Integer> kept,
                                   String plan, Context context,
                                   Map<String, String> artifactCache) {
        JSONArray result = new JSONArray();
        for (int i = 0; i < systemEnd; i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message != null) result.put(copy(message));
        }

        StringBuilder dropped = new StringBuilder();
        for (int i = units.size() - 1; i >= 0; i--) {
            if (kept.contains(i)) continue;
            appendSummary(dropped, messages, units.get(i), context,
                    artifactCache);
            if (dropped.length() >= SUMMARY_CHARS) break;
        }
        if (dropped.length() > 0) {
            if (dropped.length() > SUMMARY_CHARS) {
                dropped.setLength(SUMMARY_CHARS);
                dropped.append('…');
            }
            JSONObject summary = new JSONObject();
            try {
                summary.put("role", "system");
                summary.put("content", "Сокращённые шаги (от новых к старым):\n"
                        + dropped);
                result.put(summary);
            } catch (Exception ignored) {
                // skip broken summary
            }
        }

        if (plan != null && !plan.trim().isEmpty()) {
            JSONObject planMessage = new JSONObject();
            try {
                planMessage.put("role", "system");
                planMessage.put("content", "Текущий план:\n" + plan.trim());
                result.put(planMessage);
            } catch (Exception ignored) {
                // skip broken plan
            }
        }

        for (int i = 0; i < units.size(); i++) {
            if (!kept.contains(i)) continue;
            Unit unit = units.get(i);
            for (int j = unit.start; j < unit.end; j++) {
                JSONObject message = messages.optJSONObject(j);
                if (message != null) result.put(copy(message));
            }
        }
        return result;
    }

    private static void appendSummary(StringBuilder out, JSONArray messages,
                                      Unit unit, Context context,
                                      Map<String, String> artifactCache) {
        for (int i = unit.start; i < unit.end && out.length() < SUMMARY_CHARS; i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) continue;
            String role = message.optString("role", "");
            if ("assistant".equals(role)) {
                JSONArray calls = message.optJSONArray("tool_calls");
                if (calls != null) {
                    for (int j = 0; j < calls.length(); j++) {
                        JSONObject call = calls.optJSONObject(j);
                        JSONObject function = call == null ? null
                                : call.optJSONObject("function");
                        if (function == null) continue;
                        out.append("Вызов ").append(function.optString("name", ""))
                                .append(": ")
                                .append(preview(function.optString("arguments", ""), 180))
                                .append('\n');
                    }
                } else {
                    String text = contentText(message);
                    if (!text.isEmpty()) {
                        out.append("Ассистент: ").append(preview(text, 220)).append('\n');
                    }
                }
            } else if ("tool".equals(role)) {
                String text = contentText(message);
                if (!text.isEmpty()) {
                    String toolCallId = message.optString("tool_call_id", "");
                    out.append("Результат ").append(toolCallId)
                            .append(": ").append(preview(text, 220));
                    if (context != null && text.length() > 800) {
                        String artifact = artifactCache.get(toolCallId);
                        if (artifact == null) {
                            artifact = ArtifactStore.save(context,
                                    "dropped tool result " + toolCallId, text);
                            artifactCache.put(toolCallId, artifact);
                        }
                        if (!artifact.isEmpty()) {
                            out.append(" [полный результат: artifact_read id=")
                                    .append(artifact).append(']');
                        }
                    }
                    out.append('\n');
                }
            } else if ("user".equals(role)) {
                String text = contentText(message);
                if (!text.isEmpty()) {
                    out.append("Пользователь: ").append(preview(text, 180)).append('\n');
                }
            }
        }
    }

    private static JSONArray truncate(JSONArray messages, int limit) {
        JSONArray result = new JSONArray();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) {
                result.put(JSONObject.NULL);
                continue;
            }
            JSONObject copy = copy(message);
            String role = copy.optString("role", "");
            if ("tool".equals(role) || "assistant".equals(role) || "user".equals(role)) {
                String text = contentText(copy);
                if (text.length() > limit) {
                    try {
                        copy.put("content", text.substring(0, limit)
                                + "\n...[сокращено для контекста]");
                    } catch (Exception ignored) {
                        // keep original
                    }
                }
            }
            result.put(copy);
        }
        return result;
    }

    private static boolean unitHasImage(JSONArray messages, Unit unit) {
        for (int i = unit.start; i < unit.end; i++) {
            JSONObject message = messages.optJSONObject(i);
            JSONArray content = message == null ? null : message.optJSONArray("content");
            if (content == null) continue;
            for (int j = 0; j < content.length(); j++) {
                JSONObject part = content.optJSONObject(j);
                if (part != null && "image_url".equals(part.optString("type", ""))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int estimateUnit(JSONArray messages, Unit unit) {
        JSONArray slice = new JSONArray();
        for (int i = unit.start; i < unit.end; i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message != null) slice.put(message);
        }
        return Math.max(1, estimateMessages(slice));
    }

    private static int firstUserUnit(List<Unit> units, JSONArray messages) {
        for (int i = 0; i < units.size(); i++) {
            Unit unit = units.get(i);
            for (int j = unit.start; j < unit.end; j++) {
                JSONObject message = messages.optJSONObject(j);
                if (message != null && "user".equals(message.optString("role", ""))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int oldestRemovable(Set<Integer> kept, int goalIndex,
                                       Set<Integer> pinned, int size) {
        for (int i = 0; i < size - 1; i++) {
            if (i != goalIndex && !pinned.contains(i) && kept.contains(i)) return i;
        }
        return -1;
    }

    private static List<Unit> units(JSONArray messages, int start) {
        List<Unit> result = new ArrayList<>();
        int i = start;
        while (i < messages.length()) {
            JSONObject message = messages.optJSONObject(i);
            int end = i + 1;
            boolean hasSystem = message != null
                    && "system".equals(message.optString("role", ""));
            if (message != null && "assistant".equals(message.optString("role", ""))
                    && message.optJSONArray("tool_calls") != null) {
                while (end < messages.length()) {
                    JSONObject next = messages.optJSONObject(end);
                    if (next == null || !"tool".equals(next.optString("role", ""))) {
                        break;
                    }
                    end++;
                }
            }
            result.add(new Unit(i, end, hasSystem));
            i = end;
        }
        return result;
    }

    private static String contentText(JSONObject message) {
        Object content = message.opt("content");
        if (content instanceof String) return (String) content;
        if (content instanceof JSONArray) {
            JSONArray array = (JSONArray) content;
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < array.length(); i++) {
                JSONObject part = array.optJSONObject(i);
                if (part == null) continue;
                if ("text".equals(part.optString("type", ""))) {
                    if (text.length() > 0) text.append('\n');
                    text.append(part.optString("text", ""));
                }
            }
            return text.toString();
        }
        return "";
    }

    private static String preview(String text, int limit) {
        String value = text == null ? "" : text;
        if (value.length() > limit * 3) {
            value = value.substring(0, limit * 3);
        }
        value = value.replaceAll("\\s+", " ").trim();
        if (value.length() <= limit) return value;
        return value.substring(0, limit) + "…";
    }

    private static JSONObject copy(JSONObject source) {
        try {
            return new JSONObject(source.toString());
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    private static final class Unit {
        final int start;
        final int end;
        final boolean hasSystem;

        Unit(int start, int end, boolean hasSystem) {
            this.start = start;
            this.end = end;
            this.hasSystem = hasSystem;
        }
    }
}
