package com.ninjakong.ninjakolab.neoforge;

import com.ninjakong.ninjakolab.core.LocalJoinProxy;
import com.ninjakong.ninjakolab.core.PingStore;
import com.ninjakong.ninjakolab.mc.NinjaKolabPlatform;
import com.ninjakong.ninjakolab.mc.PartySessionManager;
import com.ninjakong.ninjakolab.mc.ScreenInjector;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

@EventBusSubscriber(modid = NinjaKolabPlatform.MODID, value = Dist.CLIENT)
public final class NinjaKolabNeoForgeClient {
    static {
        PartySessionManager.init();
    }

    private NinjaKolabNeoForgeClient() {
    }

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        ScreenInjector.onScreenInit(
                event.getScreen(),
                event.getListenersList(),
                event::addListener,
                event::removeListener
        );
    }

    @SubscribeEvent
    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (event.getPlayer() != null) {
            PartySessionManager.stopParty(false);
            LocalJoinProxy.stopIfNotConnecting();
            PingStore.clear();
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (PartySessionManager.isHosting()) {
            PartySessionManager.pushUpdatedHostInfo();
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (PartySessionManager.isHosting()) {
            PartySessionManager.pushUpdatedHostInfo();
        }
    }
}
