package com.ninjakong.ninjakolab.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * Persistent gameplay settings for hosting a Party Code (saved in config/ninjakolab.json).
 * Pure Java 17 — shared across all loaders and Minecraft versions.
 * No server IPs, ports, or Party Codes are stored here.
 */
public final class PartyConfigData {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile Supplier<Path> configDirSupplier = () -> Path.of("config");
    private static PartyConfigData instance;

    public enum AuthMode {
        BOTH("ninjakolab.auth.both"),       // Premium + Cracked
        CRACKED("ninjakolab.auth.cracked"), // Offline / Cracked
        PREMIUM("ninjakolab.auth.premium"); // Premium Only

        private final String translationKey;

        AuthMode(String translationKey) {
            this.translationKey = translationKey;
        }

        public String translationKey() {
            return translationKey;
        }

        public AuthMode next() {
            AuthMode[] v = values();
            return v[(ordinal() + 1) % v.length];
        }
    }

    public String gameMode = "survival";
    public boolean allowCheats = false;
    public String authMode = AuthMode.BOTH.name();
    public boolean pvpEnabled = true;
    public int maxPlayers = 8;
    public String motd = "";
    public boolean passwordEnabled = false;
    public String roomPassword = "";

    public boolean hasActivePassword() {
        return passwordEnabled && roomPassword != null && !roomPassword.trim().isEmpty();
    }

    public String effectivePassword() {
        return hasActivePassword() ? roomPassword.trim() : "";
    }

    public static void setConfigDirSupplier(Supplier<Path> supplier) {
        if (supplier != null) {
            configDirSupplier = supplier;
        }
    }

    public static synchronized PartyConfigData get() {
        if (instance == null) {
            instance = load();
        }
        return instance;
    }

    public AuthMode getAuthMode() {
        try {
            return AuthMode.valueOf(authMode);
        } catch (Exception e) {
            return AuthMode.BOTH;
        }
    }

    public void setAuthMode(AuthMode mode) {
        this.authMode = mode.name();
    }

    public synchronized void save() {
        sanitize();
        Path file = configFile();
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                GSON.toJson(this, w);
            }
        } catch (IOException ignored) {
        }
    }

    private void sanitize() {
        if (gameMode == null || gameMode.isBlank()) gameMode = "survival";
        if (maxPlayers < 2) maxPlayers = 2;
        if (maxPlayers > 32) maxPlayers = 32;
        if (motd == null) motd = "";
        if (roomPassword == null) {
            roomPassword = "";
        } else {
            roomPassword = roomPassword.replace("\r", "").replace("\n", "");
            if (roomPassword.length() > 32) roomPassword = roomPassword.substring(0, 32);
        }
    }

    private static PartyConfigData load() {
        Path file = configFile();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                PartyConfigData cfg = GSON.fromJson(r, PartyConfigData.class);
                if (cfg != null) {
                    cfg.sanitize();
                    cfg.save(); // rewrite cleanly without any legacy IP/code fields
                    return cfg;
                }
            } catch (Exception ignored) {
            }
        }
        PartyConfigData cfg = new PartyConfigData();
        cfg.sanitize();
        cfg.save();
        return cfg;
    }

    private static Path configFile() {
        return configDirSupplier.get().resolve("ninjakolab.json");
    }
}
