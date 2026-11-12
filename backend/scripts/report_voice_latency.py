"""Summarize a saved diagnostics snapshot without credentials, network or transcript output.

Usage: python -m scripts.report_voice_latency snapshot.json
All intervals use the same device monotonic clock. Provider EOS is notification receipt,
manual EOS is a button press, and playback-head progress is not proof of audible sound.
"""

from __future__ import annotations

import argparse
import json
import math
from collections import defaultdict
from pathlib import Path
from typing import Any


def distribution(values: list[int]) -> dict[str, int | bool | None]:
    ordered = sorted(values)
    return {
        "n": len(ordered),
        "p50_ms": ordered[math.ceil(len(ordered) * 0.5) - 1] if ordered else None,
        "p95_ms": ordered[math.ceil(len(ordered) * 0.95) - 1] if ordered else None,
        "small_sample": len(ordered) < 20,
    }


def summarize(snapshot: dict[str, Any]) -> list[dict[str, Any]]:
    groups: dict[str, dict[tuple[str, int], list[dict[str, Any]]]] = defaultdict(lambda: defaultdict(list))
    for row in snapshot.get("client_events", []):
        if row.get("source") != "live_voice" or row.get("code") != "voice_timing":
            continue
        try:
            event = json.loads(row["details"])
            if (not isinstance(event, dict) or not isinstance(event.get("connection_id"), str)
                    or not event["connection_id"] or type(event.get("turn")) is not int or event["turn"] < 1
                    or type(event.get("elapsed_ms")) is not int or event["elapsed_ms"] < 0):
                continue
        except (ValueError, KeyError, TypeError):
            continue
        groups[row.get("device_info") or "unknown"][event["connection_id"], event["turn"]].append(event)

    reports = []
    for device, turns in sorted(groups.items()):
        metrics: dict[str, list[int]] = {name: [] for name in (
            "socket_to_provider_ready", "manual_button_to_first_render", "provider_eos_notice_to_first_render",
            "first_received_to_first_render",
        )}
        connections: dict[str, list[dict[str, Any]]] = defaultdict(list)
        interrupted = 0
        failed = 0
        for (connection, _), events in turns.items():
            connections[connection].extend(events)
            was_interrupted = any(e.get("event") == "response_interrupted" for e in events)
            was_failed = any(e.get("event") in {"playback_error", "capture_error"} for e in events)
            interrupted += int(was_interrupted)
            failed += int(was_failed)
            if was_interrupted or was_failed:
                continue
            render = min((e["elapsed_ms"] for e in events
                          if e.get("event") == "first_audio_render" and e.get("source") == "playback_head"),
                         default=None)
            for name, start, source in (
                ("manual_button_to_first_render", "manual_input_end", "client"),
                ("provider_eos_notice_to_first_render", "input_ended", "provider"),
                ("first_received_to_first_render", "first_audio_received", "client"),
            ):
                before = min((e["elapsed_ms"] for e in events
                              if e.get("event") == start and e.get("source") == source), default=None)
                if before is not None and render is not None and render >= before:
                    metrics[name].append(render - before)
        for events in connections.values():
            opened = min((e["elapsed_ms"] for e in events if e.get("event") == "socket_open"), default=None)
            ready = min((e["elapsed_ms"] for e in events if e.get("event") == "provider_ready"), default=None)
            if opened is not None and ready is not None and ready >= opened:
                metrics["socket_to_provider_ready"].append(ready - opened)
        reports.append({
            "device_info": device, "observed_turns": len(turns), "interrupted_turns_excluded": interrupted,
            "failed_turns_excluded": failed,
            "metrics": {name: distribution(values) for name, values in metrics.items()},
            "limitations": "Best-effort bounded diagnostics; missing milestones are not zero. "
                           "Provider EOS is receipt time; manual EOS is button time; render is an OS playback-head proxy. "
                           "This does not measure acoustic speech end or confirm human hearing.",
        })
    return reports


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    args = parser.parse_args()
    print(json.dumps(summarize(json.loads(args.snapshot.read_text(encoding="utf-8"))), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
