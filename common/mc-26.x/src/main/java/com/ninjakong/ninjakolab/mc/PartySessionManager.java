package com.ninjakong.ninjakolab.mc;

import com.ninjakong.ninjakolab.core.AdminProtocol;
import com.ninjakong.ninjakolab.core.HostRelayClient;
import com.ninjakong.ninjakolab.core.ModSnapshot;
import com.ninjakong.ninjakolab.core.PartyConfigData;
import com.ninjakong.ninjakolab.core.PingStore;
import com.ninjakong.ninjakolab.core.VoiceChatBridge;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.HttpUtil;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class PartySessionManager {
    private PartySessionManager() {
    }

    public static void init() {
        HostRelayClient.init();
    }

    public static boolean isHosting() {
        return HostRelayClient.isHosting();
    }

    public static HostRelayClient.State getState() {
        return HostRelayClient.getState();
    }

    public static String getActiveCode() {
        return HostRelayClient.getActiveCode();
    }

    public static int getServerPingMs() {
        return HostRelayClient.getServerPingMs();
    }

    public static Component getLastErrorComponent() {
        String key = HostRelayClient.getLastErrorKey();
        if (key == null) return null;
        String arg = HostRelayClient.getLastErrorArg();
        return arg != null ? Component.translatable(key, arg) : Component.translatable(key);
    }

    public static GameType getConfiguredGameType() {
        GameType gt = GameType.byName(PartyConfigData.get().gameMode, GameType.SURVIVAL);
        return gt == null ? GameType.SURVIVAL : gt;
    }

    public static void startOrCopyParty(Runnable onStateChange) {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null) {
            HostRelayClient.setError("ninjakolab.host.err.singleplayer_only", null);
            if (onStateChange != null) onStateChange.run();
            return;
        }

        PartyConfigData cfg = PartyConfigData.get();
        if (cfg.passwordEnabled && cfg.effectivePassword().isEmpty()) {
            HostRelayClient.setError("ninjakolab.host.err.password_empty", null);
            if (onStateChange != null) onStateChange.run();
            return;
        }
        cfg.save();

        mc.execute(() -> {
            int port = ensureServerPublishedAndConfigured(mc, server, cfg);
            if (port <= 0) {
                HostRelayClient.setError("ninjakolab.host.err.local_port", null);
                if (onStateChange != null) onStateChange.run();
                return;
            }

            if (HostRelayClient.isHosting()) {
                pushUpdatedHostInfo();
                copyAndAnnounceCode(mc, HostRelayClient.getActiveCode(), false);
                if (onStateChange != null) onStateChange.run();
                return;
            }

            HostRelayClient.startSession(port, new HostRelayClient.Callbacks() {
                @Override
                public boolean isServerRunning() {
                    IntegratedServer s = Minecraft.getInstance().getSingleplayerServer();
                    return s != null && s.isRunning();
                }

                @Override
                public String buildHostInfoJson() {
                    return buildCurrentHostInfoJson();
                }

                @Override
                public void onOpened(String code) {
                    mc.execute(() -> {
                        copyAndAnnounceCode(mc, code, true);
                        if (onStateChange != null) onStateChange.run();
                    });
                }

                @Override
                public void onError(String errorKey, String errorArg) {
                    if (onStateChange != null) mc.execute(onStateChange);
                }

                @Override
                public void onConnectionLost() {
                    mc.execute(() -> {
                        MutableComponent prefix = Component.literal("[NinjaKolab] ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
                        Mc26VersionCompat.addClientSystemMessage(mc, prefix.append(
                                Component.translatable("ninjakolab.chat.party_lost").withStyle(ChatFormatting.RED)
                        ));
                        if (onStateChange != null) onStateChange.run();
                    });
                }

                @Override
                public void kickAllRemotePlayers() {
                    kickRemotePlayersOnServer(Component.translatable("ninjakolab.disconnect.party_closed"));
                }

                @Override
                public AdminProtocol.Ack onAdminCommand(AdminProtocol.Command command) {
                    return handleAdminCommand(command, onStateChange);
                }
            });
            if (onStateChange != null) onStateChange.run();
        });
    }

    public static void applyLiveSettingsToServer() {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null) return;
        applyServerSettings(mc, server, PartyConfigData.get(), false);
        if (HostRelayClient.isHosting()) {
            pushUpdatedHostInfo();
        }
    }

    public static void pushUpdatedHostInfo() {
        HostRelayClient.pushHostInfo(PartySessionManager::buildCurrentHostInfoJson);
    }

    public static void stopParty(boolean notifyChat) {
        boolean wasActive = HostRelayClient.stopSession(
                () -> kickRemotePlayersOnServer(Component.translatable("ninjakolab.disconnect.party_closed"))
        );
        if (notifyChat && wasActive) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                MutableComponent prefix = Component.literal("[NinjaKolab] ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
                Mc26VersionCompat.addClientSystemMessage(mc, prefix.append(
                        Component.translatable("ninjakolab.chat.party_closed").withStyle(ChatFormatting.RED)
                ));
            });
        }
    }

    private static void kickRemotePlayersOnServer(Component reason) {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        if (server != null && server.isRunning()) {
            server.execute(() -> {
                List<ServerPlayer> snapshot = new ArrayList<>(server.getPlayerList().getPlayers());
                for (ServerPlayer player : snapshot) {
                    if (!server.isSingleplayerOwner(new NameAndId(player.getGameProfile()))) {
                        player.connection.disconnect(reason);
                    }
                }
            });
        }
    }

    private static AdminProtocol.Ack handleAdminCommand(AdminProtocol.Command cmd, Runnable onStateChange) {
        if (cmd == null || cmd.action() == null) {
            return new AdminProtocol.Ack("", false, "Invalid command");
        }
        String id = cmd.id() != null ? cmd.id() : "";
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null || !server.isRunning()) {
            return new AdminProtocol.Ack(id, false, "Integrated server is not running");
        }

        String action = cmd.action().toLowerCase(Locale.ROOT);
        switch (action) {
            case "close" -> {
                String customReason = cmd.reason() != null ? cmd.reason().trim() : "";
                Component disconnectMsg = customReason.isEmpty()
                        ? Component.translatable("ninjakolab.disconnect.closed_by_admin")
                        : Component.literal(customReason);
                mc.execute(() -> {
                    MutableComponent prefix = Component.literal("[NinjaKolab] ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
                    Mc26VersionCompat.addClientSystemMessage(mc, prefix.append(
                            Component.translatable("ninjakolab.chat.closed_by_admin").withStyle(ChatFormatting.RED)
                    ));
                    if (onStateChange != null) onStateChange.run();
                });
                new Thread(() -> {
                    try {
                        Thread.sleep(80);
                    } catch (InterruptedException ignored) {
                    }
                    HostRelayClient.stopSession(() -> kickRemotePlayersOnServer(disconnectMsg));
                }, "NinjaKolab-AdminClose").start();
                return new AdminProtocol.Ack(id, true, "Party closed");
            }
            case "settings" -> {
                PartyConfigData cfg = PartyConfigData.get();
                if (cmd.gameMode() != null && !cmd.gameMode().isBlank()) {
                    GameType parsed = GameType.byName(cmd.gameMode().toLowerCase(Locale.ROOT), null);
                    if (parsed != null) cfg.gameMode = parsed.getName();
                }
                if (cmd.allowCheats() != null) cfg.allowCheats = cmd.allowCheats();
                if (cmd.pvpEnabled() != null) cfg.pvpEnabled = cmd.pvpEnabled();
                if (cmd.authMode() != null && !cmd.authMode().isBlank()) {
                    try {
                        cfg.setAuthMode(PartyConfigData.AuthMode.valueOf(cmd.authMode().toUpperCase(Locale.ROOT)));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                if (cmd.maxPlayers() != null) {
                    cfg.maxPlayers = Math.max(2, Math.min(32, cmd.maxPlayers()));
                }
                if (cmd.motd() != null) {
                    String m = cmd.motd().trim();
                    cfg.motd = m.length() > 48 ? m.substring(0, 48) : m;
                }
                if (cmd.passwordEnabled() != null) {
                    cfg.passwordEnabled = cmd.passwordEnabled();
                }
                if (cmd.roomPassword() != null) {
                    String pw = cmd.roomPassword().replace("\r", "").replace("\n", "").trim();
                    cfg.roomPassword = pw.length() > 32 ? pw.substring(0, 32) : pw;
                }
                cfg.save();

                boolean includeOwner = Boolean.TRUE.equals(cmd.applyGameModeToAll());
                applyServerSettings(mc, server, cfg, includeOwner);
                mc.execute(() -> {
                    MutableComponent prefix = Component.literal("[NinjaKolab] ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
                    Mc26VersionCompat.addClientSystemMessage(mc, prefix.append(
                            Component.translatable("ninjakolab.chat.settings_by_admin").withStyle(ChatFormatting.AQUA)
                    ));
                    if (onStateChange != null) onStateChange.run();
                });
                pushUpdatedHostInfo();
                return new AdminProtocol.Ack(id, true, "Settings updated");
            }
            case "kick" -> {
                String target = cmd.target() != null ? cmd.target().trim() : "";
                if (target.isEmpty()) return new AdminProtocol.Ack(id, false, "Missing target player");
                String reason = cmd.reason() != null ? cmd.reason().trim() : "";
                Component msg = reason.isEmpty()
                        ? Component.translatable("ninjakolab.disconnect.kicked_by_admin_default")
                        : Component.translatable("ninjakolab.disconnect.kicked_by_admin", reason);
                try {
                    AdminProtocol.Ack ack = server.submit(() -> {
                        ServerPlayer found = findPlayer(server, target);
                        if (found == null) {
                            return new AdminProtocol.Ack(id, false, "Player not found: " + target);
                        }
                        if (server.isSingleplayerOwner(new NameAndId(found.getGameProfile()))) {
                            return new AdminProtocol.Ack(id, false, "Cannot kick the host player; close the room instead");
                        }
                        String name = found.getGameProfile().name();
                        found.connection.disconnect(msg);
                        return new AdminProtocol.Ack(id, true, "Kicked " + name);
                    }).get(5, TimeUnit.SECONDS);
                    pushUpdatedHostInfo();
                    return ack;
                } catch (Exception e) {
                    return new AdminProtocol.Ack(id, false, "Failed to kick player");
                }
            }
            case "kick_all" -> {
                String reason = cmd.reason() != null ? cmd.reason().trim() : "";
                Component msg = reason.isEmpty()
                        ? Component.translatable("ninjakolab.disconnect.kicked_by_admin_default")
                        : Component.translatable("ninjakolab.disconnect.kicked_by_admin", reason);
                try {
                    int count = server.submit(() -> {
                        int kicked = 0;
                        for (ServerPlayer player : new ArrayList<>(server.getPlayerList().getPlayers())) {
                            if (!server.isSingleplayerOwner(new NameAndId(player.getGameProfile()))) {
                                player.connection.disconnect(msg);
                                kicked++;
                            }
                        }
                        return kicked;
                    }).get(5, TimeUnit.SECONDS);
                    pushUpdatedHostInfo();
                    return new AdminProtocol.Ack(id, true, "Kicked " + count + " remote player(s)");
                } catch (Exception e) {
                    return new AdminProtocol.Ack(id, false, "Failed to kick players");
                }
            }
            case "player_gamemode" -> {
                String target = cmd.target() != null ? cmd.target().trim() : "";
                GameType gt = cmd.gameMode() != null
                        ? GameType.byName(cmd.gameMode().toLowerCase(Locale.ROOT), null) : null;
                if (target.isEmpty() || gt == null) {
                    return new AdminProtocol.Ack(id, false, "Invalid target or gameMode");
                }
                try {
                    AdminProtocol.Ack ack = server.submit(() -> {
                        ServerPlayer found = findPlayer(server, target);
                        if (found == null) {
                            return new AdminProtocol.Ack(id, false, "Player not found: " + target);
                        }
                        found.setGameMode(gt);
                        return new AdminProtocol.Ack(id, true, "Set " + found.getGameProfile().name() + " to " + gt.getName());
                    }).get(5, TimeUnit.SECONDS);
                    pushUpdatedHostInfo();
                    return ack;
                } catch (Exception e) {
                    return new AdminProtocol.Ack(id, false, "Failed to change player game mode");
                }
            }
            case "command" -> {
                String raw = cmd.command() != null ? cmd.command().trim() : "";
                if (raw.startsWith("/")) raw = raw.substring(1).trim();
                if (raw.isEmpty()) return new AdminProtocol.Ack(id, false, "Empty command");
                final String finalCmd = raw;
                try {
                    server.submit(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), finalCmd))
                            .get(5, TimeUnit.SECONDS);
                    pushUpdatedHostInfo();
                    return new AdminProtocol.Ack(id, true, "Executed /" + finalCmd);
                } catch (Exception e) {
                    return new AdminProtocol.Ack(id, false, "Command failed: " + e.getMessage());
                }
            }
            case "say" -> {
                String text = cmd.message() != null ? cmd.message().trim() : "";
                if (text.isEmpty()) return new AdminProtocol.Ack(id, false, "Empty message");
                MutableComponent broadcast = Component.literal("[Relay Admin] ")
                        .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                        .append(Component.literal(text).withStyle(ChatFormatting.WHITE));
                try {
                    server.submit(() -> server.getPlayerList().broadcastSystemMessage(broadcast, false))
                            .get(5, TimeUnit.SECONDS);
                    return new AdminProtocol.Ack(id, true, "Announcement sent");
                } catch (Exception e) {
                    return new AdminProtocol.Ack(id, false, "Failed to send message");
                }
            }
            default -> {
                return new AdminProtocol.Ack(id, false, "Unknown admin action: " + action);
            }
        }
    }

    private static ServerPlayer findPlayer(IntegratedServer server, String target) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.getUUID().toString().equalsIgnoreCase(target)
                    || p.getGameProfile().name().equalsIgnoreCase(target)) {
                return p;
            }
        }
        return null;
    }

    private static int ensureServerPublishedAndConfigured(Minecraft mc, IntegratedServer server, PartyConfigData cfg) {
        int port;
        if (!server.isPublished()) {
            port = HttpUtil.getAvailablePort();
            if (!Mc26VersionCompat.publish(server, getConfiguredGameType(), cfg.allowCheats, port)) {
                return -1;
            }
        } else {
            port = server.getPort();
        }
        applyServerSettings(mc, server, cfg, false);
        return port;
    }

    private static void applyServerSettings(Minecraft mc, IntegratedServer server, PartyConfigData cfg, boolean includeOwnerGameMode) {
        GameType gt = getConfiguredGameType();
        String hostName = mc.getUser().getName();
        String motd = (cfg.motd == null || cfg.motd.isBlank()) ? (hostName + "'s Party") : cfg.motd.trim();

        server.setMotd(motd);
        server.setUsesAuthentication(cfg.getAuthMode() != PartyConfigData.AuthMode.CRACKED);

        server.execute(() -> {
            server.getGameRules().set(GameRules.PVP, cfg.pvpEnabled, server);
            Mc26VersionCompat.applyAllowCheats(server, cfg.allowCheats);
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                server.getCommands().sendCommands(player);
                boolean isOwner = server.isSingleplayerOwner(new NameAndId(player.getGameProfile()));
                if ((includeOwnerGameMode || !isOwner) && player.gameMode() != gt) {
                    player.setGameMode(gt);
                }
            }
        });
    }

    private static List<ModSnapshot.PlayerEntry> capturePlayersSnapshot(
            IntegratedServer server,
            boolean hostPremium
    ) {
        try {
            if (server.isSameThread()) {
                return buildPlayersList(server, hostPremium);
            }
            return server.submit(() -> buildPlayersList(server, hostPremium)).get(2, TimeUnit.SECONDS);
        } catch (Exception e) {
            return buildPlayersList(server, hostPremium);
        }
    }

    private static List<ModSnapshot.PlayerEntry> buildPlayersList(IntegratedServer server, boolean hostPremium) {
        List<ModSnapshot.PlayerEntry> list = new ArrayList<>();
        List<ServerPlayer> players = new ArrayList<>(server.getPlayerList().getPlayers());
        for (ServerPlayer player : players) {
            if (player == null) continue;
            String name = player.getGameProfile().name();
            UUID uuid = player.getUUID();
            boolean owner = server.isSingleplayerOwner(new NameAndId(player.getGameProfile()));
            boolean premium = owner ? hostPremium : ModSnapshot.isRemotePlayerPremium(name, uuid);
            GameType gt = player.gameMode();
            String gm = gt != null ? gt.getName() : "survival";
            int ping = owner
                    ? PingStore.getHostRelayPingMs()
                    : PingTracker.getPlayerPingMs(uuid);
            if (!owner && ping <= 0 && player.connection != null) {
                ping = player.connection.latency();
            }
            list.add(new ModSnapshot.PlayerEntry(name, uuid.toString(), premium, owner, gm, ping));
        }
        return list;
    }

    private static String buildCurrentHostInfoJson() {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null) return null;
        PartyConfigData cfg = PartyConfigData.get();
        String hostName = mc.getUser().getName();
        UUID hostProfileId = mc.getUser().getProfileId();
        boolean hostPremium = ModSnapshot.isHostLikelyPremium(hostName, hostProfileId, mc.getUser().getAccessToken());
        String motd = (cfg.motd == null || cfg.motd.isBlank()) ? (hostName + "'s Party") : cfg.motd.trim();
        List<ModSnapshot.PlayerEntry> players = capturePlayersSnapshot(server, hostPremium);
        int online = Math.max(1, players.isEmpty() ? server.getPlayerCount() : players.size());
        String mcVersion = SharedConstants.getCurrentVersion().name();
        PlatformBridge bridge = NinjaKolabPlatform.get();
        List<ModSnapshot.ModEntry> mods = bridge != null ? bridge.collectInstalledMods() : List.of();
        String loader = bridge != null ? bridge.getLoaderName() : "Unknown";
        int voicePort = VoiceChatBridge.detectLocalVoicePort(server.getPort());
        ModSnapshot.HostInfo info = new ModSnapshot.HostInfo(
                hostName,
                motd,
                mcVersion,
                cfg.getAuthMode().name(),
                online,
                cfg.maxPlayers,
                mods,
                loader,
                hostPremium,
                hostProfileId != null ? hostProfileId.toString() : "",
                cfg.gameMode,
                cfg.allowCheats,
                cfg.pvpEnabled,
                players,
                cfg.hasActivePassword(),
                cfg.effectivePassword(),
                voicePort
        );
        return ModSnapshot.toJson(info);
    }

    public static void copyAndAnnounceCode(Minecraft mc, String code, boolean newlyOpened) {
        if (code == null || code.isBlank()) return;
        mc.keyboardHandler.setClipboard(code);

        MutableComponent codeChip = Component.literal("[" + code + "]")
                .withStyle(Style.EMPTY
                        .withColor(ChatFormatting.AQUA)
                        .withBold(true)
                        .withClickEvent(new ClickEvent.CopyToClipboard(code))
                        .withHoverEvent(new HoverEvent.ShowText(
                                Component.translatable("ninjakolab.chat.click_to_copy", code).withStyle(ChatFormatting.YELLOW)
                        )));

        MutableComponent prefix = Component.literal("[NinjaKolab] ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
        MutableComponent msg = prefix.copy().append(
                Component.translatable(
                        newlyOpened ? "ninjakolab.chat.party_opened" : "ninjakolab.chat.party_updated",
                        codeChip
                ).withStyle(ChatFormatting.GREEN)
        );
        MutableComponent clipMsg = prefix.copy().append(
                Component.translatable("ninjakolab.chat.copied_clipboard", code).withStyle(ChatFormatting.YELLOW)
        );

        Mc26VersionCompat.addClientSystemMessage(mc, msg);
        Mc26VersionCompat.addClientSystemMessage(mc, clipMsg);
    }
}
