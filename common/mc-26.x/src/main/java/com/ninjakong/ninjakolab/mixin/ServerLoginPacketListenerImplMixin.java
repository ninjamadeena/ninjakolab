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

@Mixin(ServerLoginPacketListenerImpl.class)
public abstract class ServerLoginPacketListenerImplMixin {
    @Shadow
    @Final
    private MinecraftServer server;

    @Shadow
    @Final
    private Connection connection;

    @Shadow
    private String requestedUsername;

    @Shadow
    private void startClientVerification(GameProfile authenticatedProfile) {
    }

    @Shadow
    public abstract void disconnect(Component reason);

    @Inject(method = "handleHello", at = @At("HEAD"), cancellable = true)
    private void ninjakolab$rejectWhenPartyClosed(ServerboundHelloPacket packet, CallbackInfo ci) {
        if (!this.server.isSingleplayer() || this.connection.isMemoryConnection()) return;
        GameProfile owner = this.server.getSingleplayerProfile();
        if (owner != null && packet.name().equalsIgnoreCase(owner.name())) return;

        if (!HostRelayClient.isHosting()) {
            this.disconnect(Component.translatable("ninjakolab.disconnect.party_closed"));
            ci.cancel();
        }
    }

    @Inject(method = "handleHello", at = @At("RETURN"))
    private void ninjakolab$onHandleHello(ServerboundHelloPacket packet, CallbackInfo ci) {
        if (!this.server.isSingleplayer() || this.requestedUsername == null) return;
        GameProfile owner = this.server.getSingleplayerProfile();
        if (owner != null && this.requestedUsername.equalsIgnoreCase(owner.name())) return;

        PartyConfigData.AuthMode mode = PartyConfigData.get().getAuthMode();
        if (mode == PartyConfigData.AuthMode.CRACKED && this.server.usesAuthentication()) {
            this.startClientVerification(UUIDUtil.createOfflineProfile(this.requestedUsername));
        }
    }

    @Inject(method = "startClientVerification", at = @At("HEAD"), cancellable = true)
    private void ninjakolab$enforcePremiumOnlyIfSelected(GameProfile profile, CallbackInfo ci) {
        if (!this.server.isSingleplayer() || this.connection.isMemoryConnection() || profile == null) return;
        GameProfile owner = this.server.getSingleplayerProfile();
        if (owner != null && profile.name().equalsIgnoreCase(owner.name())) return;

        if (!HostRelayClient.isHosting()) {
            this.disconnect(Component.translatable("ninjakolab.disconnect.party_closed"));
            ci.cancel();
            return;
        }

        if (PartyConfigData.get().getAuthMode() == PartyConfigData.AuthMode.PREMIUM) {
            GameProfile offline = UUIDUtil.createOfflineProfile(profile.name());
            if (offline.id().equals(profile.id())) {
                this.disconnect(Component.translatable("ninjakolab.disconnect.premium_only"));
                ci.cancel();
            }
        }
    }
}
