package com.ninjakong.ninjakolab.mc;

import com.ninjakong.ninjakolab.core.ModSnapshot;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tiny loader abstraction implemented by Forge, NeoForge, and Fabric entrypoints.
 */
public interface PlatformBridge {
    Path getConfigDir();

    List<ModSnapshot.ModEntry> collectInstalledMods();

    boolean hasPingChannel(ServerPlayer player);

    void sendPingRequest(ServerPlayer player, long id);

    void sendPingTable(ServerPlayer player, Map<UUID, Integer> pings);

    default String getLoaderName() {
        return "Unknown";
    }
}
