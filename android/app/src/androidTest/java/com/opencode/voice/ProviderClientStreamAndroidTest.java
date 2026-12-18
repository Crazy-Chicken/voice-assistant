package com.opencode.voice;

import static org.junit.Assert.assertEquals;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.TreeMap;

@RunWith(AndroidJUnit4.class)
public class ProviderClientStreamAndroidTest {
    @Test
    public void chatStreamRecoversToolNameFromNullDeltas() throws Exception {
        final ServerSocket server = new ServerSocket(0, 1,
                InetAddress.getByName("127.0.0.1"));
        final int port = server.getLocalPort();
        final String[] serverError = new String[1];
        Thread serverThread = new Thread(() -> {
            try (Socket socket = server.accept()) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(
                        socket.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while ((line = reader.readLine()) != null && !line.isEmpty()) {
                    // consume HTTP request headers
                }
                String sse = "data: {\"choices\":[{\"delta\":{\"tool_calls\":["
                        + "{\"index\":0,\"id\":\"call_1\",\"function\":"
                        + "{\"name\":\"device_file_search\",\"arguments\":\"{\\\"kind\\\":\"}}]}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"tool_calls\":["
                        + "{\"index\":0,\"id\":null,\"function\":{\"name\":null,"
                        + "\"arguments\":\"\\\"image\\\"}\"}}]}}]}\n\n"
                        + "data: [DONE]\n\n";
                String response = "HTTP/1.1 200 OK\r\n"
                        + "Content-Type: text/event-stream\r\n"
                        + "Connection: close\r\n"
                        + "Content-Length: " + sse.getBytes(StandardCharsets.UTF_8).length
                        + "\r\n\r\n" + sse;
                socket.getOutputStream().write(response.getBytes(StandardCharsets.UTF_8));
                socket.getOutputStream().flush();
            } catch (Exception e) {
                serverError[0] = e.toString();
            }
        }, "mock-sse-server");
        serverThread.start();
        try {
            ProviderStore.Provider provider = new ProviderStore.Provider();
            provider.name = "Mock";
            provider.baseUrl = "http://127.0.0.1:" + port;
            provider.model = "test-model";
            provider.key = "test-key";
            provider.sessionHeader = "";
            JSONObject user = new JSONObject();
            user.put("role", "user");
            user.put("content", "find image");
            JSONArray messages = new JSONArray().put(user);
            JSONArray tools = new JSONArray();
            ProviderClient.Result result = ProviderClient.chatStream(
                    provider, messages, "", 0.3f, tools, null, null, null);
            assertEquals(1, result.toolCallsCount);
            JSONObject call = result.toolCalls.getJSONObject(0);
            assertEquals("call_1", call.getString("id"));
            JSONObject function = call.getJSONObject("function");
            assertEquals("device_file_search", function.getString("name"));
            JSONObject args = new JSONObject(function.getString("arguments"));
            assertEquals("image", args.getString("kind"));
        } finally {
            server.close();
            serverThread.join(2_000L);
        }
        assertEquals("mock server failed: " + serverError[0], null, serverError[0]);
    }

    @Test
    public void androidJsonNullInStreamToolDeltasIsIgnored() throws Exception {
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

        JSONObject secondFunction = new JSONObject();
        secondFunction.put("name", JSONObject.NULL);
        secondFunction.put("arguments", "\"image\",\"limit\":5}");
        JSONObject secondCall = new JSONObject();
        secondCall.put("index", 0);
        secondCall.put("id", JSONObject.NULL);
        secondCall.put("function", secondFunction);
        JSONObject secondDelta = new JSONObject();
        secondDelta.put("tool_calls", new JSONArray().put(secondCall));
        ProviderClient.mergeToolCallDelta(calls, secondDelta);

        assertEquals(1, calls.size());
        ProviderClient.ToolCallBuilder builder = calls.get(0);
        assertEquals("call_1", builder.id);
        assertEquals("device_file_search", builder.name.toString());
        JSONObject args = new JSONObject(builder.arguments.toString());
        assertEquals("image", args.getString("kind"));
        assertEquals(5, args.getInt("limit"));
    }
}
