"""Fetch one tester's remote telemetry, usage/cost, screen time, and crash report without LLM calls."""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urlparse
from urllib.request import Request, urlopen
from uuid import UUID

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


def _format_duration_ms(ms: int) -> str:
    total_sec = max(0, int(ms)) // 1000
    hours, rem = divmod(total_sec, 3600)
    minutes = rem // 60
    if hours > 0:
        return f"{hours}ч {minutes}м"
    return f"{minutes}м"


def _print_summary(report: dict[str, Any]) -> None:
    build = report.get("build", {})
    llm = report.get("usage_summary", {}).get("summary", {})
    month_tot = report.get("usage_summary", {}).get("month_total", {})
    app_sum = report.get("app_usage_summary", {}).get("summary", {})
    counts = report.get("client_event_counts", {})
    print(f"=== Tester Report: {report.get('user_id')} ===")
    print(
        f"Persona: {report.get('persona_name')} | {report.get('persona_location')} ({report.get('persona_timezone')})"
    )
    print(f"Range: {report.get('range')} | Generated: {report.get('generated_at_iso')}")
    print(f"Server: rev={build.get('revision', '?')[:7]} api={build.get('api_version', '?')}")
    print(
        "LLM Usage: "
        f"requests={llm.get('requests_total', 0)} errors={llm.get('errors_total', 0)} "
        f"window_usd={llm.get('estimated_cost_usd')} month_usd={month_tot.get('estimated_cost_usd')} "
        f"p50={llm.get('p50_latency_ms')}ms p95={llm.get('p95_latency_ms')}ms"
    )
    print(
        "App Usage: "
        f"total={_format_duration_ms(int(app_sum.get('total_foreground_ms', 0)))} "
        f"launches={app_sum.get('total_launches', 0)} "
        f"apps={app_sum.get('active_apps_count', 0)} top={app_sum.get('top_app_label')}"
    )
    print(
        "Client Events (Postgres): "
        f"error={counts.get('error', 0)} warning={counts.get('warning', 0)} info={counts.get('info', 0)}"
    )
    events = report.get("client_events", [])
    if events:
        print("\nLatest client events:")
        for ev in events[:15]:
            print(
                f"  [{ev.get('created_at_iso')}] {ev.get('level', '').upper()} "
                f"{ev.get('source')}/{ev.get('code')}: {ev.get('message')}"
            )
    turns = report.get("recent_turns", [])
    if turns:
        print("\nRecent LLM turns:")
        for turn in turns[:10]:
            print(
                f"  [{turn.get('created_at_local_iso')}] {turn.get('primary_purpose')} "
                f"steps={turn.get('step_count')} usd={turn.get('estimated_cost_usd')} "
                f"| in={turn.get('input_preview')!r} | out={turn.get('output_preview')!r}"
            )
    top_apps = report.get("app_usage_summary", {}).get("by_app", [])
    if top_apps:
        print("\nTop apps:")
        for app in top_apps[:10]:
            print(
                f"  {app.get('app_label')} ({app.get('category_label')}): "
                f"{_format_duration_ms(int(app.get('foreground_ms', 0)))} "
                f"launches={app.get('launch_count', 0)}"
            )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--user-id", required=True, type=UUID, help="Target tester/owner UUID")
    parser.add_argument("--range", dest="range_key", choices=("24h", "7d", "30d"), default="7d")
    parser.add_argument("--level", choices=("error", "warning", "info"), default=None)
    parser.add_argument("--events-limit", type=int, default=50)
    parser.add_argument("--turns-limit", type=int, default=20)
    parser.add_argument("--summary", action="store_true", help="Print concise human-readable report instead of JSON")
    parser.add_argument("--base-url", help="Defaults to RELEASE_BACKEND_BASE_URL in android-app/local.properties")
    args = parser.parse_args()

    if not 1 <= args.events_limit <= 500:
        parser.error("--events-limit must be 1..500")
    if not 1 <= args.turns_limit <= 100:
        parser.error("--turns-limit must be 1..100")

    root = Path(__file__).resolve().parents[2]
    sys.path.insert(0, str(root / "backend"))
    from app.config import Settings

    props = _load_local_properties(root)
    base = _validate_base_url(
        args.base_url or props.get("RELEASE_BACKEND_BASE_URL") or DEFAULT_PUBLIC_BASE_URL
    )
    settings = Settings()
    internal_token = settings.internal_api_token.get_secret_value()
    if not internal_token:
        raise SystemExit("INTERNAL_API_TOKEN is required in .env")

    params: dict[str, Any] = {
        "range": args.range_key,
        "events_limit": args.events_limit,
        "turns_limit": args.turns_limit,
    }
    if args.level:
        params["level"] = args.level
    url = f"{base}/internal/testers/{args.user_id}/report?{urlencode(params)}"
    req = Request(url, headers={"Authorization": "Bearer " + internal_token})
    try:
        with urlopen(req, timeout=30) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
    except HTTPError as err:
        raise SystemExit(f"Tester report request failed with HTTP {err.code}") from None
    except (URLError, TimeoutError) as err:
        raise SystemExit(f"Tester report request failed: {type(err).__name__}: {err}") from None

    if args.summary:
        _print_summary(payload)
    else:
        print(json.dumps(payload, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
