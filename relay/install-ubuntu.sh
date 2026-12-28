#!/usr/bin/env bash
set -euo pipefail

# Usage:
#   ./install-ubuntu.sh <ADMIN_PASS> [RELAY_PORT] [PUBLIC_URL]
#
# Examples:
#   ./install-ubuntu.sh "YOUR_STRONG_ADMIN_PASSWORD"
#   ./install-ubuntu.sh "YOUR_STRONG_ADMIN_PASSWORD" 25700 "https://your-relay.example.com/"

ADMIN_PASS="${1:-${ADMIN_PASS:-}}"
RELAY_PORT="${2:-${RELAY_PORT:-25700}}"
PUBLIC_URL="${3:-${PUBLIC_URL:-}}"
ADMIN_PORT="${ADMIN_PORT:-25780}"
INSTALL_DIR="/opt/ninjakolab-relay"

if [[ -z "${ADMIN_PASS}" && -t 0 ]]; then
    read -r -s -p "Enter Admin Dashboard password (required): " ADMIN_PASS
    echo ""
fi

if [[ -z "${ADMIN_PASS}" ]]; then
    echo "Error: Admin Dashboard password is required." >&2
    echo "Usage: ./install-ubuntu.sh <ADMIN_PASS> [RELAY_PORT] [PUBLIC_URL]" >&2
    exit 1
fi

echo "=== Installing NinjaKolab Relay + Admin Dashboard ==="
echo "  Relay TCP+UDP  : ${RELAY_PORT}"
echo "  Admin local UI : http://127.0.0.1:${ADMIN_PORT}"
if [[ -n "${PUBLIC_URL}" ]]; then
    echo "  Public HTTPS   : ${PUBLIC_URL} (via Caddy reverse proxy)"
fi
echo "  Admin password : (configured)"

if ! command -v java >/dev/null 2>&1; then
    echo "Installing OpenJDK 21 JRE..."
    sudo apt-get update
    sudo apt-get install -y openjdk-21-jre-headless
fi

sudo mkdir -p "${INSTALL_DIR}/data"
sudo cp -f ninjakolab-relay.jar "${INSTALL_DIR}/ninjakolab-relay.jar"

sudo tee "${INSTALL_DIR}/relay.env" >/dev/null <<EOF
RELAY_PORT=${RELAY_PORT}
RELAY_BIND=0.0.0.0
RELAY_DATA=${INSTALL_DIR}/data
ADMIN_PORT=${ADMIN_PORT}
ADMIN_BIND=127.0.0.1
ADMIN_PASS=${ADMIN_PASS}
PUBLIC_URL=${PUBLIC_URL}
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
    sudo ufw allow "${RELAY_PORT}/udp" || true
fi

sudo systemctl daemon-reload
sudo systemctl enable --now ninjakolab-relay.service
sudo systemctl restart ninjakolab-relay.service

echo ""
sudo systemctl status ninjakolab-relay.service --no-pager -l | head -n 18
echo ""
echo "========================================================"
if [[ -n "${PUBLIC_URL}" ]]; then
    echo "  Admin Dashboard HTTPS : ${PUBLIC_URL}"
fi
echo "  Local upstream        : http://127.0.0.1:${ADMIN_PORT}"
echo "  Password              : (configured in ${INSTALL_DIR}/relay.env)"
echo "========================================================"
