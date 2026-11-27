package com.ninjakong.ninjakolab.relay;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Smart single-agent ngrok manager for the NinjaKolab Relay Admin Web Dashboard.
 * <p>
 * Behavior:
 * <ol>
 *   <li><b>Existing ngrok agent already running</b> (e.g. started by another app like Python on
 *       {@code 127.0.0.1:4040}): reuses that SAME single agent and dynamically creates a dedicated
 *       new Endpoint ({@code POST /api/tunnels}, name {@code ninjakolab-admin}) pointing to
 *       {@code http://127.0.0.1:<adminPort>}. Never hijacks another app's URL, and on shutdown sends
 *       {@code DELETE /api/tunnels/ninjakolab-admin} leaving the other app untouched.</li>
 *   <li><b>No ngrok agent running yet</b>: launches a single ngrok agent on {@code 127.0.0.1:4040}
 *       together with the Admin Endpoint {@code http://127.0.0.1:<adminPort>} using the provided
 *       token ({@code --ngrok-token} / {@code NGROK_AUTHTOKEN} / {@code data/ngrok.token}) or the
 *       user's existing default ngrok config if present.</li>
 * </ol>
 */
final class NgrokManager {
    static final String TUNNEL_NAME = "ninjakolab-admin";
    static final int DEFAULT_AGENT_API_PORT = 4040;

    private final int adminPort;
    private final int agentApiPort;
    private final String token;
    private final String domain;
    private final Path dataDir;
    private final boolean disabled;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    private final ScheduledExecutorService monitor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "relay-ngrok");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean running;
    private volatile Process ownedAgentProcess;
    private volatile boolean attachedToExternalAgent;
    private volatile boolean agentLaunchInFlight;
    private volatile String publicUrl = "";
    private volatile String lastError = "";
    private volatile boolean loggedNoConfigHint;

    NgrokManager(int adminPort, String token, String domain, Path dataDir, boolean disabled) {
        this(adminPort, DEFAULT_AGENT_API_PORT, token, domain, dataDir, disabled);
    }

    NgrokManager(int adminPort, int agentApiPort, String token, String domain, Path dataDir, boolean disabled) {
        this.adminPort = adminPort;
        this.agentApiPort = agentApiPort > 0 ? agentApiPort : DEFAULT_AGENT_API_PORT;
        this.token = token != null ? token.trim() : "";
        this.domain = domain != null ? domain.trim() : "";
        this.dataDir = dataDir != null ? dataDir : Path.of("data");
        this.disabled = disabled;
    }

    void start() {
        if (disabled) {
            RelayServer.log("NGROK disabled (--no-ngrok)");
            return;
        }
        running = true;
        // Run initial check immediately on a virtual thread so startup doesn't block Relay accept loop
        Thread.ofVirtual().name("relay-ngrok-init").start(this::ensureEndpointReady);
        monitor.scheduleAtFixedRate(this::ensureEndpointReady, 5, 5, TimeUnit.SECONDS);
    }

    void stop() {
        running = false;
        monitor.shutdownNow();

        // If we created an endpoint on an external shared agent, delete ONLY our endpoint
        if (attachedToExternalAgent) {
            deleteTunnelQuietly(TUNNEL_NAME);
            attachedToExternalAgent = false;
        }

        // If we launched the agent ourselves, shut it down cleanly
        Process p = ownedAgentProcess;
        if (p != null && p.isAlive()) {
            p.destroy();
            try {
                if (!p.waitFor(3, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                }
            } catch (InterruptedException ignored) {
                p.destroyForcibly();
            }
        }
        ownedAgentProcess = null;
    }

    String getPublicUrl() {
        return publicUrl;
    }

    String getLastError() {
        return lastError;
    }

    boolean isActive() {
        return !publicUrl.isEmpty();
    }

    boolean isAttachedToExternalAgent() {
        return attachedToExternalAgent;
    }

    // ------------------------------------------------------------------ Core reconcile loop

    synchronized void ensureEndpointReady() {
        if (!running) return;

        // 1. Check if an ngrok agent is already reachable on 127.0.0.1:<agentApiPort>
        String tunnelsJson = fetchTunnelsJson();
        if (tunnelsJson != null) {
            // Agent is alive! Check if an endpoint targeting our adminPort already exists.
            String existing = extractMatchingHttpsUrl(tunnelsJson, adminPort);
            if (!existing.isEmpty()) {
                if (ownedAgentProcess == null || !ownedAgentProcess.isAlive()) {
                    attachedToExternalAgent = true;
                }
                updatePublicUrl(existing);
                return;
            }

            // If we did NOT spawn this agent, attach a brand-new Endpoint to this running agent!
            if (ownedAgentProcess == null || !ownedAgentProcess.isAlive()) {
                if (hasTunnelNamed(tunnelsJson, TUNNEL_NAME)) {
                    // Stale ninjakolab-admin pointing to another port -> clean it up first
                    deleteTunnelQuietly(TUNNEL_NAME);
                }
                String created = createEndpointOnRunningAgent();
                if (!created.isEmpty()) {
                    attachedToExternalAgent = true;
                    updatePublicUrl(created);
                }
                return;
            }
            // Otherwise our own spawned agent is still initializing its tunnel
            return;
        }

        // 2. No agent is reachable on 127.0.0.1:<agentApiPort>
        if (attachedToExternalAgent) {
            attachedToExternalAgent = false;
            publicUrl = "";
            RelayServer.log("NGROK shared agent on 127.0.0.1:" + agentApiPort + " stopped; will start a new agent if configured.");
        }

        if (ownedAgentProcess != null && ownedAgentProcess.isAlive()) {
            return; // Still starting up
        }
        if (agentLaunchInFlight) {
            return;
        }

        // Check if we have either an explicit/saved token OR an existing default ngrok config file
        Path defaultCfg = findDefaultNgrokConfig();
        if (token.isEmpty() && defaultCfg == null) {
            if (!loggedNoConfigHint) {
                loggedNoConfigHint = true;
                RelayServer.log("NGROK no running ngrok agent on 127.0.0.1:" + agentApiPort
                        + " and no token configured. Run once with --ngrok-token <TOKEN> to start ngrok + endpoint.");
            }
            return;
        }

        agentLaunchInFlight = true;
        Thread.ofVirtual().name("relay-ngrok-agent").start(() -> launchAgentAndEndpoint(defaultCfg));
    }

    // ------------------------------------------------------------------ Shared Agent REST API

    private String fetchTunnelsJson() {
        try {
            URI uri = URI.create("http://127.0.0.1:" + agentApiPort + "/api/tunnels");
            HttpRequest req = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return res.statusCode() == 200 ? res.body() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String createEndpointOnRunningAgent() {
        RelayServer.log("NGROK detected running ngrok agent on 127.0.0.1:" + agentApiPort
                + " — creating new endpoint '" + TUNNEL_NAME + "' -> http://127.0.0.1:" + adminPort);

        // Try v3 payload first (with schemes: ["https"]), fall back to universal payload without schemes if rejected
        HttpResponse<String> res = postCreateTunnel(true);
        if (res != null && res.statusCode() == 400) {
            String body = res.body() != null ? res.body() : "";
            if (body.contains("schemes") || body.contains("domain") || body.contains("unknown field")) {
                res = postCreateTunnel(false);
            }
        }
        if (res == null) {
            lastError = "Failed to contact ngrok agent API on 127.0.0.1:" + agentApiPort;
            return "";
        }

        if (res.statusCode() >= 200 && res.statusCode() < 300) {
            Map<String, Object> created = MiniJson.parseObject(res.body());
            String url = MiniJson.str(created, "public_url", "");
            if (url.startsWith("https://")) {
                return url;
            }
            // If agent returned http:// twin first, re-query GET /api/tunnels for the https:// URL
            String refreshed = fetchTunnelsJson();
            if (refreshed != null) {
                String httpsUrl = extractMatchingHttpsUrl(refreshed, adminPort);
                if (!httpsUrl.isEmpty()) return httpsUrl;
            }
            return url;
        }

        String errBody = res.body() != null ? res.body().replace("\n", " ").trim() : ("HTTP " + res.statusCode());
        if (errBody.length() > 240) errBody = errBody.substring(0, 240);
        if (!errBody.equals(lastError)) {
            lastError = "Cannot create endpoint on running ngrok agent: " + errBody;
            RelayServer.log("NGROK " + lastError);
        }
        return "";
    }

    private HttpResponse<String> postCreateTunnel(boolean includeSchemes) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("name", TUNNEL_NAME);
            body.put("proto", "http");
            body.put("addr", "http://127.0.0.1:" + adminPort);
            if (includeSchemes) {
                body.put("schemes", List.of("https"));
            }
            if (!domain.isEmpty()) {
                body.put("domain", domain);
            }

            URI uri = URI.create("http://127.0.0.1:" + agentApiPort + "/api/tunnels");
            HttpRequest req = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(6))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(MiniJson.stringify(body), StandardCharsets.UTF_8))
                    .build();
            return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private void deleteTunnelQuietly(String name) {
        try {
            URI uri = URI.create("http://127.0.0.1:" + agentApiPort + "/api/tunnels/" + name);
            HttpRequest req = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(2))
                    .DELETE()
                    .build();
            http.send(req, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ Launch Agent + Endpoint when none exists

    private void launchAgentAndEndpoint(Path defaultCfg) {
        try {
            String ngrokBin = findNgrokBinary();
            if (ngrokBin == null) {
                lastError = "ngrok binary not found in PATH (install ngrok first)";
                RelayServer.log("NGROK " + lastError);
                return;
            }

            List<String> cmd = new ArrayList<>();
            cmd.add(ngrokBin);
            cmd.add("http");
            cmd.add("http://127.0.0.1:" + adminPort);

            if (!token.isEmpty()) {
                // Use our own config with web_addr on agentApiPort (4040) so other apps can also share this agent!
                Path cfgFile = writeAgentConfig(dataDir, token, agentApiPort);
                cmd.add("--config");
                cmd.add(cfgFile.toAbsolutePath().toString());
            } else if (defaultCfg != null) {
                cmd.add("--config");
                cmd.add(defaultCfg.toAbsolutePath().toString());
            }

            if (!domain.isEmpty()) {
                cmd.add("--url=" + domain);
            }
            cmd.add("--log=stdout");

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            ownedAgentProcess = p;
            lastError = "";
            RelayServer.log("NGROK no existing agent found — started ngrok agent + endpoint -> http://127.0.0.1:" + adminPort
                    + (domain.isEmpty() ? "" : " (domain=" + domain + ")"));

            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.contains("url=https://")) {
                        int idx = line.indexOf("url=https://");
                        String extracted = line.substring(idx + 4).trim();
                        int sp = extracted.indexOf(' ');
                        if (sp > 0) extracted = extracted.substring(0, sp);
                        extracted = extracted.replace("\"", "");
                        updatePublicUrl(extracted);
                    } else if (line.contains("ERR_NGROK_108")) {
                        lastError = "ERR_NGROK_108: Another ngrok agent is using this token on another machine or port. "
                                + "If it runs on this VPS with a custom web_addr port, pass --ngrok-api-port <port>.";
                        RelayServer.log("NGROK " + lastError);
                    } else if (line.contains("ERR_NGROK_") || line.contains("lvl=eror")) {
                        lastError = line.length() > 220 ? line.substring(0, 220) : line;
                        RelayServer.log("NGROK " + lastError);
                    }
                }
            }

            int exit = p.waitFor();
            if (running) {
                publicUrl = "";
                RelayServer.log("NGROK agent exited (code " + exit + "); monitor will retry automatically.");
            }
        } catch (Exception e) {
            if (running) {
                lastError = "ngrok error: " + e.getMessage();
                RelayServer.log("NGROK " + lastError);
            }
        } finally {
            ownedAgentProcess = null;
            agentLaunchInFlight = false;
        }
    }

    // ------------------------------------------------------------------ Helpers

    /**
     * Parses ngrok's {@code /api/tunnels} JSON and returns an {@code https://} public URL
     * ONLY if the tunnel's {@code config.addr} actually targets {@code expectedPort}.
     */
    static String extractMatchingHttpsUrl(String tunnelsJson, int expectedPort) {
        Map<String, Object> root = MiniJson.parseObject(tunnelsJson);
        List<Object> tunnels = MiniJson.list(root, "tunnels");
        if (tunnels == null) return "";
        for (Object item : tunnels) {
            if (!(item instanceof Map<?, ?> raw)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> t = (Map<String, Object>) raw;
            String url = MiniJson.str(t, "public_url", "");
            if (!url.startsWith("https://")) continue;

            Object cfgObj = t.get("config");
            if (!(cfgObj instanceof Map<?, ?> rawCfg)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> cfg = (Map<String, Object>) rawCfg;
            String addr = MiniJson.str(cfg, "addr", "");
            if (addrMatchesPort(addr, expectedPort)) {
                return url;
            }
        }
        return "";
    }

    static boolean hasTunnelNamed(String tunnelsJson, String name) {
        Map<String, Object> root = MiniJson.parseObject(tunnelsJson);
        List<Object> tunnels = MiniJson.list(root, "tunnels");
        if (tunnels == null) return false;
        for (Object item : tunnels) {
            if (!(item instanceof Map<?, ?> raw)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> t = (Map<String, Object>) raw;
            if (name.equals(MiniJson.str(t, "name", ""))) return true;
        }
        return false;
    }

    static boolean addrMatchesPort(String addr, int expectedPort) {
        if (addr == null || addr.isBlank() || expectedPort <= 0) return false;
        String clean = addr.trim();
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        String portStr = String.valueOf(expectedPort);
        if (clean.equals(portStr)) return true;
        int colon = clean.lastIndexOf(':');
        if (colon < 0 || colon == clean.length() - 1) return false;
        return portStr.equals(clean.substring(colon + 1));
    }

    private void updatePublicUrl(String url) {
        if (url == null || url.isBlank() || url.equals(publicUrl)) return;
        publicUrl = url;
        lastError = "";
        RelayServer.log("========================================================");
        RelayServer.log("ADMIN HTTPS (ngrok): " + url + " -> http://127.0.0.1:" + adminPort);
        RelayServer.log("========================================================");
        if (dataDir != null) {
            try {
                Files.createDirectories(dataDir);
                Files.writeString(dataDir.resolve("ngrok-url.txt"), url + System.lineSeparator(), StandardCharsets.UTF_8);
            } catch (IOException ignored) {
            }
        }
    }

    private static Path writeAgentConfig(Path dataDir, String token, int apiPort) throws IOException {
        Files.createDirectories(dataDir);
        Path cfg = dataDir.resolve("ngrok-ninjakolab.yml");
        String safeToken = token.replace("\"", "").replace("\r", "").replace("\n", "");
        String yaml = "version: \"2\"\n"
                + "authtoken: \"" + safeToken + "\"\n"
                + "web_addr: \"127.0.0.1:" + apiPort + "\"\n";
        Files.writeString(cfg, yaml, StandardCharsets.UTF_8);
        restrictOwnerOnly(cfg);
        return cfg;
    }

    private static Path findDefaultNgrokConfig() {
        String home = System.getProperty("user.home", "");
        if (home.isBlank()) return null;
        Path[] candidates = {
                Path.of(home, ".config", "ngrok", "ngrok.yml"),
                Path.of(home, "snap", "ngrok", "current", ".config", "ngrok", "ngrok.yml"),
                Path.of(home, ".ngrok2", "ngrok.yml"),
                Path.of(home, "AppData", "Local", "ngrok", "ngrok.yml")
        };
        for (Path p : candidates) {
            try {
                if (Files.isRegularFile(p) && Files.size(p) > 0) {
                    String content = Files.readString(p, StandardCharsets.UTF_8);
                    if (content.contains("authtoken")) {
                        return p;
                    }
                }
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    static void restrictOwnerOnly(Path path) {
        try {
            Files.setPosixFilePermissions(path, EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (Exception ignored) {
        }
    }

    private static String findNgrokBinary() {
        String[] candidates = {
                "ngrok",
                "/usr/local/bin/ngrok",
                "/usr/bin/ngrok",
                "/snap/bin/ngrok"
        };
        for (String c : candidates) {
            if (c.contains("/") && new File(c).canExecute()) return c;
            try {
                Process p = new ProcessBuilder(c, "version").redirectErrorStream(true).start();
                if (p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    return c;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }
}
