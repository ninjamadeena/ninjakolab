package com.ninjakong.ninjakolab.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Pure Java 17 JSON payload models for Relay Admin -> Host remote control commands.
 * Sent over the existing host control socket as single frames ("ADMIN <json>" / "ADMIN_ACK <json>")
 * so older hosts that do not recognize "ADMIN " safely ignore them without desynchronizing the stream.
 */
public final class AdminProtocol {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private AdminProtocol() {
    }

    public record Command(
            String id,
            String action,
            String target,
            String reason,
            String gameMode,
            Boolean allowCheats,
            Boolean pvpEnabled,
            String authMode,
            Integer maxPlayers,
            String motd,
            Boolean applyGameModeToAll,
            String command,
            String message,
            Boolean passwordEnabled,
            String roomPassword
    ) {
    }

    public record Ack(
            String id,
            boolean ok,
            String message
    ) {
    }

    public static Command parseCommand(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return GSON.fromJson(json, Command.class);
        } catch (Exception e) {
            return null;
        }
    }

    public static String toJson(Ack ack) {
        return GSON.toJson(ack);
    }
}
