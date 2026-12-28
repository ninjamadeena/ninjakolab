package com.ninjakong.ninjakolab.core;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;

/**
 * Host-side native UDP relay for Simple Voice Chat.
 * <p>
 * Maintains a NAT keepalive hole with the central Relay on UDP port 25700, and allocates
 * one dedicated local IPv4 {@code 127.0.0.1} ephemeral {@link DatagramSocket} per remote joiner
 * peerId so Simple Voice Chat's integrated server distinguishes each player cleanly by
 * {@code (127.0.0.1, ephemeralPort)}.
 */
final class HostVoiceUdpRelay implements Closeable {
    private static final int MAX_PEERS = 64;
    private static final long KEEPALIVE_INTERVAL_MS = 8_000;
    private static final long PEER_IDLE_TIMEOUT_MS = 90_000;

    private final long hostUdpToken;
    private final IntSupplier localVoicePortSupplier;
    private final DatagramSocket relaySocket;
    private final InetAddress ipv4Loopback;
    private final Map<Integer, LocalPeer> peers = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Object sendLock = new Object();

    private volatile InetSocketAddress relayAddr;
    private volatile boolean relayAcked;

    HostVoiceUdpRelay(long hostUdpToken, IntSupplier localVoicePortSupplier) throws IOException {
        this.hostUdpToken = hostUdpToken;
        this.localVoicePortSupplier = localVoicePortSupplier;
        this.ipv4Loopback = InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1});
        this.relayAddr = RelayEndpoint.socketAddress();
        this.relaySocket = new DatagramSocket();
        this.relaySocket.setReceiveBufferSize(256 * 1024);
        this.relaySocket.setSendBufferSize(256 * 1024);

        RelayProtocol.spawnDaemon("NinjaKolab-HostVoiceRx", this::receiveFromRelayLoop);
        RelayProtocol.spawnDaemon("NinjaKolab-HostVoiceKeepalive", this::keepaliveLoop);
    }

    boolean isRelayAcked() {
        return relayAcked;
    }

    private void keepaliveLoop() {
        byte[] hello = new byte[VoiceUdpProtocol.HEADER_LEN];
        VoiceUdpProtocol.writeHeader(hello, VoiceUdpProtocol.TYPE_HOST_HELLO, hostUdpToken, 0);
        while (!closed.get()) {
            try {
                InetSocketAddress target = RelayEndpoint.socketAddress();
                if (!target.isUnresolved()) {
                    relayAddr = target;
                    sendToRelay(hello, hello.length);
                }
            } catch (Exception ignored) {
            }
            evictIdlePeers();
            try {
                Thread.sleep(KEEPALIVE_INTERVAL_MS);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private void receiveFromRelayLoop() {
        byte[] buf = new byte[VoiceUdpProtocol.MAX_PACKET_LEN];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        while (!closed.get()) {
            try {
                pkt.setLength(buf.length);
                relaySocket.receive(pkt);
                int len = pkt.getLength();
                if (!VoiceUdpProtocol.hasValidMagic(buf, len)) continue;
                if (VoiceUdpProtocol.readToken(buf) != hostUdpToken) continue;

                byte type = VoiceUdpProtocol.readType(buf);
                int peerId = VoiceUdpProtocol.readPeerId(buf);

                if (type == VoiceUdpProtocol.TYPE_HOST_ACK) {
                    relayAcked = true;
                } else if (type == VoiceUdpProtocol.TYPE_PEER_CLOSED) {
                    LocalPeer removed = peers.remove(peerId);
                    if (removed != null) removed.close();
                } else if (type == VoiceUdpProtocol.TYPE_VOICE_C2S && peerId != 0) {
                    int payloadLen = len - VoiceUdpProtocol.HEADER_LEN;
                    if (payloadLen <= 0 || payloadLen > VoiceUdpProtocol.MAX_PAYLOAD) continue;
                    int localPort = localVoicePortSupplier.getAsInt();
                    if (localPort <= 0 || localPort > 65535) continue;

                    LocalPeer peer = getOrCreatePeer(peerId);
                    if (peer == null) continue;
                    peer.lastActivityMs = System.currentTimeMillis();
                    peer.sendToLocalVoiceServer(buf, VoiceUdpProtocol.HEADER_LEN, payloadLen, localPort);
                }
            } catch (IOException e) {
                if (closed.get()) break;
            }
        }
    }

    private LocalPeer getOrCreatePeer(int peerId) {
        LocalPeer existing = peers.get(peerId);
        if (existing != null && !existing.closed.get()) {
            return existing;
        }
        if (peers.size() >= MAX_PEERS) {
            evictIdlePeers();
            if (peers.size() >= MAX_PEERS) return null;
        }
        return peers.computeIfAbsent(peerId, id -> {
            try {
                return new LocalPeer(id);
            } catch (IOException e) {
                return null;
            }
        });
    }

    private void evictIdlePeers() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<Integer, LocalPeer>> it = peers.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, LocalPeer> e = it.next();
            if (now - e.getValue().lastActivityMs > PEER_IDLE_TIMEOUT_MS) {
                e.getValue().close();
                it.remove();
            }
        }
    }

    private void sendToRelay(byte[] data, int len) throws IOException {
        InetSocketAddress target = relayAddr;
        if (target == null || target.isUnresolved() || closed.get()) return;
        DatagramPacket out = new DatagramPacket(data, len, target);
        synchronized (sendLock) {
            if (!closed.get()) {
                relaySocket.send(out);
            }
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            byte[] bye = new byte[VoiceUdpProtocol.HEADER_LEN];
            VoiceUdpProtocol.writeHeader(bye, VoiceUdpProtocol.TYPE_HOST_BYE, hostUdpToken, 0);
            InetSocketAddress target = relayAddr;
            if (target != null && !target.isUnresolved()) {
                relaySocket.send(new DatagramPacket(bye, bye.length, target));
            }
        } catch (IOException ignored) {
        }
        relaySocket.close();
        for (LocalPeer p : peers.values()) {
            p.close();
        }
        peers.clear();
    }

    private final class LocalPeer implements Closeable {
        final int peerId;
        final DatagramSocket localSocket;
        final AtomicBoolean closed = new AtomicBoolean(false);
        volatile long lastActivityMs = System.currentTimeMillis();

        LocalPeer(int peerId) throws IOException {
            this.peerId = peerId;
            this.localSocket = new DatagramSocket(0, ipv4Loopback);
            this.localSocket.setReceiveBufferSize(128 * 1024);
            this.localSocket.setSendBufferSize(128 * 1024);
            RelayProtocol.spawnDaemon("NinjaKolab-HostVoicePeer-" + peerId, this::readFromLocalVoiceServerLoop);
        }

        void sendToLocalVoiceServer(byte[] buf, int off, int len, int voicePort) {
            if (closed.get()) return;
            try {
                DatagramPacket pkt = new DatagramPacket(buf, off, len, ipv4Loopback, voicePort);
                localSocket.send(pkt);
            } catch (IOException ignored) {
            }
        }

        private void readFromLocalVoiceServerLoop() {
            byte[] outBuf = new byte[VoiceUdpProtocol.MAX_PACKET_LEN];
            VoiceUdpProtocol.writeHeader(outBuf, VoiceUdpProtocol.TYPE_VOICE_S2C, hostUdpToken, peerId);
            DatagramPacket pkt = new DatagramPacket(outBuf, VoiceUdpProtocol.HEADER_LEN, VoiceUdpProtocol.MAX_PAYLOAD);
            while (!closed.get() && !HostVoiceUdpRelay.this.closed.get()) {
                try {
                    pkt.setData(outBuf, VoiceUdpProtocol.HEADER_LEN, VoiceUdpProtocol.MAX_PAYLOAD);
                    localSocket.receive(pkt);
                    int payloadLen = pkt.getLength();
                    if (payloadLen <= 0 || payloadLen > VoiceUdpProtocol.MAX_PAYLOAD) continue;
                    lastActivityMs = System.currentTimeMillis();
                    sendToRelay(outBuf, VoiceUdpProtocol.HEADER_LEN + payloadLen);
                } catch (IOException e) {
                    if (closed.get() || HostVoiceUdpRelay.this.closed.get()) break;
                }
            }
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                localSocket.close();
            }
        }
    }
}
