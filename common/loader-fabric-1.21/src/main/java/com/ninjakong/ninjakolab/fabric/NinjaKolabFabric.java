package com.ninjakong.ninjakolab.fabric;

import com.ninjakong.ninjakolab.core.HostRelayClient;
import com.ninjakong.ninjakolab.core.ModSnapshot;
import com.ninjakong.ninjakolab.mc.NinjaKolabPlatform;
import com.ninjakong.ninjakolab.mc.PartySessionManager;
import com.ninjakong.ninjakolab.mc.PingTracker;
import com.ninjakong.ninjakolab.mc.PlatformBridge;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModEnvironment;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class NinjaKolabFabric implements ModInitializer, PlatformBridge {
    @Override
    public void onInitialize() {
        NinjaKolabPlatform.setBridge(this);

        PayloadTypeRegistry.playS2C().register(PingPayloads.Request.TYPE, PingPayloads.Request.CODEC);
        PayloadTypeRegistry.playC2S().register(PingPayloads.Response.TYPE, PingPayloads.Response.CODEC);
        PayloadTypeRegistry.playS2C().register(PingPayloads.Table.TYPE, PingPayloads.Table.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(PingPayloads.Response.TYPE, (payload, context) -> {
            if (context.player() != null) {
                PingTracker.onPingResponse(context.player().getUUID(), payload.id());
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(PingTracker::onServerTick);

        if (FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT) {
            ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
                if (HostRelayClient.isHosting()) {
                    PartySessionManager.pushUpdatedHostInfo();
                }
            });
            ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
                if (HostRelayClient.isHosting()) {
                    PartySessionManager.pushUpdatedHostInfo();
                }
            });
        }
    }

    @Override
    public Path getConfigDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public String getLoaderName() {
        return "Fabric";
    }

    @Override
    public List<ModSnapshot.ModEntry> collectInstalledMods() {
        List<ModSnapshot.ModEntry> result = new ArrayList<>();
        for (ModContainer container : FabricLoader.getInstance().getAllMods()) {
            ModMetadata meta = container.getMetadata();
            String id = meta.getId();
            if (ModSnapshot.isBuiltin(id)) continue;
            // Skip internal Fabric API sub-modules & nested jars-in-jars of fabric-api
            if (isFabricApiSubmodule(container, meta)) continue;
            // Skip embedded library jars (e.g. jankson, blue_endless_jankson, etc.) bundled inside another mod
            if (container.getContainingMod().isPresent() && isLibraryLike(meta)) continue;

            String name = meta.getName() != null && !meta.getName().isBlank() ? meta.getName() : id;
            String version = meta.getVersion() != null ? meta.getVersion().getFriendlyString() : "0";
            boolean clientOnly = meta.getEnvironment() == ModEnvironment.CLIENT || ModSnapshot.isKnownClientOnly(id);
            result.add(new ModSnapshot.ModEntry(id, name, version, clientOnly));
        }
        result.sort(Comparator.comparing(ModSnapshot.ModEntry::id));
        return result;
    }

    private static boolean isFabricApiSubmodule(ModContainer container, ModMetadata meta) {
        if (meta.containsCustomValue("fabric-api:module-lifecycle")) return true;
        if (container.getContainingMod().isPresent()) {
            String parentId = container.getContainingMod().get().getMetadata().getId();
            if ("fabric-api".equals(parentId) || "fabric".equals(parentId)) return true;
        }
        return false;
    }

    private static boolean isLibraryLike(ModMetadata meta) {
        if (meta.containsCustomValue("fabric-loom:generated")) return true;
        String id = meta.getId();
        return id.startsWith("com_") || id.startsWith("org_") || id.startsWith("net_") || id.startsWith("io_");
    }

    @Override
    public boolean hasPingChannel(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, PingPayloads.Request.TYPE);
    }

    @Override
    public void sendPingRequest(ServerPlayer player, long id) {
        ServerPlayNetworking.send(player, new PingPayloads.Request(id));
    }

    @Override
    public void sendPingTable(ServerPlayer player, Map<UUID, Integer> pings) {
        ServerPlayNetworking.send(player, new PingPayloads.Table(pings));
    }
}
