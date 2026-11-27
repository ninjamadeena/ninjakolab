package com.ninjakong.ninjakolab.mc;

import com.ninjakong.ninjakolab.mc.gui.PartyHostScreen;
import com.ninjakong.ninjakolab.mc.gui.PartyJoinScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.List;
import java.util.function.Consumer;

/**
 * Shared screen button injection for TitleScreen (50/50 Multiplayer + Party Code)
 * and PauseScreen (ESC -> Party Code). Works identically on NeoForge and Fabric.
 */
public final class ScreenInjector {
    private ScreenInjector() {
    }

    public static void onScreenInit(
            Screen screen,
            List<? extends Object> widgets,
            Consumer<AbstractWidget> addWidget,
            Consumer<AbstractWidget> removeWidget
    ) {
        if (screen instanceof TitleScreen titleScreen) {
            injectTitleScreen(titleScreen, widgets, addWidget);
        } else if (screen instanceof PauseScreen pauseScreen && pauseScreen.showsPauseMenu()) {
            injectPauseScreen(pauseScreen, widgets, addWidget, removeWidget);
        }
    }

    private static void injectTitleScreen(
            TitleScreen titleScreen,
            List<? extends Object> widgets,
            Consumer<AbstractWidget> addWidget
    ) {
        AbstractWidget mpWidget = findButtonByKey(widgets, "menu.multiplayer");
        if (mpWidget == null || mpWidget.getWidth() < 120) return;

        int origX = mpWidget.getX();
        int origY = mpWidget.getY();
        int origW = mpWidget.getWidth();
        int origH = mpWidget.getHeight();
        int gap = 4;
        int leftW = (origW - gap) / 2;
        int rightW = origW - leftW - gap;

        mpWidget.setWidth(leftW);

        Button partyBtn = Button.builder(
                Component.translatable("ninjakolab.menu.party_code").withStyle(ChatFormatting.AQUA),
                btn -> Minecraft.getInstance().setScreen(new PartyJoinScreen(titleScreen))
        ).bounds(origX + leftW + gap, origY, rightW, origH).build();

        addWidget.accept(partyBtn);
    }

    private static void injectPauseScreen(
            PauseScreen pauseScreen,
            List<? extends Object> widgets,
            Consumer<AbstractWidget> addWidget,
            Consumer<AbstractWidget> removeWidget
    ) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.hasSingleplayerServer()) return;

        AbstractWidget target = findButtonByKey(widgets, "menu.shareToLan");
        if (target == null) {
            target = findButtonByKey(widgets, "menu.playerReporting");
        }

        Component label = PartySessionManager.isHosting()
                ? Component.translatable("ninjakolab.menu.party_code_active", PartySessionManager.getActiveCode())
                        .withStyle(ChatFormatting.AQUA)
                : Component.translatable("ninjakolab.menu.party_code").withStyle(ChatFormatting.AQUA);

        if (target != null) {
            int x = target.getX();
            int y = target.getY();
            int w = target.getWidth();
            int h = target.getHeight();
            removeWidget.accept(target);
            Button partyBtn = Button.builder(
                    label,
                    btn -> mc.setScreen(new PartyHostScreen(pauseScreen))
            ).bounds(x, y, w, h).build();
            addWidget.accept(partyBtn);
        } else {
            Button partyBtn = Button.builder(
                    label,
                    btn -> mc.setScreen(new PartyHostScreen(pauseScreen))
            ).bounds(pauseScreen.width / 2 - 102, 20, 204, 20).build();
            addWidget.accept(partyBtn);
        }
    }

    private static AbstractWidget findButtonByKey(List<? extends Object> widgets, String key) {
        String translated = Component.translatable(key).getString();
        for (Object obj : widgets) {
            if (obj instanceof AbstractWidget widget) {
                if (widget.getMessage().getContents() instanceof TranslatableContents tc && key.equals(tc.getKey())) {
                    return widget;
                }
                if (translated.equals(widget.getMessage().getString())) {
                    return widget;
                }
            }
        }
        return null;
    }
}
