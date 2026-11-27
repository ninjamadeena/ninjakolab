package com.ninjakong.ninjakolab.relay;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tiny helper to pull a couple of fields out of the host info JSON for log lines (no JSON lib needed). */
final class HostInfoPeek {
    private static final Pattern HOST = Pattern.compile("\"host\"\\s*:\\s*\"([^\"]{0,32})\"");
    private static final Pattern MC = Pattern.compile("\"mc\"\\s*:\\s*\"([^\"]{0,16})\"");
    private static final Pattern MOD_ID = Pattern.compile("\"id\"\\s*:");

    private HostInfoPeek() {
    }

    static String describe(String json) {
        if (json == null) return "?";
        String host = find(HOST, json);
        String mc = find(MC, json);
        int mods = 0;
        Matcher m = MOD_ID.matcher(json);
        while (m.find()) mods++;
        return "host=" + host + ", mc=" + mc + ", mods=" + mods;
    }

    private static String find(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : "?";
    }
}
