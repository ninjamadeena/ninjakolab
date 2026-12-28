package com.ninjakong.ninjakolab.mc.gui;

import com.ninjakong.ninjakolab.core.LocalJoinProxy;
import com.ninjakong.ninjakolab.core.ModSnapshot;
import com.ninjakong.ninjakolab.core.PingStore;
import com.ninjakong.ninjakolab.core.RelayProtocol;
import com.ninjakong.ninjakolab.mc.Mc26VersionCompat;
import com.ninjakong.ninjakolab.mc.NinjaKolabPlatform;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.List;

public class PartyJoinScreen extends Screen {
    private static final int PANEL_WIDTH = 264;

    private final Screen parent;
    private EditBox codeBox;
    private EditBox passwordBox;
    private Button joinButton;
    private Button cancelButton;
    private Component statusMessage = Component.translatable("ninjakolab.join.prompt").withStyle(ChatFormatting.GRAY);
    private ModSnapshot.HostInfo previewHost = null;
    private int previewPingMs = -1;
    private boolean checking = false;
    private boolean sanitizingInput = false;
    private boolean forceShowPassword = false;
    private String lastPreviewedCode = "";

    public PartyJoinScreen(Screen parent) {
        super(Component.translatable("ninjakolab.join.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int center = this.width / 2;
        int left = center - PANEL_WIDTH / 2;
        int midY = this.height / 2 - 44;

        this.codeBox = new EditBox(this.font, left, midY, 198, 20, Component.translatable("ninjakolab.join.code_box"));
        this.codeBox.setMaxLength(RelayProtocol.CODE_LENGTH);
        this.codeBox.setHint(Component.translatable("ninjakolab.join.hint").withStyle(ChatFormatting.DARK_GRAY));
        this.codeBox.setValue("");
        this.codeBox.setResponder(this::onCodeChanged);
        this.addRenderableWidget(this.codeBox);

        this.addRenderableWidget(Button.builder(
                Component.translatable("ninjakolab.join.paste"),
                btn -> {
                    if (this.minecraft != null) {
                        String clip = this.minecraft.keyboardHandler.getClipboard();
                        if (clip != null && !clip.isBlank()) {
                            String digits = clip.replaceAll("[^0-9]", "");
                            if (digits.length() > RelayProtocol.CODE_LENGTH) {
                                digits = digits.substring(0, RelayProtocol.CODE_LENGTH);
                            }
                            this.codeBox.setValue(digits);
                        }
                    }
                }
        ).bounds(left + 202, midY, 62, 20).build());

        this.passwordBox = new EditBox(
                this.font,
                left,
                midY + 95,
                PANEL_WIDTH,
                20,
                Component.translatable("ninjakolab.join.password_box")
        );
        this.passwordBox.setMaxLength(32);
        this.passwordBox.setHint(Component.translatable("ninjakolab.join.password_hint").withStyle(ChatFormatting.DARK_GRAY));
        this.passwordBox.setValue("");
        this.passwordBox.setVisible(false);
        this.passwordBox.active = false;
        this.addRenderableWidget(this.passwordBox);

        int btnW = (PANEL_WIDTH - 4) / 2;
        this.joinButton = this.addRenderableWidget(Button.builder(
                Component.translatable("ninjakolab.join.button").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD),
                btn -> startJoinProcess()
        ).bounds(left, midY + 84, btnW, 20).build());

        this.cancelButton = this.addRenderableWidget(Button.builder(
                CommonComponents.GUI_CANCEL,
                btn -> {
                    if (this.minecraft != null) Mc26VersionCompat.setScreen(this.minecraft, parent);
                }
        ).bounds(left + btnW + 4, midY + 84, btnW, 20).build());

        this.setInitialFocus(this.codeBox);
        updateLayoutAndButtons(false);
    }

    private boolean isPasswordInputVisible() {
        return forceShowPassword || (previewHost != null && previewHost.isPasswordProtected());
    }

    private void updateLayoutAndButtons(boolean focusPasswordIfShown) {
        int midY = this.height / 2 - 44;
        boolean showPass = isPasswordInputVisible();
        if (this.passwordBox != null) {
            this.passwordBox.setVisible(showPass);
            this.passwordBox.active = showPass;
            if (!showPass) {
                this.passwordBox.setFocused(false);
            } else if (focusPasswordIfShown) {
                this.setFocused(this.passwordBox);
            }
        }
        int actionY = showPass ? (midY + 121) : (midY + 84);
        if (this.joinButton != null) {
            this.joinButton.setY(actionY);
            this.joinButton.active = !checking && RelayProtocol.normalizeCode(this.codeBox != null ? this.codeBox.getValue() : "") != null;
        }
        if (this.cancelButton != null) {
            this.cancelButton.setY(actionY);
        }
    }

    private void onCodeChanged(String text) {
        if (sanitizingInput) return;
        String clean = text == null ? "" : text.replaceAll("[^0-9]", "");
        if (clean.length() > RelayProtocol.CODE_LENGTH) {
            clean = clean.substring(0, RelayProtocol.CODE_LENGTH);
        }
        if (!clean.equals(text)) {
            sanitizingInput = true;
            try {
                this.codeBox.setValue(clean);
            } finally {
                sanitizingInput = false;
            }
        }

        String norm = RelayProtocol.normalizeCode(clean);
        if (norm == null) {
            previewHost = null;
            previewPingMs = -1;
            lastPreviewedCode = "";
            forceShowPassword = false;
            if (this.passwordBox != null) this.passwordBox.setValue("");
            if (clean.isBlank()) {
                statusMessage = Component.translatable("ninjakolab.join.prompt").withStyle(ChatFormatting.GRAY);
            } else {
                statusMessage = Component.translatable("ninjakolab.join.enter_4_digits").withStyle(ChatFormatting.YELLOW);
            }
            updateLayoutAndButtons(false);
            return;
        }
        if (norm.equals(lastPreviewedCode)) {
            updateLayoutAndButtons(false);
            return;
        }
        lastPreviewedCode = norm;
        forceShowPassword = false;
        if (this.passwordBox != null) this.passwordBox.setValue("");
        statusMessage = Component.translatable("ninjakolab.join.looking_up", norm).withStyle(ChatFormatting.AQUA);
        updateLayoutAndButtons(false);

        RelayProtocol.spawnDaemon("NinjaKolab-Preview-" + norm, () -> {
            LocalJoinProxy.QueryResponse res = LocalJoinProxy.query(norm);
            if (this.minecraft == null) return;
            this.minecraft.execute(() -> {
                if (!norm.equals(RelayProtocol.normalizeCode(codeBox.getValue()))) return;
                if (res.ok() && res.hostInfo() != null) {
                    previewHost = res.hostInfo();
                    previewPingMs = res.pingMs();
                    statusMessage = Component.translatable("ninjakolab.join.found_room", previewHost.host())
                            .withStyle(ChatFormatting.GREEN);
                    updateLayoutAndButtons(previewHost.isPasswordProtected());
                } else {
                    previewHost = null;
                    previewPingMs = res.pingMs();
                    statusMessage = translateQueryError(res.errorCode());
                    updateLayoutAndButtons(false);
                }
            });
        });
    }

    private void startJoinProcess() {
        if (checking) return;
        String norm = RelayProtocol.normalizeCode(this.codeBox.getValue());
        if (norm == null) {
            statusMessage = Component.translatable("ninjakolab.join.invalid_code").withStyle(ChatFormatting.RED);
            return;
        }

        String enteredPass = this.passwordBox != null ? this.passwordBox.getValue().trim() : "";
        if (isPasswordInputVisible() && enteredPass.isEmpty()) {
            statusMessage = Component.translatable("ninjakolab.join.enter_password").withStyle(ChatFormatting.YELLOW);
            updateLayoutAndButtons(true);
            return;
        }

        checking = true;
        updateLayoutAndButtons(false);
        statusMessage = Component.translatable(
                isPasswordInputVisible() ? "ninjakolab.join.checking_password" : "ninjakolab.join.checking_mods"
        ).withStyle(ChatFormatting.AQUA);

        RelayProtocol.spawnDaemon("NinjaKolab-JoinCheck-" + norm, () -> {
            // Verify room password with Relay BEFORE running mod comparison
            LocalJoinProxy.QueryResponse res = LocalJoinProxy.verifyAndQuery(norm, enteredPass);
            if (this.minecraft == null) return;
            this.minecraft.execute(() -> {
                checking = false;

                if (!res.ok() || res.hostInfo() == null) {
                    if ("WRONG_PASSWORD".equals(res.errorCode())) {
                        forceShowPassword = true;
                        statusMessage = Component.translatable("ninjakolab.join.err.wrong_password").withStyle(ChatFormatting.RED);
                        updateLayoutAndButtons(true);
                    } else {
                        statusMessage = translateQueryError(res.errorCode());
                        updateLayoutAndButtons(false);
                    }
                    return;
                }

                ModSnapshot.HostInfo hostInfo = res.hostInfo();
                previewHost = hostInfo;
                previewPingMs = res.pingMs();
                updateLayoutAndButtons(false);

                if (hostInfo.maxPlayers() > 0 && hostInfo.onlinePlayers() >= hostInfo.maxPlayers()) {
                    statusMessage = Component.translatable("ninjakolab.join.err.full").withStyle(ChatFormatting.RED);
                    return;
                }

                String localMc = SharedConstants.getCurrentVersion().name();
                List<ModSnapshot.ModEntry> localMods = NinjaKolabPlatform.get() != null
                        ? NinjaKolabPlatform.get().collectInstalledMods() : List.of();
                ModSnapshot.ModCheckResult check = ModSnapshot.compare(hostInfo, localMc, localMods);
                if (!check.compatible()) {
                    Mc26VersionCompat.setScreen(this.minecraft, new ModMismatchScreen(
                            this,
                            norm,
                            hostInfo,
                            check,
                            () -> connectThroughProxy(norm, enteredPass, hostInfo)
                    ));
                    return;
                }

                connectThroughProxy(norm, enteredPass, hostInfo);
            });
        });
    }

    private void connectThroughProxy(String normalizedCode, String password, ModSnapshot.HostInfo hostInfo) {
        if (this.minecraft == null) return;
        try {
            int hostVoicePort = hostInfo != null ? hostInfo.safeVoicePort() : 0;
            LocalJoinProxy proxy = LocalJoinProxy.startNew(normalizedCode, password, hostVoicePort);
            int port = proxy.getLocalPort();
            String roomTitle = (hostInfo != null && hostInfo.motd() != null && !hostInfo.motd().isBlank())
                    ? hostInfo.motd()
                    : ("Party " + normalizedCode);

            ServerData serverData = new ServerData(roomTitle, "127.0.0.1:" + port, ServerData.Type.LAN);
            ServerAddress addr = new ServerAddress("127.0.0.1", port);
            ConnectScreen.startConnecting(this, this.minecraft, addr, serverData, false, null);
        } catch (IOException e) {
            statusMessage = Component.translatable("ninjakolab.join.err.proxy_failed")
                    .withStyle(ChatFormatting.RED);
        }
    }

    private Component translateQueryError(String code) {
        if (code == null) return Component.translatable("ninjakolab.join.err.unknown").withStyle(ChatFormatting.RED);
        if (code.startsWith("PROTOCOL")) {
            return Component.translatable("ninjakolab.join.err.protocol").withStyle(ChatFormatting.RED);
        }
        return switch (code) {
            case "NOT_FOUND" -> Component.translatable("ninjakolab.join.err.not_found").withStyle(ChatFormatting.RED);
            case "WRONG_PASSWORD" -> Component.translatable("ninjakolab.join.err.wrong_password").withStyle(ChatFormatting.RED);
            case "RATE_LIMIT" -> Component.translatable("ninjakolab.join.err.rate_limit").withStyle(ChatFormatting.RED);
            case "RELAY_UNREACHABLE" -> Component.translatable("ninjakolab.join.err.server_unreachable").withStyle(ChatFormatting.RED);
            case "INVALID_CODE" -> Component.translatable("ninjakolab.join.invalid_code").withStyle(ChatFormatting.RED);
            default -> Component.translatable("ninjakolab.join.err.generic", code).withStyle(ChatFormatting.RED);
        };
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation() && this.joinButton != null && this.joinButton.active) {
            startJoinProcess();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);

        int center = this.width / 2;
        int left = center - PANEL_WIDTH / 2;
        int midY = this.height / 2 - 44;

        UiText.drawCenteredFitted(g, this.font, this.title, center, midY - 36, PANEL_WIDTH + 40, 0xFF55FFFF);
        UiText.drawLeftFitted(g, this.font, Component.translatable("ninjakolab.join.input_label"), left, midY - 13, PANEL_WIDTH, 0xFFCCCCCC);

        int cardLeft = left;
        int cardTop = midY + 26;
        int cardWidth = PANEL_WIDTH;
        int cardHeight = 50;
        int maxTextWidth = cardWidth - 14;

        g.fill(cardLeft, cardTop, cardLeft + cardWidth, cardTop + cardHeight, 0x9910141C);
        g.outline(cardLeft, cardTop, cardWidth, cardHeight, previewHost != null ? 0xFF55FF55 : 0xFF3A4A60);

        if (previewHost != null) {
            UiText.drawCenteredFitted(g, this.font, statusMessage, center, cardTop + 7, maxTextWidth, 0xFFFFFFFF);

            String line1 = previewHost.motd() + " (" + previewHost.onlinePlayers() + "/" + previewHost.maxPlayers() + ")";
            UiText.drawCenteredFitted(g, this.font, line1, center, cardTop + 21, maxTextWidth, 0xFFFFFFAA);

            int nonClientMods = previewHost.mods() == null ? 0
                    : (int) previewHost.mods().stream().filter(m -> m != null && !m.clientOnly()).count();
            Component passStatus = previewHost.isPasswordProtected()
                    ? Component.translatable("ninjakolab.join.pass_yes").withStyle(ChatFormatting.GOLD)
                    : Component.translatable("ninjakolab.join.pass_no").withStyle(ChatFormatting.GREEN);
            String pingText = previewPingMs > 0 ? (previewPingMs + " ms") : "... ms";
            int pingColor = PingStore.pingColor(previewPingMs);
            Component metaPrefix = Component.translatable("ninjakolab.join.preview_meta", previewHost.mc(), nonClientMods, passStatus);
            UiText.drawCenteredPairFitted(g, this.font, metaPrefix, 0xFFAAAAAA, pingText, pingColor, center, cardTop + 35, maxTextWidth);
        } else {
            UiText.drawCenteredFitted(g, this.font, statusMessage, center, cardTop + 21, maxTextWidth, 0xFFFFFFFF);
        }

        if (isPasswordInputVisible()) {
            UiText.drawLeftFitted(g, this.font, Component.translatable("ninjakolab.join.password_label"), left, midY + 83, PANEL_WIDTH, 0xFFFFD866);
        }
    }
}
