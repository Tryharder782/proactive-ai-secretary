"""Production deployment configuration invariants for Google Cloud Free Tier e2-micro (P-06)."""

from __future__ import annotations

from pathlib import Path

import yaml

REPO_ROOT = Path(__file__).resolve().parents[2]
PROD_COMPOSE_PATH = REPO_ROOT / "docker-compose.prod.yml"
CADDYFILE_PATH = REPO_ROOT / "deploy" / "gcp" / "Caddyfile"
BOOTSTRAP_SCRIPT_PATH = REPO_ROOT / "deploy" / "gcp" / "bootstrap-e2-micro.sh"


def test_prod_compose_exposes_only_caddy_and_bounds_e2_micro_memory() -> None:
    compose = yaml.safe_load(PROD_COMPOSE_PATH.read_text(encoding="utf-8"))
    services = compose["services"]
    assert set(services) == {"db", "api", "caddy"}

    db = services["db"]
    api = services["api"]
    caddy = services["caddy"]

    # Database and API must stay on the internal Docker bridge network (no public host ports).
    assert "ports" not in db
    assert "ports" not in api
    assert db.get("expose") == ["5432"]
    assert api.get("expose") == ["8000"]

    # Only Caddy terminates public HTTP (80) and HTTPS/WSS (443).
    assert caddy["ports"] == ["80:80", "443:443", "443:443/udp"]
    assert "${PUBLIC_DOMAIN" in caddy["environment"]["PUBLIC_DOMAIN"]

    # Memory bounds for a 1 GiB RAM Google Cloud e2-micro VM (384m + 384m + 128m = 896m).
    assert db["mem_limit"] == "384m"
    assert api["mem_limit"] == "384m"
    assert caddy["mem_limit"] == "128m"
    assert "shared_buffers=128MB" in db["command"]
    assert "max_connections=25" in db["command"]
    assert "--proxy-headers" in api["command"]
    assert api["build"]["args"]["BUILD_REVISION"] == "${BUILD_REVISION:-unknown}"


def test_caddyfile_terminates_tls_and_disables_websocket_buffering() -> None:
    text = CADDYFILE_PATH.read_text(encoding="utf-8")
    assert "{$PUBLIC_DOMAIN}" in text
    assert "reverse_proxy api:8000" in text
    assert "flush_interval -1" in text
    assert "health_uri /healthz" in text
    assert "Strict-Transport-Security" in text


def test_bootstrap_script_configures_2gb_swap_and_sslip_domain() -> None:
    raw = BOOTSTRAP_SCRIPT_PATH.read_bytes()
    assert b"\r\n" not in raw, "bootstrap-e2-micro.sh must use LF line endings for Linux execution"
    text = raw.decode("utf-8")
    assert text.startswith("#!/usr/bin/env bash")
    assert 'SWAP_SIZE_MB=2048' in text
    assert "vm.swappiness=10" in text
    assert ".sslip.io" in text
    assert "RELEASE_BACKEND_BASE_URL=https://" in text
    assert "RELEASE_BACKEND_WS_URL=wss://" in text


def test_pyproject_pins_verified_google_genai_sdk_version() -> None:
    pyproject_text = (REPO_ROOT / "backend" / "pyproject.toml").read_text(encoding="utf-8")
    assert '"google-genai==2.34.0"' in pyproject_text

