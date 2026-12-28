package com.ninjakong.ninjakolab.core;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Zero-dependency optional reflection bridge for henkelmax's Simple Voice Chat mod.
 * Works identically across Forge, NeoForge, and Fabric (Minecraft 1.20.1 through 26.3)
 * and safely returns false / 0 when Simple Voice Chat is not installed.
 */
public final class VoiceChatBridge {
    private static final String VOICECHAT_CLASS = "de.maxhenkel.voicechat.Voicechat";
    private static volatile Boolean installedCache;

    private VoiceChatBridge() {
    }

    /** Returns true if Simple Voice Chat is present on the classpath. */
    public static boolean isVoiceChatInstalled() {
        Boolean cached = installedCache;
        if (cached != null) return cached;
        boolean found;
        try {
            Class.forName(VOICECHAT_CLASS, false, VoiceChatBridge.class.getClassLoader());
            found = true;
        } catch (Throwable ignored) {
            found = false;
        }
        installedCache = found;
        return found;
    }

    /**
     * Detects the live UDP port bound by Simple Voice Chat's integrated server on the Host.
     *
     * @param fallbackLanPort the Minecraft LAN TCP port (used if SVC server exists and is transitioning)
     * @return the active UDP port (1..65535), or 0 if Simple Voice Chat server is absent or disabled
     */
    public static int detectLocalVoicePort(int fallbackLanPort) {
        if (!isVoiceChatInstalled()) return 0;
        try {
            Class<?> vcClass = Class.forName(VOICECHAT_CLASS);
            Field serverField = vcClass.getField("SERVER");
            Object serverEvents = serverField.get(null);
            if (serverEvents == null) return 0;
            Method getServer = serverEvents.getClass().getMethod("getServer");
            Object vcServer = getServer.invoke(serverEvents);
            if (vcServer == null) return 0;
            Method getPort = vcServer.getClass().getMethod("getPort");
            Object portObj = getPort.invoke(vcServer);
            if (portObj instanceof Number n) {
                int port = n.intValue();
                if (port > 0 && port <= 65535) {
                    return port;
                }
            }
            return (fallbackLanPort > 0 && fallbackLanPort <= 65535) ? fallbackLanPort : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }
}
