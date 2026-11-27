package com.ninjakong.ninjakolab.mixin;

import com.ninjakong.ninjakolab.core.PingStore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabOverlayMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @ModifyConstant(method = "render", constant = @Constant(intValue = 13))
    private int ninjakolab$expandPingColumnWidth(int original) {
        return 44;
    }

    @Inject(method = "renderPingIcon", at = @At("HEAD"), cancellable = true)
    private void ninjakolab$renderNumericPing(
            GuiGraphics guiGraphics,
            int width,
            int x,
            int y,
            PlayerInfo playerInfo,
            CallbackInfo ci
    ) {
        UUID uuid = playerInfo.getProfile().getId();
        int ping = PingStore.get(uuid);
        if (ping <= 0
                && this.minecraft.hasSingleplayerServer()
                && this.minecraft.player != null
                && uuid.equals(this.minecraft.player.getUUID())) {
            ping = PingStore.getHostRelayPingMs();
        }
        if (ping <= 0) {
            int vanillaLatency = playerInfo.getLatency();
            if (vanillaLatency > 0) {
                ping = vanillaLatency;
            }
        }

        String text = (ping <= 0 ? "..." : Integer.toString(ping)) + " ms";
        int color = PingStore.pingColor(ping);

        int textWidth = this.minecraft.font.width(text);
        guiGraphics.pose().pushPose();
        guiGraphics.pose().translate(0.0F, 0.0F, 100.0F);
        guiGraphics.drawString(this.minecraft.font, text, x + width - textWidth - 2, y, color, true);
        guiGraphics.pose().popPose();

        ci.cancel();
    }
}
