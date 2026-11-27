package com.ninjakong.ninjakolab.forge;

import com.ninjakong.ninjakolab.core.PingStore;
import com.ninjakong.ninjakolab.mc.NinjaKolabPlatform;
import com.ninjakong.ninjakolab.mc.PingTracker;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public final class PingChannel {
    private static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(NinjaKolabPlatform.MODID, "ping"),
            () -> PROTOCOL,
            s -> true,
            s -> true
    );

    private PingChannel() {
    }

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, Request.class, Request::encode, Request::decode, Request::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(id++, Response.class, Response::encode, Response::decode, Response::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(id++, Table.class, Table::encode, Table::decode, Table::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static boolean canSend(ServerPlayer player) {
        return CHANNEL.isRemotePresent(player.connection.connection);
    }

    public static void sendRequest(ServerPlayer player, long id) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Request(id));
    }

    public static void sendTable(ServerPlayer player, Map<UUID, Integer> pings) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Table(pings));
    }

    public record Request(long id) {
        static void encode(Request msg, FriendlyByteBuf buf) {
            buf.writeVarLong(msg.id);
        }

        static Request decode(FriendlyByteBuf buf) {
            return new Request(buf.readVarLong());
        }

        static void handle(Request msg, Supplier<NetworkEvent.Context> ctx) {
            CHANNEL.sendToServer(new Response(msg.id));
            ctx.get().setPacketHandled(true);
        }
    }

    public record Response(long id) {
        static void encode(Response msg, FriendlyByteBuf buf) {
            buf.writeVarLong(msg.id);
        }

        static Response decode(FriendlyByteBuf buf) {
            return new Response(buf.readVarLong());
        }

        static void handle(Response msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer sender = ctx.get().getSender();
            if (sender != null) {
                PingTracker.onPingResponse(sender.getUUID(), msg.id);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record Table(Map<UUID, Integer> pings) {
        static void encode(Table msg, FriendlyByteBuf buf) {
            buf.writeVarInt(msg.pings.size());
            msg.pings.forEach((u, p) -> {
                buf.writeUUID(u);
                buf.writeVarInt(p);
            });
        }

        static Table decode(FriendlyByteBuf buf) {
            int size = Math.min(512, buf.readVarInt());
            Map<UUID, Integer> map = new HashMap<>(size);
            for (int i = 0; i < size; i++) {
                map.put(buf.readUUID(), buf.readVarInt());
            }
            return new Table(map);
        }

        static void handle(Table msg, Supplier<NetworkEvent.Context> ctx) {
            PingStore.replace(msg.pings);
            ctx.get().setPacketHandled(true);
        }
    }
}
