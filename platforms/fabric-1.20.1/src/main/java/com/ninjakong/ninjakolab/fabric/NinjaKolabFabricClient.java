package com.ninjakong.ninjakolab.fabric;

import com.ninjakong.ninjakolab.core.LocalJoinProxy;
import com.ninjakong.ninjakolab.core.PingStore;
import com.ninjakong.ninjakolab.mc.PartySessionManager;
import com.ninjakong.ninjakolab.mc.ScreenInjector;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.FriendlyByteBuf;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class NinjaKolabFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        PartySessionManager.init();

        ClientPlayNetworking.registerGlobalReceiver(NinjaKolabFabric.PING_REQUEST_ID, (client, handler, buf, responseSender) -> {
            long id = buf.readVarLong();
            FriendlyByteBuf reply = PacketByteBufs.create();
            reply.writeVarLong(id);
            ClientPlayNetworking.send(NinjaKolabFabric.PING_RESPONSE_ID, reply);
        });

        ClientPlayNetworking.registerGlobalReceiver(NinjaKolabFabric.PING_TABLE_ID, (client, handler, buf, responseSender) -> {
            int size = Math.min(512, buf.readVarInt());
            Map<UUID, Integer> map = new HashMap<>(size);
            for (int i = 0; i < size; i++) {
                map.put(buf.readUUID(), buf.readVarInt());
            }
            PingStore.replace(map);
        });

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            List<AbstractWidget> buttons = Screens.getButtons(screen);
            ScreenInjector.onScreenInit(screen, buttons, buttons::add, buttons::remove);
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (client.player != null) {
                PartySessionManager.stopParty(false);
                LocalJoinProxy.stopIfNotConnecting();
                PingStore.clear();
            }
        });
    }
}
