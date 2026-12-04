import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;

public class FlagService {

    private static final int PORT = 8080;
    private static final int DEFAULT_ROLLOUT_PERCENT = 50;
    private static final String DEFAULT_SALT = "exp_v1";
    private static final Path LUA_SCRIPT_PATH = Paths.get("lua", "bucketing.lua");
    private static final Path EVENTS_LOG_PATH = Paths.get("data", "runtime_events.csv");

    public static void main(String[] args) throws IOException {
        ensureLogHeader();

        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);
        server.createContext("/flag", FlagService::handleFlagRequest);
        server.createContext("/event", FlagService::handleEventRequest);
        server.setExecutor(Executors.newCachedThreadPool());

        System.out.println("FlagService running on http://localhost:" + PORT);
        System.out.println("Try: curl \"http://localhost:8080/flag?user_id=user_42&flag=new_checkout\"");
        server.start();
    }

    private static void handleFlagRequest(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }

        Map<String, String> params = parseQuery(exchange.getRequestURI());
        String userId = params.getOrDefault("user_id", "").trim();
        String flagKey = params.getOrDefault("flag", "").trim();
        int rollout = parseIntOrDefault(params.get("rollout"), DEFAULT_ROLLOUT_PERCENT);

        if (userId.isEmpty() || flagKey.isEmpty()) {
            sendJson(exchange, 400, "{\"error\":\"Missing user_id or flag parameter\"}");
            return;
        }

        String variant = evaluateWithLua(userId, flagKey, rollout, DEFAULT_SALT);
        appendEvent(Instant.now().toString(), userId, flagKey, variant, "exposure");

        String json = String.format(
            "{\"user_id\":\"%s\",\"flag\":\"%s\",\"variant\":\"%s\",\"rollout_percent\":%d}",
            escapeJson(userId),
            escapeJson(flagKey),
            escapeJson(variant),
            rollout
        );
        sendJson(exchange, 200, json);
    }

    private static void handleEventRequest(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod()) &&
            !"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }

        Map<String, String> params = parseQuery(exchange.getRequestURI());
        String userId = params.getOrDefault("user_id", "").trim();
        String flagKey = params.getOrDefault("flag", "").trim();
        String variant = params.getOrDefault("variant", "").trim();
        String eventName = params.getOrDefault("event", "conversion").trim();

        if (userId.isEmpty() || flagKey.isEmpty() || variant.isEmpty()) {
            sendJson(exchange, 400, "{\"error\":\"Missing user_id, flag, or variant\"}");
            return;
        }

        appendEvent(Instant.now().toString(), userId, flagKey, variant, eventName);
        sendJson(exchange, 200, "{\"status\":\"logged\"}");
    }

    private static String evaluateWithLua(String userId, String flagKey, int rollout, String salt) {
        if (Files.exists(LUA_SCRIPT_PATH)) {
            try {
                ProcessBuilder pb = new ProcessBuilder(
                    "lua",
                    LUA_SCRIPT_PATH.toString(),
                    userId,
                    flagKey,
                    String.valueOf(rollout),
                    salt
                );
                pb.redirectErrorStream(true);
                Process process = pb.start();

                StringBuilder output = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        output.append(line.trim());
                    }
                }

                int exitCode = process.waitFor();
                String result = output.toString().trim();
                if (exitCode == 0 && ("control".equals(result) || "treatment".equals(result))) {
                    return result;
                }
            } catch (Exception ignored) {
                // Fall back to deterministic Java hash if lua CLI is unavailable
            }
        }

        int hash = Math.abs((salt + ":" + flagKey + ":" + userId).hashCode());
        return (hash % 100) < rollout ? "treatment" : "control";
    }

    private static synchronized void ensureLogHeader() throws IOException {
        Path parent = EVENTS_LOG_PATH.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }
        if (!Files.exists(EVENTS_LOG_PATH)) {
            try (PrintWriter out = new PrintWriter(new FileWriter(EVENTS_LOG_PATH.toFile(), false))) {
                out.println("timestamp,user_id,flag_key,variant,event_type");
            }
        }
    }

    private static synchronized void appendEvent(
            String timestamp, String userId, String flagKey, String variant, String eventType) {
        try (PrintWriter out = new PrintWriter(new FileWriter(EVENTS_LOG_PATH.toFile(), true))) {
            out.printf("%s,%s,%s,%s,%s%n",
                sanitizeCsv(timestamp),
                sanitizeCsv(userId),
                sanitizeCsv(flagKey),
                sanitizeCsv(variant),
                sanitizeCsv(eventType)
            );
        } catch (IOException e) {
            System.err.println("Failed to write event log: " + e.getMessage());
        }
    }

    private static Map<String, String> parseQuery(URI uri) {
        Map<String, String> map = new HashMap<>();
        String rawQuery = uri.getRawQuery();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return map;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = decodeComponent(pair.substring(0, eq));
                String v = decodeComponent(pair.substring(eq + 1));
                map.put(k, v);
            }
        }
        return map;
    }

    private static String decodeComponent(String s) {
        return s.replace("+", " ").replace("%20", " ");
    }

    private static int parseIntOrDefault(String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            return Math.max(0, Math.min(100, parsed));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String sanitizeCsv(String s) {
        return s.replace(",", "_").replace("\n", " ").replace("\r", " ");
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void sendJson(HttpExchange exchange, int statusCode, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}