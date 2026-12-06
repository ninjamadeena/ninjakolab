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

    private static final int TOP_Y = 62;
    private static final int FULL_W = 308;
    private static final int COL_W = 150;
    private static final int PASS_TOGGLE_W = 130;

    private final Screen parent;
    private EditBox motdBox;
    private EditBox passwordBox;
    private Button passwordToggleButton;
    private Button maxPlayersLabelButton;
    private Button startOrCopyButton;
    private Button stopButton;
    private boolean lastPasswordEnabled;
    private boolean syncingPasswordBox;

    public PartyHostScreen(Screen parent) {
        super(Component.translatable("ninjakolab.host.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        PartyConfigData cfg = PartyConfigData.get();
        int center = this.width / 2;
        int leftX = center - 154;
        int rightX = center + 4;

        this.addRenderableWidget(Button.builder(
                gameModeLabel(PartySessionManager.getConfiguredGameType()),
                btn -> {
                    GameType next = nextGameType(PartySessionManager.getConfiguredGameType());
                    cfg.gameMode = next.getName();
                    cfg.save();
                    btn.setMessage(gameModeLabel(next));
                    PartySessionManager.applyLiveSettingsToServer();
                }
        ).bounds(leftX, TOP_Y, COL_W, 20).build());

        this.addRenderableWidget(Button.builder(
                toggleLabel("ninjakolab.host.cheats", cfg.allowCheats),
                btn -> {
                    cfg.allowCheats = !cfg.allowCheats;
                    cfg.save();
                    btn.setMessage(toggleLabel("ninjakolab.host.cheats", cfg.allowCheats));
                    PartySessionManager.applyLiveSettingsToServer();
                }
        ).bounds(rightX, TOP_Y, COL_W, 20).build());

        int row2Y = TOP_Y + 24;
        this.addRenderableWidget(Button.builder(
                authModeLabel(cfg.getAuthMode()),
                btn -> {
                    PartyConfigData.AuthMode next = cfg.getAuthMode().next();
                    cfg.setAuthMode(next);
                    cfg.save();
                    btn.setMessage(authModeLabel(next));
                    PartySessionManager.applyLiveSettingsToServer();
                }
        ).bounds(leftX, row2Y, COL_W, 20).build());

        this.addRenderableWidget(Button.builder(
                toggleLabel("ninjakolab.host.pvp", cfg.pvpEnabled),
                btn -> {
                    cfg.pvpEnabled = !cfg.pvpEnabled;
                    cfg.save();
                    btn.setMessage(toggleLabel("ninjakolab.host.pvp", cfg.pvpEnabled));
                    PartySessionManager.applyLiveSettingsToServer();
                }
        ).bounds(rightX, row2Y, COL_W, 20).build());

        int row3Y = row2Y + 24;
        this.addRenderableWidget(Button.builder(
                Component.literal("-"),
                btn -> changeMaxPlayers(-1)
        ).bounds(leftX, row3Y, 28, 20).build());

        this.maxPlayersLabelButton = this.addRenderableWidget(Button.builder(
                maxPlayersLabel(cfg.maxPlayers),
                btn -> changeMaxPlayers(2)
        ).bounds(leftX + 32, row3Y, FULL_W - 64, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("+"),
                btn -> changeMaxPlayers(1)
        ).bounds(leftX + FULL_W - 28, row3Y, 28, 20).build());

        // Row 4: Room Password toggle + conditional password input
        int row4Y = row3Y + 24;
        this.passwordToggleButton = this.addRenderableWidget(Button.builder(
                toggleLabel("ninjakolab.host.password_toggle", cfg.passwordEnabled),
                btn -> {
                    cfg.passwordEnabled = !cfg.passwordEnabled;
                    cfg.save();
                    updatePasswordControls(cfg.passwordEnabled);
                    if (PartySessionManager.isHosting()) {
                        PartySessionManager.pushUpdatedHostInfo();
                    }
                }
        ).bounds(leftX, row4Y, cfg.passwordEnabled ? PASS_TOGGLE_W : FULL_W, 20).build());

        this.passwordBox = new EditBox(
                this.font,
                leftX + PASS_TOGGLE_W + 4,
                row4Y,
                FULL_W - PASS_TOGGLE_W - 4,
                20,
                Component.translatable("ninjakolab.host.password_box")
        );
        this.passwordBox.setMaxLength(32);
        this.passwordBox.setHint(Component.translatable("ninjakolab.host.password_hint").withStyle(ChatFormatting.DARK_GRAY));
        this.syncingPasswordBox = true;
        this.passwordBox.setValue(cfg.roomPassword != null ? cfg.roomPassword : "");
        this.syncingPasswordBox = false;
        this.passwordBox.setResponder(val -> {
            if (syncingPasswordBox) return;
            cfg.roomPassword = val != null ? val : "";
            cfg.save();
            if (PartySessionManager.isHosting()) {
                PartySessionManager.pushUpdatedHostInfo();
            }
        });
        this.addRenderableWidget(this.passwordBox);
        updatePasswordControls(false);

        // Row 5: Party Name (MOTD)
        int row5Y = row4Y + 35;
        String defaultMotd = this.minecraft != null ? (this.minecraft.getUser().getName() + "'s Party") : "My Party";
        this.motdBox = new EditBox(this.font, leftX, row5Y, FULL_W, 20, Component.translatable("ninjakolab.host.motd"));
        this.motdBox.setMaxLength(48);
        this.motdBox.setHint(Component.literal(defaultMotd).withStyle(ChatFormatting.DARK_GRAY));
        this.motdBox.setValue(cfg.motd != null ? cfg.motd : "");
        this.motdBox.setResponder(val -> {
            cfg.motd = val;
            cfg.save();
        });
        this.addRenderableWidget(this.motdBox);

        int actionY = Math.max(row5Y + 26, this.height - 50);
        this.startOrCopyButton = this.addRenderableWidget(Button.builder(
                Component.translatable("ninjakolab.host.start"),
                btn -> {
                    PartySessionManager.applyLiveSettingsToServer();
                    PartySessionManager.startOrCopyParty(this::refreshActionButtons);
                    if (cfg.passwordEnabled && cfg.effectivePassword().isEmpty() && this.passwordBox != null) {
                        this.setFocused(this.passwordBox);
                    }
                    refreshActionButtons();
                }
        ).bounds(leftX, actionY, COL_W, 20).build());

        this.stopButton = this.addRenderableWidget(Button.builder(
                Component.translatable("ninjakolab.host.stop").withStyle(ChatFormatting.RED),
                btn -> {
                    PartySessionManager.stopParty(true);
                    refreshActionButtons();
                }
        ).bounds(rightX, actionY, COL_W, 20).build());

        int doneY = Math.max(actionY + 24, this.height - 26);
        this.addRenderableWidget(Button.builder(
                CommonComponents.GUI_DONE,
                btn -> {
                    PartySessionManager.applyLiveSettingsToServer();
                    if (this.minecraft != null) Mc26VersionCompat.setScreen(this.minecraft, parent);
                }
        ).bounds(center - 100, doneY, 200, 20).build());

        refreshActionButtons();
    }

    private void updatePasswordControls(boolean focusIfEnabled) {
        PartyConfigData cfg = PartyConfigData.get();
        boolean enabled = cfg.passwordEnabled;
        this.lastPasswordEnabled = enabled;
        if (this.passwordToggleButton != null) {
            this.passwordToggleButton.setMessage(toggleLabel("ninjakolab.host.password_toggle", enabled));
            this.passwordToggleButton.setWidth(enabled ? PASS_TOGGLE_W : FULL_W);
        }
        if (this.passwordBox != null) {
            this.passwordBox.setVisible(enabled);
            this.passwordBox.active = enabled;
            if (!enabled) {
                this.passwordBox.setFocused(false);
            } else if (focusIfEnabled) {
                this.setFocused(this.passwordBox);
            }
        }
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
        PartyConfigData cfg = PartyConfigData.get();
        if (cfg.passwordEnabled != this.lastPasswordEnabled) {
            updatePasswordControls(false);
        }
        if (this.passwordBox != null && !this.passwordBox.isFocused()) {
            String expected = cfg.roomPassword != null ? cfg.roomPassword : "";
            if (!expected.equals(this.passwordBox.getValue())) {
                this.syncingPasswordBox = true;
                this.passwordBox.setValue(expected);
                this.syncingPasswordBox = false;
            }
        }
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
        int bannerTop = 20;
        int bannerW = FULL_W;
        int bannerH = 36;
        int maxBannerTextW = bannerW - 16;

        UiText.drawCenteredFitted(g, this.font, this.title, center, 8, bannerW, 0xFF55FFFF);

        g.fill(bannerLeft, bannerTop, bannerLeft + bannerW, bannerTop + bannerH, 0xAA101620);
        g.outline(bannerLeft, bannerTop, bannerW, bannerH, PartySessionManager.isHosting() ? 0xFF55FF55 : 0xFF445566);

        if (PartySessionManager.isHosting()) {
            String code = PartySessionManager.getActiveCode();
            boolean locked = PartyConfigData.get().hasActivePassword();
            Component codeComp = Component.literal(locked ? (code + " [LOCK]") : code)
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD);
            Component line1 = Component.translatable("ninjakolab.host.banner_active", codeComp)
                    .withStyle(ChatFormatting.GREEN);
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

        int motdLabelY = TOP_Y + 24 + 24 + 24 + 24;
        UiText.drawLeftFitted(g, this.font, Component.translatable("ninjakolab.host.motd_label"), bannerLeft, motdLabelY, bannerW, 0xFFCCCCCC);
    }
}
