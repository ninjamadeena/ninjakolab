package com.ninjakong.ninjakolab.relay;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * Embedded HTTP server for the NinjaKolab Relay Admin Web Dashboard.
 * <p>
 * Password-only login (no username — configured via {@code --admin-pass} or {@code ADMIN_PASS}), HttpOnly session cookie
 * + Bearer token support, brute-force throttling, and full REST API for live room control.
 * Intended to be bound to {@code 127.0.0.1} and exposed over HTTPS via Caddy reverse proxy.
 */
final class AdminHttpServer {
    private static final String COOKIE_NAME = "nk_admin";
    private static final long SESSION_TTL_MS = 24L * 60 * 60 * 1000; // 24 hours
    private static final int MAX_LOGIN_FAILURES = 10;
    private static final long LOGIN_WINDOW_MS = 5L * 60 * 1000; // 5 minutes
    private static final int MAX_BODY_BYTES = 64 * 1024;

    private final RelayServer relay;
    private final String bind;
    private final int port;
    private final byte[] passwordSha256;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Long> sessions = new ConcurrentHashMap<>();
    private final Map<String, long[]> failedLogins = new ConcurrentHashMap<>();
    private final byte[] indexHtmlBytes;
    private final byte[] faviconBytes;

    private volatile HttpServer httpServer;

    AdminHttpServer(RelayServer relay, String bind, int port, String adminPassword) {
        this.relay = relay;
        this.bind = bind;
        this.port = port;
        if (adminPassword == null || adminPassword.isBlank()) {
            throw new IllegalArgumentException("Admin password must be configured via --admin-pass or ADMIN_PASS");
        }
        this.passwordSha256 = sha256(adminPassword);
        this.indexHtmlBytes = loadResource("/admin/index.html",
                "<!doctype html><html><body><h1>Admin UI resource missing</h1></body></html>");
        this.faviconBytes = loadResource("/admin/favicon.svg",
                "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 64 64'><rect width='64' height='64' rx='14' fill='#0f172a'/><text x='32' y='44' text-anchor='middle' font-size='32' fill='#34d399'>N</text></svg>");
    }

    void start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(bind, port), 64);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handleRoot);
        server.createContext("/favicon.svg", this::handleFavicon);
        server.createContext("/favicon.ico", this::handleFavicon);
        server.createContext("/api/", this::handleApi);
        server.start();
        this.httpServer = server;
        RelayServer.log("ADMIN Web UI listening on http://" + bind + ":" + server.getAddress().getPort()
                + " (password-only auth enabled)");
    }

    int getLocalPort() {
        return httpServer != null ? httpServer.getAddress().getPort() : port;
    }

    void stop() {
        HttpServer s = httpServer;
        if (s != null) {
            s.stop(0);
            httpServer = null;
        }
    }

    // ------------------------------------------------------------------ Static handlers

    private void handleRoot(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            if (!"/".equals(path) && !"/index.html".equals(path)) {
                sendJson(ex, 404, Map.of("ok", false, "error", "Not found"));
                return;
            }
            if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
                sendJson(ex, 405, Map.of("ok", false, "error", "Method not allowed"));
                return;
            }
            addSecurityHeaders(ex.getResponseHeaders());
            ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            ex.getResponseHeaders().set("Cache-Control", "no-cache");
            sendBytes(ex, 200, indexHtmlBytes);
        } finally {
            ex.close();
        }
    }

    private void handleFavicon(HttpExchange ex) throws IOException {
        try {
            addSecurityHeaders(ex.getResponseHeaders());
            ex.getResponseHeaders().set("Content-Type", "image/svg+xml");
            ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
            sendBytes(ex, 200, faviconBytes);
        } finally {
            ex.close();
        }
    }

    // ------------------------------------------------------------------ API router

    private void handleApi(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod().toUpperCase(Locale.ROOT);
            String path = ex.getRequestURI().getPath();
            addSecurityHeaders(ex.getResponseHeaders());
            ex.getResponseHeaders().set("Cache-Control", "no-store");

            if ("/api/auth".equals(path) && "GET".equals(method)) {
                boolean authed = isAuthenticated(ex);
                sendJson(ex, 200, Map.of("ok", true, "authenticated", authed));
                return;
            }

            if ("/api/login".equals(path) && "POST".equals(method)) {
                handleLogin(ex);
                return;
            }

            if ("/api/logout".equals(path) && "POST".equals(method)) {
                handleLogout(ex);
                return;
            }

            if (!isAuthenticated(ex)) {
                sendJson(ex, 401, Map.of("ok", false, "error", "Unauthorized"));
                return;
            }

            if ("/api/overview".equals(path) && "GET".equals(method)) {
                sendJson(ex, 200, relay.buildAdminOverview());
                return;
            }

            if ("/api/rooms/close-all".equals(path) && "POST".equals(method)) {
                Map<String, Object> body = readJsonBody(ex);
                String reason = MiniJson.str(body, "reason", "");
                int closed = relay.adminCloseAllRooms(reason);
                sendJson(ex, 200, Map.of("ok", true, "closed", closed,
                        "message", "Closed " + closed + " room(s)"));
                return;
            }

            // /api/rooms/{code}/{action}
            if (path.startsWith("/api/rooms/") && "POST".equals(method)) {
                String rest = path.substring("/api/rooms/".length());
                String[] parts = rest.split("/");
                if (parts.length == 2) {
                    String code = Protocol.normalizeCode(parts[0]);
                    String action = parts[1].toLowerCase(Locale.ROOT);
                    if (code == null) {
                        sendJson(ex, 400, Map.of("ok", false, "error", "Invalid room code"));
                        return;
                    }
                    Map<String, Object> body = readJsonBody(ex);
                    handleRoomAction(ex, code, action, body);
                    return;
                }
            }

            sendJson(ex, 404, Map.of("ok", false, "error", "Endpoint not found"));
        } catch (Exception e) {
            RelayServer.log("ADMIN API error: " + e.getMessage());
            sendJson(ex, 500, Map.of("ok", false, "error", e.getMessage() != null ? e.getMessage() : "Internal error"));
        } finally {
            ex.close();
        }
    }

    private void handleLogin(HttpExchange ex) throws IOException {
        String ip = clientIp(ex);
        if (isLoginRateLimited(ip)) {
            sendJson(ex, 429, Map.of("ok", false, "error", "Too many wrong passwords. Please wait a few minutes."));
            return;
        }
        Map<String, Object> body = readJsonBody(ex);
        String password = MiniJson.str(body, "password", "");
        if (!MessageDigest.isEqual(sha256(password), passwordSha256)) {
            recordLoginFailure(ip);
            relay.recordEvent("WARN", "", "Admin login failed from " + ip);
            sendJson(ex, 401, Map.of("ok", false, "error", "Invalid password"));
            return;
        }

        failedLogins.remove(ip);
        byte[] rawToken = new byte[32];
        random.nextBytes(rawToken);
        String token = HexFormat.of().formatHex(rawToken);
        long now = System.currentTimeMillis();
        sessions.entrySet().removeIf(e -> e.getValue() < now);
        sessions.put(token, now + SESSION_TTL_MS);

        boolean https = "https".equalsIgnoreCase(ex.getRequestHeaders().getFirst("X-Forwarded-Proto"));
        String cookie = COOKIE_NAME + "=" + token + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=86400"
                + (https ? "; Secure" : "");
        ex.getResponseHeaders().add("Set-Cookie", cookie);
        relay.recordEvent("ADMIN", "", "Admin logged in from " + ip);
        sendJson(ex, 200, Map.of("ok", true, "token", token));
    }

    private void handleLogout(HttpExchange ex) throws IOException {
        String token = extractToken(ex);
        if (token != null) {
            sessions.remove(token);
        }
        ex.getResponseHeaders().add("Set-Cookie", COOKIE_NAME + "=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0");
        sendJson(ex, 200, Map.of("ok", true));
    }

    private void handleRoomAction(HttpExchange ex, String code, String action, Map<String, Object> body) throws IOException {
        RelayServer.AdminResult result = switch (action) {
            case "settings" -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("action", "settings");
                if (body.containsKey("gameMode")) payload.put("gameMode", MiniJson.str(body, "gameMode", ""));
                if (body.containsKey("allowCheats")) payload.put("allowCheats", MiniJson.boolObj(body, "allowCheats"));
                if (body.containsKey("pvpEnabled")) payload.put("pvpEnabled", MiniJson.boolObj(body, "pvpEnabled"));
                if (body.containsKey("authMode")) payload.put("authMode", MiniJson.str(body, "authMode", ""));
                if (body.containsKey("maxPlayers")) payload.put("maxPlayers", MiniJson.intObj(body, "maxPlayers"));
                if (body.containsKey("motd")) payload.put("motd", MiniJson.str(body, "motd", ""));
                if (body.containsKey("passwordEnabled")) payload.put("passwordEnabled", MiniJson.boolObj(body, "passwordEnabled"));
                if (body.containsKey("roomPassword")) payload.put("roomPassword", MiniJson.str(body, "roomPassword", ""));
                if (body.containsKey("applyGameModeToAll")) {
                    payload.put("applyGameModeToAll", MiniJson.boolObj(body, "applyGameModeToAll"));
                }
                yield relay.adminSendCommand(code, payload, "Updated settings");
            }
            case "kick" -> {
                String target = MiniJson.str(body, "target", "").trim();
                String reason = MiniJson.str(body, "reason", "").trim();
                if (target.isEmpty()) {
                    yield new RelayServer.AdminResult(false, "Target player is required");
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("action", "kick");
                payload.put("target", target);
                payload.put("reason", reason);
                yield relay.adminSendCommand(code, payload, "Kick player " + target);
            }
            case "kick-all" -> {
                String reason = MiniJson.str(body, "reason", "").trim();
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("action", "kick_all");
                payload.put("reason", reason);
                yield relay.adminSendCommand(code, payload, "Kick all remote players");
            }
            case "player-gamemode" -> {
                String target = MiniJson.str(body, "target", "").trim();
                String gm = MiniJson.str(body, "gameMode", "").trim();
                if (target.isEmpty() || gm.isEmpty()) {
                    yield new RelayServer.AdminResult(false, "Target and gameMode are required");
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("action", "player_gamemode");
                payload.put("target", target);
                payload.put("gameMode", gm);
                yield relay.adminSendCommand(code, payload, "Set " + target + " game mode to " + gm);
            }
            case "command" -> {
                String command = MiniJson.str(body, "command", "").trim();
                if (command.isEmpty()) {
                    yield new RelayServer.AdminResult(false, "Command cannot be empty");
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("action", "command");
                payload.put("command", command);
                yield relay.adminSendCommand(code, payload, "Run /" + (command.startsWith("/") ? command.substring(1) : command));
            }
            case "say" -> {
                String message = MiniJson.str(body, "message", "").trim();
                if (message.isEmpty()) {
                    yield new RelayServer.AdminResult(false, "Message cannot be empty");
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("action", "say");
                payload.put("message", message);
                yield relay.adminSendCommand(code, payload, "Broadcast message");
            }
            case "close" -> {
                String reason = MiniJson.str(body, "reason", "").trim();
                yield relay.adminCloseRoom(code, reason);
            }
            default -> new RelayServer.AdminResult(false, "Unknown room action: " + action);
        };

        int status = result.ok() ? 200 : 400;
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", result.ok());
        resp.put("message", result.message());
        if (!result.ok()) resp.put("error", result.message());
        sendJson(ex, status, resp);
    }

    // ------------------------------------------------------------------ Auth & HTTP helpers

    private boolean isAuthenticated(HttpExchange ex) {
        String token = extractToken(ex);
        if (token == null || token.isBlank()) return false;
        Long expiry = sessions.get(token);
        long now = System.currentTimeMillis();
        if (expiry == null || expiry < now) {
            sessions.remove(token);
            return false;
        }
        sessions.put(token, now + SESSION_TTL_MS);
        return true;
    }

    private String extractToken(HttpExchange ex) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7).trim();
        }
        String cookieHeader = ex.getRequestHeaders().getFirst("Cookie");
        if (cookieHeader != null) {
            for (String part : cookieHeader.split(";")) {
                String trimmed = part.trim();
                if (trimmed.startsWith(COOKIE_NAME + "=")) {
                    return trimmed.substring((COOKIE_NAME + "=").length()).trim();
                }
            }
        }
        return null;
    }

    private String clientIp(HttpExchange ex) {
        String xff = ex.getRequestHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).trim();
        }
        InetSocketAddress remote = ex.getRemoteAddress();
        return remote != null && remote.getAddress() != null ? remote.getAddress().getHostAddress() : "unknown";
    }

    private boolean isLoginRateLimited(String ip) {
        long[] w = failedLogins.get(ip);
        if (w == null) return false;
        synchronized (w) {
            if (System.currentTimeMillis() - w[0] > LOGIN_WINDOW_MS) return false;
            return w[1] >= MAX_LOGIN_FAILURES;
        }
    }

    private void recordLoginFailure(String ip) {
        long[] w = failedLogins.computeIfAbsent(ip, k -> new long[]{System.currentTimeMillis(), 0});
        synchronized (w) {
            long now = System.currentTimeMillis();
            if (now - w[0] > LOGIN_WINDOW_MS) {
                w[0] = now;
                w[1] = 0;
            }
            w[1]++;
        }
    }

    private static Map<String, Object> readJsonBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            byte[] raw = in.readNBytes(MAX_BODY_BYTES);
            if (raw.length == 0) return Map.of();
            Map<String, Object> parsed = MiniJson.parseObject(new String(raw, StandardCharsets.UTF_8));
            return parsed != null ? parsed : Map.of();
        }
    }

    private static void sendJson(HttpExchange ex, int status, Object data) throws IOException {
        byte[] bytes = MiniJson.stringify(data).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        sendBytes(ex, status, bytes);
    }

    private static void sendBytes(HttpExchange ex, int status, byte[] bytes) throws IOException {
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void addSecurityHeaders(Headers headers) {
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("X-Frame-Options", "DENY");
        headers.set("Referrer-Policy", "no-referrer");
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] loadResource(String path, String fallback) {
        try (InputStream in = AdminHttpServer.class.getResourceAsStream(path)) {
            if (in != null) return in.readAllBytes();
        } catch (IOException ignored) {
        }
        return fallback.getBytes(StandardCharsets.UTF_8);
    }
}
