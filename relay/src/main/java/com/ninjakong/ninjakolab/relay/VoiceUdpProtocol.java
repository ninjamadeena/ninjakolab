package com.ninjakong.ninjakolab.relay;

/**
 * Compact 17-byte binary header for native UDP voice datagram relaying (Protocol v4 / v6.7.5+).
 * <p>
 * KEEP IN SYNC with common/core/src/main/java/com/ninjakong/ninjakolab/core/VoiceUdpProtocol.java.
 */
final class VoiceUdpProtocol {
    static final int MAGIC = 0x4E4B5634; // "NKV4"
    static final int HEADER_LEN = 17;
    static final int MAX_PAYLOAD = 4096;
    static final int MAX_PACKET_LEN = HEADER_LEN + MAX_PAYLOAD;

    static final byte TYPE_HOST_HELLO = 0x01;
    static final byte TYPE_HOST_ACK = 0x02;
    static final byte TYPE_HOST_BYE = 0x03;
    static final byte TYPE_JOINER_HELLO = 0x04;
    static final byte TYPE_JOINER_ACK = 0x05;
    static final byte TYPE_JOINER_BYE = 0x06;
    static final byte TYPE_PEER_CLOSED = 0x07;
    static final byte TYPE_VOICE_C2S = 0x10;
    static final byte TYPE_VOICE_S2C = 0x11;

    private VoiceUdpProtocol() {
    }

    static void writeHeader(byte[] buf, byte type, long token, int peerId) {
        buf[0] = (byte) (MAGIC >>> 24);
        buf[1] = (byte) (MAGIC >>> 16);
        buf[2] = (byte) (MAGIC >>> 8);
        buf[3] = (byte) MAGIC;
        buf[4] = type;
        writeLong(buf, 5, token);
        writeInt(buf, 13, peerId);
    }

    static boolean hasValidMagic(byte[] buf, int length) {
        if (length < HEADER_LEN) return false;
        return readInt(buf, 0) == MAGIC;
    }

    static byte readType(byte[] buf) {
        return buf[4];
    }

    static long readToken(byte[] buf) {
        return readLong(buf, 5);
    }

    static int readPeerId(byte[] buf) {
        return readInt(buf, 13);
    }

    static void writeInt(byte[] buf, int off, int value) {
        buf[off] = (byte) (value >>> 24);
        buf[off + 1] = (byte) (value >>> 16);
        buf[off + 2] = (byte) (value >>> 8);
        buf[off + 3] = (byte) value;
    }

    static int readInt(byte[] buf, int off) {
        return ((buf[off] & 0xFF) << 24)
                | ((buf[off + 1] & 0xFF) << 16)
                | ((buf[off + 2] & 0xFF) << 8)
                | (buf[off + 3] & 0xFF);
    }

    static void writeLong(byte[] buf, int off, long value) {
        buf[off] = (byte) (value >>> 56);
        buf[off + 1] = (byte) (value >>> 48);
        buf[off + 2] = (byte) (value >>> 40);
        buf[off + 3] = (byte) (value >>> 32);
        buf[off + 4] = (byte) (value >>> 24);
        buf[off + 5] = (byte) (value >>> 16);
        buf[off + 6] = (byte) (value >>> 8);
        buf[off + 7] = (byte) value;
    }

    static long readLong(byte[] buf, int off) {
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
