package com.ninjakong.ninjakolab.mc.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Helper for rendering text inside bounded UI cards and boxes so that long strings
 * in English or Thai automatically scale down to fit and never overflow their borders.
 */
public final class UiText {
    private UiText() {
    }

    public static void drawCenteredFitted(GuiGraphics g, Font font, Component text, int centerX, int y, int maxWidth, int color) {
        if (text == null) return;
        int w = font.width(text);
        if (w <= 0) return;
        if (w <= maxWidth) {
            g.drawString(font, text, centerX - w / 2, y, color, true);
            return;
        }
        float scale = (float) maxWidth / (float) w;
        g.pose().pushPose();
        g.pose().translate(centerX, y + 4.0F, 0.0F);
        g.pose().scale(scale, scale, 1.0F);
        g.drawString(font, text, -w / 2, -4, color, true);
        g.pose().popPose();
    }

    public static void drawCenteredFitted(GuiGraphics g, Font font, String text, int centerX, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        drawCenteredFitted(g, font, Component.literal(text), centerX, y, maxWidth, color);
    }

    public static void drawLeftFitted(GuiGraphics g, Font font, Component text, int x, int y, int maxWidth, int color) {
        if (text == null) return;
        int w = font.width(text);
        if (w <= 0) return;
        if (w <= maxWidth) {
            g.drawString(font, text, x, y, color, true);
            return;
        }
        float scale = (float) maxWidth / (float) w;
        g.pose().pushPose();
        g.pose().translate(x, y + 4.0F, 0.0F);
        g.pose().scale(scale, scale, 1.0F);
        g.drawString(font, text, 0, -4, color, true);
        g.pose().popPose();
    }

    public static void drawLeftFitted(GuiGraphics g, Font font, FormattedCharSequence seq, int x, int y, int maxWidth, int color) {
        if (seq == null) return;
        int w = font.width(seq);
        if (w <= 0) return;
        if (w <= maxWidth) {
            g.drawString(font, seq, x, y, color, true);
            return;
        }
        float scale = (float) maxWidth / (float) w;
        g.pose().pushPose();
        g.pose().translate(x, y + 4.0F, 0.0F);
        g.pose().scale(scale, scale, 1.0F);
        g.drawString(font, seq, 0, -4, color, true);
        g.pose().popPose();
    }

    public static void drawCenteredPairFitted(
            GuiGraphics g,
            Font font,
            Component left,
            int leftColor,
            String right,
            int rightColor,
            int centerX,
            int y,
            int maxWidth
    ) {
        int w1 = font.width(left);
        int w2 = font.width(right);
        int total = w1 + w2;
        if (total <= 0) return;
        if (total <= maxWidth) {
            int sx = centerX - total / 2;
            g.drawString(font, left, sx, y, leftColor, true);
            g.drawString(font, right, sx + w1, y, rightColor, true);
            return;
        }
        float scale = (float) maxWidth / (float) total;
        g.pose().pushPose();
        g.pose().translate(centerX, y + 4.0F, 0.0F);
        g.pose().scale(scale, scale, 1.0F);
        int sx = -total / 2;
        g.drawString(font, left, sx, -4, leftColor, true);
        g.drawString(font, right, sx + w1, -4, rightColor, true);
        g.pose().popPose();
    }
}
