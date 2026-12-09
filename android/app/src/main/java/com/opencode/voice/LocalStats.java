package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Usage counters stored entirely on the phone. Replaces the runtime /stats
 * endpoint so the assistant works without a PC.
 */
public final class LocalStats {
    private static final String PREFS = "opencode_voice_stats";
    private static final String KEY = "stats";

    private LocalStats() {
    }

    public static synchronized void record(Context context, boolean voice, String model,
                                           ProviderClient.Result result, long audioMs,
                                           boolean success) {
        JSONObject stats = load(context);
        long now = System.currentTimeMillis();
        try {
            stats.put("requests", stats.optInt("requests", 0) + 1);
            if (voice) stats.put("voiceRequests", stats.optInt("voiceRequests", 0) + 1);
            if (!success) stats.put("failedRequests", stats.optInt("failedRequests", 0) + 1);
            stats.put("lastRequestAt", now);
            double audioSeconds = audioMs / 1000.0;
            if (audioSeconds > 0) {
                stats.put("audioSeconds", stats.optDouble("audioSeconds", 0) + audioSeconds);
            }

            String displayModel = model == null || model.isEmpty() ? "opencode" : model;
            if (result != null) {
                int prompt = result.promptTokens;
                int completion = result.completionTokens;
                int total = result.totalTokens > 0 ? result.totalTokens : prompt + completion;
                stats.put("promptTokens", stats.optLong("promptTokens", 0) + prompt);
                stats.put("completionTokens", stats.optLong("completionTokens", 0) + completion);
                stats.put("totalTokens", stats.optLong("totalTokens", 0) + total);
                stats.put("toolCalls", stats.optInt("toolCalls", 0) + result.toolCallsCount);
                double cost = result.costUsd > 0 ? result.costUsd : 0;
                if (cost > 0) {
                    stats.put("costUsd", stats.optDouble("costUsd", 0) + cost);
                }

                JSONObject byModel = stats.optJSONObject("byModel");
                if (byModel == null) byModel = new JSONObject();
                JSONObject item = byModel.optJSONObject(displayModel);
                if (item == null) item = new JSONObject();
                item.put("requests", item.optInt("requests", 0) + 1);
                item.put("totalTokens", item.optLong("totalTokens", 0) + total);
                item.put("audioSeconds", item.optDouble("audioSeconds", 0) + audioSeconds);
                if (result.costUsd > 0) {
                    item.put("costUsd", item.optDouble("costUsd", 0) + result.costUsd);
                }
                byModel.put(displayModel, item);
                stats.put("byModel", byModel);
            }
        } catch (Exception ignored) {
            // counters are best-effort
        }
        save(context, stats);
    }

    public static synchronized JSONObject snapshot(Context context, int sessions) {
        JSONObject stats = load(context);
        try {
            stats.put("sessions", sessions);
            stats.put("voiceMinutes", stats.optDouble("audioSeconds", 0) / 60.0);
            JSONObject byModel = stats.optJSONObject("byModel");
            JSONArray array = new JSONArray();
            if (byModel != null) {
                List<String> names = new ArrayList<>();
                java.util.Iterator<String> keys = byModel.keys();
                while (keys.hasNext()) names.add(keys.next());
                Collections.sort(names, Comparator.naturalOrder());
                for (String name : names) {
                    JSONObject item = byModel.optJSONObject(name);
                    if (item == null) continue;
                    JSONObject row = new JSONObject();
                    row.put("model", name);
                    row.put("requests", item.optInt("requests", 0));
                    row.put("totalTokens", item.optLong("totalTokens", 0));
                    row.put("audioSeconds", item.optDouble("audioSeconds", 0));
                    row.put("costUsd", item.optDouble("costUsd", 0));
                    array.put(row);
                }
            }
            stats.put("byModel", array);
        } catch (Exception ignored) {
            // return what we have
        }
        return stats;
    }

    public static synchronized void reset(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().remove(KEY).apply();
    }

    private static JSONObject load(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                return new JSONObject(raw);
            } catch (Exception ignored) {
                // start fresh
            }
        }
        JSONObject stats = new JSONObject();
        try {
            stats.put("since", System.currentTimeMillis());
        } catch (Exception ignored) {
            // ignore
        }
        return stats;
    }

    private static void save(Context context, JSONObject stats) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY, stats.toString()).apply();
    }
}
