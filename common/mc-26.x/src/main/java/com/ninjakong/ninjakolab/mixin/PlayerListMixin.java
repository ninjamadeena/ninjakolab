package com.ninjakong.ninjakolab.mixin;

import com.ninjakong.ninjakolab.core.PartyConfigData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
    @Shadow
    @Final
    private MinecraftServer server;

    @Inject(method = "getMaxPlayers", at = @At("HEAD"), cancellable = true)
    private void ninjakolab$getDynamicMaxPlayers(CallbackInfoReturnable<Integer> cir) {
        if (this.server != null && this.server.isSingleplayer()) {
            cir.setReturnValue(PartyConfigData.get().maxPlayers);
        }
    }
}
