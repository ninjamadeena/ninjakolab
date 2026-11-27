package com.ninjakong.ninjakolab.relay;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Wire protocol shared by the relay, the host and the joiner.
 * <p>
 * Every TCP connection to the relay starts with: int MAGIC, int VERSION, frame(command).
 * A frame is an int length followed by UTF-8 bytes. After a JOIN/DATA handshake the
 * socket switches to raw byte piping (the Minecraft protocol flows through untouched).
 * <p>
 * KEEP IN SYNC with src/main/java/com/ninjakong/ninjakolab/client/party/RelayProtocol.java (the mod).
 */
public final class Protocol {
    public static final int MAGIC = 0x4E4B4C42; // "NKLB"
    public static final int VERSION = 2;
    public static final int MAX_FRAME = 512 * 1024;
    public static final String CODE_ALPHABET = "0123456789";
    public static final int CODE_LENGTH = 4;

    private Protocol() {
    }

    public static void writeHeader(OutputStream out) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(8);
        buf.putInt(MAGIC).putInt(VERSION);
        out.write(buf.array());
        out.flush();
    }

    /** Writes one or more frames using a single write call (important with TCP_NODELAY). */
    public static void writeFrames(OutputStream out, String... frames) throws IOException {
        byte[][] encoded = new byte[frames.length][];
        int total = 0;
        for (int i = 0; i < frames.length; i++) {
            encoded[i] = frames[i].getBytes(StandardCharsets.UTF_8);
            if (encoded[i].length > MAX_FRAME) throw new IOException("Frame too large");
            total += 4 + encoded[i].length;
        }
        ByteBuffer buf = ByteBuffer.allocate(total);
        for (byte[] b : encoded) {
            buf.putInt(b.length).put(b);
        }
        out.write(buf.array());
        out.flush();
    }

    public static String readFrame(DataInputStream in) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > MAX_FRAME) throw new IOException("Bad frame length " + len);
        byte[] b = new byte[len];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    /** Strips separators and validates that the code is strictly 4 digits (0-9). */
    public static String normalizeCode(String raw) {
        if (raw == null) return null;
        StringBuilder sb = new StringBuilder();
        for (char c : raw.toCharArray()) {
            if (c == '-' || c == ' ' || c == '_') continue;
            if (c < '0' || c > '9') return null;
            sb.append(c);
        }
        return sb.length() == CODE_LENGTH ? sb.toString() : null;
    }
}
