package com.ninjakong.ninjakolab.core;

/**
 * Compact 17-byte binary header for native UDP voice datagram relaying (Protocol v4 / v6.7.5+).
 * <p>
 * Layout:
 * <pre>
 *   [0..3]   int   MAGIC   = 0x4E4B5634 ("NKV4")
 *   [4]      byte  TYPE    = packet type
 *   [5..12]  long  TOKEN   = 64-bit random auth token (hostUdpToken or joinerUdpToken)
 *   [13..16] int   PEER_ID = 32-bit joiner peer ID (0 for host control packets)
 *   [17..]   bytes PAYLOAD = raw Simple Voice Chat UDP datagram (0..4096 bytes)
 * </pre>
 * KEEP IN SYNC with relay/src/main/java/com/ninjakong/ninjakolab/relay/VoiceUdpProtocol.java.
 */
public final class VoiceUdpProtocol {
    public static final int MAGIC = 0x4E4B5634; // "NKV4"
    public static final int HEADER_LEN = 17;
    public static final int MAX_PAYLOAD = 4096;
    public static final int MAX_PACKET_LEN = HEADER_LEN + MAX_PAYLOAD;

    public static final byte TYPE_HOST_HELLO = 0x01;
    public static final byte TYPE_HOST_ACK = 0x02;
    public static final byte TYPE_HOST_BYE = 0x03;
    public static final byte TYPE_JOINER_HELLO = 0x04;
    public static final byte TYPE_JOINER_ACK = 0x05;
    public static final byte TYPE_JOINER_BYE = 0x06;
    public static final byte TYPE_PEER_CLOSED = 0x07;
    public static final byte TYPE_VOICE_C2S = 0x10;
    public static final byte TYPE_VOICE_S2C = 0x11;

    private VoiceUdpProtocol() {
    }

    public static void writeHeader(byte[] buf, byte type, long token, int peerId) {
        buf[0] = (byte) (MAGIC >>> 24);
        buf[1] = (byte) (MAGIC >>> 16);
        buf[2] = (byte) (MAGIC >>> 8);
        buf[3] = (byte) MAGIC;
        buf[4] = type;
        writeLong(buf, 5, token);
        writeInt(buf, 13, peerId);
    }

    public static boolean hasValidMagic(byte[] buf, int length) {
        if (length < HEADER_LEN) return false;
        return readInt(buf, 0) == MAGIC;
    }

    public static byte readType(byte[] buf) {
        return buf[4];
    }

    public static long readToken(byte[] buf) {
        return readLong(buf, 5);
    }

    public static int readPeerId(byte[] buf) {
        return readInt(buf, 13);
    }

    public static void writeInt(byte[] buf, int off, int value) {
        buf[off] = (byte) (value >>> 24);
        buf[off + 1] = (byte) (value >>> 16);
        buf[off + 2] = (byte) (value >>> 8);
        buf[off + 3] = (byte) value;
    }

    public static int readInt(byte[] buf, int off) {
        return ((buf[off] & 0xFF) << 24)
                | ((buf[off + 1] & 0xFF) << 16)
                | ((buf[off + 2] & 0xFF) << 8)
                | (buf[off + 3] & 0xFF);
    }

    public static void writeLong(byte[] buf, int off, long value) {
        buf[off] = (byte) (value >>> 56);
        buf[off + 1] = (byte) (value >>> 48);
        buf[off + 2] = (byte) (value >>> 40);
        buf[off + 3] = (byte) (value >>> 32);
        buf[off + 4] = (byte) (value >>> 24);
        buf[off + 5] = (byte) (value >>> 16);
        buf[off + 6] = (byte) (value >>> 8);
        buf[off + 7] = (byte) value;
    }

    public static long readLong(byte[] buf, int off) {
        return (((long) buf[off] & 0xFF) << 56)
                | (((long) buf[off + 1] & 0xFF) << 48)
                | (((long) buf[off + 2] & 0xFF) << 40)
                | (((long) buf[off + 3] & 0xFF) << 32)
                | (((long) buf[off + 4] & 0xFF) << 24)
                | (((long) buf[off + 5] & 0xFF) << 16)
                | (((long) buf[off + 6] & 0xFF) << 8)
                | ((long) buf[off + 7] & 0xFF);
    }
}
