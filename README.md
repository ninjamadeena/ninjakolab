<div align="center">

<img src="common/core/src/main/resources/ninjakolab-logo.png" alt="NinjaKolab Logo" width="132" />

# NinjaKolab

**Play Minecraft Java with friends anywhere using a 4-digit Party Code (`0000`–`9999`), optional Room Password, and native UDP Simple Voice Chat.**  
No port forwarding. No VPN or Hamachi. No external accounts.

<p>
  <a href="https://modrinth.com/mod/ninjakolab">
    <img src="https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/available/modrinth_vector.svg" alt="Available on Modrinth" height="54" />
  </a>
  &nbsp;
  <a href="https://www.curseforge.com/minecraft/mc-mods/ninjakolab">
    <img src="https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/available/curseforge_vector.svg" alt="Available on CurseForge" height="54" />
  </a>
  &nbsp;
  <a href="https://github.com/ninjamadeena/ninjakolab/releases/latest">
    <img src="https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/available/github_vector.svg" alt="Available on GitHub Releases" height="54" />
  </a>
</p>

[![Latest Release](https://img.shields.io/github/v/release/ninjamadeena/ninjakolab?style=for-the-badge&logo=github&color=2ea44f)](https://github.com/ninjamadeena/ninjakolab/releases/latest)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.20.1%20–%2026.3-5cb85c?style=for-the-badge&logo=minecraft&logoColor=white)](#supported-versions--downloads)
[![Loaders](https://img.shields.io/badge/Loaders-Forge%20%7C%20NeoForge%20%7C%20Fabric-f59e0b?style=for-the-badge)](#supported-versions--downloads)
[![Java](https://img.shields.io/badge/Java-17%20%7C%2021%20%7C%2025-007396?style=for-the-badge&logo=openjdk&logoColor=white)](#supported-versions--downloads)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue?style=for-the-badge)](LICENSE)

[Features](#-features) • [Screenshots](#-screenshots) • [Downloads](#-supported-versions--downloads) • [How to Play](#-how-to-play) • [Architecture](#-architecture) • [Configuration](#%EF%B8%8F-configuration-guide) • [Build from Source](#-building-from-source) • [Self-Hosting Relay](#-self-hosting-the-relay-server)

</div>

---

> [!IMPORTANT]
> **Mandatory Update (`v6.7.5` — Protocol v4):** Version **`6.7.5`** adds **built-in Native UDP support for Simple Voice Chat** and upgrades the relay wire protocol to **`Protocol v4`** (`TCP + UDP`). Older versions (`v6.7.4` and below) can no longer connect to the Relay Server — **both Hosts and Joiners must update to `v6.7.5+`**.

## ✨ Overview

**NinjaKolab** (`ninjakolab`) is a lightweight, multi-loader Minecraft Java mod and companion TCP+UDP relay server that lets you share any Singleplayer world with friends in seconds using an ephemeral **4-digit numeric Party Code** — complete with optional **Room Password protection** and automatic **Simple Voice Chat (Native UDP)** relaying.

Built on a single unified architecture, NinjaKolab ships **12 production targets** across **Forge**, **NeoForge**, and **Fabric** from **Minecraft `1.20.1` through `26.3`**, delivering identical gameplay features, automatic mod compatibility checks, live latency monitoring, and instant bilingual UI support on every version.

---

## 🚀 Features

| Feature | Description |
| :--- | :--- |
| **🔢 Ephemeral 4-Digit Party Codes** | Generates a fresh numeric code (`0000`–`9999`) every time you open a party. Codes are never cached or remembered — close and reopen a party whenever you want a new code. |
| **🎙️ Native UDP Simple Voice Chat** | Automatically detects and relays **Simple Voice Chat** over native UDP (`25700/udp`, compact 17-byte `NKV4` binary framing) for both Hosts and Joiners — zero `voice_host` configuration, zero port forwarding, and completely optional (plays normally without SVC). |
| **🔐 Optional Room Password (`[LOCK]`)** | Toggle **`Password: ON / OFF`** in Host Settings to protect your lobby with a custom room password (up to 32 characters, saved locally). Active locked parties show a `[LOCK]` badge, public previews reveal only `Pass: Yes/No`, and joiners are verified in constant time against the Relay **before** mod checks run. |
| **🖥️ Seamless Title & Pause Menu UI** | Splits the Title Screen `Multiplayer` row 50/50 with a native **Party Code** button, complete with clipboard `Paste`, real-time 4-field room preview (`MC • Mods • Pass: Yes/No • Ping`), and an automatic Room Password input box when joining locked rooms. |
| **⚙️ Full In-Game Host Controls** | Open the **Party Code** screen from the Singleplayer Pause Menu (`ESC`) to configure Game Mode, Cheats, Auth Mode, PvP, Max Players (`2`–`32`), Room Password, and Party Name (MOTD) — with live updates even while hosting. |
| **🛑 Instant Hard Stop** | Clicking **Stop Party** immediately kicks all remote players, tears down every active TCP & UDP tunnel on both host and relay, and blocks incoming logins until a new party starts. |
| **🧩 Smart Mod & Version Checker** | Automatically compares Minecraft versions and server-required mods before connecting. Automatically allows **60+ client-only mods** (Sodium, Iris, Embeddium, Xaero's, AppleSkin, etc.) and Fabric API sub-modules, with a detailed mismatch screen offering **Copy Report** and **Force Join**. |
| **🔑 Flexible Account Auth Modes** | Supports **`Prem + Crack`** (mixed official & offline lobbies with Mojang auth preserved for premium players), **`Offline`**, and **`Premium Only`**. |
| **📶 Color-Coded Numeric Tab Ping** | Displays exact millisecond latency (`ms`) in the `Tab` player list: 🟢 `< 100 ms` · 🟡 `100–199 ms` · 🔴 `≥ 200 ms`. Hosts see **Host ↔ Relay** RTT; joiners see full end-to-end **Joiner ↔ Relay ↔ Host** RTT. |
| **🌐 Automatic Localization & UI Auto-Fit** | Automatically displays **Thai (`th_th`)** when Minecraft is set to Thai and **US English (`en_us`)** for all other languages, using dynamic text auto-fitting (`UiText`) so labels never overflow. |
| **🛠️ Zero-Dependency Relay + Web Dashboard** | Includes a standalone Java 21 TCP+UDP Relay server (`ninjakolab-relay.jar`, Protocol v4) with a built-in password-protected Admin Web Dashboard designed for HTTPS via **Caddy Reverse Proxy**. |

---

## 📸 Screenshots

<table>
  <tr>
    <td width="50%" valign="top">
      <a href="docs/gallery/01-title-screen.png"><img src="docs/gallery/01-title-screen.png" alt="Title Screen — Native 50/50 Party Code Button" width="100%" /></a><br/>
      <strong>1. Title Screen — Native Party Code Button</strong><br/>
      <sub>Splits the Minecraft Title Screen Multiplayer row 50/50 with a native cyan <b>Party Code</b> button for instant one-click access.</sub>
    </td>
    <td width="50%" valign="top">
      <a href="docs/gallery/02-host-settings-pass-off.png"><img src="docs/gallery/02-host-settings-pass-off.png" alt="Host Party Settings — Configure Lobby (Password OFF)" width="100%" /></a><br/>
      <strong>2. Host Settings — Configure Your Lobby</strong><br/>
      <sub>Open <b>Party Code</b> from the Singleplayer Pause Menu (<code>ESC</code>) to configure Game Mode, Cheats, Auth Mode, PvP, Max Players (2–32), Room Password toggle, and MOTD.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <a href="docs/gallery/03-host-settings-pass-on.png"><img src="docs/gallery/03-host-settings-pass-on.png" alt="Host Party Settings — Enable & Set Room Password" width="100%" /></a><br/>
      <strong>3. Host Settings — Enable & Set Room Password</strong><br/>
      <sub>Toggle <b>Password: ON</b> to reveal the custom Room Password field (up to 32 characters) and lock your party against unwanted joins.</sub>
    </td>
    <td width="50%" valign="top">
      <a href="docs/gallery/04-party-open-unlocked.png"><img src="docs/gallery/04-party-open-unlocked.png" alt="Active Party — Open Without Password" width="100%" /></a><br/>
      <strong>4. Active Party — Instant 4-Digit Party Code</strong><br/>
      <sub>Generates a fresh ephemeral 4-digit code automatically copied to your clipboard and announced in chat, with live player count, ping, <b>Copy</b>, and instant <b>Stop Party</b> controls.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <a href="docs/gallery/05-party-open-locked.png"><img src="docs/gallery/05-party-open-locked.png" alt="Active Party — Locked With Room Password ([LOCK])" width="100%" /></a><br/>
      <strong>5. Active Party — Locked Room (<code>[LOCK]</code>)</strong><br/>
      <sub>Password-protected rooms clearly display a <code>[LOCK]</code> badge next to the 4-digit code and let you toggle or update the password live.</sub>
    </td>
    <td width="50%" valign="top">
      <a href="docs/gallery/06-join-preview-no-pass.png"><img src="docs/gallery/06-join-preview-no-pass.png" alt="Join via Party Code — Live Room Preview (No Password)" width="100%" /></a><br/>
      <strong>6. Join Party — Live Room Preview (No Password)</strong><br/>
      <sub>Enter or <b>Paste</b> a 4-digit code to preview the host name, player count, Minecraft version, mod count, <b>Pass: No</b> status, and live ping before joining.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <a href="docs/gallery/07-join-preview-password.png"><img src="docs/gallery/07-join-preview-password.png" alt="Join via Party Code — Password-Protected Room Prompt" width="100%" /></a><br/>
      <strong>7. Join Party — Room Password Verification</strong><br/>
      <sub>When a room shows <b>Pass: Yes</b>, the <b>Room Password</b> box appears automatically and verifies the password against the Relay before running mod checks.</sub>
    </td>
    <td width="50%" valign="top">
      <a href="docs/gallery/08-in-game-tab-ping.png"><img src="docs/gallery/08-in-game-tab-ping.png" alt="Playing Together — Color-Coded Numeric Tab Ping" width="100%" /></a><br/>
      <strong>8. Playing Together — Color-Coded Tab Ping</strong><br/>
      <sub>Play seamlessly inside your Singleplayer world with real-time color-coded millisecond latency in the <code>Tab</code> player list (🟢 &lt; 100 ms · 🟡 100–199 ms · 🔴 ≥ 200 ms).</sub>
    </td>
  </tr>
</table>

---

## 📦 Supported Versions & Downloads

> [!NOTE]
> Pre-built, ready-to-play JARs are officially distributed on **[Modrinth](https://modrinth.com/mod/ninjakolab)**, **[CurseForge](https://www.curseforge.com/minecraft/mc-mods/ninjakolab)**, and **[GitHub Releases](https://github.com/ninjamadeena/ninjakolab/releases/latest)** (not committed to the Git source tree). SHA-256 checksums (`SHA256SUMS.txt`) are published alongside every GitHub Release.

<p align="left">
  <a href="https://modrinth.com/mod/ninjakolab"><img src="https://img.shields.io/badge/Modrinth-Download-1bd96a?style=for-the-badge&logo=modrinth&logoColor=white" alt="Download on Modrinth" /></a>
  <a href="https://www.curseforge.com/minecraft/mc-mods/ninjakolab"><img src="https://img.shields.io/badge/CurseForge-Download-f16436?style=for-the-badge&logo=curseforge&logoColor=white" alt="Download on CurseForge" /></a>
  <a href="https://github.com/ninjamadeena/ninjakolab/releases/latest"><img src="https://img.shields.io/github/v/release/ninjamadeena/ninjakolab?style=for-the-badge&logo=github&label=GitHub%20Release&color=2ea44f" alt="Download on GitHub Releases" /></a>
</p>

### Latest Release: `v6.7.5` (All 12 Targets — Mandatory Update)

| Minecraft | Mod Loader | Required Dependency | Java | Download |
| :---: | :---: | :--- | :---: | :--- |
| `1.20.1` | **Forge** | Forge `47+` | 17 | [`ninjakolab-forge-1.20.1-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-forge-1.20.1-6.7.5.jar) |
| `1.20.1` | **Fabric** | Fabric Loader + Fabric API | 17 | [`ninjakolab-fabric-1.20.1-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-fabric-1.20.1-6.7.5.jar) |
| `1.21.1` | **NeoForge** | NeoForge `21.1+` | 21 | [`ninjakolab-neoforge-1.21.1-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-neoforge-1.21.1-6.7.5.jar) |
| `1.21.1` | **Fabric** | Fabric Loader + Fabric API | 21 | [`ninjakolab-fabric-1.21.1-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-fabric-1.21.1-6.7.5.jar) |
| `1.21.4` | **NeoForge** | NeoForge `21.4+` | 21 | [`ninjakolab-neoforge-1.21.4-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-neoforge-1.21.4-6.7.5.jar) |
| `1.21.4` | **Fabric** | Fabric Loader + Fabric API | 21 | [`ninjakolab-fabric-1.21.4-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-fabric-1.21.4-6.7.5.jar) |
| `26.1` | **NeoForge** | NeoForge `26.1+` | 25 | [`ninjakolab-neoforge-26.1-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-neoforge-26.1-6.7.5.jar) |
| `26.1` | **Fabric** | Fabric Loader + Fabric API | 25 | [`ninjakolab-fabric-26.1-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-fabric-26.1-6.7.5.jar) |
| `26.2` | **NeoForge** | NeoForge `26.2+` | 25 | [`ninjakolab-neoforge-26.2-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-neoforge-26.2-6.7.5.jar) |
| `26.2` | **Fabric** | Fabric Loader + Fabric API | 25 | [`ninjakolab-fabric-26.2-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-fabric-26.2-6.7.5.jar) |
| `26.3` | **NeoForge** | NeoForge `26.3+` | 25 | [`ninjakolab-neoforge-26.3-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-neoforge-26.3-6.7.5.jar) |
| `26.3` | **Fabric** | Fabric Loader + Fabric API | 25 | [`ninjakolab-fabric-26.3-6.7.5.jar`](https://github.com/ninjamadeena/ninjakolab/releases/download/v6.7.5/ninjakolab-fabric-26.3-6.7.5.jar) |

### Quick Install

1. Install **Forge**, **NeoForge**, or **Fabric** (plus **Fabric API** for Fabric) matching your Minecraft version.
2. Download the matching `ninjakolab-<loader>-<mcVersion>-6.7.5.jar` from **[Modrinth](https://modrinth.com/mod/ninjakolab)**, **[CurseForge](https://www.curseforge.com/minecraft/mc-mods/ninjakolab)**, or **[GitHub Releases](https://github.com/ninjamadeena/ninjakolab/releases/latest)**.
3. Place the JAR into your Minecraft `mods/` folder on **both** the host's and every friend's game instance (removing any older `<= 6.7.4` JAR).
4. *(Optional)* Install **Simple Voice Chat** on both host and friends to use proximity voice chat automatically over NinjaKolab's native UDP voice tunnel — no extra config needed!
5. Launch Minecraft — you're ready to play!

---

## 🎮 How to Play

### Hosting a Party

1. Load into any **Singleplayer** world.
2. Press **`ESC`** and click **Party Code**.
3. Configure your lobby settings (saved locally to `config/ninjakolab.json`):
   - **Game Mode**: Survival / Creative / Adventure / Spectator
   - **Cheats**: On / Off
   - **Auth Mode**: `Prem + Crack` · `Offline` · `Premium Only`
   - **PvP**: On / Off
   - **Max Players**: `2` – `32`
   - **Room Password**: Toggle `Password: ON / OFF` (when `ON`, enter a custom room password up to 32 characters; active locked rooms display `[LOCK]`)
   - **Party Name (MOTD)**: Custom room label shown in friends' room previews
4. Click **Start Party**. A brand-new **4-digit Party Code** is automatically copied to your clipboard and posted as a click-to-copy message in chat. If **Simple Voice Chat** is installed, its local UDP voice port is detected and relayed automatically.
5. Share the 4-digit code (and room password if enabled) with your friends. When finished, press **`ESC`** → **Party Code** → **Stop Party** to cleanly disconnect everyone and close all TCP & UDP tunnels.

### Joining a Party

1. On the **Title Screen**, click **Party Code** (next to `Multiplayer`).
2. Enter the **4-digit code** (or click **Paste** to read it from your clipboard).
3. NinjaKolab queries the room in real time and previews the host's name, player count, Minecraft version, mod count, **Pass (`Yes`/`No`)**, and live ping.
4. If the room shows **`Pass: Yes`**, enter the **Room Password** in the input box that appears automatically.
5. Click **Join Party**:
   - If the room is password-protected, NinjaKolab verifies your password against the Relay first.
   - Next, NinjaKolab verifies your Minecraft version and server-side mods automatically (client-only mods pass automatically).
   - If mods differ, the **Mod Mismatch** screen lists exact missing, version-mismatched, and extra server mods with **Copy Report** and **Force Join** options.
   - When connected, **Simple Voice Chat** automatically connects through NinjaKolab's native UDP voice proxy with zero manual setup.

---

## 🏗️ Architecture

### Connection Flow

```mermaid
flowchart LR
    J["Joiner Client<br/>(Minecraft + Optional SVC)"] <--> P["LocalJoinProxy + JoinerVoiceUdpProxy<br/>(127.0.0.1 TCP + UDP)"]
    P <-->|"TCP (Protocol v4) + UDP (NKV4 Voice)"| R["NinjaKolab Relay<br/>(Standalone Java 21, TCP+UDP :25700)"]
    R <-->|"Control, Tunnel & UDP Voice"| H["HostRelayClient + HostVoiceUdpRelay<br/>(Host Mod + VoiceChatBridge)"]
    H <--> S["Integrated Server<br/>(Singleplayer LAN + SVC UDP)"]
    A["Admin Web Dashboard<br/>(127.0.0.1:25780 behind Caddy HTTPS)"] -.->|"Live Control"| R
```

- **Protocol v4 (`NKLB` TCP + `NKV4` UDP)**:
  - **TCP Control & Tunnels**: Length-prefixed UTF-8 frames over `TCP_NODELAY` with `QUERY` (sanitized `publicInfo` exposing only `hasPassword` boolean), `AUTH` (pre-mod-check password verification), `JOIN` (password-verified tunnel + per-peer UDP token issuance), constant-time password comparison (`MessageDigest.isEqual`), and per-IP brute-force rate limiting.
  - **Native UDP Voice (`NKV4`, 17-byte binary header)**: Zero-dependency reflection bridge (`VoiceChatBridge`) detects Simple Voice Chat's live UDP port on the Host and multiplexes encrypted voice datagrams over `25700/udp` using 64-bit random auth tokens and 32-bit peer IDs.
- **IPv4 Loopback Binding**: `LocalJoinProxy` binds explicitly to `127.0.0.1` to avoid IPv6 loopback resolution conflicts across launchers.
- **Layered Multi-Loader Design**: Core networking, protocol framing, UDP voice relay, mod comparison, config, ping tracking, logos, and translations live once in `common/core` (Pure Java 17) and are shared by all 12 targets.

### Project Structure

```text
ninjakolab/
├── gradle.properties            # Single source of truth for mod_version (6.7.5) & all MC/loader versions
├── settings.gradle              # Registers :relay and all 12 :platforms:* modules
├── build.gradle                 # Root tasks: buildAll (12 JARs -> all-build/) and buildRelay
├── docs/gallery/                # 8 in-game screenshots referenced in README
├── common/
│   ├── core/                    # Pure Java 17 shared by all 12 targets (Protocol v4, TCP/UDP voice, mod check, i18n)
│   ├── mc-1.20.1/               # Shared GUI, session manager, and Mixins for 1.20.1 (Forge + Fabric)
│   ├── mc-1.21.1/               # Shared GUI, session manager, and Mixins for 1.21.1 & 1.21.4 (NeoForge + Fabric)
│   ├── mc-26.x/                 # Shared GUI, session manager, and Mixins for 26.1 / 26.2 / 26.3
│   ├── mc-26.1-compat/          # Thin 4-method version adapter for MC 26.1
│   ├── mc-26.2-compat/          # Thin 4-method version adapter for MC 26.2
│   ├── mc-26.3-compat/          # Thin 4-method version adapter for MC 26.3
│   ├── loader-fabric-1.21/      # Fabric networking & lifecycle hooks (1.21.1 / 1.21.4)
│   ├── loader-fabric-26.x/      # Fabric networking & lifecycle hooks (26.1 – 26.3)
│   ├── loader-neoforge-1.21/    # NeoForge networking & lifecycle hooks (1.21.1 / 1.21.4)
│   └── loader-neoforge-26.x/    # NeoForge networking & lifecycle hooks (26.1 – 26.3)
├── platforms/                   # 12 thin platform modules (build.gradle + mod metadata + pack.mcmeta + mixins)
│   ├── forge-1.20.1/
│   ├── fabric-1.20.1/
│   └── ... (through neoforge-26.3/ & fabric-26.3/)
└── relay/                       # Standalone zero-dependency Java 21 TCP+UDP Relay Server (Protocol v4) & Admin Dashboard
```

---

## ⚙️ Configuration Guide

For security, **no production relay server domain/IP or admin password is hardcoded in this public repository**. If you are self-hosting your own Relay server and building custom mod JARs, fill in your own values in the exact locations below:

| Setting | Where to Configure | Placeholder / Default | Required? |
| :--- | :--- | :--- | :---: |
| **Relay Server Domain / IP** | [`common/core/src/main/java/com/ninjakong/ninjakolab/core/RelayEndpoint.java`](common/core/src/main/java/com/ninjakong/ninjakolab/core/RelayEndpoint.java) (`HOST`) | `"YOUR_RELAY_SERVER_IP"` | **Yes** *(for building mod JARs)* |
| **Relay TCP + UDP Port** | [`RelayEndpoint.java`](common/core/src/main/java/com/ninjakong/ninjakolab/core/RelayEndpoint.java) (`PORT`) & Relay `--port` / `RELAY_PORT` | `25700` | Optional *(must match on mod & relay; allow both TCP & UDP)* |
| **Admin Dashboard Password** | Relay CLI `--admin-pass "<PASSWORD>"`, env `ADMIN_PASS`, or arg #1 of [`relay/install-ubuntu.sh`](relay/install-ubuntu.sh) | *(empty — Admin UI disabled until set)* | **Yes** *(to enable Admin Dashboard)* |
| **Public HTTPS URL (Caddy)** | Relay CLI `--public-url "<URL>"`, env `PUBLIC_URL`, or arg #3 of [`relay/install-ubuntu.sh`](relay/install-ubuntu.sh) | *(empty)* | Optional *(shown in logs/dashboard behind Caddy)* |
| **Linux Service User** | [`relay/ninjakolab-relay.service`](relay/ninjakolab-relay.service) (`User=`) | `YOUR_LINUX_USER` | Only if installing `systemd` manually *(auto-filled by `install-ubuntu.sh`)* |

### Step 1 — Set Your Relay Endpoint in the Mod Source

Edit [`common/core/src/main/java/com/ninjakong/ninjakolab/core/RelayEndpoint.java`](common/core/src/main/java/com/ninjakong/ninjakolab/core/RelayEndpoint.java) before running `./gradlew buildAll`:

```java
final class RelayEndpoint {
    // Replace with your own relay server's public domain name or IP address
    private static final String HOST = "YOUR_RELAY_SERVER_IP";
    private static final int PORT = 25700;
```

> [!IMPORTANT]
> Allow **both TCP and UDP** on port `25700` (or your custom `PORT`) in your server firewall (`ufw allow 25700/tcp` and `ufw allow 25700/udp`) so both Minecraft gameplay and Simple Voice Chat UDP traffic work properly.

### Step 2 — Set Your Admin Password & Optional Caddy HTTPS URL on the Relay Server

The Relay server has **no default password**. If `ADMIN_PASS` / `--admin-pass` is left empty, the TCP+UDP Relay still runs normally while the Admin Web Dashboard remains safely disabled.

- **Manual run:** pass `--admin-pass "YOUR_STRONG_PASSWORD"` (and optionally `--public-url "https://your-relay.example.com/"`).
- **Ubuntu installer (`relay/install-ubuntu.sh`):** pass them as arguments or enter the password interactively; they are written to `/opt/ninjakolab-relay/relay.env` with `chmod 600`.

---

## 🛠️ Building from Source

### Prerequisites

- **JDK 21+** installed locally (Gradle's Foojay Toolchain plugin automatically provisions Java 17, 21, and 25 toolchains for each target as needed).
- **Git** and an internet connection for Gradle dependencies.

### Commands

Clone the repository:

```bash
git clone https://github.com/ninjamadeena/ninjakolab.git
cd ninjakolab
```

Build **all 12 mod JARs** (outputs to `all-build/`):

```bash
# Linux / macOS
./gradlew buildAll

# Windows (PowerShell)
.\gradlew.bat buildAll
```

Build a **single target** during development:

```bash
./gradlew :platforms:neoforge-1.21.1:build
./gradlew :platforms:fabric-26.3:build
```

Build and run the **Relay Server end-to-end self-test** (verifies Protocol v4, Room Passwords, Native UDP Voice relaying, and Caddy Admin cookies):

```bash
./gradlew :relay:build :relay:selfTest
```

> [!TIP]
> To bump the mod and relay version across all targets at once, update `mod_version` in [`gradle.properties`](gradle.properties) and run `./gradlew :relay:build :relay:selfTest buildAll`.

---

## 🌐 Self-Hosting the Relay Server

The `relay/` subproject builds a standalone, zero-dependency Java 21 executable (`relay/build/libs/ninjakolab-relay.jar`, also attached to [GitHub Releases](https://github.com/ninjamadeena/ninjakolab/releases/latest)) featuring:

- **Lightweight TCP + UDP Relay (Protocol v4)** for 4-digit Party Codes with optional constant-time Room Password verification, Native UDP Simple Voice Chat relaying (`NKV4`), connection caps, and brute-force rate limiting.
- **Built-in Admin Web Dashboard** (bound locally to `127.0.0.1:25780` by default):
  - Password-only login with `HttpOnly` session cookies (`Secure` automatically enabled when proxied over HTTPS via `X-Forwarded-Proto: https`), Bearer token support, and brute-force throttling.
  - Real-time room inspector: active code, lock/password badge, host account status (**Premium** / **Cracked**), UUID, MC version & loader, ping, TCP traffic + UDP voice packet counters, installed mods, and active tunnels.
  - Live remote controls: update Game Mode, Cheats, PvP, Auth Mode, Max Players, **Room Password**, or MOTD; kick individual or all players; change per-player Game Mode; broadcast chat messages; execute server commands; or close rooms immediately.
- **Clean HTTPS via Caddy Reverse Proxy**: Keep Admin UI strictly bound to `127.0.0.1:25780` and terminate TLS cleanly with Caddy.

> [!IMPORTANT]
> Before building custom mod JARs for your own Relay server, follow the **[Configuration Guide](#%EF%B8%8F-configuration-guide)** above to set `HOST` in [`RelayEndpoint.java`](common/core/src/main/java/com/ninjakong/ninjakolab/core/RelayEndpoint.java) and configure your own `--admin-pass` / `ADMIN_PASS`. The Admin Web Dashboard will stay disabled until a password is set.

### Running Manually (Java 21+)

```bash
sudo ufw allow 25700/tcp
sudo ufw allow 25700/udp

java -Xmx128M -XX:+UseG1GC -jar ninjakolab-relay.jar \
  --port 25700 \
  --admin-port 25780 \
  --admin-pass "YOUR_STRONG_ADMIN_PASSWORD" \
  --public-url "https://your-relay.example.com/"
```

### Ubuntu Server (`systemd`) + Caddy HTTPS Quick Install

1. Copy the relay JAR and installer script to your Ubuntu server:
   ```bash
   scp relay/build/libs/ninjakolab-relay.jar \
       relay/install-ubuntu.sh \
       user@YOUR_SERVER_IP:~/
   ```
2. SSH into your server and run the installer (automatically opens `25700/tcp` + `25700/udp` and configures `systemd`):
   ```bash
   ssh user@YOUR_SERVER_IP
   chmod +x ~/install-ubuntu.sh
   ~/install-ubuntu.sh "YOUR_STRONG_ADMIN_PASSWORD" 25700 "https://your-relay.example.com/"
   ```
3. Configure Caddy (`/etc/caddy/Caddyfile`) for automatic HTTPS reverse proxying to the local Admin Dashboard:
   ```caddyfile
   your-relay.example.com {
       reverse_proxy 127.0.0.1:25780
   }
   ```
   Reload Caddy (`sudo systemctl reload caddy`) and access your Admin Dashboard at `https://your-relay.example.com/`.

### Relay CLI Flags & Environment Variables

| CLI Flag | Environment Variable | Default | Description |
| :--- | :--- | :---: | :--- |
| `--port` | `RELAY_PORT` | `25700` | TCP + UDP port for Party Code & Simple Voice Chat voice traffic |
| `--bind` | `RELAY_BIND` | `0.0.0.0` | Network interface to bind the relay TCP & UDP sockets |
| `--data` | `RELAY_DATA` | `./data` | Directory for relay runtime state |
| `--admin-port` | `ADMIN_PORT` | `25780` | Admin Web Dashboard HTTP port (`0` to disable) |
| `--admin-bind` | `ADMIN_BIND` | `127.0.0.1` | Admin Web Dashboard bind address (keep local) |
| `--admin-pass` | `ADMIN_PASS` | *(empty — Admin UI disabled until set)* | Password for Admin Web Dashboard login (**required** to enable Admin UI) |
| `--public-url` | `PUBLIC_URL` | *(empty)* | Optional public HTTPS URL behind Caddy reverse proxy |

---

## 📄 License

This project is licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see the [LICENSE](LICENSE) file for full details.

---

<div align="center">

Created by **Ninjakong**  
If NinjaKolab helps you play with friends, consider giving this repository a ⭐!

</div>
