"""Read current release diagnostics without provider calls or printing credentials.

Run with the backend venv. Credentials stay in the existing local environment/properties.
Recognized text is printed only with --kind recognition and is never saved by this utility.
"""

import argparse
import json
import os
import secrets
import sys
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlparse
from urllib.request import Request, urlopen
from uuid import UUID


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--kind", choices=("status", "timings", "recognition", "events"), default="status")
    parser.add_argument("--base-url", help="Defaults to RELEASE_BACKEND_BASE_URL in android-app/local.properties")
    parser.add_argument("--api-revision", help="Refuse to use a snapshot from a different deployment")
    parser.add_argument("--apk-revision", help="Filter numeric events to this APK source revision")
    parser.add_argument("--user-id", type=UUID, help="Defaults to owner of the configured device token")
    parser.add_argument("--limit", type=int, default=20)
    parser.add_argument("--save-timings", type=Path, help="Create a numeric-only snapshot; refuses overwrite")
    args = parser.parse_args()
    if not 1 <= args.limit <= 200:
        parser.error("--limit must be 1..200")
    if args.save_timings and args.kind != "timings":
        parser.error("Only numeric timings may be saved; recognized text is memory-only")

    root = Path(__file__).resolve().parents[2]
    sys.path.insert(0, str(root / "backend"))
    from app.config import Settings

    props = {}
    path = root / "android-app/local.properties"
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.lstrip().startswith("#"):
                key, value = line.split("=", 1)
                props[key.strip()] = value.strip().replace("\\:", ":")
    base = (args.base_url or props.get("RELEASE_BACKEND_BASE_URL", "")).rstrip("/")
    target = urlparse(base)
    if (
        target.username
        or target.password
        or not target.hostname
        or (
            target.scheme != "https" and not (target.scheme == "http" and target.hostname in {"127.0.0.1", "localhost"})
        )
    ):
        parser.error("Configure a valid HTTPS backend URL (HTTP is allowed only for local loopback)")
    settings = Settings()
    device_token = props.get("DEVICE_API_TOKEN") or os.environ.get("DEVICE_API_TOKEN", "")
    if args.kind == "status":
        token, route = device_token, "/api/v1/system/status"
    else:
        token = settings.internal_api_token.get_secret_value()
        route = "/internal/diagnostics/recent?limit=200"
    if not token:
        parser.error("Required credentials are not configured; never pass them as command arguments")
    try:
        with urlopen(Request(base + route, headers={"Authorization": "Bearer " + token}), timeout=25) as response:
            snapshot = json.load(response)
    except (HTTPError, URLError, TimeoutError) as error:
        raise SystemExit(f"Diagnostics request failed: {getattr(error, 'code', type(error).__name__)}") from None
    if args.api_revision and snapshot["build"]["revision"] != args.api_revision:
        parser.error("API revision changed; check current status before using the old checkpoint")
    if args.kind == "status":
        result = {"build": snapshot["build"], "provider_status": snapshot.get("provider_status")}
    else:
        owners = [
            user
            for user, tokens in settings.device_tokens.items()
            if device_token and any(secrets.compare_digest(value.get_secret_value(), device_token) for value in tokens)
        ]
        user = str(args.user_id) if args.user_id else str(owners[0]) if len(owners) == 1 else None
        if user is None:
            parser.error("Cannot identify owner; configure the device token/map or supply --user-id")
        if args.kind == "recognition":
            if "voice_recognitions" not in snapshot:
                parser.error("This API does not expose the ASR journal")
            fields = (
                "timestamp_iso",
                "connection_id",
                "provider_turn",
                "sequence",
                "fragment",
                "recognized_text",
                "finished",
                "truncated",
                "model",
                "api_revision",
            )
            rows = [row for row in snapshot["voice_recognitions"] if row.get("user_id") == user]
            result = {
                "build": snapshot["build"],
                "records": [{key: row.get(key) for key in fields} for row in rows[: args.limit]],
            }
        elif args.kind == "events":
            client_rows = [
                row
                for row in snapshot.get("client_events", [])
                if row.get("user_id") == user
                and (
                    not args.apk_revision
                    or (row.get("device_info") or "").startswith("APK " + args.apk_revision)
                )
            ][: args.limit]
            server_rows = snapshot.get("server_logs", [])[: args.limit]
            result = {
                "build": snapshot["build"],
                "client_events": client_rows,
                "server_logs": server_rows,
            }
        else:
            from scripts.report_voice_latency import summarize

            rows = []
            for row in snapshot.get("client_events", []):
                if row.get("user_id") != user or row.get("source") != "live_voice" or row.get("code") != "voice_timing":
                    continue
                if args.apk_revision and not (row.get("device_info") or "").startswith("APK " + args.apk_revision):
                    continue
                detail = json.loads(row["details"])
                if set(detail) <= {"connection_id", "turn", "event", "elapsed_ms", "source"}:
                    rows.append(
                        {key: row.get(key) for key in ("timestamp_iso", "source", "code", "details", "device_info")}
                    )
            numeric = {"build": snapshot["build"], "client_events": rows}
            if args.save_timings:
                args.save_timings.parent.mkdir(parents=True, exist_ok=True)
                with args.save_timings.open("x", encoding="utf-8") as output:
                    json.dump(numeric, output, ensure_ascii=False, indent=2)
            result = {"build": snapshot["build"], "timing_events": len(rows), "report": summarize(numeric)}
    sys.stdout.reconfigure(encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
