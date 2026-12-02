"""Per-logical-turn numeric accounting and honest characterization of the open budget gap."""

import json
from types import SimpleNamespace
from unittest.mock import Mock

import pytest
from fastapi import FastAPI

from app.runtime import AppState
from app.services.usage import UsageMeter
from scripts.check_token_budget import estimate, fixture_request, probe
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed, post_tool_turn, task_call
from tests.test_interactions import persona as persona
from tests.test_interactions import state as state
from tests.test_interactions import tool_app as tool_app


def test_missing_counters_stay_unknown_and_do_not_look_free() -> None:
    meter = UsageMeter()
    meter.record(SimpleNamespace(total_input_tokens=100, total_cached_tokens=80, total_output_tokens=4))
    meter.record(SimpleNamespace(total_input_tokens=200, total_cached_tokens=None, total_output_tokens=5))
    assert meter.snapshot() == {
        "requests": 2,
        "total_input_tokens": 300,
        "total_cached_tokens": None,
        "total_output_tokens": 9,
    }


@pytest.mark.parametrize("failed", [False, True])
async def test_orchestrator_aggregates_rounds_and_does_not_log_private_text(
    state: AppState, tool_app: tuple[FastAPI, Mock], caplog: pytest.LogCaptureFixture, failed: bool
) -> None:
    app, _ = tool_app
    first = {
        "id": "step-1",
        "status": "requires_action",
        "steps": [task_call("call-1")],
        "usage": {"total_input_tokens": 100, "total_cached_tokens": 80, "total_output_tokens": 5},
    }
    final = {
        **completed("step-2", "private answer"),
        "usage": {"total_input_tokens": 150, "total_cached_tokens": 90, "total_output_tokens": 6},
    }
    state.genai_client = FakeLLMClient([first] if failed else [first, final])
    state.settings.orchestrator_fast_confirm_enabled = False
    caplog.set_level("INFO", logger="proactive_ai_backend")
    if failed:
        with pytest.raises(AssertionError):
            await post_tool_turn(app)
    else:
        assert (await post_tool_turn(app)).status_code == 200
    entries = [
        r.message.removeprefix("orchestrator_usage ")
        for r in caplog.records
        if r.message.startswith("orchestrator_usage ")
    ]
    assert len(entries) == 1
    report = json.loads(entries[0])
    assert report["requests"] == 2
    assert report["total_input_tokens"] == (None if failed else 250)
    assert report["total_cached_tokens"] == (None if failed else 170)
    assert report["total_output_tokens"] == (None if failed else 11)
    assert report["outcome"] == ("error" if failed else "completed")
    assert "private answer" not in caplog.text


def test_owner_approved_ten_task_baseline_has_a_size_regression_guard() -> None:
    request = fixture_request()
    report = estimate(request)
    assert not report["prompt_estimate_within_600"]
    assert report["tool_characters"] > 7000
    assert report["full_char_div_4"] > report["prompt_char_div_4"] > 600
    assert report["prompt_char_div_4"] <= 2090
    assert report["full_char_div_4"] <= 7190
    # P-12 adds neutral general-question routing and one read-only Flash tool: 1824/3879 char/4.
    # P-31 tightens prompt/persona to demo owner's compact profile (1710 char/4) and adds update_persona_profile (4388 full char/4).
    # P-32 adds complete_task/update_task/cancel_task lifecycle declarations (5124 full char/4).
    # P-33 adds mode shift-vs-bargain, allow_sleep_window and plan_schedule (5483 full char/4).
    # P-34 adds recurrence_rule on create_task and include_briefing on plan_schedule (1819 prompt / ~5560 full char/4).
    # P-60 adds transit-aware plan_commute & manage_saved_place (1895 prompt / 6100 full char/4); saved_places & timetables stay 0 tokens at rest.
    # P-61 replaces save_idea with manage_ideas, adds list_schedule/lookup_place_info/search_web/read_webpage + proactive unhinted trip checks (2000 prompt / 6709 full char/4).
    # These are size guards, not a new measured token baseline; runtime meters retain actual usage.
    # P-21 adds a grounded title selector and label/lookup guidance (measured usage is recorded separately).
    # P-16 adds one cancellation declaration and receipt guidance; these remain size guards, not token counts.
    # Owner accepts the measured 4435-token baseline; char/4 is only a separate size guard.


async def test_probe_compares_prompt_tools_and_repeat_without_execution() -> None:
    client = FakeLLMClient(
        [
            {
                **completed(f"probe-{i}"),
                "usage": {"total_input_tokens": 100 + i, "total_cached_tokens": 0, "total_output_tokens": 1},
            }
            for i in range(3)
        ]
    )
    reports = await probe(client, "configured-model")
    assert [r["total_input_tokens"] for r in reports] == [100, 101, 102]
    assert not client.requests[0]["tools"]
    assert client.requests[1]["tools"] == client.requests[2]["tools"]
    assert all(
        r["generation_config"]["tool_choice"] == "none" and r["previous_interaction_id"] is None
        for r in client.requests
    )
