package com.ninjakong.ninjakolab.core;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Joiner-side local UDP proxy for Simple Voice Chat.
 * <p>
 * Binds {@code 127.0.0.1:<hostVoicePort>} so the local Simple Voice Chat client's UDP datagrams
 * are transparently wrapped and forwarded over native UDP to {@link RelayEndpoint}
 * and back without exposing the Relay address or requiring any Simple Voice Chat configuration.
 */
final class JoinerVoiceUdpProxy implements Closeable {
    private static final long KEEPALIVE_INTERVAL_MS = 8_000;

    private final DatagramSocket localSocket;
    private final DatagramSocket relaySocket;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Object relaySendLock = new Object();

    private volatile int peerId;
    private volatile long joinerUdpToken;
    private volatile InetSocketAddress relayAddr;
    private volatile SocketAddress localSvcClientAddr;
    private volatile boolean relayAcked;

    private JoinerVoiceUdpProxy(int hostVoicePort) throws IOException {
        InetAddress ipv4Loopback = InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1});
        this.localSocket = new DatagramSocket(hostVoicePort, ipv4Loopback);
        this.localSocket.setReceiveBufferSize(256 * 1024);
        this.localSocket.setSendBufferSize(256 * 1024);

        this.relaySocket = new DatagramSocket();
        this.relaySocket.setReceiveBufferSize(256 * 1024);
        this.relaySocket.setSendBufferSize(256 * 1024);
        this.relayAddr = RelayEndpoint.socketAddress();

        RelayProtocol.spawnDaemon("NinjaKolab-JoinVoiceLocalRx", this::localToRelayLoop);
        RelayProtocol.spawnDaemon("NinjaKolab-JoinVoiceRelayRx", this::relayToLocalLoop);
        RelayProtocol.spawnDaemon("NinjaKolab-JoinVoiceKeepalive", this::keepaliveLoop);
    }

    /**
     * Attempts to bind {@code 127.0.0.1:<hostVoicePort>} for Simple Voice Chat UDP forwarding.
     * Returns {@code null} cleanly if voice chat is absent or if the port is already bound
     * (for instance, when testing Host + Joiner on the same PC).
     */
    static JoinerVoiceUdpProxy tryStart(int hostVoicePort) {
        if (hostVoicePort <= 0 || hostVoicePort > 65535) return null;
        if (!VoiceChatBridge.isVoiceChatInstalled()) return null;
        try {
            return new JoinerVoiceUdpProxy(hostVoicePort);
        } catch (IOException ignored) {
            return null;
        }
    }

    void activate(int peerId, long joinerUdpToken) {
        if (closed.get() || peerId == 0 || joinerUdpToken == 0L) return;
        this.peerId = peerId;
        this.joinerUdpToken = joinerUdpToken;
        this.relayAcked = false;
        RelayProtocol.spawnDaemon("NinjaKolab-JoinVoiceHello", this::sendHelloOnce);
    }

    private void sendHelloOnce() {
        int pid = this.peerId;
        long tok = this.joinerUdpToken;
        if (pid == 0 || tok == 0L || closed.get()) return;
        try {
            InetSocketAddress target = RelayEndpoint.socketAddress();
            if (!target.isUnresolved()) {
                relayAddr = target;
                byte[] hello = new byte[VoiceUdpProtocol.HEADER_LEN];
                VoiceUdpProtocol.writeHeader(hello, VoiceUdpProtocol.TYPE_JOINER_HELLO, tok, pid);
                sendToRelay(hello, hello.length);
            }
        } catch (Exception ignored) {
        }
    }

    private void keepaliveLoop() {
        while (!closed.get()) {
            sendHelloOnce();
            try {
                Thread.sleep(KEEPALIVE_INTERVAL_MS);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private void localToRelayLoop() {
        byte[] outBuf = new byte[VoiceUdpProtocol.MAX_PACKET_LEN];
        DatagramPacket pkt = new DatagramPacket(outBuf, VoiceUdpProtocol.HEADER_LEN, VoiceUdpProtocol.MAX_PAYLOAD);
        while (!closed.get()) {
            try {
                pkt.setData(outBuf, VoiceUdpProtocol.HEADER_LEN, VoiceUdpProtocol.MAX_PAYLOAD);
                localSocket.receive(pkt);
                int payloadLen = pkt.getLength();
                if (payloadLen <= 0 || payloadLen > VoiceUdpProtocol.MAX_PAYLOAD) continue;

                localSvcClientAddr = pkt.getSocketAddress();
                int pid = this.peerId;
                long tok = this.joinerUdpToken;
                if (pid == 0 || tok == 0L) continue;

                VoiceUdpProtocol.writeHeader(outBuf, VoiceUdpProtocol.TYPE_VOICE_C2S, tok, pid);
                sendToRelay(outBuf, VoiceUdpProtocol.HEADER_LEN + payloadLen);
            } catch (IOException e) {
                if (closed.get()) break;
            }
        }
    }

    private void relayToLocalLoop() {
        byte[] buf = new byte[VoiceUdpProtocol.MAX_PACKET_LEN];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        while (!closed.get()) {
            try {
                pkt.setLength(buf.length);
                relaySocket.receive(pkt);
                int len = pkt.getLength();
                if (!VoiceUdpProtocol.hasValidMagic(buf, len)) continue;

                long tok = this.joinerUdpToken;
                int pid = this.peerId;
                if (tok == 0L || pid == 0) continue;
                if (VoiceUdpProtocol.readToken(buf) != tok || VoiceUdpProtocol.readPeerId(buf) != pid) continue;

                byte type = VoiceUdpProtocol.readType(buf);
                if (type == VoiceUdpProtocol.TYPE_JOINER_ACK) {
                    relayAcked = true;
                } else if (type == VoiceUdpProtocol.TYPE_VOICE_S2C) {
                    int payloadLen = len - VoiceUdpProtocol.HEADER_LEN;
                    SocketAddress clientAddr = this.localSvcClientAddr;
                    if (payloadLen <= 0 || clientAddr == null) continue;
                    localSocket.send(new DatagramPacket(buf, VoiceUdpProtocol.HEADER_LEN, payloadLen, clientAddr));
                }
            } catch (IOException e) {
                if (closed.get()) break;
            }
        }
    }

    private void sendToRelay(byte[] data, int len) throws IOException {
        InetSocketAddress target = relayAddr;
        if (target == null || target.isUnresolved() || closed.get()) return;
        DatagramPacket out = new DatagramPacket(data, len, target);
        synchronized (relaySendLock) {
            if (!closed.get()) {
                relaySocket.send(out);
            }
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        int pid = this.peerId;
        long tok = this.joinerUdpToken;
        if (pid != 0 && tok != 0L) {
            try {
                InetSocketAddress target = relayAddr;
                if (target != null && !target.isUnresolved()) {
                    byte[] bye = new byte[VoiceUdpProtocol.HEADER_LEN];
                    VoiceUdpProtocol.writeHeader(bye, VoiceUdpProtocol.TYPE_JOINER_BYE, tok, pid);
                    relaySocket.send(new DatagramPacket(bye, bye.length, target));
                }
            } catch (IOException ignored) {
            }
        }
        localSocket.close();
        relaySocket.close();
    }
}
