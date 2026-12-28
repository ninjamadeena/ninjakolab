package com.ninjakong.ninjakolab.core;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Pure Java 17 host-side relay control and data-tunnel manager.
 * Shared identically across all 12 Forge / NeoForge / Fabric builds.
 */
public final class HostRelayClient {
    public enum State {
        IDLE,
        CONNECTING,
        ACTIVE,
        ERROR
    }

    public interface Callbacks {
        boolean isServerRunning();

        String buildHostInfoJson();

        void onOpened(String code);

        void onError(String errorKey, String errorArg);

        void onConnectionLost();

        void kickAllRemotePlayers();

        default AdminProtocol.Ack onAdminCommand(AdminProtocol.Command command) {
            return new AdminProtocol.Ack(command != null ? command.id() : "", false, "Not supported");
        }
    }

    private static volatile State state = State.IDLE;
    private static volatile String activeCode = null;
    private static volatile String lastErrorKey = null;
    private static volatile String lastErrorArg = null;
    private static volatile Socket controlSocket = null;
    private static volatile HostVoiceUdpRelay voiceUdpRelay = null;
    private static volatile int localGamePort = -1;
    private static volatile int serverPingMs = -1;
    private static volatile long lastStandalonePingTime = 0;
    private static final AtomicBoolean standalonePingInFlight = new AtomicBoolean(false);
    private static final AtomicInteger activeTunnels = new AtomicInteger(0);
    private static final AtomicBoolean shouldRun = new AtomicBoolean(false);
    private static final Set<Socket> activeTunnelSockets = ConcurrentHashMap.newKeySet();

    static {
        PingStore.setRelayPingTrigger(HostRelayClient::measureServerPingAsync);
    }

    private HostRelayClient() {
    }

    public static void init() {
        PingStore.setRelayPingTrigger(HostRelayClient::measureServerPingAsync);
    }

    public static State getState() {
        return state;
    }

    public static boolean isHosting() {
        return state == State.ACTIVE && activeCode != null;
    }

    public static String getActiveCode() {
        return activeCode;
    }

    public static String getLastErrorKey() {
        return lastErrorKey;
    }

    public static String getLastErrorArg() {
        return lastErrorArg;
    }

    public static int getServerPingMs() {
        return serverPingMs;
    }

    public static int getActiveTunnels() {
        return activeTunnels.get();
    }

    public static void setError(String key, String arg) {
        state = State.ERROR;
        lastErrorKey = key;
        lastErrorArg = arg;
    }

    private static void updateServerPing(int ms) {
        int clamped = Math.max(1, ms);
        serverPingMs = clamped;
        PingStore.setHostRelayPingMs(clamped);
    }

    public static void measureServerPingAsync() {
        Socket s = controlSocket;
        if (s != null && !s.isClosed() && isHosting()) {
            long nowNano = System.nanoTime();
            RelayProtocol.spawnDaemon("NinjaKolab-ControlPing", () -> {
                try {
                    synchronized (s) {
                        RelayProtocol.writeFrames(s.getOutputStream(), "PING " + nowNano);
                    }
                } catch (IOException ignored) {
                }
            });
            return;
        }

        long nowMs = System.currentTimeMillis();
        if (nowMs - lastStandalonePingTime < 3_000) return;
        if (!standalonePingInFlight.compareAndSet(false, true)) return;
        lastStandalonePingTime = nowMs;

        RelayProtocol.spawnDaemon("NinjaKolab-ServerProbe", () -> {
            try (Socket probe = new Socket()) {
                probe.setTcpNoDelay(true);
                probe.setSoTimeout(4_000);
                probe.connect(RelayEndpoint.socketAddress(), 4_000);
                OutputStream out = probe.getOutputStream();
                DataInputStream in = new DataInputStream(probe.getInputStream());
                RelayProtocol.writeHeader(out);
                long t0 = System.nanoTime();
                RelayProtocol.writeFrames(out, "PING");
                String resp = RelayProtocol.readFrame(in);
                if (resp.startsWith("PONG")) {
                    int rtt = (int) Math.max(1L, Math.round((System.nanoTime() - t0) / 1_000_000.0));
                    updateServerPing(rtt);
                }
            } catch (IOException ignored) {
            } finally {
                standalonePingInFlight.set(false);
            }
        });
    }

    public static void startSession(int gamePort, Callbacks callbacks) {
        stopSession(callbacks::kickAllRemotePlayers);
        localGamePort = gamePort;
        state = State.CONNECTING;
        lastErrorKey = null;
        lastErrorArg = null;
        shouldRun.set(true);

        RelayProtocol.spawnDaemon("NinjaKolab-HostControl", () -> runControlLoop(callbacks));
    }

    public static void pushHostInfo(Supplier<String> jsonSupplier) {
        Socket s = controlSocket;
        if (s == null || s.isClosed() || !isHosting()) return;
        RelayProtocol.spawnDaemon("NinjaKolab-InfoUpdate", () -> {
            try {
                String json = jsonSupplier.get();
                if (json == null) return;
                synchronized (s) {
                    RelayProtocol.writeFrames(s.getOutputStream(), "INFO", json);
                }
            } catch (IOException ignored) {
            }
        });
    }

    /**
     * Stops the Party immediately, calls kickRemotePlayers on the game server, waits 150ms for
     * disconnect packets to flush, then force-closes all tunnel sockets and sends BYE to relay.
     *
     * @return true if a party was active or connecting before stopping
     */
    public static boolean stopSession(Runnable kickRemotePlayers) {
        boolean wasActive = isHosting() || state == State.CONNECTING;
        shouldRun.set(false);
        state = State.IDLE;
        activeCode = null;
        lastErrorKey = null;
        lastErrorArg = null;

        final Socket ctrl = controlSocket;
        controlSocket = null;
        final HostVoiceUdpRelay voiceRelay = voiceUdpRelay;
        voiceUdpRelay = null;
        final List<Socket> tunnelsToClose = new ArrayList<>(activeTunnelSockets);
        activeTunnelSockets.clear();
        activeTunnels.set(0);

        if (voiceRelay != null) {
            voiceRelay.close();
        }

        if (kickRemotePlayers != null) {
            kickRemotePlayers.run();
        }

        RelayProtocol.spawnDaemon("NinjaKolab-PartyTeardown", () -> {
            if (!tunnelsToClose.isEmpty()) {
                try {
                    Thread.sleep(150);
                } catch (InterruptedException ignored) {
                }
            }
            for (Socket ts : tunnelsToClose) {
                closeQuietly(ts);
            }
            if (ctrl != null) {
                try {
                    synchronized (ctrl) {
                        RelayProtocol.writeFrames(ctrl.getOutputStream(), "BYE");
                    }
                } catch (IOException ignored) {
                } finally {
                    closeQuietly(ctrl);
                }
            }
        });
        return wasActive;
    }

    private static void runControlLoop(Callbacks callbacks) {
        if (!callbacks.isServerRunning()) {
            shouldRun.set(false);
            state = State.IDLE;
            return;
        }

        long t0 = System.nanoTime();
        Socket s = new Socket();
        boolean opened = false;
        try {
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            s.setSoTimeout(10_000);
            s.connect(RelayEndpoint.socketAddress(), 8_000);
            updateServerPing((int) Math.round((System.nanoTime() - t0) / 1_000_000.0));

            OutputStream out = s.getOutputStream();
            DataInputStream in = new DataInputStream(s.getInputStream());

            String infoJson = callbacks.buildHostInfoJson();
            RelayProtocol.writeHeader(out);
            RelayProtocol.writeFrames(out, "HOST", infoJson);

            String reply = RelayProtocol.readFrame(in);
            if (!reply.startsWith("OK ")) {
                String err = reply.startsWith("ERR ") ? reply.substring(4).trim() : reply;
                applyServerError(err, callbacks);
                closeQuietly(s);
                shouldRun.set(false);
                return;
            }

            String[] okParts = reply.substring(3).trim().split(" ");
            String code = okParts[0].trim();
            long hostUdpToken = 0L;
            if (okParts.length >= 2) {
                try {
                    hostUdpToken = Long.parseUnsignedLong(okParts[1].trim(), 16);
                } catch (NumberFormatException ignored) {
                }
            }
            controlSocket = s;
            activeCode = code;
            state = State.ACTIVE;
            lastErrorKey = null;
            lastErrorArg = null;
            opened = true;

            if (hostUdpToken != 0L && VoiceChatBridge.isVoiceChatInstalled()) {
                try {
                    HostVoiceUdpRelay vr = new HostVoiceUdpRelay(
                            hostUdpToken,
                            () -> VoiceChatBridge.detectLocalVoicePort(localGamePort)
                    );
                    HostVoiceUdpRelay prev = voiceUdpRelay;
                    voiceUdpRelay = vr;
                    if (prev != null) prev.close();
                } catch (IOException ignored) {
                }
            }

            measureServerPingAsync();
            callbacks.onOpened(code);

            s.setSoTimeout(55_000);
            while (shouldRun.get() && !s.isClosed() && callbacks.isServerRunning()) {
                String frame = RelayProtocol.readFrame(in);
                if (frame.startsWith("OPEN ")) {
                    String tunnelId = frame.substring(5).trim();
                    RelayProtocol.spawnDaemon("NinjaKolab-Tunnel-" + tunnelId, () -> openDataTunnel(tunnelId, localGamePort));
                } else if (frame.startsWith("PING")) {
                    String suffix = frame.substring(4);
                    synchronized (s) {
                        RelayProtocol.writeFrames(out, "PONG" + suffix);
                    }
                } else if (frame.startsWith("PONG ")) {
                    try {
                        long sentNano = Long.parseLong(frame.substring(5).trim());
                        long elapsed = System.nanoTime() - sentNano;
                        if (elapsed >= 0 && elapsed < 60_000_000_000L) {
                            updateServerPing((int) Math.round(elapsed / 1_000_000.0));
                        }
                    } catch (NumberFormatException ignored) {
                    }
                } else if (frame.startsWith("ADMIN ")) {
                    String payload = frame.substring(6);
                    RelayProtocol.spawnDaemon("NinjaKolab-AdminCmd", () -> {
                        AdminProtocol.Command cmd = AdminProtocol.parseCommand(payload);
                        if (cmd == null) return;
                        AdminProtocol.Ack ack;
                        try {
                            ack = callbacks.onAdminCommand(cmd);
                            if (ack == null) {
                                ack = new AdminProtocol.Ack(cmd.id(), false, "Command ignored");
                            }
                        } catch (Exception ex) {
                            String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                            ack = new AdminProtocol.Ack(cmd.id(), false, msg);
                        }
                        try {
                            synchronized (s) {
                                RelayProtocol.writeFrames(out, "ADMIN_ACK " + AdminProtocol.toJson(ack));
                            }
                        } catch (IOException ignored) {
                        }
                    });
                }
            }
        } catch (IOException e) {
            if (shouldRun.get()) {
                if (!opened) {
                    setError("ninjakolab.host.err.unreachable", null);
                    callbacks.onError(lastErrorKey, null);
                } else {
                    callbacks.onConnectionLost();
                }
            }
        } finally {
            closeQuietly(s);
            if (controlSocket == s) {
                controlSocket = null;
            }
            if (shouldRun.getAndSet(false) || opened) {
                HostVoiceUdpRelay vr = voiceUdpRelay;
                voiceUdpRelay = null;
                if (vr != null) vr.close();
                callbacks.kickAllRemotePlayers();
                List<Socket> copy = new ArrayList<>(activeTunnelSockets);
                activeTunnelSockets.clear();
                for (Socket ts : copy) {
                    closeQuietly(ts);
                }
                if (state != State.ERROR) {
                    state = State.IDLE;
                }
                activeCode = null;
            }
        }
    }

    private static void applyServerError(String err, Callbacks callbacks) {
        if (err == null) {
            setError("ninjakolab.host.err.unreachable", null);
        } else if (err.startsWith("PROTOCOL")) {
            setError("ninjakolab.host.err.protocol", null);
        } else if ("TOO_MANY_HOSTS".equals(err)) {
            setError("ninjakolab.host.err.too_many_hosts", null);
        } else {
            setError("ninjakolab.host.err.generic", err);
        }
        callbacks.onError(lastErrorKey, lastErrorArg);
    }

    private static void openDataTunnel(String tunnelId, int gamePort) {
        if (!isHosting()) return;
        Socket relayData = new Socket();
        Socket localMc = null;
        try {
            localMc = connectLocalGameServer(gamePort);

            relayData.setTcpNoDelay(true);
            relayData.setKeepAlive(true);
            relayData.connect(RelayEndpoint.socketAddress(), 8_000);
            RelayProtocol.writeHeader(relayData.getOutputStream());
            RelayProtocol.writeFrames(relayData.getOutputStream(), "DATA " + tunnelId);

            activeTunnelSockets.add(relayData);
            activeTunnelSockets.add(localMc);
            if (!isHosting()) {
                closeQuietly(relayData);
                closeQuietly(localMc);
                return;
            }

            activeTunnels.incrementAndGet();
            final Socket finalLocalMc = localMc;
            RelayProtocol.spawnDaemon("NinjaKolab-HostTunnelIn", () -> pipe(relayData, finalLocalMc));
            pipe(finalLocalMc, relayData);
        } catch (IOException e) {
            closeQuietly(relayData);
            closeQuietly(localMc);
        } finally {
            activeTunnelSockets.remove(relayData);
            if (localMc != null) activeTunnelSockets.remove(localMc);
            activeTunnels.updateAndGet(v -> Math.max(0, v - 1));
        }
    }

    private static Socket connectLocalGameServer(int gamePort) throws IOException {
        try {
            Socket s = new Socket();
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            InetAddress ipv4 = InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1});
            s.connect(new InetSocketAddress(ipv4, gamePort), 4_000);
            return s;
        } catch (IOException firstErr) {
            Socket s = new Socket();
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), gamePort), 4_000);
            return s;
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

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }
}
