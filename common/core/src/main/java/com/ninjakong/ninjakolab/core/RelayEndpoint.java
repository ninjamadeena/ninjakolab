package com.ninjakong.ninjakolab.core;

import java.net.InetSocketAddress;

/**
 * Relay server endpoint used by all 12 Minecraft mod targets.
 * <p>
 * Replace {@link #HOST} (and {@link #PORT} if needed) with your own relay server's
 * public IP address or domain name before building custom mod JARs.
 */
final class RelayEndpoint {
    // TODO: Set your relay server's public IP address or domain name here
    private static final String HOST = "YOUR_RELAY_SERVER_IP";
    private static final int PORT = 25700;

    private RelayEndpoint() {
    }

    static InetSocketAddress socketAddress() {
        return new InetSocketAddress(HOST, PORT);
    }
}
