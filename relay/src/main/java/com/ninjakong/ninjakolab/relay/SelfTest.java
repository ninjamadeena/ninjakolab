package com.ninjakong.ninjakolab.relay;

import com.sun.net.httpserver.HttpServer;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end test of the v6.7.3 (Protocol v3) 4-digit relay:
 * room password verification (AUTH + JOIN), password secrecy on QUERY, Admin Web Dashboard,
 * protocol v2 rejection (< 6.7.3), and shared single-agent ngrok management.
 */
public final class SelfTest {
    private static final String TEST_PASS = "secret99";
    private static int failures = 0;

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("nk-relay-test");
        RelayServer relay = new RelayServer(0, "127.0.0.1", dir, 0, "127.0.0.1", "test-admin-pass", "", "");
        relay.start();
        relay.startAdminHttp(0);
        Thread.ofPlatform().daemon().start(relay::acceptLoop);
        int port = relay.getLocalPort();
        int adminPort = relay.getAdminPort();

        // Fake game server: echoes everything back upper-cased.
        ServerSocket game = new ServerSocket(0);
        Thread.ofPlatform().daemon().start(() -> {
            while (true) {
                try {
                    Socket s = game.accept();
                    Thread.ofVirtual().start(() -> {
                        try (s) {
                            InputStream in = s.getInputStream();
                            OutputStream out = s.getOutputStream();
                            byte[] b = new byte[1024];
                            int n;
                            while ((n = in.read(b)) > 0) {
                                out.write(new String(b, 0, n, StandardCharsets.UTF_8).toUpperCase().getBytes(StandardCharsets.UTF_8));
                            }
                        } catch (IOException ignored) {
                        }
                    });
                } catch (IOException e) {
                    return;
                }
            }
        });

        FakeHost host = new FakeHost(port, game.getLocalPort(), TEST_PASS);
        String code = host.code.get(5, TimeUnit.SECONDS);
        check(code != null && code.matches("[0-9]{4}"), "host received 4-digit numeric code " + code);

        // QUERY must return hasPassword=true and MUST NOT leak roomPassword!
        try (Socket s = connect(port)) {
            DataInputStream in = new DataInputStream(s.getInputStream());
            Protocol.writeFrames(s.getOutputStream(), "QUERY " + code);
            check(Protocol.readFrame(in).equals("OK"), "query ok");
            String pubJson = Protocol.readFrame(in);
            check(pubJson.contains("\"host\":\"Tester\"") && pubJson.contains("\"hasPassword\":true"),
                    "query returns host info + hasPassword=true");
            check(!pubJson.contains(TEST_PASS) && !pubJson.contains("roomPassword"),
                    "query never leaks roomPassword publicly");
        }

        // AUTH with wrong password rejected BEFORE mod check
        try (Socket s = connect(port)) {
            DataInputStream in = new DataInputStream(s.getInputStream());
            Protocol.writeFrames(s.getOutputStream(), "AUTH " + code, "wrongpass");
            check(Protocol.readFrame(in).equals("ERR WRONG_PASSWORD"), "AUTH rejects wrong room password");
        }

        // AUTH with correct password succeeds
        try (Socket s = connect(port)) {
            DataInputStream in = new DataInputStream(s.getInputStream());
            Protocol.writeFrames(s.getOutputStream(), "AUTH " + code, TEST_PASS);
            check(Protocol.readFrame(in).equals("OK"), "AUTH accepts correct room password");
            String authedInfo = Protocol.readFrame(in);
            check(authedInfo.contains("\"host\":\"Tester\"") && !authedInfo.contains(TEST_PASS),
                    "AUTH returns sanitized room info");
        }

        // JOIN with wrong password rejected even if client tries to bypass AUTH
        try (Socket s = connect(port)) {
            DataInputStream in = new DataInputStream(s.getInputStream());
            Protocol.writeFrames(s.getOutputStream(), "JOIN " + code, "wrongpass");
            check(Protocol.readFrame(in).equals("ERR WRONG_PASSWORD"), "JOIN rejects wrong room password");
        }

        // Unknown / non-numeric code
        try (Socket s = connect(port)) {
            Protocol.writeFrames(s.getOutputStream(), "JOIN ABCD", "");
            check(Protocol.readFrame(new DataInputStream(s.getInputStream())).equals("ERR NOT_FOUND"), "non-numeric code rejected");
        }

        // Two joiners at the same time with correct password
        try (Socket a = joiner(port, code, TEST_PASS); Socket b = joiner(port, code, TEST_PASS)) {
            long t0 = System.nanoTime();
            a.getOutputStream().write("hello".getBytes());
            b.getOutputStream().write("world".getBytes());
            check(read(a, 5).equals("HELLO"), "joiner A piped round trip");
            check(read(b, 5).equals("WORLD"), "joiner B piped round trip");
            System.out.println("    round trip: " + (System.nanoTime() - t0) / 1000 + " us");
        }

        // ---------------- ADMIN WEB DASHBOARD & REMOTE CONTROL TESTS ----------------
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        String base = "http://127.0.0.1:" + adminPort;

        HttpResponse<String> htmlRes = http.send(HttpRequest.newBuilder(URI.create(base + "/")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        check(htmlRes.statusCode() == 200 && htmlRes.body().contains("NinjaKolab Relay Admin")
                && !htmlRes.body().contains("username"), "admin index HTML served (password-only, no username)");

        HttpResponse<String> unauthRes = http.send(HttpRequest.newBuilder(URI.create(base + "/api/overview")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        check(unauthRes.statusCode() == 401, "overview requires authentication (401)");

        HttpResponse<String> badLogin = http.send(HttpRequest.newBuilder(URI.create(base + "/api/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"password\":\"wrongpass\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        check(badLogin.statusCode() == 401, "wrong admin password rejected");

        HttpResponse<String> goodLogin = http.send(HttpRequest.newBuilder(URI.create(base + "/api/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"password\":\"test-admin-pass\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        check(goodLogin.statusCode() == 200, "correct test admin password accepted");
        Map<String, Object> loginObj = MiniJson.parseObject(goodLogin.body());
        String token = MiniJson.str(loginObj, "token", "");
        check(!token.isEmpty(), "session token returned");

        HttpResponse<String> ovRes = http.send(HttpRequest.newBuilder(URI.create(base + "/api/overview"))
                .header("Authorization", "Bearer " + token).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        check(ovRes.statusCode() == 200, "authenticated overview returns 200");
        Map<String, Object> ov = MiniJson.parseObject(ovRes.body());
        List<Object> rooms = MiniJson.list(ov, "rooms");
        check(rooms != null && rooms.size() == 1, "overview lists 1 active room");
        @SuppressWarnings("unchecked")
        Map<String, Object> room0 = (Map<String, Object>) rooms.get(0);
        check(code.equals(room0.get("code"))
                && Boolean.TRUE.equals(room0.get("hostPremium"))
                && "NeoForge".equals(room0.get("loader"))
                && Boolean.TRUE.equals(room0.get("hasPassword"))
                && TEST_PASS.equals(room0.get("roomPassword")),
                "admin overview shows code, hostPremium=true, loader=NeoForge, hasPassword=true, and roomPassword");

        // Admin settings update (including room password update)
        HttpResponse<String> setRes = http.send(HttpRequest.newBuilder(URI.create(base + "/api/rooms/" + code + "/settings"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"gameMode\":\"creative\",\"allowCheats\":true,\"maxPlayers\":16,\"pvpEnabled\":false,\"passwordEnabled\":true,\"roomPassword\":\"newpass\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        check(setRes.statusCode() == 200 && setRes.body().contains("\"ok\":true"), "admin settings command succeeded");

        // Admin kick player
        HttpResponse<String> kickRes = http.send(HttpRequest.newBuilder(URI.create(base + "/api/rooms/" + code + "/kick"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"target\":\"CrackedFriend\",\"reason\":\"test kick\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        check(kickRes.statusCode() == 200 && kickRes.body().contains("\"ok\":true"), "admin kick command succeeded");

        // Admin player game mode & command
        HttpResponse<String> gmRes = http.send(HttpRequest.newBuilder(URI.create(base + "/api/rooms/" + code + "/player-gamemode"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"target\":\"Tester\",\"gameMode\":\"spectator\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        check(gmRes.statusCode() == 200, "admin player-gamemode command succeeded");

        HttpResponse<String> cmdRes = http.send(HttpRequest.newBuilder(URI.create(base + "/api/rooms/" + code + "/command"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"command\":\"time set day\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        check(cmdRes.statusCode() == 200, "admin server command succeeded");

        check(host.receivedActions.contains("settings")
                && host.receivedActions.contains("kick")
                && host.receivedActions.contains("player_gamemode")
                && host.receivedActions.contains("command"),
                "host received all admin actions: " + host.receivedActions);

        // Admin close room immediately disconnects active joiner tunnel
        try (Socket activeJoiner = joiner(port, code, TEST_PASS)) {
            activeJoiner.getOutputStream().write("ping!".getBytes());
            check(read(activeJoiner, 5).equals("PING!"), "active joiner connected before admin close");
            activeJoiner.setSoTimeout(3000);
            HttpResponse<String> closeRes = http.send(HttpRequest.newBuilder(URI.create(base + "/api/rooms/" + code + "/close"))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"reason\":\"admin test close\"}"))
                    .build(), HttpResponse.BodyHandlers.ofString());
            check(closeRes.statusCode() == 200 && closeRes.body().contains("\"ok\":true"), "admin close room succeeded");
            int eof;
            try {
                eof = activeJoiner.getInputStream().read();
            } catch (IOException e) {
                eof = -1;
            }
            check(eof == -1, "admin close immediately disconnects active joiner tunnel");
        }

        // Code is gone after admin close
        try (Socket s = connect(port)) {
            Protocol.writeFrames(s.getOutputStream(), "QUERY " + code);
            check(Protocol.readFrame(new DataInputStream(s.getInputStream())).equals("ERR NOT_FOUND"), "old code removed after admin close");
        }

        // Protocol v2 (< 6.7.3) MUST be strictly rejected with ERR PROTOCOL 3!
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.getOutputStream().write(new byte[]{0x4E, 0x4B, 0x4C, 0x42, 0, 0, 0, 2});
            String err = Protocol.readFrame(new DataInputStream(s.getInputStream()));
            check("ERR PROTOCOL 3".equals(err), "old mod (< 6.7.3 / protocol 2) strictly blocked: " + err);
        }

        // Verify NgrokManager strictly filters by adminPort and shares single running ngrok agent
        String pythonOnlyTunnels = """
                {"tunnels":[{"public_url":"https://python-app.ngrok-free.app","config":{"addr":"http://localhost:5000"}}]}
                """;
        check(NgrokManager.extractMatchingHttpsUrl(pythonOnlyTunnels, 25780).isEmpty(),
                "ngrok ignores tunnels belonging to other ports/apps");

        String mixedTunnels = """
                {"tunnels":[
                  {"public_url":"https://python-app.ngrok-free.app","config":{"addr":"http://localhost:5000"}},
                  {"public_url":"https://ninjakolab-admin.ngrok-free.app","config":{"addr":"http://127.0.0.1:25780"}}
                ]}
                """;
        check("https://ninjakolab-admin.ngrok-free.app".equals(NgrokManager.extractMatchingHttpsUrl(mixedTunnels, 25780)),
                "ngrok selects ONLY the tunnel forwarding to adminPort 25780");

        Map<String, Map<String, Object>> mockTunnels = new ConcurrentHashMap<>();
        mockTunnels.put("python-app", Map.of(
                "name", "python-app",
                "public_url", "https://python-app.ngrok-free.app",
                "config", Map.of("addr", "http://localhost:5000")
        ));
        HttpServer mockNgrok = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        mockNgrok.createContext("/api/tunnels", ex -> {
            try {
                String method = ex.getRequestMethod();
                String path = ex.getRequestURI().getPath();
                if ("GET".equals(method)) {
                    byte[] body = MiniJson.stringify(Map.of("tunnels", mockTunnels.values().stream().toList()))
                            .getBytes(StandardCharsets.UTF_8);
                    ex.getResponseHeaders().set("Content-Type", "application/json");
                    ex.sendResponseHeaders(200, body.length);
                    ex.getResponseBody().write(body);
                } else if ("POST".equals(method)) {
                    String raw = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    Map<String, Object> req = MiniJson.parseObject(raw);
                    String name = MiniJson.str(req, "name", "unnamed");
                    String addr = MiniJson.str(req, "addr", "");
                    Map<String, Object> created = new LinkedHashMap<>();
                    created.put("name", name);
                    created.put("public_url", "https://ninjakolab-endpoint.ngrok-free.app");
                    created.put("config", Map.of("addr", addr));
                    mockTunnels.put(name, created);
                    byte[] body = MiniJson.stringify(created).getBytes(StandardCharsets.UTF_8);
                    ex.getResponseHeaders().set("Content-Type", "application/json");
                    ex.sendResponseHeaders(201, body.length);
                    ex.getResponseBody().write(body);
                } else if ("DELETE".equals(method) && path.startsWith("/api/tunnels/")) {
                    String name = path.substring("/api/tunnels/".length());
                    mockTunnels.remove(name);
                    ex.sendResponseHeaders(204, -1);
                } else {
                    ex.sendResponseHeaders(404, -1);
                }
            } finally {
                ex.close();
            }
        });
        mockNgrok.start();
        try {
            NgrokManager ng = new NgrokManager(25780, mockNgrok.getAddress().getPort(), "", "", dir, false);
            ng.start();
            long deadline = System.currentTimeMillis() + 3000;
            while (!ng.isActive() && System.currentTimeMillis() < deadline) {
                Thread.sleep(30);
            }
            check(ng.isAttachedToExternalAgent(), "shared-agent mode attached to running ngrok agent");
            check("https://ninjakolab-endpoint.ngrok-free.app".equals(ng.getPublicUrl()),
                    "created dedicated NinjaKolab endpoint on shared agent (ignored Python app)");
            check(mockTunnels.containsKey("python-app") && mockTunnels.containsKey("ninjakolab-admin"),
                    "both Python and NinjaKolab endpoints coexist on 1 agent");
            ng.stop();
            check(mockTunnels.containsKey("python-app") && !mockTunnels.containsKey("ninjakolab-admin"),
                    "shutdown deletes ONLY NinjaKolab endpoint and leaves Python app running");
        } finally {
            mockNgrok.stop(0);
        }

        relay.stop();
        System.out.println(failures == 0 ? "\nALL TESTS PASSED" : "\n" + failures + " TEST(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    static Socket connect(int port) throws IOException {
        Socket s = new Socket("127.0.0.1", port);
        s.setTcpNoDelay(true);
        s.setSoTimeout(5000);
        Protocol.writeHeader(s.getOutputStream());
        return s;
    }

    static Socket joiner(int port, String code, String password) throws IOException {
        Socket s = connect(port);
        Protocol.writeFrames(s.getOutputStream(), "JOIN " + code, password);
        String r = Protocol.readFrame(new DataInputStream(s.getInputStream()));
        check(r.equals("OK"), "join accepted (" + r + ")");
        return s;
    }

    static String read(Socket s, int len) throws IOException {
        byte[] b = new byte[len];
        new DataInputStream(s.getInputStream()).readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    static void check(boolean ok, String what) {
        System.out.println((ok ? "[PASS] " : "[FAIL] ") + what);
        if (!ok) failures++;
    }

    static final class FakeHost {
        final CompletableFuture<String> code = new CompletableFuture<>();
        final List<String> receivedActions = new CopyOnWriteArrayList<>();
        final Socket control;

        FakeHost(int relayPort, int gamePort, String roomPassword) throws IOException {
            this.control = connect(relayPort);
            control.setSoTimeout(0);
            String hostInfo = ("""
                    {"host":"Tester","motd":"Tester's Party","mc":"1.21.1","loader":"NeoForge","authMode":"BOTH",
                    "onlinePlayers":2,"maxPlayers":8,"hostPremium":true,"hostUuid":"11111111-1111-4111-8111-111111111111",
                    "gameMode":"survival","allowCheats":false,"pvpEnabled":true,"hasPassword":true,"roomPassword":"%s",
                    "players":[
                      {"name":"Tester","uuid":"11111111-1111-4111-8111-111111111111","premium":true,"owner":true,"gameMode":"survival","pingMs":18},
                      {"name":"CrackedFriend","uuid":"22222222-2222-3222-8222-222222222222","premium":false,"owner":false,"gameMode":"survival","pingMs":42}
                    ],
                    "mods":[{"id":"ninjakolab","name":"NinjaKolab","version":"6.7.3","clientOnly":false}]}
                    """).formatted(roomPassword).replace("\n", "");
            Protocol.writeFrames(control.getOutputStream(), "HOST", hostInfo);
            Thread.ofVirtual().start(() -> {
                try {
                    DataInputStream in = new DataInputStream(control.getInputStream());
                    String ok = Protocol.readFrame(in);
                    code.complete(ok.startsWith("OK ") ? ok.substring(3) : null);
                    while (true) {
                        String f = Protocol.readFrame(in);
                        if (f.startsWith("OPEN ")) {
                            String id = f.substring(5);
                            Thread.ofVirtual().start(() -> tunnel(relayPort, gamePort, id));
                        } else if (f.startsWith("PING")) {
                            synchronized (control) {
                                Protocol.writeFrames(control.getOutputStream(), "PONG" + f.substring(4));
                            }
                        } else if (f.startsWith("ADMIN ")) {
                            Map<String, Object> cmd = MiniJson.parseObject(f.substring(6));
                            String cmdId = MiniJson.str(cmd, "id", "");
                            String action = MiniJson.str(cmd, "action", "");
                            receivedActions.add(action);
                            String ackJson = MiniJson.stringify(Map.of("id", cmdId, "ok", true, "message", "Handled " + action));
                            synchronized (control) {
                                Protocol.writeFrames(control.getOutputStream(), "ADMIN_ACK " + ackJson);
                            }
                        }
                    }
                } catch (IOException e) {
                    code.complete(null);
                }
            });
        }

        void tunnel(int relayPort, int gamePort, String id) {
            try {
                Socket r = connect(relayPort);
                r.setSoTimeout(0);
                Protocol.writeFrames(r.getOutputStream(), "DATA " + id);
                Socket g = new Socket("127.0.0.1", gamePort);
                g.setTcpNoDelay(true);
                Thread.ofVirtual().start(() -> copy(r, g));
                copy(g, r);
            } catch (IOException ignored) {
            }
        }

        static void copy(Socket a, Socket b) {
            try {
                a.getInputStream().transferTo(b.getOutputStream());
            } catch (IOException ignored) {
            } finally {
                RelayServer.closeQuietly(a);
                RelayServer.closeQuietly(b);
            }
        }
    }
}
