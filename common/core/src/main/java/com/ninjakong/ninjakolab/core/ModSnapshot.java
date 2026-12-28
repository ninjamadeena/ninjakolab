package com.ninjakong.ninjakolab.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Pure Java 17 mod-list model and comparator shared across Forge, NeoForge, and Fabric.
 * Ignores client-only mods on either side and built-in loader/runtime containers.
 */
public final class ModSnapshot {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /** Built-in container / loader IDs excluded from mod-mismatch checks. */
    public static final Set<String> BUILTIN_MOD_IDS = Set.of(
            "minecraft", "java", "forge", "neoforge", "fml",
            "fabricloader", "fabric", "fabric-api", "mixinextras"
    );

    /** Known client-only utility mods that never require a server counterpart. */
    public static final Set<String> KNOWN_CLIENT_ONLY_MODS = Set.of(
            "sodium", "embeddium", "rubidium", "iris", "oculus", "immediatelyfast",
            "entityculling", "moreculling", "reeses_sodium_options", "sodium-extra",
            "sodium_extra", "embeddium_extra", "dynamiclights", "lambdynlights",
            "ryoamiclights", "appleskin", "mousetweaks", "controlling", "searchables",
            "betterf3", "chat_heads", "skinlayers3d", "3dskinlayers", "notenoughanimations",
            "visuality", "fallingleaves", "particular", "sound_physics_remastered",
            "presencefootsteps", "ambientsounds", "toastcontrol", "blur",
            "legendarytooltips", "iceberg", "prism", "xaerominimap", "xaeroworldmap",
            "zoomify", "ok_zoomer", "freecam", "bobby", "continuity", "polytone",
            "entity_model_features", "entity_texture_features", "emf", "etf",
            "citresewn", "cleanview", "gammautils", "fullbright", "modmenu",
            "catalogue", "configured", "cherishedworlds", "worldplaytime",
            "ebe", "enhancedblockentities", "farsight", "extremesoundmuffler",
            "cloth-config", "cloth-config2", "placeholder-api", "yet_another_config_lib_v3"
    );

    private ModSnapshot() {
    }

    public record ModEntry(String id, String name, String version, boolean clientOnly) {
    }

    public record PlayerEntry(
            String name,
            String uuid,
            boolean premium,
            boolean owner,
            String gameMode,
            int pingMs
    ) {
    }

    public record HostInfo(
            String host,
            String motd,
            String mc,
            String authMode,
            int onlinePlayers,
            int maxPlayers,
            List<ModEntry> mods,
            String loader,
            Boolean hostPremium,
            String hostUuid,
            String gameMode,
            Boolean allowCheats,
            Boolean pvpEnabled,
            List<PlayerEntry> players,
            Boolean hasPassword,
            String roomPassword,
            Integer voicePort
    ) {
        public HostInfo(
                String host,
                String motd,
                String mc,
                String authMode,
                int onlinePlayers,
                int maxPlayers,
                List<ModEntry> mods
        ) {
            this(host, motd, mc, authMode, onlinePlayers, maxPlayers, mods,
                    null, null, null, null, null, null, null, false, null, 0);
        }

        public HostInfo(
                String host,
                String motd,
                String mc,
                String authMode,
                int onlinePlayers,
                int maxPlayers,
                List<ModEntry> mods,
                String loader,
                Boolean hostPremium,
                String hostUuid,
                String gameMode,
                Boolean allowCheats,
                Boolean pvpEnabled,
                List<PlayerEntry> players,
                Boolean hasPassword,
                String roomPassword
        ) {
            this(host, motd, mc, authMode, onlinePlayers, maxPlayers, mods,
                    loader, hostPremium, hostUuid, gameMode, allowCheats, pvpEnabled,
                    players, hasPassword, roomPassword, 0);
        }

        public boolean isPasswordProtected() {
            return Boolean.TRUE.equals(hasPassword);
        }

        public int safeVoicePort() {
            return voicePort != null && voicePort > 0 && voicePort <= 65535 ? voicePort : 0;
        }
    }

    /** Standard Minecraft offline player UUID algorithm: UUIDv3("OfflinePlayer:" + name). */
    public static UUID offlineUuid(String playerName) {
        String safe = playerName == null ? "" : playerName;
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + safe).getBytes(StandardCharsets.UTF_8));
    }

    /** Returns true if a remote player's UUID does not match Minecraft's deterministic OfflinePlayer UUID. */
    public static boolean isRemotePlayerPremium(String playerName, UUID uuid) {
        if (uuid == null || playerName == null || playerName.isBlank()) return false;
        return !offlineUuid(playerName).equals(uuid);
    }

    /** Returns true if the local host session has a non-offline access token and a non-offline UUID. */
    public static boolean isHostLikelyPremium(String hostName, UUID profileId, String accessToken) {
        if (profileId == null || hostName == null || hostName.isBlank()) return false;
        if (offlineUuid(hostName).equals(profileId)) return false;
        if (accessToken == null || accessToken.isBlank()) return false;
        String t = accessToken.trim();
        if (t.length() < 16) return false;
        if ("0".equals(t) || "null".equalsIgnoreCase(t) || "offline".equalsIgnoreCase(t)
                || "legacy".equalsIgnoreCase(t) || "invalid".equalsIgnoreCase(t)) {
            return false;
        }
        return true;
    }

    public record VersionDiff(
            String id,
            String name,
            String hostVersion,
            String clientVersion
    ) {
    }

    public record ModCheckResult(
            boolean compatible,
            boolean mcMismatch,
            String hostMc,
            String clientMc,
            List<ModEntry> missingOnClient,
            List<VersionDiff> versionMismatches,
            List<ModEntry> extraRequiredOnClient,
            List<ModEntry> ignoredClientOnly
    ) {
    }

    public static String toJson(HostInfo info) {
        return GSON.toJson(info);
    }

    public static HostInfo fromJson(String json) {
        return GSON.fromJson(json, HostInfo.class);
    }

    public static boolean isBuiltin(String modId) {
        if (modId == null) return true;
        return BUILTIN_MOD_IDS.contains(modId.toLowerCase(Locale.ROOT));
    }

    public static boolean isKnownClientOnly(String modId) {
        if (modId == null) return false;
        return KNOWN_CLIENT_ONLY_MODS.contains(modId.toLowerCase(Locale.ROOT));
    }

    /**
     * Compares the host's mod snapshot with the local client's installed mods.
     * Client-only mods on either side are allowed and recorded in {@link ModCheckResult#ignoredClientOnly()}.
     */
    public static ModCheckResult compare(HostInfo hostInfo, String localMc, List<ModEntry> localMods) {
        String hostMc = hostInfo != null && hostInfo.mc() != null ? hostInfo.mc() : localMc;
        boolean mcMismatch = !Objects.equals(localMc, hostMc);

        Map<String, ModEntry> localById = new LinkedHashMap<>();
        if (localMods != null) {
            for (ModEntry m : localMods) {
                if (m != null && m.id() != null && !isBuiltin(m.id())) {
                    localById.put(m.id(), m);
                }
            }
        }

        Map<String, ModEntry> hostById = new LinkedHashMap<>();
        if (hostInfo != null && hostInfo.mods() != null) {
            for (ModEntry m : hostInfo.mods()) {
                if (m != null && m.id() != null && !isBuiltin(m.id())) {
                    hostById.put(m.id(), m);
                }
            }
        }

        List<ModEntry> missingOnClient = new ArrayList<>();
        List<VersionDiff> versionMismatches = new ArrayList<>();
        List<ModEntry> extraRequiredOnClient = new ArrayList<>();
        List<ModEntry> ignoredClientOnly = new ArrayList<>();

        for (ModEntry hostMod : hostById.values()) {
            ModEntry localMod = localById.get(hostMod.id());
            boolean effectiveClientOnly = hostMod.clientOnly()
                    || (localMod != null && localMod.clientOnly())
                    || isKnownClientOnly(hostMod.id());

            if (localMod == null) {
                if (effectiveClientOnly) {
                    ignoredClientOnly.add(hostMod);
                } else {
                    missingOnClient.add(hostMod);
                }
            } else if (!Objects.equals(hostMod.version(), localMod.version())) {
                if (effectiveClientOnly) {
                    ignoredClientOnly.add(localMod);
                } else {
                    versionMismatches.add(new VersionDiff(
                            hostMod.id(),
                            hostMod.name() != null ? hostMod.name() : hostMod.id(),
                            hostMod.version(),
                            localMod.version()
                    ));
                }
            }
        }

        for (ModEntry localMod : localById.values()) {
            if (!hostById.containsKey(localMod.id())) {
                if (localMod.clientOnly() || isKnownClientOnly(localMod.id())) {
                    ignoredClientOnly.add(localMod);
                } else {
                    extraRequiredOnClient.add(localMod);
                }
            }
        }

        boolean compatible = !mcMismatch
                && missingOnClient.isEmpty()
                && versionMismatches.isEmpty()
                && extraRequiredOnClient.isEmpty();

        return new ModCheckResult(
                compatible,
                mcMismatch,
                hostMc,
                localMc,
                missingOnClient,
                versionMismatches,
                extraRequiredOnClient,
                ignoredClientOnly
        );
    }
}
