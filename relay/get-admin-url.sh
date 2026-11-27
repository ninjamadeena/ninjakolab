#!/usr/bin/env bash
set -euo pipefail

URL_FILE="/opt/ninjakolab-relay/data/ngrok-url.txt"

if command -v curl >/dev/null 2>&1; then
    LIVE="$(curl -fsS --max-time 2 http://127.0.0.1:4040/api/tunnels 2>/dev/null | grep -oE 'https://[^"]+' | head -n 1 || true)"
    if [[ -n "${LIVE}" ]]; then
        echo "Admin HTTPS (live): ${LIVE}"
        exit 0
    fi
fi

if [[ -f "${URL_FILE}" ]]; then
    echo "Admin HTTPS (saved): $(tr -d '\r\n' < "${URL_FILE}")"
else
    echo "No ngrok HTTPS URL found yet. Check logs: journalctl -u ninjakolab-relay -n 40 --no-pager"
    exit 1
fi
