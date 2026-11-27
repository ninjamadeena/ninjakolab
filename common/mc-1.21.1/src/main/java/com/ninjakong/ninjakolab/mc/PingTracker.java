package com.ninjakong.ninjakolab.mc;

import com.ninjakong.ninjakolab.core.HostRelayClient;
import com.ninjakong.ninjakolab.core.PingStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Periodically measures latency for all players:
 * - Host (Singleplayer Owner): Host <-> Party Server RTT.
 * - Joiners: combined Joiner <-> Party Server <-> Host RTT.
 */
public final class PingTracker {
    private static final Map<UUID, Integer> LAST_RTT_MS = new ConcurrentHashMap<>();
    private static int tickCounter = 0;
    private static int infoSyncCounter = 0;

    private PingTracker() {
    }

    public static int getPlayerPingMs(UUID playerId) {
        if (playerId == null) return -1;
        return LAST_RTT_MS.getOrDefault(playerId, -1);
    }

    public static void onPingResponse(UUID playerId, long sentNano) {
        if (playerId == null) return;
        long elapsedNanos = System.nanoTime() - sentNano;
        if (elapsedNanos < 0 || elapsedNanos > 60_000_000_000L) return;
        int rttMs = (int) Math.max(1L, Math.round(elapsedNanos / 1_000_000.0));
        LAST_RTT_MS.put(playerId, rttMs);
    }

    public static void onServerTick(MinecraftServer server) {
        if (++tickCounter < 30) return; // every 1.5s
        tickCounter = 0;

        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            LAST_RTT_MS.clear();
            return;
        }

        PlatformBridge bridge = NinjaKolabPlatform.get();
        if (bridge == null) return;

        PingStore.triggerRelayPing();

        long now = System.nanoTime();
        Map<UUID, Integer> snapshot = new HashMap<>(players.size());

        for (ServerPlayer player : players) {
            UUID id = player.getUUID();
            if (server.isSingleplayerOwner(player.getGameProfile())) {
                int relayPing = PingStore.getHostRelayPingMs();
                if (relayPing > 0) {
                    LAST_RTT_MS.put(id, relayPing);
                    snapshot.put(id, relayPing);
                } else {
                    int prev = LAST_RTT_MS.getOrDefault(id, -1);
                    if (prev > 0) snapshot.put(id, prev);
                }
            } else {
                if (bridge.hasPingChannel(player)) {
                    bridge.sendPingRequest(player, now);
                }
                int rtt = LAST_RTT_MS.getOrDefault(id, player.connection.latency());
                if (rtt > 0) {
                    snapshot.put(id, rtt);
                }
            }
        }

        for (ServerPlayer player : players) {
            if (bridge.hasPingChannel(player)) {
                bridge.sendPingTable(player, snapshot);
            }
        }

        if (++infoSyncCounter >= 3) {
            infoSyncCounter = 0;
            if (HostRelayClient.isHosting()) {
                PartySessionManager.pushUpdatedHostInfo();
            }
        }
    }
}
