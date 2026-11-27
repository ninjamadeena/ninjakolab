package com.ninjakong.ninjakolab.mixin;

import com.mojang.authlib.GameProfile;
import com.ninjakong.ninjakolab.core.HostRelayClient;
import com.ninjakong.ninjakolab.core.PartyConfigData;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

@Mixin(ServerLoginPacketListenerImpl.class)
public abstract class ServerLoginPacketListenerImplMixin {
    @Shadow
    @Final
    MinecraftServer server;

    @Shadow
    @Final
    Connection connection;

    @Shadow
    public GameProfile gameProfile;

    @Shadow
    public abstract void disconnect(Component reason);

    @Inject(method = "handleHello", at = @At("HEAD"), cancellable = true)
    private void ninjakolab$rejectWhenPartyClosed(ServerboundHelloPacket packet, CallbackInfo ci) {
        if (!this.server.isSingleplayer() || this.connection.isMemoryConnection()) return;
        GameProfile owner = this.server.getSingleplayerProfile();
        if (owner != null && packet.name().equalsIgnoreCase(owner.getName())) return;

        if (!HostRelayClient.isHosting()) {
            this.disconnect(Component.translatable("ninjakolab.disconnect.party_closed"));
            ci.cancel();
        }
    }

    @Inject(method = "handleAcceptedLogin", at = @At("HEAD"), cancellable = true)
    private void ninjakolab$enforcePartyAndAuthMode(CallbackInfo ci) {
        if (!this.server.isSingleplayer() || this.connection.isMemoryConnection() || this.gameProfile == null) return;
        GameProfile owner = this.server.getSingleplayerProfile();
        if (owner != null && this.gameProfile.getName().equalsIgnoreCase(owner.getName())) return;

        if (!HostRelayClient.isHosting()) {
            this.disconnect(Component.translatable("ninjakolab.disconnect.party_closed"));
            ci.cancel();
            return;
        }

        if (PartyConfigData.get().getAuthMode() == PartyConfigData.AuthMode.PREMIUM) {
            UUID offlineId = UUIDUtil.createOfflinePlayerUUID(this.gameProfile.getName());
            if (offlineId.equals(this.gameProfile.getId())) {
                this.disconnect(Component.translatable("ninjakolab.disconnect.premium_only"));
                ci.cancel();
            }
        }
    }
}
