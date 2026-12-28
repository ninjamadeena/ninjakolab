package com.ninjakong.ninjakolab.relay;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end test of the v6.7.5 (Protocol v4) 4-digit relay:
 * room password verification (AUTH + JOIN), password secrecy on QUERY, native UDP Simple Voice Chat
 * multi-peer relaying, Admin Web Dashboard behind Caddy HTTPS, and strict rejection of protocol v2/v3 (< 6.7.5).
 */
public final class SelfTest {
    private static final String TEST_PASS = "secret99";
    private static int failures = 0;

    record JoinedClient(Socket tcp, int peerId, long udpToken) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            tcp.close();
        }
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("nk-relay-test");
        RelayServer relay = new RelayServer(0, "127.0.0.1", dir, 0, "127.0.0.1", "test-admin-pass", "https://relay.example.com/");
        relay.start();
        relay.startAdminHttp(0);
        Thread.ofPlatform().daemon().start(relay::acceptLoop);
        int port = relay.getLocalPort();
        int adminPort = relay.getAdminPort();

        // Fake game server (TCP): echoes everything back upper-cased.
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

        // Fake local Simple Voice Chat UDP server: replies "SVC[<senderPort>]:<payload>"
        InetAddress loopback = InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1});
        DatagramSocket fakeSvcServer = new DatagramSocket(0, loopback);
        int fakeSvcPort = fakeSvcServer.getLocalPort();
        Thread.ofPlatform().daemon().start(() -> {
            byte[] buf = new byte[4096];
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            while (!fakeSvcServer.isClosed()) {
                try {
                    p.setLength(buf.length);
                    fakeSvcServer.receive(p);
                    String body = new String(buf, 0, p.getLength(), StandardCharsets.UTF_8);
                    byte[] reply = ("SVC[" + p.getPort() + "]:" + body).getBytes(StandardCharsets.UTF_8);
                    fakeSvcServer.send(new DatagramPacket(reply, reply.length, p.getSocketAddress()));
                } catch (IOException e) {
                    return;
                }
            }
        });

        FakeHost host = new FakeHost(port, game.getLocalPort(), fakeSvcPort, TEST_PASS);
        String code = host.code.get(5, TimeUnit.SECONDS);
        check(code != null && code.matches("[0-9]{4}"), "host received 4-digit numeric code " + code);
        check(host.hostUdpToken != 0L, "host received non-zero 64-bit UDP voice token");
        check(host.udpAcked.get(5, TimeUnit.SECONDS), "host UDP HOST_HELLO acknowledged by relay");

        // QUERY must return hasPassword=true, voicePort, and MUST NOT leak roomPassword!
        try (Socket s = connect(port)) {
            DataInputStream in = new DataInputStream(s.getInputStream());
            Protocol.writeFrames(s.getOutputStream(), "QUERY " + code);
            check(Protocol.readFrame(in).equals("OK"), "query ok");
            String pubJson = Protocol.readFrame(in);
            check(pubJson.contains("\"host\":\"Tester\"")
                            && pubJson.contains("\"hasPassword\":true")
                            && pubJson.contains("\"voicePort\":" + fakeSvcPort),
                    "query returns host info + hasPassword=true + voicePort=" + fakeSvcPort);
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

        // Two joiners at the same time: TCP game tunnel + Native UDP Simple Voice Chat!
        try (JoinedClient a = joiner(port, code, TEST_PASS); JoinedClient b = joiner(port, code, TEST_PASS)) {
            long t0 = System.nanoTime();
            a.tcp().getOutputStream().write("hello".getBytes());
            b.tcp().getOutputStream().write("world".getBytes());
            check(read(a.tcp(), 5).equals("HELLO"), "joiner A TCP piped round trip");
            check(read(b.tcp(), 5).equals("WORLD"), "joiner B TCP piped round trip");
            System.out.println("    TCP round trip: " + (System.nanoTime() - t0) / 1000 + " us");

            check(a.peerId() != 0 && b.peerId() != 0 && a.peerId() != b.peerId(),
                    "joiners received distinct UDP peerIds (" + a.peerId() + ", " + b.peerId() + ")");
            check(a.udpToken() != 0L && b.udpToken() != 0L && a.udpToken() != b.udpToken(),
                    "joiners received distinct 64-bit UDP tokens");

            String voiceReplyA = udpVoiceRoundTrip(port, a.peerId(), a.udpToken(), "voice-A");
            String voiceReplyB = udpVoiceRoundTrip(port, b.peerId(), b.udpToken(), "voice-B");
            check(voiceReplyA != null && voiceReplyA.endsWith(":voice-A"),
                    "joiner A native UDP voice round trip (" + voiceReplyA + ")");
            check(voiceReplyB != null && voiceReplyB.endsWith(":voice-B"),
                    "joiner B native UDP voice round trip (" + voiceReplyB + ")");
            String portTagA = voiceReplyA != null ? voiceReplyA.substring(0, voiceReplyA.indexOf(':')) : "";
            String portTagB = voiceReplyB != null ? voiceReplyB.substring(0, voiceReplyB.indexOf(':')) : "";
            check(!portTagA.isEmpty() && !portTagA.equals(portTagB),
                    "Simple Voice Chat server saw distinct source ports per joiner (" + portTagA + " vs " + portTagB + ")");

            // Spoofed UDP token MUST be silently dropped
            String spoofReply = udpVoiceRoundTripExpectDrop(port, a.peerId(), 0x123456789ABCDEF0L, "spoof");
            check(spoofReply == null, "spoofed UDP token strictly dropped");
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
        @SuppressWarnings("unchecked")
        Map<String, Object> srvObj = (Map<String, Object>) ov.get("server");
        check("https://relay.example.com/".equals(srvObj.get("publicUrl")),
                "overview reports Caddy publicUrl https://relay.example.com/");
        check(!srvObj.containsKey("ngrokUrl"), "overview contains zero ngrok fields");
        check(MiniJson.intVal(srvObj, "voicePacketsRelayed", 0) >= 4,
                "overview counts relayed voice UDP packets (" + srvObj.get("voicePacketsRelayed") + ")");
        List<Object> rooms = MiniJson.list(ov, "rooms");
        check(rooms != null && rooms.size() == 1, "overview lists 1 active room");
        @SuppressWarnings("unchecked")
        Map<String, Object> room0 = (Map<String, Object>) rooms.get(0);
        check(code.equals(room0.get("code"))
                && Boolean.TRUE.equals(room0.get("hostPremium"))
                && "NeoForge".equals(room0.get("loader"))
                && Boolean.TRUE.equals(room0.get("hasPassword"))
                && TEST_PASS.equals(room0.get("roomPassword"))
                && Boolean.TRUE.equals(room0.get("voiceUdpReady"))
                && MiniJson.intVal(room0, "voicePort", 0) == fakeSvcPort,
                "admin overview shows code, hostPremium, loader, password, and active Voice UDP status");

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

        // Admin close room immediately disconnects active joiner TCP AND drops UDP voice!
        int closedPeerId;
        long closedPeerToken;
        try (JoinedClient activeJoiner = joiner(port, code, TEST_PASS)) {
            closedPeerId = activeJoiner.peerId();
            closedPeerToken = activeJoiner.udpToken();
            activeJoiner.tcp().getOutputStream().write("ping!".getBytes());
            check(read(activeJoiner.tcp(), 5).equals("PING!"), "active joiner connected before admin close");
            activeJoiner.tcp().setSoTimeout(3000);
            HttpResponse<String> closeRes = http.send(HttpRequest.newBuilder(URI.create(base + "/api/rooms/" + code + "/close"))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"reason\":\"admin test close\"}"))
                    .build(), HttpResponse.BodyHandlers.ofString());
            check(closeRes.statusCode() == 200 && closeRes.body().contains("\"ok\":true"), "admin close room succeeded");
            int eof;
            try {
                eof = activeJoiner.tcp().getInputStream().read();
            } catch (IOException e) {
                eof = -1;
            }
            check(eof == -1, "admin close immediately disconnects active joiner tunnel");
        }
        check(udpVoiceRoundTripExpectDrop(port, closedPeerId, closedPeerToken, "after-close") == null,
                "UDP voice packets dropped immediately after room close");

        // Code is gone after admin close
        try (Socket s = connect(port)) {
            Protocol.writeFrames(s.getOutputStream(), "QUERY " + code);
            check(Protocol.readFrame(new DataInputStream(s.getInputStream())).equals("ERR NOT_FOUND"), "old code removed after admin close");
        }

        // Old protocols v2 (<= 6.7.2) AND v3 (6.7.3 / 6.7.4) MUST be strictly rejected with ERR PROTOCOL 4!
        for (int oldProto : new int[]{2, 3}) {
            try (Socket s = new Socket("127.0.0.1", port)) {
                s.getOutputStream().write(new byte[]{0x4E, 0x4B, 0x4C, 0x42, 0, 0, 0, (byte) oldProto});
                String err = Protocol.readFrame(new DataInputStream(s.getInputStream()));
                check("ERR PROTOCOL 4".equals(err), "old protocol v" + oldProto + " (< 6.7.5) strictly blocked: " + err);
            }
        }

        // Verify X-Forwarded-Proto: https from Caddy produces a Secure cookie
        HttpResponse<String> caddyLogin = http.send(HttpRequest.newBuilder(URI.create(base + "/api/login"))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-For", "203.0.113.10")
                .POST(HttpRequest.BodyPublishers.ofString("{\"password\":\"test-admin-pass\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        String setCookie = caddyLogin.headers().firstValue("Set-Cookie").orElse("");
        check(caddyLogin.statusCode() == 200 && setCookie.contains("Secure") && setCookie.contains("HttpOnly"),
                "Caddy X-Forwarded-Proto: https sets Secure HttpOnly session cookie");

        fakeSvcServer.close();
        relay.stop();
        System.out.println(failures == 0 ? "\nALL TESTS PASSED" : "\n" + failures + " TEST(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    static String udpVoiceRoundTrip(int relayPort, int peerId, long udpToken, String payload) throws IOException {
        InetSocketAddress relayAddr = new InetSocketAddress("127.0.0.1", relayPort);
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.setSoTimeout(3000);
            byte[] hello = new byte[VoiceUdpProtocol.HEADER_LEN];
            VoiceUdpProtocol.writeHeader(hello, VoiceUdpProtocol.TYPE_JOINER_HELLO, udpToken, peerId);
            ds.send(new DatagramPacket(hello, hello.length, relayAddr));

            byte[] rx = new byte[VoiceUdpProtocol.MAX_PACKET_LEN];
            DatagramPacket ack = new DatagramPacket(rx, rx.length);
            ds.receive(ack);
            check(VoiceUdpProtocol.hasValidMagic(rx, ack.getLength())
                    && VoiceUdpProtocol.readType(rx) == VoiceUdpProtocol.TYPE_JOINER_ACK
                    && VoiceUdpProtocol.readToken(rx) == udpToken
                    && VoiceUdpProtocol.readPeerId(rx) == peerId,
                    "joiner UDP JOINER_HELLO acknowledged for peer " + peerId);

            byte[] pBytes = payload.getBytes(StandardCharsets.UTF_8);
            byte[] tx = new byte[VoiceUdpProtocol.HEADER_LEN + pBytes.length];
            VoiceUdpProtocol.writeHeader(tx, VoiceUdpProtocol.TYPE_VOICE_C2S, udpToken, peerId);
            System.arraycopy(pBytes, 0, tx, VoiceUdpProtocol.HEADER_LEN, pBytes.length);
            ds.send(new DatagramPacket(tx, tx.length, relayAddr));

            DatagramPacket resp = new DatagramPacket(rx, rx.length);
            ds.receive(resp);
            if (!VoiceUdpProtocol.hasValidMagic(rx, resp.getLength())) return null;
            if (VoiceUdpProtocol.readType(rx) != VoiceUdpProtocol.TYPE_VOICE_S2C) return null;
            if (VoiceUdpProtocol.readToken(rx) != udpToken || VoiceUdpProtocol.readPeerId(rx) != peerId) return null;
            return new String(rx, VoiceUdpProtocol.HEADER_LEN, resp.getLength() - VoiceUdpProtocol.HEADER_LEN, StandardCharsets.UTF_8);
        }
    }

    static String udpVoiceRoundTripExpectDrop(int relayPort, int peerId, long udpToken, String payload) throws IOException {
        InetSocketAddress relayAddr = new InetSocketAddress("127.0.0.1", relayPort);
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.setSoTimeout(250);
            byte[] pBytes = payload.getBytes(StandardCharsets.UTF_8);
            byte[] tx = new byte[VoiceUdpProtocol.HEADER_LEN + pBytes.length];
            VoiceUdpProtocol.writeHeader(tx, VoiceUdpProtocol.TYPE_VOICE_C2S, udpToken, peerId);
            System.arraycopy(pBytes, 0, tx, VoiceUdpProtocol.HEADER_LEN, pBytes.length);
            ds.send(new DatagramPacket(tx, tx.length, relayAddr));

            byte[] rx = new byte[VoiceUdpProtocol.MAX_PACKET_LEN];
            DatagramPacket resp = new DatagramPacket(rx, rx.length);
            try {
                ds.receive(resp);
                return new String(rx, 0, resp.getLength(), StandardCharsets.UTF_8);
            } catch (IOException timeout) {
                return null;
            }
        }
    }

    static Socket connect(int port) throws IOException {
        Socket s = new Socket("127.0.0.1", port);
        s.setTcpNoDelay(true);
        s.setSoTimeout(5000);
        Protocol.writeHeader(s.getOutputStream());
        return s;
    }

    static JoinedClient joiner(int port, String code, String password) throws IOException {
        Socket s = connect(port);
        Protocol.writeFrames(s.getOutputStream(), "JOIN " + code, password);
        String r = Protocol.readFrame(new DataInputStream(s.getInputStream()));
        check(r.startsWith("OK "), "join accepted (" + r + ")");
        String[] parts = r.substring(3).trim().split(" ");
        int peerId = Integer.parseUnsignedInt(parts[0], 16);
        long udpToken = Long.parseUnsignedLong(parts[1], 16);
        return new JoinedClient(s, peerId, udpToken);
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
        final CompletableFuture<Boolean> udpAcked = new CompletableFuture<>();
        final List<String> receivedActions = new CopyOnWriteArrayList<>();
        final Socket control;
        volatile long hostUdpToken;

        FakeHost(int relayPort, int gamePort, int fakeSvcPort, String roomPassword) throws IOException {
            this.control = connect(relayPort);
            control.setSoTimeout(0);
            String hostInfo = ("""
                    {"host":"Tester","motd":"Tester's Party","mc":"1.21.1","loader":"NeoForge","authMode":"BOTH",
                    "onlinePlayers":2,"maxPlayers":8,"hostPremium":true,"hostUuid":"11111111-1111-4111-8111-111111111111",
                    "gameMode":"survival","allowCheats":false,"pvpEnabled":true,"hasPassword":true,"roomPassword":"%s",
                    "voicePort":%d,
                    "players":[
                      {"name":"Tester","uuid":"11111111-1111-4111-8111-111111111111","premium":true,"owner":true,"gameMode":"survival","pingMs":18},
                      {"name":"CrackedFriend","uuid":"22222222-2222-3222-8222-222222222222","premium":false,"owner":false,"gameMode":"survival","pingMs":42}
                    ],
                    "mods":[{"id":"ninjakolab","name":"NinjaKolab","version":"6.7.5","clientOnly":false}]}
                    """).formatted(roomPassword, fakeSvcPort).replace("\n", "");
            Protocol.writeFrames(control.getOutputStream(), "HOST", hostInfo);
            Thread.ofVirtual().start(() -> {
                try {
                    DataInputStream in = new DataInputStream(control.getInputStream());
                    String ok = Protocol.readFrame(in);
                    if (ok.startsWith("OK ")) {
                        String[] parts = ok.substring(3).trim().split(" ");
                        hostUdpToken = parts.length >= 2 ? Long.parseUnsignedLong(parts[1], 16) : 0L;
                        startUdpForwarder(relayPort, fakeSvcPort, hostUdpToken);
                        code.complete(parts[0]);
                    } else {
                        code.complete(null);
                    }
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

        void startUdpForwarder(int relayPort, int fakeSvcPort, long token) throws IOException {
            InetSocketAddress relayAddr = new InetSocketAddress("127.0.0.1", relayPort);
            InetAddress loopback = InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1});
            DatagramSocket relayUdp = new DatagramSocket();
            Map<Integer, DatagramSocket> peerSockets = new ConcurrentHashMap<>();

            byte[] hello = new byte[VoiceUdpProtocol.HEADER_LEN];
            VoiceUdpProtocol.writeHeader(hello, VoiceUdpProtocol.TYPE_HOST_HELLO, token, 0);
            relayUdp.send(new DatagramPacket(hello, hello.length, relayAddr));

            Thread.ofVirtual().start(() -> {
                byte[] buf = new byte[VoiceUdpProtocol.MAX_PACKET_LEN];
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                while (!relayUdp.isClosed()) {
                    try {
                        pkt.setLength(buf.length);
                        relayUdp.receive(pkt);
                        int len = pkt.getLength();
                        if (!VoiceUdpProtocol.hasValidMagic(buf, len) || VoiceUdpProtocol.readToken(buf) != token) continue;
                        byte type = VoiceUdpProtocol.readType(buf);
                        int peerId = VoiceUdpProtocol.readPeerId(buf);
                        if (type == VoiceUdpProtocol.TYPE_HOST_ACK) {
                            udpAcked.complete(true);
                        } else if (type == VoiceUdpProtocol.TYPE_PEER_CLOSED) {
                            DatagramSocket removed = peerSockets.remove(peerId);
                            if (removed != null) removed.close();
                        } else if (type == VoiceUdpProtocol.TYPE_VOICE_C2S && len > VoiceUdpProtocol.HEADER_LEN) {
                            DatagramSocket ps = peerSockets.computeIfAbsent(peerId, id -> {
                                try {
                                    DatagramSocket ls = new DatagramSocket(0, loopback);
                                    Thread.ofVirtual().start(() -> {
                                        byte[] outBuf = new byte[VoiceUdpProtocol.MAX_PACKET_LEN];
                                        VoiceUdpProtocol.writeHeader(outBuf, VoiceUdpProtocol.TYPE_VOICE_S2C, token, id);
                                        DatagramPacket lp = new DatagramPacket(outBuf, VoiceUdpProtocol.HEADER_LEN, VoiceUdpProtocol.MAX_PAYLOAD);
                                        while (!ls.isClosed()) {
                                            try {
                                                lp.setData(outBuf, VoiceUdpProtocol.HEADER_LEN, VoiceUdpProtocol.MAX_PAYLOAD);
                                                ls.receive(lp);
                                                synchronized (relayUdp) {
                                                    relayUdp.send(new DatagramPacket(outBuf, VoiceUdpProtocol.HEADER_LEN + lp.getLength(), relayAddr));
                                                }
                                            } catch (IOException ex) {
                                                return;
                                            }
                                        }
                                    });
                                    return ls;
                                } catch (IOException ex) {
                                    throw new RuntimeException(ex);
                                }
                            });
                            ps.send(new DatagramPacket(buf, VoiceUdpProtocol.HEADER_LEN, len - VoiceUdpProtocol.HEADER_LEN, loopback, fakeSvcPort));
                        }
                    } catch (IOException e) {
                        return;
                    }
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
