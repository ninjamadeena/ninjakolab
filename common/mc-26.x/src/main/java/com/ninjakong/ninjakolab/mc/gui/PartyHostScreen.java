package com.ninjakong.ninjakolab.mc.gui;

import com.ninjakong.ninjakolab.core.HostRelayClient;
import com.ninjakong.ninjakolab.core.PartyConfigData;
import com.ninjakong.ninjakolab.core.PingStore;
import com.ninjakong.ninjakolab.mc.Mc26VersionCompat;
import com.ninjakong.ninjakolab.mc.PartySessionManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameType;

public class PartyHostScreen extends Screen {
    private static final GameType[] GAME_TYPES = {
            GameType.SURVIVAL,
            GameType.CREATIVE,
            GameType.ADVENTURE,
            GameType.SPECTATOR
    };

    private final Screen parent;
    private EditBox motdBox;
    private Button maxPlayersLabelButton;
    private Button startOrCopyButton;
    private Button stopButton;

    public PartyHostScreen(Screen parent) {
        super(Component.translatable("ninjakolab.host.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        PartyConfigData cfg = PartyConfigData.get();
        int center = this.width / 2;
        int topY = 66;
        int leftX = center - 154;
        int rightX = center + 4;
        int colW = 150;
        int fullW = 308;

        this.addRenderableWidget(Button.builder(
                gameModeLabel(PartySessionManager.getConfiguredGameType()),
                btn -> {
                    GameType next = nextGameType(PartySessionManager.getConfiguredGameType());
                    cfg.gameMode = next.getName();
                    cfg.save();
                    btn.setMessage(gameModeLabel(next));
                    PartySessionManager.applyLiveSettingsToServer();
                }
        ).bounds(leftX, topY, colW, 20).build());

        this.addRenderableWidget(Button.builder(
                toggleLabel("ninjakolab.host.cheats", cfg.allowCheats),
                btn -> {
                    cfg.allowCheats = !cfg.allowCheats;
                    cfg.save();
                    btn.setMessage(toggleLabel("ninjakolab.host.cheats", cfg.allowCheats));
                    PartySessionManager.applyLiveSettingsToServer();
                }
        ).bounds(rightX, topY, colW, 20).build());

        int row2Y = topY + 24;
        this.addRenderableWidget(Button.builder(
                authModeLabel(cfg.getAuthMode()),
                btn -> {
                    PartyConfigData.AuthMode next = cfg.getAuthMode().next();
                    cfg.setAuthMode(next);
                    cfg.save();
                    btn.setMessage(authModeLabel(next));
                    PartySessionManager.applyLiveSettingsToServer();
                }
        ).bounds(leftX, row2Y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
                toggleLabel("ninjakolab.host.pvp", cfg.pvpEnabled),
                btn -> {
                    cfg.pvpEnabled = !cfg.pvpEnabled;
                    cfg.save();
                    btn.setMessage(toggleLabel("ninjakolab.host.pvp", cfg.pvpEnabled));
                    PartySessionManager.applyLiveSettingsToServer();
                }
        ).bounds(rightX, row2Y, colW, 20).build());

        int row3Y = row2Y + 24;
        this.addRenderableWidget(Button.builder(
                Component.literal("-"),
                btn -> changeMaxPlayers(-1)
        ).bounds(leftX, row3Y, 28, 20).build());

        this.maxPlayersLabelButton = this.addRenderableWidget(Button.builder(
                maxPlayersLabel(cfg.maxPlayers),
                btn -> changeMaxPlayers(2)
        ).bounds(leftX + 32, row3Y, fullW - 64, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("+"),
                btn -> changeMaxPlayers(1)
        ).bounds(leftX + fullW - 28, row3Y, 28, 20).build());

        int row4Y = row3Y + 36;
        String defaultMotd = this.minecraft != null ? (this.minecraft.getUser().getName() + "'s Party") : "My Party";
        this.motdBox = new EditBox(this.font, leftX, row4Y, fullW, 20, Component.translatable("ninjakolab.host.motd"));
        this.motdBox.setMaxLength(48);
        this.motdBox.setHint(Component.literal(defaultMotd).withStyle(ChatFormatting.DARK_GRAY));
        this.motdBox.setValue(cfg.motd != null ? cfg.motd : "");
        this.motdBox.setResponder(val -> {
            cfg.motd = val;
            cfg.save();
        });
        this.addRenderableWidget(this.motdBox);

        int actionY = this.height - 52;
        this.startOrCopyButton = this.addRenderableWidget(Button.builder(
                Component.translatable("ninjakolab.host.start"),
                btn -> {
                    PartySessionManager.applyLiveSettingsToServer();
                    PartySessionManager.startOrCopyParty(this::refreshActionButtons);
                    refreshActionButtons();
                }
        ).bounds(leftX, actionY, colW, 20).build());

        this.stopButton = this.addRenderableWidget(Button.builder(
                Component.translatable("ninjakolab.host.stop").withStyle(ChatFormatting.RED),
                btn -> {
                    PartySessionManager.stopParty(true);
                    refreshActionButtons();
                }
        ).bounds(rightX, actionY, colW, 20).build());

        this.addRenderableWidget(Button.builder(
                CommonComponents.GUI_DONE,
                btn -> {
                    PartySessionManager.applyLiveSettingsToServer();
                    if (this.minecraft != null) Mc26VersionCompat.setScreen(this.minecraft, parent);
                }
        ).bounds(center - 100, this.height - 27, 200, 20).build());

        refreshActionButtons();
    }

    private void changeMaxPlayers(int delta) {
        PartyConfigData cfg = PartyConfigData.get();
        cfg.maxPlayers = Math.max(2, Math.min(32, cfg.maxPlayers + delta));
        cfg.save();
        if (this.maxPlayersLabelButton != null) {
            this.maxPlayersLabelButton.setMessage(maxPlayersLabel(cfg.maxPlayers));
        }
        PartySessionManager.applyLiveSettingsToServer();
    }

    private void refreshActionButtons() {
        HostRelayClient.State st = PartySessionManager.getState();
        boolean active = PartySessionManager.isHosting();
        boolean connecting = st == HostRelayClient.State.CONNECTING;

        if (this.startOrCopyButton != null) {
            this.startOrCopyButton.active = !connecting;
            if (active) {
                this.startOrCopyButton.setMessage(
                        Component.translatable("ninjakolab.host.copy_code", PartySessionManager.getActiveCode())
                                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                );
            } else if (connecting) {
                this.startOrCopyButton.setMessage(Component.translatable("ninjakolab.host.connecting"));
            } else {
                this.startOrCopyButton.setMessage(
                        Component.translatable("ninjakolab.host.start").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                );
            }
        }
        if (this.stopButton != null) {
            this.stopButton.active = active || connecting;
        }
    }

    @Override
    public void tick() {
        super.tick();
        refreshActionButtons();
    }

    private static GameType nextGameType(GameType current) {
        for (int i = 0; i < GAME_TYPES.length; i++) {
            if (GAME_TYPES[i] == current) {
                return GAME_TYPES[(i + 1) % GAME_TYPES.length];
            }
        }
        return GameType.SURVIVAL;
    }

    private static Component gameModeLabel(GameType gt) {
        return Component.translatable("ninjakolab.host.gamemode", gt.getShortDisplayName());
    }

    private static Component authModeLabel(PartyConfigData.AuthMode mode) {
        return Component.translatable("ninjakolab.host.auth", Component.translatable(mode.translationKey()));
    }

    private static Component toggleLabel(String key, boolean enabled) {
        Component state = enabled
                ? Component.translatable("options.on").withStyle(ChatFormatting.GREEN)
                : Component.translatable("options.off").withStyle(ChatFormatting.RED);
        return Component.translatable(key, state);
    }

    private static Component maxPlayersLabel(int max) {
        return Component.translatable("ninjakolab.host.max_players", max);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);

        int center = this.width / 2;
        int bannerLeft = center - 154;
        int bannerTop = 24;
        int bannerW = 308;
        int bannerH = 36;
        int maxBannerTextW = bannerW - 16;

        UiText.drawCenteredFitted(g, this.font, this.title, center, 10, bannerW, 0xFF55FFFF);

        g.fill(bannerLeft, bannerTop, bannerLeft + bannerW, bannerTop + bannerH, 0xAA101620);
        g.outline(bannerLeft, bannerTop, bannerW, bannerH, PartySessionManager.isHosting() ? 0xFF55FF55 : 0xFF445566);

        if (PartySessionManager.isHosting()) {
            String code = PartySessionManager.getActiveCode();
            Component line1 = Component.translatable(
                    "ninjakolab.host.banner_active",
                    Component.literal(code).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
            ).withStyle(ChatFormatting.GREEN);
            UiText.drawCenteredFitted(g, this.font, line1, center, bannerTop + 7, maxBannerTextW, 0xFFFFFFFF);

            int players = (this.minecraft != null && this.minecraft.getSingleplayerServer() != null)
                    ? this.minecraft.getSingleplayerServer().getPlayerCount() : 1;
            int maxP = PartyConfigData.get().maxPlayers;
            int ping = PartySessionManager.getServerPingMs();
            String pingStr = ping > 0 ? (ping + " ms") : "... ms";
            int pingColor = PingStore.pingColor(ping);
            Component prefix = Component.translatable("ninjakolab.host.banner_stats", players, maxP);
            UiText.drawCenteredPairFitted(g, this.font, prefix, 0xFFCCCCCC, pingStr, pingColor, center, bannerTop + 21, maxBannerTextW);
        } else if (PartySessionManager.getState() == HostRelayClient.State.CONNECTING) {
            UiText.drawCenteredFitted(g, this.font, Component.translatable("ninjakolab.host.connecting"), center, bannerTop + 14, maxBannerTextW, 0xFFFFFF55);
        } else if (PartySessionManager.getState() == HostRelayClient.State.ERROR && PartySessionManager.getLastErrorComponent() != null) {
            UiText.drawCenteredFitted(g, this.font, PartySessionManager.getLastErrorComponent(), center, bannerTop + 14, maxBannerTextW, 0xFFFF5555);
        } else {
            UiText.drawCenteredFitted(g, this.font, Component.translatable("ninjakolab.host.banner_idle"), center, bannerTop + 14, maxBannerTextW, 0xFFAAAAAA);
        }

        int row4LabelY = 66 + 24 + 24 + 25;
        UiText.drawLeftFitted(g, this.font, Component.translatable("ninjakolab.host.motd_label"), bannerLeft, row4LabelY, bannerW, 0xFFCCCCCC);
    }
}
