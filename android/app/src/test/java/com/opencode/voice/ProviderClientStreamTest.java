package com.opencode.voice;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.TreeMap;

public class ProviderClientStreamTest {
    @Test
    public void streamToolDeltasIgnoreJsonNullFields() throws Exception {
        TreeMap<Integer, ProviderClient.ToolCallBuilder> calls = new TreeMap<>();

        JSONObject firstFunction = new JSONObject();
        firstFunction.put("name", "device_file_search");
        firstFunction.put("arguments", "{\"kind\":");
        JSONObject firstCall = new JSONObject();
        firstCall.put("index", 0);
        firstCall.put("id", "call_1");
        firstCall.put("function", firstFunction);
        JSONObject firstDelta = new JSONObject();
        firstDelta.put("tool_calls", new JSONArray().put(firstCall));
        ProviderClient.mergeToolCallDelta(calls, firstDelta);

        // Android OpenAI-compatible streams send null id/name on argument chunks.
        JSONObject secondFunction = new JSONObject();
        secondFunction.put("name", JSONObject.NULL);
        secondFunction.put("arguments", "\"image\",\"limit\":");
        JSONObject secondCall = new JSONObject();
        secondCall.put("index", 0);
        secondCall.put("id", JSONObject.NULL);
        secondCall.put("function", secondFunction);
        JSONObject secondDelta = new JSONObject();
        secondDelta.put("tool_calls", new JSONArray().put(secondCall));
        ProviderClient.mergeToolCallDelta(calls, secondDelta);

        JSONObject thirdFunction = new JSONObject();
        thirdFunction.put("name", JSONObject.NULL);
        thirdFunction.put("arguments", "5}");
        JSONObject thirdCall = new JSONObject();
        thirdCall.put("index", 0);
        thirdCall.put("function", thirdFunction);
        JSONObject thirdDelta = new JSONObject();
        thirdDelta.put("tool_calls", new JSONArray().put(thirdCall));
        ProviderClient.mergeToolCallDelta(calls, thirdDelta);

        assertEquals(1, calls.size());
        ProviderClient.ToolCallBuilder builder = calls.get(0);
        assertEquals("call_1", builder.id);
        assertEquals("device_file_search", builder.name.toString());
        JSONObject args = new JSONObject(builder.arguments.toString());
        assertEquals("image", args.getString("kind"));
        assertEquals(5, args.getInt("limit"));
    }

    @Test
    public void stringValueTreatsJsonNullAsEmpty() throws Exception {
        JSONObject object = new JSONObject();
        object.put("name", JSONObject.NULL);
        object.put("id", "call_1");
        assertEquals("", ProviderClient.stringValue(object, "name"));
        assertEquals("call_1", ProviderClient.stringValue(object, "id"));
        assertEquals("", ProviderClient.stringValue(object, "missing"));
    }
}
