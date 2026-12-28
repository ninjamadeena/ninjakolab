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
import java.net.SocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * NinjaKolab relay ("ตัวกลาง") with integrated Admin Web Dashboard (reverse-proxied over HTTPS via Caddy).
 * <p>
 * Hosts keep a control connection open and always receive a brand-new 4-digit Party Code (0000-9999).
 * Admins can inspect every room & player (including Premium/Cracked status), change game mode / cheats /
 * PvP / auth mode / max players / MOTD, run commands, kick players, or close rooms live.
 */
public final class RelayServer {
    public static final String DEFAULT_PUBLIC_URL = "";

    static final int HOST_PING_INTERVAL_SEC = 15;
    static final int HOST_READ_TIMEOUT_MS = 50_000;
    static final int HANDSHAKE_TIMEOUT_MS = 10_000;
    static final int HOST_OPEN_TIMEOUT_MS = 10_000;
    static final int ADMIN_ACK_TIMEOUT_MS = 6_000;
    static final int MAX_TUNNELS_PER_HOST = 128;
    static final int MAX_HOSTS_PER_IP = 6;
    static final int MAX_CONNECTIONS_PER_IP = 200;
    static final int MAX_BAD_CODES_PER_MINUTE = 20;
    static final int MAX_EVENT_LOGS = 250;

    private final int port;
    private final String bind;
    private final Path dataDir;
    private final int adminPort;
    private final String adminBind;
    private final String adminPass;
    private final String publicUrl;

    private final long startedAt = System.currentTimeMillis();
    private final SecureRandom random = new SecureRandom();
    private final Map<String, HostSession> hosts = new ConcurrentHashMap<>();
    private final Map<Long, HostSession> udpHostsByToken = new ConcurrentHashMap<>();
    private final Map<Long, UdpPeer> udpPeersByToken = new ConcurrentHashMap<>();
    private final Map<Long, PendingJoin> pending = new ConcurrentHashMap<>();
    private final Map<InetAddress, AtomicInteger> connectionsPerIp = new ConcurrentHashMap<>();
    private final Map<InetAddress, long[]> badCodeWindow = new ConcurrentHashMap<>();
    private final Deque<LogEntry> eventLogs = new ConcurrentLinkedDeque<>();
    private final AtomicLong bytesRelayed = new AtomicLong();
    private final AtomicLong voicePacketsRelayed = new AtomicLong();
    private final AtomicLong totalJoins = new AtomicLong();
    private final AtomicInteger activeTunnels = new AtomicInteger();
    private final AtomicLong tunnelSeq = new AtomicLong(1);
    private final AtomicInteger peerIdSeq = new AtomicInteger(1);
    private final AtomicLong adminCmdSeq = new AtomicLong(1);
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "relay-scheduler");
        t.setDaemon(true);
        return t;
    });

    private volatile ServerSocket serverSocket;
    private volatile DatagramSocket udpSocket;
    private volatile AdminHttpServer adminHttpServer;
    private volatile boolean running;

    record PendingJoin(HostSession host, CompletableFuture<Socket> future) {
    }

    record AdminResult(boolean ok, String message) {
    }

    record LogEntry(long ts, String time, String type, String code, String message) {
    }

    public RelayServer(int port, String bind, Path dataDir) throws IOException {
        this(port, bind, dataDir, 0, "127.0.0.1", "", DEFAULT_PUBLIC_URL);
    }

    public RelayServer(
            int port,
            String bind,
            Path dataDir,
            int adminPort,
            String adminBind,
            String adminPass
    ) throws IOException {
        this(port, bind, dataDir, adminPort, adminBind, adminPass, DEFAULT_PUBLIC_URL);
    }

    public RelayServer(
            int port,
            String bind,
            Path dataDir,
            int adminPort,
            String adminBind,
            String adminPass,
            String publicUrl
    ) throws IOException {
        this.port = port;
        this.bind = bind;
        this.dataDir = dataDir;
        this.adminPort = adminPort;
        this.adminBind = adminBind != null && !adminBind.isBlank() ? adminBind : "127.0.0.1";
        this.adminPass = adminPass != null ? adminPass.trim() : "";
        this.publicUrl = normalizePublicUrl(publicUrl);
        if (dataDir != null) {
            Files.createDirectories(dataDir);
        }
    }

    private static String normalizePublicUrl(String url) {
        if (url == null) return DEFAULT_PUBLIC_URL;
        String trimmed = url.trim();
        if (trimmed.isEmpty() || "none".equalsIgnoreCase(trimmed) || "off".equalsIgnoreCase(trimmed)) {
            return "";
        }
        return trimmed;
    }

    public static void main(String[] args) throws Exception {
        int port = envInt("RELAY_PORT", 25700);
        String bind = envStr("RELAY_BIND", "0.0.0.0");
        Path data = Path.of(envStr("RELAY_DATA", "data"));
        int adminPort = envInt("ADMIN_PORT", 25780);
        String adminBind = envStr("ADMIN_BIND", "127.0.0.1");
        String adminPass = envStr("ADMIN_PASS", "");
        String publicUrl = envStr("PUBLIC_URL", DEFAULT_PUBLIC_URL);

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--bind" -> bind = args[++i];
                case "--data" -> data = Path.of(args[++i]);
                case "--admin-port" -> adminPort = Integer.parseInt(args[++i]);
                case "--admin-bind" -> adminBind = args[++i];
                case "--admin-pass" -> adminPass = args[++i];
                case "--public-url" -> publicUrl = args[++i].trim();
                case "--help", "-h" -> {
                    System.out.println("""
                            Usage: java -jar ninjakolab-relay.jar [options]
                              --port <25700>           Minecraft Party Relay TCP+UDP port (env: RELAY_PORT)
                              --bind <0.0.0.0>         Relay bind address (env: RELAY_BIND)
                              --data <./data>          Data directory (env: RELAY_DATA)
                              --admin-port <25780>     Admin Web HTTP port, 0 to disable (env: ADMIN_PORT)
                              --admin-bind <127.0.0.1> Admin Web bind address (env: ADMIN_BIND)
                              --admin-pass <password>  Password-only Admin login (required to enable Admin UI; env: ADMIN_PASS)
                              --public-url <url>       Optional public HTTPS URL behind Caddy (env: PUBLIC_URL)
                            """);
                    return;
                }
                default -> {
                    System.err.println("Unknown argument: " + args[i]);
                    return;
                }
            }
        }

        Files.createDirectories(data);

        RelayServer server = new RelayServer(port, bind, data, adminPort, adminBind, adminPass, publicUrl);
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop, "relay-shutdown"));
        server.start();
        server.acceptLoop();
    }

    private static String envStr(String key, String def) {
        String v = System.getenv(key);
        return (v != null && !v.isBlank()) ? v.trim() : def;
    }

    private static int envInt(String key, int def) {
        String v = System.getenv(key);
        if (v == null || v.isBlank()) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** Binds TCP + UDP listening sockets, starts the Admin HTTP server (if enabled), and starts background jobs. */
    public void start() throws IOException {
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(bind, port), 512);
        int actualPort = ss.getLocalPort();

        DatagramSocket ds = new DatagramSocket(null);
        ds.setReuseAddress(true);
        ds.bind(new InetSocketAddress(bind, actualPort));
        ds.setReceiveBufferSize(512 * 1024);
        ds.setSendBufferSize(512 * 1024);

        serverSocket = ss;
        udpSocket = ds;
        running = true;
        Thread.ofPlatform().name("relay-udp").daemon(true).start(this::udpLoop);

        String startMsg = "NinjaKolab relay v" + versionString() + " listening on " + bind + ":" + actualPort
                + " TCP+UDP (protocol " + Protocol.VERSION + ", 4-digit codes, Simple Voice Chat UDP)";
        log(startMsg);
        recordEvent("SYSTEM", "", startMsg);

        if (adminPort > 0) {
            if (adminPass.isBlank()) {
                log("ADMIN Web UI disabled: set --admin-pass <password> or ADMIN_PASS environment variable to enable it.");
            } else {
                startAdminHttp(adminPort);
            }
        }

        scheduler.scheduleAtFixedRate(this::pingHosts, HOST_PING_INTERVAL_SEC, HOST_PING_INTERVAL_SEC, TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(this::printStats, 10, 10, TimeUnit.MINUTES);
        scheduler.scheduleAtFixedRate(
                () -> badCodeWindow.entrySet().removeIf(e -> System.currentTimeMillis() - e.getValue()[0] > 120_000),
                1, 1, TimeUnit.HOURS
        );
    }

    /** Starts the Admin HTTP server on the given port (0 = ephemeral port for tests). */
    void startAdminHttp(int listenPort) throws IOException {
        AdminHttpServer http = new AdminHttpServer(this, adminBind, listenPort, adminPass);
        http.start();
        this.adminHttpServer = http;
        int actualPort = http.getLocalPort();
        recordEvent("SYSTEM", "", "Admin Web UI ready on http://" + adminBind + ":" + actualPort);
        if (listenPort > 0 && !publicUrl.isEmpty()) {
            log("========================================================");
            log("ADMIN HTTPS (Caddy): " + publicUrl + " -> http://" + adminBind + ":" + actualPort);
            log("========================================================");
            recordEvent("SYSTEM", "", "Admin HTTPS via Caddy: " + publicUrl);
        }
    }

    public int getLocalPort() {
        return serverSocket.getLocalPort();
    }

    public int getAdminPort() {
        return adminHttpServer != null ? adminHttpServer.getLocalPort() : -1;
    }

    public void acceptLoop() {
        while (running) {
            try {
                Socket s = serverSocket.accept();
                Thread.ofVirtual().name("relay-conn").start(() -> handle(s));
            } catch (IOException e) {
                if (running) log("Accept failed: " + e.getMessage());
            }
        }
    }

    public void stop() {
        if (!running) return;
        running = false;
        log("Shutting down...");
        if (adminHttpServer != null) {
            adminHttpServer.stop();
            adminHttpServer = null;
        }
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        if (udpSocket != null) {
            udpSocket.close();
            udpSocket = null;
        }
        udpHostsByToken.clear();
        udpPeersByToken.clear();
        hosts.values().forEach(HostSession::closeAll);
        scheduler.shutdownNow();
    }

    // ------------------------------------------------------------------ connection dispatch

    private void handle(Socket s) {
        InetAddress ip = s.getInetAddress();
        AtomicInteger count = connectionsPerIp.computeIfAbsent(ip, k -> new AtomicInteger());
        boolean keepOpen = false;
        if (count.incrementAndGet() > MAX_CONNECTIONS_PER_IP) {
            count.decrementAndGet();
            closeQuietly(s);
            return;
        }
        try {
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            s.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            DataInputStream in = new DataInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            if (in.readInt() != Protocol.MAGIC) return;
            int version = in.readInt();
            if (version != Protocol.VERSION) {
                Protocol.writeFrames(out, "ERR PROTOCOL " + Protocol.VERSION);
                return;
            }
            String[] cmd = Protocol.readFrame(in).trim().split(" ");
            switch (cmd[0]) {
                case "HOST" -> handleHost(s, in, out);
                case "QUERY" -> handleQuery(s, out, cmd);
                case "AUTH" -> handleAuth(s, in, out, cmd);
                case "JOIN" -> handleJoin(s, in, out, cmd);
                case "DATA" -> keepOpen = handleData(s, cmd);
                case "PING" -> Protocol.writeFrames(out, "PONG");
                default -> Protocol.writeFrames(out, "ERR UNKNOWN_COMMAND");
            }
        } catch (IOException ignored) {
        } catch (Exception e) {
            log("Unexpected error from " + ip.getHostAddress() + ": " + e);
        } finally {
            if (!keepOpen) closeQuietly(s);
            if (count.decrementAndGet() <= 0) connectionsPerIp.remove(ip, count);
        }
    }

    // ------------------------------------------------------------------ HOST

    private void handleHost(Socket s, DataInputStream in, OutputStream out) throws IOException {
        String info = Protocol.readFrame(in);
        InetAddress ip = s.getInetAddress();

        long hostsFromIp = hosts.values().stream().filter(h -> h.ip.equals(ip)).count();
        if (hostsFromIp >= MAX_HOSTS_PER_IP) {
            Protocol.writeFrames(out, "ERR TOO_MANY_HOSTS");
            return;
        }

        HostSession session;
        long hostUdpToken = nextRandomToken();
        synchronized (this) {
            String code = allocateFreshCode();
            session = new HostSession(code, hostUdpToken, s, out, ip, info);
            hosts.put(code, session);
            udpHostsByToken.put(hostUdpToken, session);
        }
        session.send("OK " + session.code + " " + Long.toHexString(hostUdpToken));
        String desc = HostInfoPeek.describe(info);
        log("HOST  " + session.code + " opened by " + ip.getHostAddress() + " (" + desc
                + (session.voicePort > 0 ? ", voiceUdp=ON" : "") + ")");
        recordEvent("HOST", session.code, "Room opened by " + ip.getHostAddress() + " (" + desc
                + (session.voicePort > 0 ? ", voiceUdp=ON" : "") + ")");

        // Measure initial relay <-> host ping right after opening
        try {
            session.send("PING " + System.currentTimeMillis());
        } catch (IOException ignored) {
        }

        s.setSoTimeout(HOST_READ_TIMEOUT_MS);
        try {
            while (running && !session.closed) {
                String frame = Protocol.readFrame(in);
                session.lastSeen = System.currentTimeMillis();
                if (frame.startsWith("PING")) {
                    session.send("PONG" + frame.substring(4));
                } else if (frame.startsWith("PONG ")) {
                    try {
                        long sentMs = Long.parseLong(frame.substring(5).trim());
                        long rtt = System.currentTimeMillis() - sentMs;
                        if (rtt >= 0 && rtt < 60_000) {
                            session.hostPingMs = (int) Math.max(1L, rtt);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                } else if (frame.equals("INFO")) {
                    session.updateInfo(Protocol.readFrame(in));
                } else if (frame.startsWith("ADMIN_ACK ")) {
                    handleAdminAck(session, frame.substring(10));
                } else if (frame.equals("BYE")) {
                    break;
                }
            }
        } finally {
            hosts.remove(session.code, session);
            unregisterUdpForHost(session);
            cancelPendingForHost(session);
            int killed = session.closeAll();
            log("HOST  " + session.code + " closed (terminated " + killed + " tunnel sockets)");
            recordEvent("HOST", session.code, "Room closed (" + killed + " sockets terminated)");
        }
    }

    private long nextRandomToken() {
        long t;
        do {
            t = random.nextLong();
        } while (t == 0L || udpHostsByToken.containsKey(t) || udpPeersByToken.containsKey(t));
        return t;
    }

    private int nextPeerId() {
        int id;
        do {
            id = peerIdSeq.getAndIncrement();
        } while (id == 0);
        return id;
    }

    private void unregisterUdpForHost(HostSession session) {
        udpHostsByToken.remove(session.hostUdpToken, session);
        for (UdpPeer p : session.udpPeersById.values()) {
            udpPeersByToken.remove(p.joinerUdpToken, p);
        }
        session.udpPeersById.clear();
        session.udpAddress = null;
    }

    private void handleAdminAck(HostSession session, String json) {
        Map<String, Object> parsed = MiniJson.parseObject(json);
        if (parsed == null) return;
        String id = MiniJson.str(parsed, "id", "");
        boolean ok = MiniJson.bool(parsed, "ok", false);
        String msg = MiniJson.str(parsed, "message", ok ? "OK" : "Failed");
        CompletableFuture<AdminResult> f = session.pendingAdmin.remove(id);
        if (f != null) {
            f.complete(new AdminResult(ok, msg));
        }
    }

    /** Always generates a brand-new random 4-digit numeric code (0000-9999). Must hold {@code this}. */
    private String allocateFreshCode() {
        for (int attempt = 0; attempt < 20_000; attempt++) {
            int num = random.nextInt(10_000);
            String code = String.format("%04d", num);
            if (!hosts.containsKey(code)) {
                return code;
            }
        }
        throw new IllegalStateException("All 4-digit party codes are currently in use");
    }

    private void cancelPendingForHost(HostSession host) {
        pending.entrySet().removeIf(entry -> {
            if (entry.getValue().host() == host) {
                entry.getValue().future().completeExceptionally(new IOException("Host closed"));
                return true;
            }
            return false;
        });
    }

    // ------------------------------------------------------------------ QUERY / JOIN / DATA

    private HostSession lookup(Socket s, OutputStream out, String[] cmd) throws IOException {
        InetAddress ip = s.getInetAddress();
        if (isRateLimited(ip)) {
            Protocol.writeFrames(out, "ERR RATE_LIMIT");
            return null;
        }
        String code = cmd.length > 1 ? Protocol.normalizeCode(cmd[1]) : null;
        HostSession host = code == null ? null : hosts.get(code);
        if (host == null || host.closed) {
            registerBadCode(ip);
            Protocol.writeFrames(out, "ERR NOT_FOUND");
            return null;
        }
        return host;
    }

    private void handleQuery(Socket s, OutputStream out, String[] cmd) throws IOException {
        HostSession host = lookup(s, out, cmd);
        if (host == null) return;
        Protocol.writeFrames(out, "OK", host.publicInfo);
    }

    private void handleAuth(Socket s, DataInputStream in, OutputStream out, String[] cmd) throws IOException {
        String providedPass = Protocol.readFrame(in);
        HostSession host = lookup(s, out, cmd);
        if (host == null) return;
        if (!verifyRoomPassword(host, providedPass)) {
            registerBadCode(s.getInetAddress());
            Protocol.writeFrames(out, "ERR WRONG_PASSWORD");
            return;
        }
        Protocol.writeFrames(out, "OK", host.publicInfo);
    }

    private static boolean verifyRoomPassword(HostSession host, String provided) {
        String expected = host.roomPassword;
        if (expected == null || expected.isEmpty()) return true;
        String clean = provided != null ? provided.trim() : "";
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                clean.getBytes(StandardCharsets.UTF_8)
        );
    }

    private void handleJoin(Socket client, DataInputStream in, OutputStream out, String[] cmd) throws IOException {
        String providedPass = Protocol.readFrame(in);
        HostSession host = lookup(client, out, cmd);
        if (host == null) return;
        if (!verifyRoomPassword(host, providedPass)) {
            registerBadCode(client.getInetAddress());
            Protocol.writeFrames(out, "ERR WRONG_PASSWORD");
            return;
        }
        if (host.tunnels.get() >= MAX_TUNNELS_PER_HOST) {
            Protocol.writeFrames(out, "ERR FULL");
            return;
        }
        long id = random.nextLong() & Long.MAX_VALUE;
        PendingJoin pj = new PendingJoin(host, new CompletableFuture<>());
        pending.put(id, pj);
        Socket hostData;
        try {
            try {
                host.send("OPEN " + Long.toHexString(id));
            } catch (IOException e) {
                Protocol.writeFrames(out, "ERR HOST_OFFLINE");
                return;
            }
            try {
                hostData = pj.future().get(HOST_OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (!pj.future().completeExceptionally(e)) {
                    hostData = pj.future().join();
                } else {
                    Protocol.writeFrames(out, "ERR HOST_TIMEOUT");
                    return;
                }
            } catch (Exception e) {
                Protocol.writeFrames(out, "ERR HOST_OFFLINE");
                return;
            }
        } finally {
            pending.remove(id);
        }

        if (host.closed) {
            closeQuietly(hostData);
            Protocol.writeFrames(out, "ERR HOST_OFFLINE");
            return;
        }

        String clientIp = client.getInetAddress().getHostAddress();
        int peerId = nextPeerId();
        long joinerUdpToken = nextRandomToken();
        UdpPeer udpPeer = new UdpPeer(host, peerId, joinerUdpToken);
        host.udpPeersById.put(peerId, udpPeer);
        udpPeersByToken.put(joinerUdpToken, udpPeer);

        try {
            Protocol.writeFrames(out, "OK " + Integer.toHexString(peerId) + " " + Long.toHexString(joinerUdpToken));
            client.setSoTimeout(0);
            hostData.setSoTimeout(0);
        } catch (IOException e) {
            host.udpPeersById.remove(peerId, udpPeer);
            udpPeersByToken.remove(joinerUdpToken, udpPeer);
            closeQuietly(hostData);
            throw e;
        }

        long connId = tunnelSeq.getAndIncrement();
        TunnelInfo tunnelInfo = new TunnelInfo(connId, clientIp, System.currentTimeMillis());
        totalJoins.incrementAndGet();
        host.totalJoins.incrementAndGet();
        activeTunnels.incrementAndGet();
        host.tunnels.incrementAndGet();
        host.addTunnel(client);
        host.addTunnel(hostData);
        host.activeConnections.put(connId, tunnelInfo);
        if (host.closed) {
            host.closeAll();
        }
        log("JOIN  " + host.code + " <- " + clientIp + " (tunnels: " + host.tunnels.get() + ")");
        recordEvent("JOIN", host.code, "Client " + clientIp + " joined (tunnels: " + host.tunnels.get() + ")");

        long start = System.currentTimeMillis();
        final Socket hostSock = hostData;
        AtomicLong up = new AtomicLong();
        Thread upstream = Thread.ofVirtual().name("relay-pipe-up")
                .start(() -> up.set(pipe(client, hostSock, host.bytesUp, tunnelInfo.bytesUp)));
        long down = pipe(hostSock, client, host.bytesDown, tunnelInfo.bytesDown);
        try {
            upstream.join(5_000);
        } catch (InterruptedException ignored) {
        }
        host.udpPeersById.remove(peerId, udpPeer);
        udpPeersByToken.remove(joinerUdpToken, udpPeer);
        notifyHostPeerClosed(host, peerId);
        host.activeConnections.remove(connId);
        host.removeTunnel(client);
        host.removeTunnel(hostData);
        host.tunnels.decrementAndGet();
        activeTunnels.decrementAndGet();
        String leaveMsg = "Client " + clientIp + " left after " + ((System.currentTimeMillis() - start) / 1000)
                + "s (" + human(up.get()) + " up / " + human(down) + " down)";
        log("LEAVE " + host.code + " <- " + clientIp + " after " + ((System.currentTimeMillis() - start) / 1000)
                + "s, " + human(up.get()) + " up / " + human(down) + " down");
        recordEvent("LEAVE", host.code, leaveMsg);
    }

    /** @return true when the socket was handed over and must stay open. */
    private boolean handleData(Socket s, String[] cmd) {
        if (cmd.length < 2) return false;
        long id;
        try {
            id = Long.parseUnsignedLong(cmd[1], 16);
        } catch (NumberFormatException e) {
            return false;
        }
        PendingJoin pj = pending.remove(id);
        if (pj == null || pj.host().closed) return false;
        return pj.future().complete(s);
    }

    // ------------------------------------------------------------------ Native UDP Voice Relay

    private void udpLoop() {
        byte[] buf = new byte[VoiceUdpProtocol.MAX_PACKET_LEN];
        byte[] ctrlBuf = new byte[VoiceUdpProtocol.HEADER_LEN];
        DatagramPacket inPkt = new DatagramPacket(buf, buf.length);
        DatagramPacket outPkt = new DatagramPacket(buf, buf.length);
        DatagramPacket ctrlPkt = new DatagramPacket(ctrlBuf, ctrlBuf.length);

        while (running) {
            DatagramSocket ds = this.udpSocket;
            if (ds == null || ds.isClosed()) break;
            try {
                inPkt.setData(buf, 0, buf.length);
                ds.receive(inPkt);
                int len = inPkt.getLength();
                if (!VoiceUdpProtocol.hasValidMagic(buf, len)) continue;

                byte type = VoiceUdpProtocol.readType(buf);
                long token = VoiceUdpProtocol.readToken(buf);
                int peerId = VoiceUdpProtocol.readPeerId(buf);
                SocketAddress src = inPkt.getSocketAddress();
                long now = System.currentTimeMillis();

                switch (type) {
                    case VoiceUdpProtocol.TYPE_HOST_HELLO -> {
                        HostSession host = udpHostsByToken.get(token);
                        if (host != null && !host.closed) {
                            host.udpAddress = src;
                            host.lastUdpSeen = now;
                            VoiceUdpProtocol.writeHeader(ctrlBuf, VoiceUdpProtocol.TYPE_HOST_ACK, token, 0);
                            ctrlPkt.setData(ctrlBuf, 0, VoiceUdpProtocol.HEADER_LEN);
                            ctrlPkt.setSocketAddress(src);
                            ds.send(ctrlPkt);
                        }
                    }
                    case VoiceUdpProtocol.TYPE_HOST_BYE -> {
                        HostSession host = udpHostsByToken.get(token);
                        if (host != null) {
                            host.udpAddress = null;
                        }
                    }
                    case VoiceUdpProtocol.TYPE_JOINER_HELLO -> {
                        UdpPeer peer = udpPeersByToken.get(token);
                        if (peer != null && peer.peerId == peerId && !peer.host.closed) {
                            peer.udpAddress = src;
                            peer.lastUdpSeen = now;
                            VoiceUdpProtocol.writeHeader(ctrlBuf, VoiceUdpProtocol.TYPE_JOINER_ACK, token, peerId);
                            ctrlPkt.setData(ctrlBuf, 0, VoiceUdpProtocol.HEADER_LEN);
                            ctrlPkt.setSocketAddress(src);
                            ds.send(ctrlPkt);
                        }
                    }
                    case VoiceUdpProtocol.TYPE_JOINER_BYE -> {
                        UdpPeer peer = udpPeersByToken.get(token);
                        if (peer != null && peer.peerId == peerId) {
                            peer.udpAddress = null;
                        }
                    }
                    case VoiceUdpProtocol.TYPE_VOICE_C2S -> {
                        if (len <= VoiceUdpProtocol.HEADER_LEN) continue;
                        UdpPeer peer = udpPeersByToken.get(token);
                        if (peer == null || peer.peerId != peerId || peer.host.closed) continue;
                        peer.udpAddress = src;
                        peer.lastUdpSeen = now;
                        SocketAddress hostAddr = peer.host.udpAddress;
                        if (hostAddr == null) continue;
                        // Rewrite token in-place to host's token (zero extra copy!)
                        VoiceUdpProtocol.writeLong(buf, 5, peer.host.hostUdpToken);
                        outPkt.setData(buf, 0, len);
                        outPkt.setSocketAddress(hostAddr);
                        ds.send(outPkt);
                        int payloadLen = len - VoiceUdpProtocol.HEADER_LEN;
                        voicePacketsRelayed.incrementAndGet();
                        peer.host.voicePackets.incrementAndGet();
                        bytesRelayed.addAndGet(payloadLen);
                        peer.host.bytesUp.addAndGet(payloadLen);
                    }
                    case VoiceUdpProtocol.TYPE_VOICE_S2C -> {
                        if (len <= VoiceUdpProtocol.HEADER_LEN) continue;
                        HostSession host = udpHostsByToken.get(token);
                        if (host == null || host.closed) continue;
                        host.udpAddress = src;
                        host.lastUdpSeen = now;
                        UdpPeer peer = host.udpPeersById.get(peerId);
                        if (peer == null) continue;
                        SocketAddress peerAddr = peer.udpAddress;
                        if (peerAddr == null) continue;
                        // Rewrite token in-place to joiner's token (zero extra copy!)
                        VoiceUdpProtocol.writeLong(buf, 5, peer.joinerUdpToken);
                        outPkt.setData(buf, 0, len);
                        outPkt.setSocketAddress(peerAddr);
                        ds.send(outPkt);
                        int payloadLen = len - VoiceUdpProtocol.HEADER_LEN;
                        voicePacketsRelayed.incrementAndGet();
                        host.voicePackets.incrementAndGet();
                        bytesRelayed.addAndGet(payloadLen);
                        host.bytesDown.addAndGet(payloadLen);
                    }
                    default -> {
                    }
                }
            } catch (IOException e) {
                if (!running) break;
            }
        }
    }

    private void notifyHostPeerClosed(HostSession host, int peerId) {
        DatagramSocket ds = this.udpSocket;
        SocketAddress hostAddr = host.udpAddress;
        if (ds == null || ds.isClosed() || hostAddr == null) return;
        try {
            byte[] buf = new byte[VoiceUdpProtocol.HEADER_LEN];
            VoiceUdpProtocol.writeHeader(buf, VoiceUdpProtocol.TYPE_PEER_CLOSED, host.hostUdpToken, peerId);
            ds.send(new DatagramPacket(buf, buf.length, hostAddr));
        } catch (IOException ignored) {
        }
    }

    // ------------------------------------------------------------------ Admin Operations

    AdminResult adminSendCommand(String code, Map<String, Object> payload, String auditSummary) {
        HostSession host = hosts.get(code);
        if (host == null || host.closed) {
            return new AdminResult(false, "Room " + code + " not found or already closed");
        }
        String cmdId = "adm-" + adminCmdSeq.getAndIncrement();
        Map<String, Object> wire = new LinkedHashMap<>();
        wire.put("id", cmdId);
        wire.putAll(payload);

        CompletableFuture<AdminResult> fut = new CompletableFuture<>();
        host.pendingAdmin.put(cmdId, fut);
        try {
            host.send("ADMIN " + MiniJson.stringify(wire));
        } catch (IOException e) {
            host.pendingAdmin.remove(cmdId);
            return new AdminResult(false, "Host connection dropped: " + e.getMessage());
        }

        try {
            AdminResult res = fut.get(ADMIN_ACK_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            log("ADMIN " + code + " " + auditSummary + " -> " + (res.ok() ? "OK: " : "ERR: ") + res.message());
            recordEvent("ADMIN", code, auditSummary + " -> " + res.message());
            return res;
        } catch (TimeoutException e) {
            host.pendingAdmin.remove(cmdId);
            String msg = "Host did not reply (may be using an older mod build without remote admin support)";
            recordEvent("WARN", code, auditSummary + " timed out");
            return new AdminResult(false, msg);
        } catch (Exception e) {
            host.pendingAdmin.remove(cmdId);
            return new AdminResult(false, "Command interrupted: " + e.getMessage());
        }
    }

    AdminResult adminCloseRoom(String code, String reason) {
        HostSession host = hosts.get(code);
        if (host == null || host.closed) {
            return new AdminResult(false, "Room " + code + " not found or already closed");
        }
        String cmdId = "adm-" + adminCmdSeq.getAndIncrement();
        Map<String, Object> wire = new LinkedHashMap<>();
        wire.put("id", cmdId);
        wire.put("action", "close");
        wire.put("reason", reason != null ? reason : "");

        CompletableFuture<AdminResult> fut = new CompletableFuture<>();
        host.pendingAdmin.put(cmdId, fut);
        try {
            host.send("ADMIN " + MiniJson.stringify(wire));
            // Give the host a brief moment to send the in-game kick message & chat alert
            try {
                fut.get(500, TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
            }
            try {
                Thread.sleep(220);
            } catch (InterruptedException ignored) {
            }
        } catch (IOException ignored) {
        } finally {
            host.pendingAdmin.remove(cmdId);
        }

        hosts.remove(host.code, host);
        unregisterUdpForHost(host);
        cancelPendingForHost(host);
        int killed = host.closeAll();
        String msg = "Room " + code + " closed (" + killed + " sockets terminated)";
        log("ADMIN " + msg);
        recordEvent("ADMIN", code, msg);
        return new AdminResult(true, msg);
    }

    int adminCloseAllRooms(String reason) {
        List<String> codes = new ArrayList<>(hosts.keySet());
        int count = 0;
        for (String c : codes) {
            if (adminCloseRoom(c, reason).ok()) {
                count++;
            }
        }
        return count;
    }

    Map<String, Object> buildAdminOverview() {
        long now = System.currentTimeMillis();
        List<HostSession> snapshot = new ArrayList<>(hosts.values());
        snapshot.sort(Comparator.comparingLong(h -> h.openedAt));

        List<Map<String, Object>> roomList = new ArrayList<>(snapshot.size());
        int totalPlayers = 0;

        for (HostSession h : snapshot) {
            if (h.closed) continue;
            Map<String, Object> parsedInfo = MiniJson.parseObject(h.info);
            Map<String, Object> room = new LinkedHashMap<>();
            room.put("code", h.code);
            room.put("hostIp", h.ip.getHostAddress());
            room.put("openedAt", h.openedAt);
            room.put("uptimeMs", Math.max(0, now - h.openedAt));
            room.put("lastSeenMsAgo", Math.max(0, now - h.lastSeen));
            room.put("hostPingMs", h.hostPingMs);
            room.put("tunnels", h.tunnels.get());
            room.put("totalJoins", h.totalJoins.get());
            room.put("bytesUp", h.bytesUp.get());
            room.put("bytesDown", h.bytesDown.get());

            String hostName = MiniJson.str(parsedInfo, "host", "Unknown");
            String motd = MiniJson.str(parsedInfo, "motd", hostName + "'s Party");
            String mc = MiniJson.str(parsedInfo, "mc", "?");
            String loader = MiniJson.str(parsedInfo, "loader", "Unknown");
            String authMode = MiniJson.str(parsedInfo, "authMode", "BOTH");
            String gameMode = MiniJson.str(parsedInfo, "gameMode", "survival");
            Boolean allowCheats = MiniJson.boolObj(parsedInfo, "allowCheats");
            Boolean pvpEnabled = MiniJson.boolObj(parsedInfo, "pvpEnabled");
            Boolean hostPremium = MiniJson.boolObj(parsedInfo, "hostPremium");
            String hostUuid = MiniJson.str(parsedInfo, "hostUuid", "");
            int onlinePlayers = Math.max(1, MiniJson.intVal(parsedInfo, "onlinePlayers", 1));
            int maxPlayers = Math.max(2, MiniJson.intVal(parsedInfo, "maxPlayers", 8));
            List<Object> players = MiniJson.list(parsedInfo, "players");
            List<Object> mods = MiniJson.list(parsedInfo, "mods");
            boolean adminSupported = parsedInfo != null && (parsedInfo.containsKey("players") || parsedInfo.containsKey("gameMode"));

            if (players != null && !players.isEmpty()) {
                onlinePlayers = players.size();
            }
            totalPlayers += onlinePlayers;

            room.put("host", hostName);
            room.put("hostPremium", hostPremium);
            room.put("hostUuid", hostUuid);
            room.put("motd", motd);
            room.put("mc", mc);
            room.put("loader", loader);
            room.put("authMode", authMode);
            room.put("gameMode", gameMode);
            room.put("allowCheats", allowCheats != null ? allowCheats : false);
            room.put("pvpEnabled", pvpEnabled != null ? pvpEnabled : true);
            room.put("onlinePlayers", onlinePlayers);
            room.put("maxPlayers", maxPlayers);
            room.put("players", players != null ? players : List.of());
            room.put("mods", mods != null ? mods : List.of());
            room.put("adminSupported", adminSupported);
            room.put("hasPassword", !h.roomPassword.isEmpty());
            room.put("roomPassword", h.roomPassword);
            room.put("voicePort", h.voicePort);
            room.put("voiceUdpReady", h.udpAddress != null);
            room.put("voicePackets", h.voicePackets.get());

            List<Map<String, Object>> conns = new ArrayList<>();
            for (TunnelInfo ti : h.activeConnections.values()) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("id", ti.id);
                c.put("ip", ti.ip);
                c.put("connectedAt", ti.connectedAt);
                c.put("uptimeMs", Math.max(0, now - ti.connectedAt));
                c.put("bytesUp", ti.bytesUp.get());
                c.put("bytesDown", ti.bytesDown.get());
                conns.add(c);
            }
            room.put("activeConnections", conns);
            roomList.add(room);
        }

        Runtime rt = Runtime.getRuntime();
        long memUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long memMaxMb = rt.maxMemory() / (1024 * 1024);

        Map<String, Object> serverStats = new LinkedHashMap<>();
        serverStats.put("version", versionString());
        serverStats.put("protocol", Protocol.VERSION);
        serverStats.put("startedAt", startedAt);
        serverStats.put("uptimeMs", Math.max(0, now - startedAt));
        serverStats.put("relayPort", serverSocket != null ? serverSocket.getLocalPort() : port);
        serverStats.put("adminPort", getAdminPort());
        serverStats.put("activeRooms", roomList.size());
        serverStats.put("totalPlayers", totalPlayers);
        serverStats.put("activeTunnels", activeTunnels.get());
        serverStats.put("totalJoins", totalJoins.get());
        serverStats.put("bytesRelayed", bytesRelayed.get());
        serverStats.put("voicePacketsRelayed", voicePacketsRelayed.get());
        serverStats.put("memoryUsedMb", memUsedMb);
        serverStats.put("memoryMaxMb", memMaxMb);
        serverStats.put("publicUrl", publicUrl);

        List<Map<String, Object>> logs = new ArrayList<>();
        int count = 0;
        for (LogEntry entry : eventLogs) {
            if (++count > 120) break;
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("ts", entry.ts());
            l.put("time", entry.time());
            l.put("type", entry.type());
            l.put("code", entry.code());
            l.put("message", entry.message());
            logs.add(l);
        }

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("ok", true);
        root.put("server", serverStats);
        root.put("rooms", roomList);
        root.put("logs", logs);
        return root;
    }

    void recordEvent(String type, String code, String message) {
        String timeStr = LocalDateTime.now().format(TIME);
        eventLogs.addFirst(new LogEntry(System.currentTimeMillis(), timeStr, type, code != null ? code : "", message));
        while (eventLogs.size() > MAX_EVENT_LOGS) {
            eventLogs.pollLast();
        }
    }

    // ------------------------------------------------------------------ helpers

    private long pipe(Socket from, Socket to, AtomicLong roomCounter, AtomicLong tunnelCounter) {
        byte[] buf = new byte[32 * 1024];
        long total = 0;
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                total += n;
                bytesRelayed.addAndGet(n);
                if (roomCounter != null) roomCounter.addAndGet(n);
                if (tunnelCounter != null) tunnelCounter.addAndGet(n);
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(from);
            closeQuietly(to);
        }
        return total;
    }

    private void pingHosts() {
        long now = System.currentTimeMillis();
        for (HostSession h : hosts.values()) {
            try {
                h.send("PING " + now);
            } catch (IOException e) {
                h.closeAll();
            }
        }
    }

    private boolean isRateLimited(InetAddress ip) {
        long[] w = badCodeWindow.get(ip);
        if (w == null) return false;
        synchronized (w) {
            if (System.currentTimeMillis() - w[0] > 60_000) return false;
            return w[1] >= MAX_BAD_CODES_PER_MINUTE;
        }
    }

    private void registerBadCode(InetAddress ip) {
        long[] w = badCodeWindow.computeIfAbsent(ip, k -> new long[]{System.currentTimeMillis(), 0});
        synchronized (w) {
            long now = System.currentTimeMillis();
            if (now - w[0] > 60_000) {
                w[0] = now;
                w[1] = 0;
            }
            w[1]++;
            if (w[1] == MAX_BAD_CODES_PER_MINUTE) {
                log("RATE  " + ip.getHostAddress() + " is guessing codes, throttled");
                recordEvent("WARN", "", "Rate-limited code guessing from " + ip.getHostAddress());
            }
        }
    }

    private void printStats() {
        log("STATS hosts=" + hosts.size() + " tunnels=" + activeTunnels.get() + " joins=" + totalJoins.get()
                + " relayed=" + human(bytesRelayed.get()));
    }

    static void closeQuietly(Socket s) {
        try {
            if (s != null) s.close();
        } catch (IOException ignored) {
        }
    }

    static String human(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    static void log(String msg) {
        System.out.println("[" + LocalDateTime.now().format(TIME) + "] " + msg);
    }

    static String versionString() {
        String v = RelayServer.class.getPackage().getImplementationVersion();
        return v == null ? "dev" : v;
    }

    // ------------------------------------------------------------------ host session & tunnel tracking

    static final class TunnelInfo {
        final long id;
        final String ip;
        final long connectedAt;
        final AtomicLong bytesUp = new AtomicLong();
        final AtomicLong bytesDown = new AtomicLong();

        TunnelInfo(long id, String ip, long connectedAt) {
            this.id = id;
            this.ip = ip;
            this.connectedAt = connectedAt;
        }
    }

    static final class UdpPeer {
        final HostSession host;
        final int peerId;
        final long joinerUdpToken;
        volatile SocketAddress udpAddress;
        volatile long lastUdpSeen;

        UdpPeer(HostSession host, int peerId, long joinerUdpToken) {
            this.host = host;
            this.peerId = peerId;
            this.joinerUdpToken = joinerUdpToken;
        }
    }

    static final class HostSession {
        final String code;
        final long hostUdpToken;
        final Socket socket;
        final OutputStream out;
        final InetAddress ip;
        final long openedAt = System.currentTimeMillis();
        final AtomicInteger tunnels = new AtomicInteger();
        final AtomicLong totalJoins = new AtomicLong();
        final AtomicLong bytesUp = new AtomicLong();
        final AtomicLong bytesDown = new AtomicLong();
        final AtomicLong voicePackets = new AtomicLong();
        final Set<Socket> tunnelSockets = ConcurrentHashMap.newKeySet();
        final Map<Long, TunnelInfo> activeConnections = new ConcurrentHashMap<>();
        final Map<Integer, UdpPeer> udpPeersById = new ConcurrentHashMap<>();
        final Map<String, CompletableFuture<AdminResult>> pendingAdmin = new ConcurrentHashMap<>();
        volatile String info;
        volatile String publicInfo;
        volatile String roomPassword = "";
        volatile int voicePort = 0;
        volatile SocketAddress udpAddress;
        volatile long lastUdpSeen;
        volatile int hostPingMs = -1;
        volatile long lastSeen = System.currentTimeMillis();
        volatile boolean closed;

        HostSession(String code, long hostUdpToken, Socket socket, OutputStream out, InetAddress ip, String info) {
            this.code = code;
            this.hostUdpToken = hostUdpToken;
            this.socket = socket;
            this.out = out;
            this.ip = ip;
            updateInfo(info);
        }

        void updateInfo(String rawInfo) {
            this.info = rawInfo;
            Map<String, Object> parsed = MiniJson.parseObject(rawInfo);
            if (parsed == null) {
                this.roomPassword = "";
                this.voicePort = 0;
                this.publicInfo = rawInfo != null ? rawInfo : "{}";
                return;
            }
            String pw = MiniJson.str(parsed, "roomPassword", "").replace("\r", "").replace("\n", "").trim();
            if (pw.length() > 32) pw = pw.substring(0, 32);
            this.roomPassword = pw;
            int vp = MiniJson.intVal(parsed, "voicePort", 0);
            this.voicePort = (vp > 0 && vp <= 65535) ? vp : 0;
            parsed.remove("roomPassword");
            parsed.put("hasPassword", !pw.isEmpty());
            this.publicInfo = MiniJson.stringify(parsed);
        }

        synchronized void send(String frame) throws IOException {
            if (closed) throw new SocketException("closed");
            Protocol.writeFrames(out, frame);
        }

        void addTunnel(Socket s) {
            tunnelSockets.add(s);
        }

        void removeTunnel(Socket s) {
            tunnelSockets.remove(s);
        }

        /** Closes the host control socket AND immediately terminates every active tunnel socket. */
        int closeAll() {
            closed = true;
            for (CompletableFuture<AdminResult> f : pendingAdmin.values()) {
                f.complete(new AdminResult(false, "Room closed"));
            }
            pendingAdmin.clear();
            closeQuietly(socket);
            int count = 0;
            for (Socket ts : tunnelSockets) {
                closeQuietly(ts);
                count++;
            }
            tunnelSockets.clear();
            activeConnections.clear();
            return count;
        }
    }
}
