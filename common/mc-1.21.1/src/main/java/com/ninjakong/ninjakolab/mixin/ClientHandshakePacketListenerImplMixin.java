package com.ninjakong.ninjakolab.mixin;

import com.ninjakong.ninjakolab.core.LocalJoinProxy;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientHandshakePacketListenerImpl.class)
public abstract class ClientHandshakePacketListenerImplMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "authenticateServer", at = @At("HEAD"), cancellable = true)
    private void ninjakolab$skipIfOfflineToken(String serverHash, CallbackInfoReturnable<Component> cir) {
        if (!LocalJoinProxy.isJoiningParty()) return;
        String token = this.minecraft.getUser().getAccessToken();
        if (token == null || token.isBlank() || "0".equals(token) || "null".equalsIgnoreCase(token) || "offline".equalsIgnoreCase(token)) {
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "authenticateServer", at = @At("RETURN"), cancellable = true)
    private void ninjakolab$allowCrackedFallbackOnPartyJoin(String serverHash, CallbackInfoReturnable<Component> cir) {
        if (LocalJoinProxy.isJoiningParty() && cir.getReturnValue() != null) {
            cir.setReturnValue(null);
        }
    }
}
