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
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModEnvironment;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class NinjaKolabFabric implements ModInitializer, PlatformBridge {
    static final ResourceLocation PING_REQUEST_ID = new ResourceLocation(NinjaKolabPlatform.MODID, "ping_request");
    static final ResourceLocation PING_RESPONSE_ID = new ResourceLocation(NinjaKolabPlatform.MODID, "ping_response");
    static final ResourceLocation PING_TABLE_ID = new ResourceLocation(NinjaKolabPlatform.MODID, "ping_table");

    @Override
    public void onInitialize() {
        NinjaKolabPlatform.setBridge(this);

        ServerPlayNetworking.registerGlobalReceiver(PING_RESPONSE_ID, (server, player, handler, buf, responseSender) -> {
            long sentNano = buf.readVarLong();
            if (player != null) {
                PingTracker.onPingResponse(player.getUUID(), sentNano);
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
            if (isFabricApiSubmodule(container, meta)) continue;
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
        return ServerPlayNetworking.canSend(player, PING_REQUEST_ID);
    }

    @Override
    public void sendPingRequest(ServerPlayer player, long id) {
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeVarLong(id);
        ServerPlayNetworking.send(player, PING_REQUEST_ID, buf);
    }

    @Override
    public void sendPingTable(ServerPlayer player, Map<UUID, Integer> pings) {
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeVarInt(pings.size());
        pings.forEach((u, p) -> {
            buf.writeUUID(u);
            buf.writeVarInt(p);
        });
        ServerPlayNetworking.send(player, PING_TABLE_ID, buf);
    }
}
