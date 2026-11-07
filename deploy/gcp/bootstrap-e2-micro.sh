#!/usr/bin/env bash
# Bootstrap script for a Google Cloud Always Free e2-micro VM (Ubuntu 24.04 / Debian 12).
# 1. Configures an idempotent 2 GiB swap file (essential for 1 GiB RAM on e2-micro).
# 2. Installs Docker Engine + Docker Compose plugin if not already installed.
# 3. Detects the VM's external IPv4 and prints a ready-to-use free .sslip.io TLS domain.

set -euo pipefail

SWAP_FILE="/swapfile"
SWAP_SIZE_MB=2048

echo "==> [1/4] Checking 2 GiB swap file for e2-micro (1 GiB RAM)..."
if ! swapon --show | grep -q "${SWAP_FILE}"; then
    if [ ! -f "${SWAP_FILE}" ]; then
        sudo fallocate -l "${SWAP_SIZE_MB}M" "${SWAP_FILE}" || sudo dd if=/dev/zero of="${SWAP_FILE}" bs=1M count="${SWAP_SIZE_MB}" status=progress
    fi
    sudo chmod 600 "${SWAP_FILE}"
    sudo mkswap "${SWAP_FILE}"
    sudo swapon "${SWAP_FILE}"
fi

if ! grep -q "^${SWAP_FILE} " /etc/fstab; then
    echo "${SWAP_FILE} none swap sw 0 0" | sudo tee -a /etc/fstab >/dev/null
fi

sudo sysctl -w vm.swappiness=10 >/dev/null
if ! grep -q "^vm.swappiness=" /etc/sysctl.conf 2>/dev/null; then
    echo "vm.swappiness=10" | sudo tee -a /etc/sysctl.conf >/dev/null
fi
echo "    Swap active: $(free -h | awk '/^Swap:/ {print $2}')"

echo "==> [2/4] Checking Docker Engine & Compose plugin..."
if ! command -v docker >/dev/null 2>&1; then
    sudo apt-get update -y
    sudo apt-get install -y ca-certificates curl gnupg
    curl -fsSL https://get.docker.com | sudo sh
    sudo usermod -aG docker "${USER}" || true
fi
sudo systemctl enable --now docker
docker --version
docker compose version

echo "==> [3/4] Detecting external IPv4 address..."
EXTERNAL_IP="$(curl -fsSL -H 'Metadata-Flavor: Google' http://metadata.google.internal/computeMetadata/v1/instance/network-interfaces/0/access-configs/0/external-ip 2>/dev/null || curl -fsSL https://api.ipify.org 2>/dev/null || echo '')"

echo "==> [4/4] Bootstrap complete!"
if [ -n "${EXTERNAL_IP}" ]; then
    SSLIP_DOMAIN="$(echo "${EXTERNAL_IP}" | tr '.' '-').sslip.io"
    echo ""
    echo "Detected external IPv4: ${EXTERNAL_IP}"
    echo "Free automatic HTTPS/WSS hostname (no domain purchase needed):"
    echo "  PUBLIC_DOMAIN=${SSLIP_DOMAIN}"
    echo ""
    echo "Android local.properties values for release build:"
    echo "  RELEASE_BACKEND_BASE_URL=https://${SSLIP_DOMAIN}"
    echo "  RELEASE_BACKEND_WS_URL=wss://${SSLIP_DOMAIN}"
fi
