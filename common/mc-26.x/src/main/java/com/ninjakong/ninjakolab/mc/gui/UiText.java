package com.ninjakong.ninjakolab.mc.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Auto-fitting text renderer for Minecraft 26.x ({@link GuiGraphicsExtractor} + JOML 2D Matrix3x2fStack).
 * Uses full 32-bit ARGB colors so text is crisp and never overflows bounded cards or boxes.
 */
public final class UiText {
    private UiText() {
    }

    private static int opaque(int color) {
        return (color & 0xFF000000) == 0 ? (0xFF000000 | color) : color;
    }

    public static void drawCenteredFitted(GuiGraphicsExtractor g, Font font, Component text, int centerX, int y, int maxWidth, int color) {
        if (text == null) return;
        int w = font.width(text);
        if (w <= 0) return;
        int c = opaque(color);
        if (w <= maxWidth) {
            g.text(font, text, centerX - w / 2, y, c, true);
            return;
        }
        float scale = (float) maxWidth / (float) w;
        g.pose().pushMatrix();
        g.pose().translate(centerX, y + 4.0F);
        g.pose().scale(scale, scale);
        g.text(font, text, -w / 2, -4, c, true);
        g.pose().popMatrix();
    }

    public static void drawCenteredFitted(GuiGraphicsExtractor g, Font font, String text, int centerX, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        drawCenteredFitted(g, font, Component.literal(text), centerX, y, maxWidth, color);
    }

    public static void drawLeftFitted(GuiGraphicsExtractor g, Font font, Component text, int x, int y, int maxWidth, int color) {
        if (text == null) return;
        int w = font.width(text);
        if (w <= 0) return;
        int c = opaque(color);
        if (w <= maxWidth) {
            g.text(font, text, x, y, c, true);
            return;
        }
        float scale = (float) maxWidth / (float) w;
        g.pose().pushMatrix();
        g.pose().translate(x, y + 4.0F);
        g.pose().scale(scale, scale);
        g.text(font, text, 0, -4, c, true);
        g.pose().popMatrix();
    }

    public static void drawLeftFitted(GuiGraphicsExtractor g, Font font, FormattedCharSequence seq, int x, int y, int maxWidth, int color) {
        if (seq == null) return;
        int w = font.width(seq);
        if (w <= 0) return;
        int c = opaque(color);
        if (w <= maxWidth) {
            g.text(font, seq, x, y, c, true);
            return;
        }
        float scale = (float) maxWidth / (float) w;
        g.pose().pushMatrix();
        g.pose().translate(x, y + 4.0F);
        g.pose().scale(scale, scale);
        g.text(font, seq, 0, -4, c, true);
        g.pose().popMatrix();
    }

    public static void drawCenteredPairFitted(
            GuiGraphicsExtractor g,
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
        int lc = opaque(leftColor);
        int rc = opaque(rightColor);
        if (total <= maxWidth) {
            int sx = centerX - total / 2;
            g.text(font, left, sx, y, lc, true);
            g.text(font, right, sx + w1, y, rc, true);
            return;
        }
        float scale = (float) maxWidth / (float) total;
        g.pose().pushMatrix();
        g.pose().translate(centerX, y + 4.0F);
        g.pose().scale(scale, scale);
        int sx = -total / 2;
        g.text(font, left, sx, -4, lc, true);
        g.text(font, right, sx + w1, -4, rc, true);
        g.pose().popMatrix();
    }
}
