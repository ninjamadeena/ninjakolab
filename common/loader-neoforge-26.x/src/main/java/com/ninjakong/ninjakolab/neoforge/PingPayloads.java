package com.ninjakong.ninjakolab.neoforge;

import com.ninjakong.ninjakolab.mc.NinjaKolabPlatform;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class PingPayloads {
    private PingPayloads() {
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(NinjaKolabPlatform.MODID, path);
    }

    public record Request(long id) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(PingPayloads.id("ping_request"));
        public static final StreamCodec<ByteBuf, Request> CODEC =
                StreamCodec.composite(ByteBufCodecs.VAR_LONG, Request::id, Request::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Response(long id) implements CustomPacketPayload {
        public static final Type<Response> TYPE = new Type<>(PingPayloads.id("ping_response"));
        public static final StreamCodec<ByteBuf, Response> CODEC =
                StreamCodec.composite(ByteBufCodecs.VAR_LONG, Response::id, Response::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Table(Map<UUID, Integer> pings) implements CustomPacketPayload {
        public static final Type<Table> TYPE = new Type<>(PingPayloads.id("ping_table"));
        public static final StreamCodec<ByteBuf, Table> CODEC = StreamCodec.composite(
                ByteBufCodecs.map(HashMap::new, UUIDUtil.STREAM_CODEC, ByteBufCodecs.VAR_INT, 512),
                Table::pings, Table::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
