package com.opencode.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.Html;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Local MCP server registry and tool executor.
 *
 * Built-in servers (weather, web search, currency) run directly against
 * public HTTP APIs. Custom servers use MCP JSON-RPC over streamable HTTP.
 */
public class McpManager {
    public static final String TYPE_WEATHER = "builtin_weather";
    public static final String TYPE_SEARCH = "builtin_search";
    public static final String TYPE_CURRENCY = "builtin_currency";
    public static final String TYPE_LOCATION = "builtin_location";
    public static final String TYPE_HTTP = "http";

    private static final String PREFS = "opencode_voice_mcp";
    private static final String KEY = "servers";

    public static class Server {
        public String id;
        public String name;
        public String type;
        public String url = "";
        public String token = "";
        public String description = "";
        public boolean enabled = true;

        public boolean isBuiltin() {
            return TYPE_WEATHER.equals(type) || TYPE_SEARCH.equals(type)
                    || TYPE_CURRENCY.equals(type) || TYPE_LOCATION.equals(type);
        }

        public JSONObject toJson() {
            JSONObject object = new JSONObject();
            try {
                object.put("id", id);
                object.put("name", name);
                object.put("type", type);
                object.put("url", url == null ? "" : url);
                object.put("token", token == null ? "" : token);
                object.put("description", description == null ? "" : description);
                object.put("enabled", enabled);
            } catch (Exception ignored) {
                // ignore
            }
            return object;
        }

        public static Server fromJson(JSONObject object) {
            Server server = new Server();
            server.id = object.optString("id", "");
            server.name = object.optString("name", "MCP");
            server.type = object.optString("type", TYPE_HTTP);
            server.url = object.optString("url", "");
            server.token = object.optString("token", "");
            server.description = object.optString("description", "");
            server.enabled = object.optBoolean("enabled", true);
            return server;
        }
    }

    private static class ToolRef {
        Server server;
        String remoteName;
        String builtin;
    }

    private static class RemoteTool {
        String name;
        String description;
        JSONObject schema;
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final ArrayList<Server> servers = new ArrayList<>();
    private final Map<String, ToolRef> toolRefs = new LinkedHashMap<>();
    private final Map<String, List<RemoteTool>> remoteCache = new LinkedHashMap<>();
    private final Map<String, String> sessionIds = new LinkedHashMap<>();
    private int requestId = 1;

    public McpManager(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public synchronized List<Server> list() {
        return new ArrayList<>(servers);
    }

    public synchronized Server get(String id) {
        for (Server server : servers) {
            if (server.id.equals(id)) return server;
        }
        return null;
    }

    public synchronized int enabledCount() {
        int count = 0;
        for (Server server : servers) if (server.enabled) count++;
        return count;
    }

    public synchronized void add(Server server) {
        if (server.id == null || server.id.isEmpty()) {
            server.id = "mcp_" + System.currentTimeMillis();
        }
        servers.add(server);
        save();
    }

    public synchronized void update(Server server) {
        for (int i = 0; i < servers.size(); i++) {
            if (servers.get(i).id.equals(server.id)) {
                servers.set(i, server);
                save();
                return;
            }
        }
        add(server);
    }

    public synchronized void setEnabled(String id, boolean enabled) {
        Server server = get(id);
        if (server == null) return;
        server.enabled = enabled;
        save();
    }

    public synchronized void delete(String id) {
        servers.removeIf(server -> server.id.equals(id));
        remoteCache.remove(id);
        sessionIds.remove(id);
        save();
    }

    public synchronized JSONArray toolsForEnabled() {
        toolRefs.clear();
        JSONArray tools = new JSONArray();
        for (Server server : servers) {
            if (!server.enabled) continue;
            try {
                if (TYPE_WEATHER.equals(server.type)) {
                    addTool(tools, server, "weather_get",
                            "Узнать текущую погоду и прогноз по городу. Если город не указан, используется текущее местоположение (нужен включённый сервер «Геоданные»).",
                            schema("city", "string", "Город, например Москва; можно не указывать для текущего местоположения", false,
                                    "days", "integer", "Сколько дней прогноза, 1–7", false));
                    toolRefs.put("weather_get", ref(server, "weather_get", TYPE_WEATHER));
                } else if (TYPE_LOCATION.equals(server.type)) {
                    addTool(tools, server, "get_current_location",
                            "Получить текущее местоположение: координаты, город и страну.",
                            schema());
                    toolRefs.put("get_current_location", ref(server, "get_current_location", TYPE_LOCATION));
                } else if (TYPE_SEARCH.equals(server.type)) {
                    addTool(tools, server, "web_search",
                            "Найти информацию в интернете и вернуть ссылки с описанием.",
                            schema("query", "string", "Поисковый запрос", true,
                                    "limit", "integer", "Количество результатов, 1–8", false));
                    toolRefs.put("web_search", ref(server, "web_search", TYPE_SEARCH));
                } else if (TYPE_CURRENCY.equals(server.type)) {
                    addTool(tools, server, "currency_convert",
                            "Узнать курс валюты и пересчитать сумму.",
                            schema("from", "string", "Исходная валюта, например USD", true,
                                    "to", "string", "Целевая валюта, например RUB", true,
                                    "amount", "number", "Сумма для пересчёта", false));
                    toolRefs.put("currency_convert", ref(server, "currency_convert", TYPE_CURRENCY));
                } else {
                    List<RemoteTool> remote = remoteTools(server);
                    for (RemoteTool tool : remote) {
                        String external = customToolName(server.id, tool.name);
                        tools.put(toolObject(external, tool.description, tool.schema));
                        toolRefs.put(external, ref(server, tool.name, ""));
                    }
                }
            } catch (Exception ignored) {
                // A broken server must not block the rest.
            }
        }
        return tools;
    }

    public synchronized String callTool(String name, JSONObject arguments) {
        ToolRef ref = toolRefs.get(name);
        if (ref == null) {
            return "TOOL_ERROR: инструмент \"" + name + "\" не найден";
        }
        try {
            if (TYPE_WEATHER.equals(ref.builtin)) return weather(arguments);
            if (TYPE_SEARCH.equals(ref.builtin)) return webSearch(arguments);
            if (TYPE_CURRENCY.equals(ref.builtin)) return currency(arguments);
            if (TYPE_LOCATION.equals(ref.builtin)) return currentLocation();
            return callRemote(ref.server, ref.remoteName, arguments);
        } catch (Exception e) {
            return "TOOL_ERROR: " + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    public synchronized String testServer(Server server) {
        try {
            if (server.isBuiltin()) {
                return "Встроенный сервер: " + server.name;
            }
            List<RemoteTool> tools = listRemoteTools(server);
            return "Доступно инструментов: " + tools.size();
        } catch (Exception e) {
            return "Ошибка: " + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private void load() {
        int version = prefs.getInt("defaultsVersion", 0);
        String raw = prefs.getString(KEY, null);
        boolean existed = raw != null;
        if (raw != null) {
            try {
                JSONArray array = new JSONArray(raw);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject object = array.optJSONObject(i);
                    if (object != null) servers.add(Server.fromJson(object));
                }
            } catch (Exception ignored) {
                // fall through to defaults
            }
        }
        if (!existed && servers.isEmpty()) {
            addDefaultServers();
        } else if (version < 2 && !hasType(TYPE_LOCATION)) {
            servers.add(defaultServer("builtin_location", "Геоданные", TYPE_LOCATION,
                    "Текущее местоположение: координаты, город и страна."));
        }
        if (!existed || version < 2) {
            prefs.edit().putInt("defaultsVersion", 2).apply();
            save();
        }
    }

    private void addDefaultServers() {
        servers.add(defaultServer("builtin_weather", "Погода", TYPE_WEATHER,
                "Прогноз погоды и температура по городу."));
        servers.add(defaultServer("builtin_search", "Поиск в интернете", TYPE_SEARCH,
                "Поиск информации в интернете через DuckDuckGo."));
        servers.add(defaultServer("builtin_currency", "Курсы валют", TYPE_CURRENCY,
                "Курсы валют и конвертация сумм."));
        servers.add(defaultServer("builtin_location", "Геоданные", TYPE_LOCATION,
                "Текущее местоположение: координаты, город и страна."));
    }

    private boolean hasType(String type) {
        for (Server server : servers) {
            if (type.equals(server.type)) return true;
        }
        return false;
    }

    private boolean hasEnabledType(String type) {
        for (Server server : servers) {
            if (type.equals(server.type) && server.enabled) return true;
        }
        return false;
    }

    private Server defaultServer(String id, String name, String type, String description) {
        Server server = new Server();
        server.id = id;
        server.name = name;
        server.type = type;
        server.description = description;
        server.enabled = true;
        return server;
    }

    private void save() {
        JSONArray array = new JSONArray();
        for (Server server : servers) array.put(server.toJson());
        prefs.edit().putString(KEY, array.toString()).apply();
    }

    private ToolRef ref(Server server, String remoteName, String builtin) {
        ToolRef ref = new ToolRef();
        ref.server = server;
        ref.remoteName = remoteName;
        ref.builtin = builtin;
        return ref;
    }

    private void addTool(JSONArray tools, Server server, String name, String description,
                         JSONObject parameters) throws Exception {
        tools.put(toolObject(name, description, parameters));
    }

    private JSONObject toolObject(String name, String description, JSONObject parameters) throws Exception {
        JSONObject function = new JSONObject();
        function.put("name", name);
        function.put("description", description == null ? "" : description);
        function.put("parameters", parameters == null ? schema() : parameters);
        JSONObject tool = new JSONObject();
        tool.put("type", "function");
        tool.put("function", function);
        return tool;
    }

    private JSONObject schema(Object... pairs) throws Exception {
        JSONObject properties = new JSONObject();
        JSONArray required = new JSONArray();
        for (int i = 0; i + 3 < pairs.length; i += 4) {
            String name = String.valueOf(pairs[i]);
            String type = String.valueOf(pairs[i + 1]);
            String description = String.valueOf(pairs[i + 2]);
            boolean isRequired = Boolean.parseBoolean(String.valueOf(pairs[i + 3]));
            JSONObject property = new JSONObject();
            property.put("type", type);
            property.put("description", description);
            properties.put(name, property);
            if (isRequired) required.put(name);
        }
        JSONObject object = new JSONObject();
        object.put("type", "object");
        object.put("properties", properties);
        object.put("required", required);
        return object;
    }

    private String customToolName(String serverId, String name) {
        String id = serverId.replaceAll("[^a-zA-Z0-9_-]", "_");
        String tool = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        String value = "mcp_" + id + "_" + tool;
        return value.length() > 60 ? value.substring(0, 60) : value;
    }

    // ----- Built-in tools -------------------------------------------------

    private String currentLocation() throws Exception {
        LocationProvider.Info info = LocationProvider.get(context, 12_000);
        return info.describe();
    }

    private String weather(JSONObject args) throws Exception {
        String city = args.optString("city", "").trim();
        int days = Math.max(1, Math.min(7, args.optInt("days", 3)));
        double lat;
        double lon;
        String name;
        String country;
        if (city.isEmpty()) {
            if (!hasEnabledType(TYPE_LOCATION)) {
                return "TOOL_ERROR: укажите город или включите сервер «Геоданные»";
            }
            LocationProvider.Info location = LocationProvider.get(context, 12_000);
            lat = location.latitude;
            lon = location.longitude;
            name = location.city.isEmpty() ? "текущее местоположение" : location.city;
            country = location.country;
        } else {
            String geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name="
                    + urlEncode(city) + "&count=1&language=ru&format=json";
            JSONObject geo = getJson(geoUrl, null);
            JSONArray results = geo.optJSONArray("results");
            if (results == null || results.length() == 0) {
                return "Город не найден: " + city;
            }
            JSONObject place = results.optJSONObject(0);
            lat = place.optDouble("latitude");
            lon = place.optDouble("longitude");
            name = place.optString("name", city);
            country = place.optString("country", "");
        }
        String forecastUrl = "https://api.open-meteo.com/v1/forecast?latitude=" + lat
                + "&longitude=" + lon
                + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min"
                + "&timezone=auto&forecast_days=" + days;
        JSONObject forecast = getJson(forecastUrl, null);
        JSONObject current = forecast.optJSONObject("current");
        JSONObject daily = forecast.optJSONObject("daily");
        StringBuilder out = new StringBuilder();
        out.append("Погода: ").append(name);
        if (!country.isEmpty()) out.append(", ").append(country);
        if (current != null) {
            out.append("\nСейчас: ").append(current.optDouble("temperature_2m"))
                    .append(" °C, ощущается как ").append(current.optDouble("apparent_temperature"))
                    .append(" °C, ").append(weatherText(current.optInt("weather_code")))
                    .append(", влажность ").append(current.optInt("relative_humidity_2m"))
                    .append("%, ветер ").append(current.optDouble("wind_speed_10m")).append(" км/ч.");
        }
        if (daily != null) {
            JSONArray dates = daily.optJSONArray("time");
            JSONArray codes = daily.optJSONArray("weather_code");
            JSONArray max = daily.optJSONArray("temperature_2m_max");
            JSONArray min = daily.optJSONArray("temperature_2m_min");
            if (dates != null) {
                out.append("\nПрогноз:");
                for (int i = 0; i < dates.length(); i++) {
                    out.append("\n").append(dates.optString(i)).append(": ")
                            .append(min == null ? "?" : min.optDouble(i)).append("…")
                            .append(max == null ? "?" : max.optDouble(i)).append(" °C, ")
                            .append(codes == null ? "" : weatherText(codes.optInt(i)));
                }
            }
        }
        return out.toString();
    }

    private String webSearch(JSONObject args) throws Exception {
        String query = args.optString("query", "").trim();
        if (query.isEmpty()) return "TOOL_ERROR: пустой поисковый запрос";
        int limit = Math.max(1, Math.min(8, args.optInt("limit", 5)));
        String url = "https://html.duckduckgo.com/html/?q=" + urlEncode(query);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 14) VoiceAssistant/0.1");
        headers.put("Accept", "text/html,application/xhtml+xml");
        HttpRetry.Response response = HttpRetry.execute(
                "GET", url, "", null, null, 15_000, 25_000, 2, headers, null);
        if (response.code != 200) {
            return fallbackSearch(query, limit);
        }
        String html = response.text();
        ArrayList<String> snippets = new ArrayList<>();
        java.util.regex.Pattern snippetPattern = java.util.regex.Pattern.compile(
                "class=\"result__snippet\"[^>]*>(.*?)</a>",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher snippetMatcher = snippetPattern.matcher(html);
        while (snippetMatcher.find() && snippets.size() < limit) {
            snippets.add(stripHtml(snippetMatcher.group(1)));
        }

        ArrayList<String[]> results = new ArrayList<>();
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                "<a[^>]+class=\"result__a\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher matcher = pattern.matcher(html);
        while (matcher.find() && results.size() < limit) {
            String link = cleanDdgUrl(matcher.group(1));
            String title = stripHtml(matcher.group(2));
            if (link.isEmpty() || title.isEmpty()) continue;
            int index = results.size();
            String snippet = index < snippets.size() ? snippets.get(index) : "";
            results.add(new String[]{title, link, snippet});
        }
        if (results.isEmpty()) return fallbackSearch(query, limit);
        StringBuilder out = new StringBuilder("Результаты поиска: ").append(query);
        for (int i = 0; i < results.size(); i++) {
            out.append("\n").append(i + 1).append(". ")
                    .append(results.get(i)[0]).append("\n")
                    .append(results.get(i)[1]);
            if (results.get(i).length > 2 && !results.get(i)[2].isEmpty()) {
                out.append("\n").append(results.get(i)[2]);
            }
        }
        return out.toString();
    }

    private String fallbackSearch(String query, int limit) throws Exception {
        String url = "https://api.duckduckgo.com/?q=" + urlEncode(query)
                + "&format=json&no_html=1&skip_disambig=1";
        JSONObject json = getJson(url, null);
        StringBuilder out = new StringBuilder("Результаты поиска: ").append(query);
        String abstractText = json.optString("AbstractText", "");
        if (!abstractText.isEmpty()) {
            out.append("\n").append(abstractText);
            String abstractUrl = json.optString("AbstractURL", "");
            if (!abstractUrl.isEmpty()) out.append("\n").append(abstractUrl);
        }
        JSONArray topics = json.optJSONArray("RelatedTopics");
        int count = 0;
        if (topics != null) {
            for (int i = 0; i < topics.length() && count < limit; i++) {
                JSONObject topic = topics.optJSONObject(i);
                if (topic == null) continue;
                String text = topic.optString("Text", "");
                String firstUrl = topic.optString("FirstURL", "");
                if (text.isEmpty()) continue;
                out.append("\n").append(++count).append(". ").append(text);
                if (!firstUrl.isEmpty()) out.append("\n").append(firstUrl);
            }
        }
        if (count == 0 && abstractText.isEmpty()) {
            out.append("\nНичего не найдено.");
        }
        return out.toString();
    }

    private String currency(JSONObject args) throws Exception {
        String from = args.optString("from", "USD").trim().toUpperCase(Locale.ROOT);
        String to = args.optString("to", "RUB").trim().toUpperCase(Locale.ROOT);
        double amount = args.optDouble("amount", 1);
        if (from.isEmpty() || to.isEmpty()) return "TOOL_ERROR: укажите валюты";
        JSONObject json = getJson("https://open.er-api.com/v6/latest/" + urlEncode(from), null);
        if (!"success".equalsIgnoreCase(json.optString("result", ""))) {
            return "TOOL_ERROR: не удалось получить курсы";
        }
        JSONObject rates = json.optJSONObject("rates");
        if (rates == null || !rates.has(to)) {
            return "TOOL_ERROR: валюта " + to + " не найдена";
        }
        double rate = rates.optDouble(to);
        double converted = amount * rate;
        return String.format(Locale.ROOT,
                "Курс %s → %s: %.4f. %.2f %s = %.2f %s.",
                from, to, rate, amount, from, converted, to);
    }

    private JSONObject getJson(String url, Map<String, String> headers) throws Exception {
        HttpRetry.Response response = HttpRetry.execute(
                "GET", url, "", null, null, 15_000, 30_000, 2, headers, null);
        if (response.code != 200) {
            throw new Exception("HTTP " + response.code);
        }
        return new JSONObject(response.text());
    }

    private String urlEncode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return value;
        }
    }

    private String stripHtml(String value) {
        if (value == null) return "";
        return Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString().trim();
    }

    private String cleanDdgUrl(String value) {
        if (value == null) return "";
        String link = value;
        int marker = link.indexOf("uddg=");
        if (marker >= 0) {
            link = link.substring(marker + 5);
            int amp = link.indexOf('&');
            if (amp >= 0) link = link.substring(0, amp);
            try {
                link = URLDecoder.decode(link, StandardCharsets.UTF_8.name());
            } catch (Exception ignored) {
                // keep raw
            }
        }
        if (link.startsWith("//")) link = "https:" + link;
        return link;
    }

    private String weatherText(int code) {
        switch (code) {
            case 0: return "ясно";
            case 1: case 2: return "малооблачно";
            case 3: return "облачно";
            case 45: case 48: return "туман";
            case 51: case 53: case 55: return "морось";
            case 56: case 57: return "ледяная морось";
            case 61: case 63: case 65: return "дождь";
            case 66: case 67: return "ледяной дождь";
            case 71: case 73: case 75: return "снег";
            case 77: return "снежные зёрна";
            case 80: case 81: case 82: return "ливень";
            case 85: case 86: return "снегопад";
            case 95: return "гроза";
            case 96: case 99: return "гроза с градом";
            default: return "погода без описания";
        }
    }

    // ----- Remote MCP (streamable HTTP JSON-RPC) ---------------------------

    private List<RemoteTool> remoteTools(Server server) throws Exception {
        List<RemoteTool> cached = remoteCache.get(server.id);
        if (cached != null) return cached;
        List<RemoteTool> tools = listRemoteTools(server);
        remoteCache.put(server.id, tools);
        return tools;
    }

    private List<RemoteTool> listRemoteTools(Server server) throws Exception {
        if (!TYPE_HTTP.equals(server.type) || server.url == null || server.url.isEmpty()) {
            throw new Exception("не указан URL MCP-сервера");
        }
        JSONObject initParams = new JSONObject();
        initParams.put("protocolVersion", "2024-11-05");
        initParams.put("capabilities", new JSONObject());
        JSONObject client = new JSONObject();
        client.put("name", "Voice Assistant");
        client.put("version", "0.1.0");
        initParams.put("clientInfo", client);
        rpc(server, "initialize", initParams);
        try {
            rpcNotification(server, "notifications/initialized", new JSONObject());
        } catch (Exception ignored) {
            // some servers do not require this notification
        }
        JSONObject result = rpc(server, "tools/list", new JSONObject());
        JSONArray array = result == null ? null : result.optJSONArray("tools");
        List<RemoteTool> tools = new ArrayList<>();
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                RemoteTool tool = new RemoteTool();
                tool.name = item.optString("name", "");
                tool.description = item.optString("description", "");
                tool.schema = item.optJSONObject("inputSchema");
                if (!tool.name.isEmpty()) tools.add(tool);
            }
        }
        return tools;
    }

    private String callRemote(Server server, String name, JSONObject arguments) throws Exception {
        JSONObject params = new JSONObject();
        params.put("name", name);
        params.put("arguments", arguments == null ? new JSONObject() : arguments);
        JSONObject result = rpc(server, "tools/call", params);
        if (result == null) return "TOOL_ERROR: пустой ответ MCP";
        JSONArray content = result.optJSONArray("content");
        if (content != null) {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < content.length(); i++) {
                JSONObject part = content.optJSONObject(i);
                if (part == null) continue;
                String text = part.optString("text", "");
                if (!text.isEmpty()) {
                    if (out.length() > 0) out.append('\n');
                    out.append(text);
                }
            }
            if (out.length() > 0) return out.toString();
        }
        JSONObject structured = result.optJSONObject("structuredContent");
        if (structured != null) return structured.toString();
        return result.toString();
    }

    private JSONObject rpc(Server server, String method, JSONObject params) throws Exception {
        JSONObject body = new JSONObject();
        body.put("jsonrpc", "2.0");
        body.put("id", requestId++);
        body.put("method", method);
        body.put("params", params == null ? new JSONObject() : params);
        return rpcRequest(server, body);
    }

    private void rpcNotification(Server server, String method, JSONObject params) throws Exception {
        JSONObject body = new JSONObject();
        body.put("jsonrpc", "2.0");
        body.put("method", method);
        body.put("params", params == null ? new JSONObject() : params);
        rpcRequest(server, body);
    }

    private JSONObject rpcRequest(Server server, JSONObject body) throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Accept", "application/json, text/event-stream");
        headers.put("MCP-Protocol-Version", "2024-11-05");
        if (server.token != null && !server.token.isEmpty()) {
            headers.put("Authorization", "Bearer " + server.token);
        }
        String session = sessionIds.get(server.id);
        if (session != null && !session.isEmpty()) {
            headers.put("Mcp-Session-Id", session);
        }
        HttpRetry.Response response = HttpRetry.execute(
                "POST", server.url, "", body.toString().getBytes(StandardCharsets.UTF_8),
                "application/json", 15_000, 30_000, 2, headers, null);
        String sessionHeader = response.headers.get("mcp-session-id");
        if (sessionHeader != null && !sessionHeader.isEmpty()) {
            sessionIds.put(server.id, sessionHeader);
        }
        if (response.code < 200 || response.code >= 300) {
            throw new Exception("MCP HTTP " + response.code);
        }
        String raw = response.text().trim();
        if (raw.isEmpty()) return new JSONObject();
        JSONObject json;
        if (raw.startsWith("event:") || raw.startsWith("data:")) {
            json = parseSse(raw);
        } else {
            json = new JSONObject(raw);
        }
        if (json.has("error")) {
            JSONObject error = json.optJSONObject("error");
            throw new Exception(error == null ? "MCP error" : error.optString("message", "MCP error"));
        }
        return json.optJSONObject("result");
    }

    private JSONObject parseSse(String raw) throws Exception {
        JSONObject last = new JSONObject();
        for (String line : raw.split("\\r?\\n")) {
            if (line.startsWith("data:")) {
                String data = line.substring(5).trim();
                if (!data.isEmpty() && !"[DONE]".equals(data)) {
                    last = new JSONObject(data);
                }
            }
        }
        return last;
    }
}
