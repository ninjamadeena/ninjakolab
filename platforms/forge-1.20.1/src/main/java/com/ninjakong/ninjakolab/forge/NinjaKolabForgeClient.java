package com.ninjakong.ninjakolab.forge;

import com.ninjakong.ninjakolab.core.LocalJoinProxy;
import com.ninjakong.ninjakolab.core.PingStore;
import com.ninjakong.ninjakolab.mc.NinjaKolabPlatform;
import com.ninjakong.ninjakolab.mc.PartySessionManager;
import com.ninjakong.ninjakolab.mc.ScreenInjector;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = NinjaKolabPlatform.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NinjaKolabForgeClient {
    static {
        PartySessionManager.init();
    }

    private NinjaKolabForgeClient() {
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
