package com.ninjakong.ninjakolab.mixin;

import com.mojang.authlib.GameProfile;
import com.ninjakong.ninjakolab.core.PartyConfigData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.net.SocketAddress;

@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
    @Shadow
    @Final
    private MinecraftServer server;

    @Shadow
    @Final
    @Mutable
    protected int maxPlayers;

    @Inject(method = "canPlayerLogin", at = @At("HEAD"))
    private void ninjakolab$syncMaxPlayersOnLogin(SocketAddress address, GameProfile profile, CallbackInfoReturnable<Component> cir) {
        if (this.server != null && this.server.isSingleplayer()) {
            this.maxPlayers = PartyConfigData.get().maxPlayers;
        }
    }

    @Inject(method = "getMaxPlayers", at = @At("HEAD"), cancellable = true)
    private void ninjakolab$getDynamicMaxPlayers(CallbackInfoReturnable<Integer> cir) {
        if (this.server != null && this.server.isSingleplayer()) {
            this.maxPlayers = PartyConfigData.get().maxPlayers;
            cir.setReturnValue(this.maxPlayers);
        }
    }
}
