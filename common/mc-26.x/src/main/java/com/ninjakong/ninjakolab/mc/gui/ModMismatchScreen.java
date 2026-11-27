package com.ninjakong.ninjakolab.mc.gui;

import com.ninjakong.ninjakolab.core.ModSnapshot;
import com.ninjakong.ninjakolab.mc.Mc26VersionCompat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

public class ModMismatchScreen extends Screen {
    private record RawLine(Component text, int color) {
    }

    private record WrappedLine(FormattedCharSequence seq, int color) {
    }

    private final Screen parent;
    private final String partyCode;
    private final ModSnapshot.HostInfo hostInfo;
    private final ModSnapshot.ModCheckResult checkResult;
    private final Runnable onForceJoin;
    private final List<RawLine> rawLines = new ArrayList<>();
    private final List<WrappedLine> wrappedLines = new ArrayList<>();
    private double scrollOffset = 0;

    public ModMismatchScreen(
            Screen parent,
            String partyCode,
            ModSnapshot.HostInfo hostInfo,
            ModSnapshot.ModCheckResult checkResult,
            Runnable onForceJoin
    ) {
        super(Component.translatable("ninjakolab.mismatch.title"));
        this.parent = parent;
        this.partyCode = partyCode;
        this.hostInfo = hostInfo;
        this.checkResult = checkResult;
        this.onForceJoin = onForceJoin;
        buildRawLines();
    }

    private void buildRawLines() {
        rawLines.clear();
        String hostName = hostInfo != null && hostInfo.host() != null ? hostInfo.host() : "?";
        rawLines.add(new RawLine(Component.translatable("ninjakolab.mismatch.header", partyCode, hostName), 0xFFFFFFFF));
        rawLines.add(new RawLine(Component.empty(), 0xFFFFFFFF));

        if (checkResult.mcMismatch()) {
            rawLines.add(new RawLine(
                    Component.translatable("ninjakolab.mismatch.mc_version", checkResult.hostMc(), checkResult.clientMc())
                            .withStyle(ChatFormatting.RED, ChatFormatting.BOLD),
                    0xFFFF5555
            ));
            rawLines.add(new RawLine(Component.empty(), 0xFFFFFFFF));
        }

        if (!checkResult.missingOnClient().isEmpty()) {
            rawLines.add(new RawLine(
                    Component.translatable("ninjakolab.mismatch.missing_title", checkResult.missingOnClient().size())
                            .withStyle(ChatFormatting.RED, ChatFormatting.BOLD),
                    0xFFFF5555
            ));
            for (ModSnapshot.ModEntry m : checkResult.missingOnClient()) {
                rawLines.add(new RawLine(
                        Component.translatable("ninjakolab.mismatch.missing_entry", m.name(), m.id(), m.version()),
                        0xFFFF8888
                ));
            }
            rawLines.add(new RawLine(Component.empty(), 0xFFFFFFFF));
        }

        if (!checkResult.versionMismatches().isEmpty()) {
            rawLines.add(new RawLine(
                    Component.translatable("ninjakolab.mismatch.version_title", checkResult.versionMismatches().size())
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
                    0xFFFFAA00
            ));
            for (ModSnapshot.VersionDiff d : checkResult.versionMismatches()) {
                rawLines.add(new RawLine(
                        Component.translatable("ninjakolab.mismatch.version_entry", d.name(), d.id(), d.hostVersion(), d.clientVersion()),
                        0xFFFFCC66
                ));
            }
            rawLines.add(new RawLine(Component.empty(), 0xFFFFFFFF));
        }

        if (!checkResult.extraRequiredOnClient().isEmpty()) {
            rawLines.add(new RawLine(
                    Component.translatable("ninjakolab.mismatch.extra_title", checkResult.extraRequiredOnClient().size())
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD),
                    0xFFFFFF55
            ));
            for (ModSnapshot.ModEntry m : checkResult.extraRequiredOnClient()) {
                rawLines.add(new RawLine(
                        Component.translatable("ninjakolab.mismatch.extra_entry", m.name(), m.id(), m.version()),
                        0xFFFFFF99
                ));
            }
            rawLines.add(new RawLine(Component.empty(), 0xFFFFFFFF));
        }

        rawLines.add(new RawLine(
                Component.translatable("ninjakolab.mismatch.client_only_ok", checkResult.ignoredClientOnly().size())
                        .withStyle(ChatFormatting.GREEN),
                0xFF55FF55
        ));
    }

    private void rebuildWrappedLines(int maxInnerWidth) {
        wrappedLines.clear();
        int wrapWidth = Math.max(80, maxInnerWidth);
        for (RawLine line : rawLines) {
            if (line.text().getString().isEmpty()) {
                wrappedLines.add(new WrappedLine(FormattedCharSequence.EMPTY, line.color()));
                continue;
            }
            for (FormattedCharSequence seq : this.font.split(line.text(), wrapWidth)) {
                wrappedLines.add(new WrappedLine(seq, line.color()));
            }
        }
    }

    @Override
    protected void init() {
        int btnY = this.height - 30;
        int center = this.width / 2;

        int boxLeft = Math.max(20, this.width / 2 - 190);
        int boxRight = Math.min(this.width - 20, this.width / 2 + 190);
        rebuildWrappedLines((boxRight - boxLeft) - 20);

        this.addRenderableWidget(Button.builder(
                Component.translatable("ninjakolab.mismatch.copy"),
                btn -> {
                    if (this.minecraft != null) {
                        this.minecraft.keyboardHandler.setClipboard(buildClipboardReport());
                        btn.setMessage(Component.translatable("ninjakolab.mismatch.copied").withStyle(ChatFormatting.GREEN));
                    }
                }
        ).bounds(center - 155, btnY, 100, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.translatable("ninjakolab.mismatch.force_join").withStyle(ChatFormatting.GOLD),
                btn -> onForceJoin.run()
        ).bounds(center - 50, btnY, 100, 20).build());

        this.addRenderableWidget(Button.builder(
                CommonComponents.GUI_BACK,
                btn -> {
                    if (this.minecraft != null) Mc26VersionCompat.setScreen(this.minecraft, parent);
                }
        ).bounds(center + 55, btnY, 100, 20).build());
    }

    private String buildClipboardReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== NinjaKolab Mod Check (Party ").append(partyCode).append(") ===\n");
        if (checkResult.mcMismatch()) {
            sb.append(I18n.get("ninjakolab.mismatch.mc_version", checkResult.hostMc(), checkResult.clientMc())).append("\n");
        }
        if (!checkResult.missingOnClient().isEmpty()) {
            sb.append("\n").append(I18n.get("ninjakolab.mismatch.missing_title", checkResult.missingOnClient().size())).append("\n");
            for (ModSnapshot.ModEntry m : checkResult.missingOnClient()) {
                sb.append(I18n.get("ninjakolab.mismatch.missing_entry", m.name(), m.id(), m.version())).append("\n");
            }
        }
        if (!checkResult.versionMismatches().isEmpty()) {
            sb.append("\n").append(I18n.get("ninjakolab.mismatch.version_title", checkResult.versionMismatches().size())).append("\n");
            for (ModSnapshot.VersionDiff d : checkResult.versionMismatches()) {
                sb.append(I18n.get("ninjakolab.mismatch.version_entry", d.name(), d.id(), d.hostVersion(), d.clientVersion())).append("\n");
            }
        }
        if (!checkResult.extraRequiredOnClient().isEmpty()) {
            sb.append("\n").append(I18n.get("ninjakolab.mismatch.extra_title", checkResult.extraRequiredOnClient().size())).append("\n");
            for (ModSnapshot.ModEntry m : checkResult.extraRequiredOnClient()) {
                sb.append(I18n.get("ninjakolab.mismatch.extra_entry", m.name(), m.id(), m.version())).append("\n");
            }
        }
        return sb.toString();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int listTop = 38;
        int listBottom = this.height - 40;
        int visibleHeight = Math.max(20, listBottom - listTop - 12);
        int contentHeight = wrappedLines.size() * 12;
        int maxScroll = Math.max(0, contentHeight - visibleHeight);
        scrollOffset = Mth.clamp(scrollOffset - scrollY * 16, 0, maxScroll);
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);

        int boxLeft = Math.max(20, this.width / 2 - 190);
        int boxRight = Math.min(this.width - 20, this.width / 2 + 190);
        int boxWidth = boxRight - boxLeft;
        int innerWidth = boxWidth - 20;
        int boxTop = 34;
        int boxBottom = this.height - 38;

        UiText.drawCenteredFitted(g, this.font, this.title, this.width / 2, 14, boxWidth, 0xFFFF5555);

        g.fill(boxLeft, boxTop, boxRight, boxBottom, 0xB0101016);
        g.outline(boxLeft, boxTop, boxWidth, boxBottom - boxTop, 0xFF555555);

        g.enableScissor(boxLeft + 4, boxTop + 4, boxRight - 4, boxBottom - 4);
        int y = boxTop + 8 - (int) scrollOffset;
        for (WrappedLine line : wrappedLines) {
            if (y + 10 >= boxTop && y <= boxBottom && line.seq() != FormattedCharSequence.EMPTY) {
                UiText.drawLeftFitted(g, this.font, line.seq(), boxLeft + 10, y, innerWidth, line.color());
            }
            y += 12;
        }
        g.disableScissor();
    }
}
