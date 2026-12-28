package com.ninjakong.ninjakolab.core;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Java 17 local IPv4 127.0.0.1 loopback proxy and party room lookup / password auth client.
 * Shared identically across Forge, NeoForge, and Fabric (1.20.1 through 26.3).
 */
public final class LocalJoinProxy implements Closeable {
    private static volatile LocalJoinProxy activeProxy;

    private final String code;
    private final String password;
    private final ServerSocket localServer;
    private final JoinerVoiceUdpProxy voiceProxy;
    private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
    private final long createdAt = System.currentTimeMillis();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public record QueryResponse(boolean ok, String errorCode, ModSnapshot.HostInfo hostInfo, int pingMs) {
    }

    private LocalJoinProxy(String code, String password, int hostVoicePort) throws IOException {
        this.code = code;
        this.password = password != null ? password : "";
        // Bind explicitly to IPv4 127.0.0.1 even when Minecraft launches with -Djava.net.preferIPv6Addresses=system
        InetAddress ipv4Loopback = InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1});
        this.localServer = new ServerSocket(0, 50, ipv4Loopback);
        this.voiceProxy = JoinerVoiceUdpProxy.tryStart(hostVoicePort);
        RelayProtocol.spawnDaemon("NinjaKolab-JoinProxy-" + code, this::acceptLoop);
    }

    /** Public room preview query (does not require password; returns hasPassword flag only). */
    public static QueryResponse query(String rawCode) {
        String code = RelayProtocol.normalizeCode(rawCode);
        if (code == null) {
            return new QueryResponse(false, "INVALID_CODE", null, -1);
        }
        long t0 = System.nanoTime();
        try (Socket s = new Socket()) {
            s.setTcpNoDelay(true);
            s.setSoTimeout(8_000);
            s.connect(RelayEndpoint.socketAddress(), 6_000);
            int pingMs = (int) Math.max(1L, Math.round((System.nanoTime() - t0) / 1_000_000.0));

            OutputStream out = s.getOutputStream();
            DataInputStream in = new DataInputStream(s.getInputStream());
            RelayProtocol.writeHeader(out);
            RelayProtocol.writeFrames(out, "QUERY " + code);

            String status = RelayProtocol.readFrame(in);
            if (!"OK".equals(status)) {
                String err = status.startsWith("ERR ") ? status.substring(4).trim() : status;
                return new QueryResponse(false, err, null, pingMs);
            }
            String json = RelayProtocol.readFrame(in);
            ModSnapshot.HostInfo info = ModSnapshot.fromJson(json);
            return new QueryResponse(true, null, info, pingMs);
        } catch (IOException e) {
            return new QueryResponse(false, "RELAY_UNREACHABLE", null, -1);
        } catch (Exception e) {
            return new QueryResponse(false, "BAD_RESPONSE", null, -1);
        }
    }

    /**
     * Verifies the room password against the Relay BEFORE running mod comparison,
     * returning the latest room snapshot on success or WRONG_PASSWORD on mismatch.
     */
    public static QueryResponse verifyAndQuery(String rawCode, String rawPassword) {
        String code = RelayProtocol.normalizeCode(rawCode);
        if (code == null) {
            return new QueryResponse(false, "INVALID_CODE", null, -1);
        }
        String pass = rawPassword != null ? rawPassword.trim() : "";
        long t0 = System.nanoTime();
        try (Socket s = new Socket()) {
            s.setTcpNoDelay(true);
            s.setSoTimeout(8_000);
            s.connect(RelayEndpoint.socketAddress(), 6_000);
            int pingMs = (int) Math.max(1L, Math.round((System.nanoTime() - t0) / 1_000_000.0));

            OutputStream out = s.getOutputStream();
            DataInputStream in = new DataInputStream(s.getInputStream());
            RelayProtocol.writeHeader(out);
            RelayProtocol.writeFrames(out, "AUTH " + code, pass);

            String status = RelayProtocol.readFrame(in);
            if (!"OK".equals(status)) {
                String err = status.startsWith("ERR ") ? status.substring(4).trim() : status;
                return new QueryResponse(false, err, null, pingMs);
            }
            String json = RelayProtocol.readFrame(in);
            ModSnapshot.HostInfo info = ModSnapshot.fromJson(json);
            return new QueryResponse(true, null, info, pingMs);
        } catch (IOException e) {
            return new QueryResponse(false, "RELAY_UNREACHABLE", null, -1);
        } catch (Exception e) {
            return new QueryResponse(false, "BAD_RESPONSE", null, -1);
        }
    }

    public static synchronized LocalJoinProxy startNew(String code) throws IOException {
        return startNew(code, "", 0);
    }

    public static synchronized LocalJoinProxy startNew(String code, String password) throws IOException {
        return startNew(code, password, 0);
    }

    public static synchronized LocalJoinProxy startNew(String code, String password, int hostVoicePort) throws IOException {
        stopActive();
        LocalJoinProxy proxy = new LocalJoinProxy(code, password, hostVoicePort);
        activeProxy = proxy;
        return proxy;
    }

    public static synchronized void stopActive() {
        if (activeProxy != null) {
            activeProxy.close();
            activeProxy = null;
        }
    }

    public static synchronized void stopIfNotConnecting() {
        if (activeProxy != null && System.currentTimeMillis() - activeProxy.createdAt > 15_000) {
            activeProxy.close();
            activeProxy = null;
        }
    }

    public static boolean isJoiningParty() {
        LocalJoinProxy p = activeProxy;
        return p != null && !p.closed.get();
    }

    public int getLocalPort() {
        return localServer.getLocalPort();
    }

    public String getCode() {
        return code;
    }

    private void acceptLoop() {
        while (!closed.get()) {
            try {
                Socket mcClient = localServer.accept();
                mcClient.setTcpNoDelay(true);
                RelayProtocol.spawnDaemon("NinjaKolab-JoinBridge-" + code, () -> bridgeClient(mcClient));
            } catch (IOException e) {
                break;
            }
        }
    }

    private void bridgeClient(Socket mcClient) {
        Socket relaySocket = new Socket();
        activeSockets.add(mcClient);
        activeSockets.add(relaySocket);
        try {
            relaySocket.setTcpNoDelay(true);
            relaySocket.setKeepAlive(true);
            relaySocket.setSoTimeout(12_000);
            relaySocket.connect(RelayEndpoint.socketAddress(), 8_000);

            OutputStream rOut = relaySocket.getOutputStream();
            DataInputStream rIn = new DataInputStream(relaySocket.getInputStream());
            RelayProtocol.writeHeader(rOut);
            RelayProtocol.writeFrames(rOut, "JOIN " + code, password);

            String resp = RelayProtocol.readFrame(rIn);
            if (!"OK".equals(resp) && !resp.startsWith("OK ")) {
                closeQuietly(mcClient);
                closeQuietly(relaySocket);
                return;
            }
            if (voiceProxy != null && resp.startsWith("OK ")) {
                String[] parts = resp.substring(3).trim().split(" ");
                if (parts.length >= 2) {
                    try {
                        int peerId = Integer.parseUnsignedInt(parts[0].trim(), 16);
                        long joinerUdpToken = Long.parseUnsignedLong(parts[1].trim(), 16);
                        voiceProxy.activate(peerId, joinerUdpToken);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }

            relaySocket.setSoTimeout(0);
            mcClient.setSoTimeout(0);

            RelayProtocol.spawnDaemon("NinjaKolab-JoinUp", () -> pipe(mcClient, relaySocket));
            pipe(relaySocket, mcClient);
        } catch (IOException e) {
            closeQuietly(mcClient);
            closeQuietly(relaySocket);
        } finally {
            activeSockets.remove(mcClient);
            activeSockets.remove(relaySocket);
        }
    }

    private static void pipe(Socket from, Socket to) {
        byte[] buf = new byte[32 * 1024];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(from);
            closeQuietly(to);
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (voiceProxy != null) {
                voiceProxy.close();
            }
            try {
                localServer.close();
            } catch (IOException ignored) {
            }
            for (Socket s : activeSockets) {
                closeQuietly(s);
            }
            activeSockets.clear();
        }
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }
}
