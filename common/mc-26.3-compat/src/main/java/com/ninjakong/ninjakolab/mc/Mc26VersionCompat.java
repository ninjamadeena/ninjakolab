package com.ninjakong.ninjakolab.mc;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;

public final class Mc26VersionCompat {
    private Mc26VersionCompat() {
    }

    public static boolean publish(IntegratedServer server, GameType gameType, boolean allowCheats, int port) {
        server.setDefaultGameType(gameType);
        return server.publishServer(MinecraftServer.MultiplayerScope.LAN, allowCheats, port);
    }

    public static void applyAllowCheats(IntegratedServer server, boolean allowCheats) {
        server.setGuestCommandAccess(allowCheats);
    }

    public static void setScreen(Minecraft mc, Screen screen) {
        mc.gui.setScreen(screen);
    }

    public static void addClientSystemMessage(Minecraft mc, Component message) {
        mc.gui.hud.getChat().addClientSystemMessage(message);
    }
}
