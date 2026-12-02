"""Verify live GCP HTTPS deployment without triggering model generation or printing credentials."""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import urlparse
from urllib.request import Request, urlopen
from zoneinfo import ZoneInfo

DEFAULT_PUBLIC_BASE_URL = os.environ.get("RELEASE_BACKEND_BASE_URL", "")


def _load_local_properties(root: Path) -> dict[str, str]:
    props: dict[str, str] = {}
    path = root / "android-app" / "local.properties"
    if not path.exists():
        return props
    for line in path.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            props[key.strip()] = value.strip().replace("\\:", ":")
    return props


def _validate_base_url(raw: str) -> str:
    base = raw.rstrip("/")
    parsed = urlparse(base)
    if (
        parsed.username
        or parsed.password
        or not parsed.hostname
        or (
            parsed.scheme != "https"
            and not (parsed.scheme == "http" and parsed.hostname in {"127.0.0.1", "localhost"})
        )
    ):
        raise SystemExit("Configure a valid HTTPS backend URL (HTTP is allowed only for local loopback)")
    return base


def _request_json(
    url: str,
    *,
    method: str = "GET",
    token: str | None = None,
    payload: dict[str, Any] | None = None,
) -> tuple[int, Any]:
    headers: dict[str, str] = {}
    data: bytes | None = None
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if payload is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(payload).encode("utf-8")
    req = Request(url, data=data, headers=headers, method=method)
    try:
        with urlopen(req, timeout=25) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, (json.loads(raw) if raw else None)
    except HTTPError as err:
        return err.code, None
    except (URLError, TimeoutError) as err:
        raise SystemExit(f"Live request to {url} failed: {type(err).__name__}: {err}") from None


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", help="Defaults to RELEASE_BACKEND_BASE_URL in android-app/local.properties")
    parser.add_argument("--expected-revision", help="Require exact 40-char hex git SHA on /api/v1/system/status")
    parser.add_argument("--check-commute", action="store_true", help="Also run zero-LLM POST /api/v1/commute/plan check")
    args = parser.parse_args()

    if args.expected_revision and not re.fullmatch(r"[0-9a-f]{40}", args.expected_revision):
        parser.error("--expected-revision must be a 40-char lowercase hex SHA")

    root = Path(__file__).resolve().parents[2]
    sys.path.insert(0, str(root / "backend"))
    from app.config import Settings

    props = _load_local_properties(root)
    base = _validate_base_url(
        args.base_url or props.get("RELEASE_BACKEND_BASE_URL") or DEFAULT_PUBLIC_BASE_URL
    )
    settings = Settings()

    device_token = props.get("DEVICE_API_TOKEN") or os.environ.get("DEVICE_API_TOKEN", "")
    if not device_token and settings.device_tokens:
        device_token = next(iter(settings.device_tokens.values()))[0].get_secret_value()
    internal_token = settings.internal_api_token.get_secret_value()
    if not device_token or not internal_token:
        raise SystemExit("Both device and internal bearer tokens are required in .env or local.properties")

    st_hz, body_hz = _request_json(f"{base}/healthz")
    assert st_hz == 200 and isinstance(body_hz, dict) and body_hz.get("status") == "ok", f"/healthz failed: {st_hz}"

    st_sys_u, _ = _request_json(f"{base}/api/v1/system/status")
    st_sys_d, body_sys_d = _request_json(f"{base}/api/v1/system/status", token=device_token)
    st_sys_i, _ = _request_json(f"{base}/api/v1/system/status", token=internal_token)
    assert (st_sys_u, st_sys_d, st_sys_i) == (401, 200, 401), (
        f"/api/v1/system/status auth matrix failed: {(st_sys_u, st_sys_d, st_sys_i)}"
    )
    build = body_sys_d.get("build", {}) if isinstance(body_sys_d, dict) else {}
    if args.expected_revision and build.get("revision") != args.expected_revision:
        raise SystemExit(
            f"Revision mismatch: expected {args.expected_revision}, got {build.get('revision')!r}"
        )

    st_diag_u, _ = _request_json(f"{base}/internal/diagnostics/recent?limit=5")
    st_diag_d, _ = _request_json(f"{base}/internal/diagnostics/recent?limit=5", token=device_token)
    st_diag_i, body_diag_i = _request_json(f"{base}/internal/diagnostics/recent?limit=5", token=internal_token)
    assert (st_diag_u, st_diag_d, st_diag_i) == (401, 401, 200), (
        f"/internal/diagnostics/recent auth matrix failed: {(st_diag_u, st_diag_d, st_diag_i)}"
    )
    diag_items = len(body_diag_i.get("items", [])) if isinstance(body_diag_i, dict) else 0

    result: dict[str, Any] = {
        "base_url": base,
        "healthz": st_hz,
        "system_status_codes": [st_sys_u, st_sys_d, st_sys_i],
        "build": build,
        "diagnostics_codes": [st_diag_u, st_diag_d, st_diag_i],
        "diagnostics_items": diag_items,
    }

    if args.check_commute:
        tomorrow_iso = (datetime.now(ZoneInfo("Asia/Tokyo")).date() + timedelta(days=1)).isoformat()
        payload = {
            "destination": "Мэрия Кофу (Kofu City Hall)",
            "destination_query_ja": "甲府市役所",
            "date_iso": f"{tomorrow_iso}T09:00:00+09:00",
        }
        st_com_u, _ = _request_json(f"{base}/api/v1/commute/plan", method="POST", payload=payload)
        st_com_d, body_com_d = _request_json(
            f"{base}/api/v1/commute/plan",
            method="POST",
            token=device_token,
            payload=payload,
        )
        assert (st_com_u, st_com_d) == (401, 200), f"/api/v1/commute/plan failed: {(st_com_u, st_com_d)}"
        assert isinstance(body_com_d, dict) and body_com_d.get("date") == tomorrow_iso
        assert isinstance(body_com_d.get("hours_check_hint"), str) and body_com_d["hours_check_hint"]
        assert body_com_d.get("weather") is not None
        result["commute"] = {
            "codes": [st_com_u, st_com_d],
            "date": body_com_d.get("date"),
            "day_of_week_ru": body_com_d.get("day_of_week_ru"),
            "timetable_source": body_com_d.get("timetable_source"),
            "weather_source": (body_com_d.get("weather") or {}).get("source"),
        }

    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
