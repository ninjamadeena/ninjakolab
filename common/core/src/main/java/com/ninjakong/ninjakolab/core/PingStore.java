package com.ninjakong.ninjakolab.core;

import java.util.Map;
import java.util.UUID;

/**
 * Thread-safe shared store of the latest ping table and the host's live ping to the party server.
 */
public final class PingStore {
    private static volatile Map<UUID, Integer> pings = Map.of();
    private static volatile long lastUpdate = 0;
    private static volatile int hostRelayPingMs = -1;
    private static volatile Runnable relayPingTrigger = null;

    private PingStore() {
    }

    public static void replace(Map<UUID, Integer> map) {
        pings = Map.copyOf(map);
        lastUpdate = System.currentTimeMillis();
    }

    /** @return ping in ms, or -1 when unknown / stale. */
    public static int get(UUID id) {
        if (System.currentTimeMillis() - lastUpdate > 15_000) return -1;
        Integer v = pings.get(id);
        return v == null ? -1 : v;
    }

    public static void setHostRelayPingMs(int ms) {
        hostRelayPingMs = ms;
    }

    public static int getHostRelayPingMs() {
        return hostRelayPingMs;
    }

    public static void setRelayPingTrigger(Runnable trigger) {
        relayPingTrigger = trigger;
    }

    public static void triggerRelayPing() {
        Runnable r = relayPingTrigger;
        if (r != null) {
            r.run();
        }
    }

    public static void clear() {
        pings = Map.of();
        lastUpdate = 0;
    }

    /**
     * 3-color ping palette:
     * Green (< 100 ms), Yellow (100 - 199 ms), Red (>= 200 ms or unknown).
     */
    public static int pingColor(int ms) {
        if (ms <= 0 || ms >= 200) return 0xFFFF5555;
        if (ms >= 100) return 0xFFFFFF55;
        return 0xFF55FF55;
    }
}
