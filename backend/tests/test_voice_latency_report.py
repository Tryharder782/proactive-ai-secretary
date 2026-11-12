"""Offline latency analysis never substitutes writes/missing markers for rendered audio."""

import json

from scripts.report_voice_latency import distribution, summarize


def event(name: str, ms: int, *, turn: int = 1, source: str = "client", device: str = "APK test") -> dict:
    return {"source": "live_voice", "code": "voice_timing", "device_info": device, "details": json.dumps({
        "connection_id": "c1", "turn": turn, "event": name, "elapsed_ms": ms, "source": source,
    })}


def test_unordered_duplicate_markers_use_first_render_and_keep_releases_separate() -> None:
    rows = [event("socket_open", 10), event("provider_ready", 110), event("manual_input_end", 300),
            event("first_audio_received", 400), event("first_audio_write", 405, source="write_accepted"),
            event("first_audio_render", 450, source="playback_head"),
            event("first_audio_render", 700, source="playback_head"),
            event("first_audio_render", 999, source="playback_head", device="APK other")]
    reports = summarize({"client_events": list(reversed(rows))})
    other, report = reports
    assert report["metrics"]["manual_button_to_first_render"]["p50_ms"] == 150
    assert report["metrics"]["first_received_to_first_render"]["p50_ms"] == 50
    assert report["metrics"]["socket_to_provider_ready"]["p50_ms"] == 100
    assert report["metrics"]["provider_eos_notice_to_first_render"]["n"] == 0
    assert other["metrics"]["manual_button_to_first_render"]["p95_ms"] is None


def test_missing_render_interruption_and_bad_values_are_not_success_samples() -> None:
    rows = [event("manual_input_end", 1), event("first_audio_write", 2, source="write_accepted"),
            event("manual_input_end", 10, turn=2), event("first_audio_render", 20, turn=2, source="playback_head"),
            event("response_interrupted", 21, turn=2), {"source": "live_voice", "code": "voice_timing", "details": "{"},
            event("manual_input_end", -1), event("manual_input_end", True)]
    report, = summarize({"client_events": rows})
    assert report["observed_turns"] == 2
    assert report["interrupted_turns_excluded"] == 1
    assert report["metrics"]["manual_button_to_first_render"]["n"] == 0


def test_nearest_rank_percentiles_and_empty_sample_are_explicit() -> None:
    assert distribution(list(range(1, 21))) == {"n": 20, "p50_ms": 10, "p95_ms": 19, "small_sample": False}
    assert distribution([]) == {"n": 0, "p50_ms": None, "p95_ms": None, "small_sample": True}


def test_a_reply_that_started_then_failed_is_not_counted_as_successful_latency() -> None:
    rows = [event("manual_input_end", 1), event("first_audio_render", 20, source="playback_head"),
            event("playback_error", 30, source="playback_duration_limit")]
    report, = summarize({"client_events": rows})
    assert report["failed_turns_excluded"] == 1
    assert report["metrics"]["manual_button_to_first_render"]["n"] == 0


def test_os_silenced_capture_is_an_explicit_failure_not_a_successful_turn() -> None:
    report, = summarize({"client_events": [event("capture_error", 600, source="input_silenced")]})
    assert report["failed_turns_excluded"] == 1
    assert report["metrics"]["manual_button_to_first_render"]["n"] == 0
