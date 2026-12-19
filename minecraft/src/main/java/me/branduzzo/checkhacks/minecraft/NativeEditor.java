package me.branduzzo.checkhacks.minecraft;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import me.branduzzo.checkHacks.managers.DatabaseManager;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

final class NativeEditor implements AutoCloseable {
    static final Set<String> SETTINGS = Set.of("alerts.default-mode", "doublecheck", "timeout-ticks",
            "between-sign-ticks", "auto-check-on-join.enabled", "discord.enabled", "discord.use-components-v2",
            "discord.webhook-url", "discord.embed-color", "discord.message", "web-editor.avatar-resolution");
    private static final Gson GSON = new Gson();

    private final NativeCheckHacks engine;
    private final DatabaseManager data;
    private final HttpServer server;
    private final ExecutorService http = Executors.newFixedThreadPool(3);
    private final String base;
    private volatile List<Map<String, String>> online = List.of();

    NativeEditor(NativeCheckHacks engine, DatabaseManager data, String host, int port) throws IOException {
        this.engine = engine;
        this.data = data;
        server = HttpServer.create(new InetSocketAddress(host, port), 0);
        base = "http://" + (host.contains(":") ? "[" + host + "]" : host) + ":" + server.getAddress().getPort();
        server.setExecutor(http);
        server.createContext("/", this::handle);
        server.start();
    }

    String link(String token) { return base + "/editor?token=" + token; }

    void snapshot(List<Map<String, String>> players) { online = players; }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/bypass-pack.zip") && exchange.getRequestMethod().equals("GET")) {
                byte[] pack = engine.bypassPack();
                if (pack == null) reply(exchange, 404, Map.of("error", "Bypass pack unavailable."));
                else send(exchange, 200, "application/zip", pack);
                return;
            }
            Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
            Map<String, String> session = query.containsKey("token") ? data.validateToken(query.get("token")) : null;
            if (session == null) {
                reply(exchange, 401, Map.of("error", "Invalid or expired editor session."));
                return;
            }
            String method = exchange.getRequestMethod();
            if ((path.equals("/") || path.equals("/editor")) && method.equals("GET")) {
                try (var html = getClass().getResourceAsStream("/web/editor.html")) {
                    if (html == null) throw new IOException("Missing editor page.");
                    send(exchange, 200, "text/html; charset=utf-8", html.readAllBytes());
                }
            } else if (path.equals("/api/scan/run") && method.equals("POST")) {
                JsonObject body = request(exchange);
                task(() -> {
                    engine.editorScan(session.get("player_name"), field(body, "player"), field(body, "type"));
                    return null;
                });
                reply(exchange, 200, Map.of("success", true));
            } else if (path.equals("/api/settings") && method.equals("POST")) {
                JsonObject body = request(exchange);
                Map<String, Object> changes = new LinkedHashMap<>();
                body.entrySet().forEach(entry -> {
                    if (entry.getValue().isJsonPrimitive()) changes.put(entry.getKey(), entry.getValue().getAsString());
                });
                reply(exchange, 200, task(() -> { engine.editorSettings(changes); return engine.editorSettings(); }));
            } else if (path.equals("/api/rules") && method.equals("POST")) {
                JsonObject body = request(exchange);
                String mod = field(body, "mod");
                String result = field(body, "result");
                String command = field(body, "command");
                String name = field(body, "name");
                if (mod.isBlank() || command.isBlank() || !Set.of("ANY", "DETECTED", "PROTECTED", "NOT_DETECTED", "SKIPPED").contains(result)) {
                    reply(exchange, 400, Map.of("error", "Invalid rule."));
                    return;
                }
                String id = name.isBlank() ? mod + "-" + result.toLowerCase(java.util.Locale.ROOT) : name;
                task(() -> { engine.editorRule(id, Map.of("mod", mod, "result", result, "command", command)); return null; });
                reply(exchange, 200, Map.of("success", true));
            } else if (path.startsWith("/api/rules/") && method.equals("DELETE")) {
                task(() -> { engine.editorRule(path.substring("/api/rules/".length()), null); return null; });
                reply(exchange, 200, Map.of("success", true));
            } else if (path.startsWith("/api/scan/") && method.equals("DELETE")) {
                reply(exchange, 200, Map.of("success", data.deleteScan(scanId(path))));
            } else if (method.equals("GET")) {
                Object result = switch (path) {
                    case "/api/validate" -> Map.of("player_name", session.get("player_name"),
                            "player_uuid", session.get("player_uuid"), "online_mode", task(engine::onlineMode),
                            "avatar_resolution", task(engine::editorSettings).getOrDefault("web-editor.avatar-resolution", "auto"));
                    case "/api/players/online" -> online;
                    case "/api/hacks" -> task(engine::editorHacks);
                    case "/api/rules" -> task(engine::editorRules);
                    case "/api/settings" -> task(engine::editorSettings);
                    case "/api/scans" -> data.getRecentScans(query.get("type"),
                            Math.max(1, Math.min(200, Integer.parseInt(query.getOrDefault("limit", "50")))));
                    default -> {
                        if (path.startsWith("/api/scan/")) yield data.getScan(scanId(path));
                        if (path.startsWith("/api/player/")) yield profile(path.substring("/api/player/".length()));
                        yield null;
                    }
                };
                if (result == null) reply(exchange, 404, Map.of("error", "Not found."));
                else reply(exchange, 200, result);
            } else {
                reply(exchange, 405, Map.of("error", "Method not allowed."));
            }
        } catch (Exception error) {
            reply(exchange, 400, Map.of("error", error.getCause() instanceof IllegalArgumentException e
                    ? String.valueOf(e.getMessage()) : "The request could not be completed."));
        } finally {
            exchange.close();
        }
    }

    private Map<String, Object> profile(String name) {
        List<Map<String, Object>> scans = data.getPlayerScans(name);
        var player = online.stream().filter(entry -> name.equalsIgnoreCase(entry.get("name"))).findFirst();
        String uuid = player.map(entry -> entry.get("uuid")).orElseGet(() -> scans.isEmpty()
                ? "" : String.valueOf(scans.getFirst().get("target_uuid")));
        return Map.of("name", name, "online", player.isPresent(), "uuid", uuid, "scans", scans);
    }

    private <T> T task(Callable<T> action) throws Exception {
        return engine.editorTask(action).get(5, TimeUnit.SECONDS);
    }

    private static long scanId(String path) { return Long.parseLong(path.substring("/api/scan/".length())); }

    private static String field(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static JsonObject request(HttpExchange exchange) throws IOException {
        byte[] bytes = exchange.getRequestBody().readNBytes(65537);
        if (bytes.length > 65536) throw new IOException("Request too large.");
        return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> result = new LinkedHashMap<>();
        if (raw != null) for (String fragment : raw.split("&")) {
            var parts = fragment.split("=", 2);
            if (parts.length == 2) result.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return result;
    }

    private static void reply(HttpExchange exchange, int code, Object result) throws IOException {
        send(exchange, code, "application/json; charset=utf-8", GSON.toJson(result).getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange exchange, int code, String mime, byte[] result) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", mime);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(code, result.length);
        exchange.getResponseBody().write(result);
    }

    @Override public void close() {
        server.stop(0);
        http.shutdownNow();
    }
}
