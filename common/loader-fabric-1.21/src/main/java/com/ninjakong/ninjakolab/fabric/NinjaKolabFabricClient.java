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
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.List;

public class NinjaKolabFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        PartySessionManager.init();

        ClientPlayNetworking.registerGlobalReceiver(PingPayloads.Request.TYPE, (payload, context) -> {
            ClientPlayNetworking.send(new PingPayloads.Response(payload.id()));
        });

        ClientPlayNetworking.registerGlobalReceiver(PingPayloads.Table.TYPE, (payload, context) -> {
            PingStore.replace(payload.pings());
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
