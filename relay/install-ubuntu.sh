#!/usr/bin/env bash
set -euo pipefail

# Usage:
#   ./install-ubuntu.sh [NGROK_AUTHTOKEN] [ADMIN_PASS] [RELAY_PORT] [NGROK_DOMAIN]
#
# Examples:
#   ./install-ubuntu.sh YOUR_NGROK_AUTHTOKEN YOUR_STRONG_ADMIN_PASSWORD
#   ./install-ubuntu.sh YOUR_NGROK_AUTHTOKEN YOUR_STRONG_ADMIN_PASSWORD 25700
#   ./install-ubuntu.sh YOUR_NGROK_AUTHTOKEN YOUR_STRONG_ADMIN_PASSWORD 25700 my-static.ngrok-free.app

NGROK_TOKEN="${1:-${NGROK_AUTHTOKEN:-}}"
ADMIN_PASS="${2:-${ADMIN_PASS:-}}"
RELAY_PORT="${3:-${RELAY_PORT:-25700}}"
NGROK_DOMAIN="${4:-${NGROK_DOMAIN:-}}"
ADMIN_PORT="${ADMIN_PORT:-25780}"
INSTALL_DIR="/opt/ninjakolab-relay"

if [[ -z "${ADMIN_PASS}" && -t 0 ]]; then
    read -r -s -p "Enter Admin Dashboard password (required): " ADMIN_PASS
    echo ""
fi

if [[ -z "${ADMIN_PASS}" ]]; then
    echo "Error: Admin Dashboard password is required." >&2
    echo "Usage: ./install-ubuntu.sh [NGROK_AUTHTOKEN] <ADMIN_PASS> [RELAY_PORT] [NGROK_DOMAIN]" >&2
    exit 1
fi

if [[ -z "${NGROK_TOKEN}" && -t 0 ]]; then
    read -r -p "Enter ngrok authtoken (leave blank to skip ngrok HTTPS): " NGROK_TOKEN
fi

echo "=== Installing NinjaKolab Relay + Admin Dashboard ==="
echo "  Relay TCP port : ${RELAY_PORT}"
echo "  Admin local UI : http://127.0.0.1:${ADMIN_PORT}"
echo "  Admin password : (configured)"
if [[ -n "${NGROK_TOKEN}" ]]; then
    echo "  ngrok HTTPS    : ENABLED"
else
    echo "  ngrok HTTPS    : DISABLED (no token provided)"
fi

if ! command -v java >/dev/null 2>&1; then
    echo "Installing OpenJDK 21 JRE..."
    sudo apt-get update
    sudo apt-get install -y openjdk-21-jre-headless
fi

if [[ -n "${NGROK_TOKEN}" ]] && ! command -v ngrok >/dev/null 2>&1; then
    echo "Installing ngrok..."
    if command -v curl >/dev/null 2>&1; then
        curl -sSL https://ngrok-agent.s3.amazonaws.com/ngrok.asc \
            | sudo tee /etc/apt/trusted.gpg.d/ngrok.asc >/dev/null
        echo "deb https://ngrok-agent.s3.amazonaws.com bookworm main" \
            | sudo tee /etc/apt/sources.list.d/ngrok.list >/dev/null
        sudo apt-get update && sudo apt-get install -y ngrok || true
    fi
    if ! command -v ngrok >/dev/null 2>&1; then
        ARCH="$(uname -m)"
        case "${ARCH}" in
            x86_64|amd64) NGROK_ARCH="amd64" ;;
            aarch64|arm64) NGROK_ARCH="arm64" ;;
            *) echo "Unsupported arch for ngrok fallback: ${ARCH}"; exit 1 ;;
        esac
        curl -fsSL "https://bin.equinox.io/c/bNyj1mQVY4c/ngrok-v3-stable-linux-${NGROK_ARCH}.tgz" -o /tmp/ngrok.tgz
        sudo tar -xzf /tmp/ngrok.tgz -C /usr/local/bin ngrok
        rm -f /tmp/ngrok.tgz
    fi
fi

sudo mkdir -p "${INSTALL_DIR}/data"
sudo cp -f ninjakolab-relay.jar "${INSTALL_DIR}/ninjakolab-relay.jar"
if [[ -f get-admin-url.sh ]]; then
    sudo cp -f get-admin-url.sh "${INSTALL_DIR}/get-admin-url.sh"
    sudo chmod +x "${INSTALL_DIR}/get-admin-url.sh"
fi

sudo tee "${INSTALL_DIR}/relay.env" >/dev/null <<EOF
RELAY_PORT=${RELAY_PORT}
RELAY_BIND=0.0.0.0
RELAY_DATA=${INSTALL_DIR}/data
ADMIN_PORT=${ADMIN_PORT}
ADMIN_BIND=127.0.0.1
ADMIN_PASS=${ADMIN_PASS}
NGROK_AUTHTOKEN=${NGROK_TOKEN}
NGROK_DOMAIN=${NGROK_DOMAIN}
EOF

sudo chown -R "$(whoami)":"$(whoami)" "${INSTALL_DIR}"
chmod 600 "${INSTALL_DIR}/relay.env"

sudo tee /etc/systemd/system/ninjakolab-relay.service >/dev/null <<EOF
[Unit]
Description=NinjaKolab Minecraft Party Code Relay & Admin Dashboard
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=$(whoami)
WorkingDirectory=${INSTALL_DIR}
EnvironmentFile=${INSTALL_DIR}/relay.env
ExecStart=/usr/bin/java -Xmx256M -XX:+UseG1GC -jar ${INSTALL_DIR}/ninjakolab-relay.jar
Restart=always
RestartSec=3
LimitNOFILE=65535

[Install]
WantedBy=multi-user.target
EOF

if command -v ufw >/dev/null 2>&1; then
    sudo ufw allow "${RELAY_PORT}/tcp" || true
fi

sudo systemctl daemon-reload
sudo systemctl enable --now ninjakolab-relay.service
sudo systemctl restart ninjakolab-relay.service

echo ""
sudo systemctl status ninjakolab-relay.service --no-pager -l | head -n 18

if [[ -n "${NGROK_TOKEN}" ]]; then
    echo ""
    echo "Waiting for ngrok HTTPS tunnel..."
    URL=""
    for _ in $(seq 1 15); do
        if [[ -f "${INSTALL_DIR}/data/ngrok-url.txt" ]]; then
            URL="$(tr -d '\r\n' < "${INSTALL_DIR}/data/ngrok-url.txt")"
            [[ "${URL}" == https://* ]] && break
        fi
        sleep 1
    done
    if [[ -n "${URL}" ]]; then
        echo "========================================================"
        echo "  Admin Dashboard HTTPS : ${URL}"
        echo "  Password              : (configured in ${INSTALL_DIR}/relay.env)"
        echo "========================================================"
    else
        echo "ngrok is still starting. Check anytime with:"
        echo "  ${INSTALL_DIR}/get-admin-url.sh"
        echo "  journalctl -u ninjakolab-relay -n 40 --no-pager"
    fi
fi
