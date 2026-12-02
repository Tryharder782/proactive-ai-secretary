"""P-10a: countdown identity, exact schedules and one shared effect across transports."""

import json
from datetime import datetime, timezone
from zoneinfo import ZoneInfo

import asyncpg
import pytest

from app.db.repository import MemoryRepository
from app.services import tools
from app.services.task_schedule import normalize_task_time
from app.services.tools import ToolContext, dispatch
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed, persona as persona, post_tool_turn, state as state, tool_app as tool_app
from tests.test_live import run_bridge, setup_live as setup_live, tool_message
from tests.test_tools import ctx as ctx


@pytest.mark.parametrize("seconds,title", [(30, "Чай"), (180, "Перерыв"), (14400, "Длинный таймер")])
async def test_countdowns_use_explicit_seconds_and_server_time(
    ctx: ToolContext, monkeypatch: pytest.MonkeyPatch, seconds: int, title: str
) -> None:
    fixed = datetime(2026, 11, 1, 5, 59, 50, tzinfo=timezone.utc)

    class FrozenDateTime(datetime):
        @classmethod
        def now(cls, tz=None):
            return fixed.astimezone(tz)

    monkeypatch.setattr(tools, "datetime", FrozenDateTime)
    ctx.persona.identity_summary.timezone = "America/New_York"
    result = await dispatch("create_task", {
        "title": title, "kind": "timer", "timer_seconds": seconds, "category": "life",
        "scheduled_at_iso": "2099-01-01T00:00:00Z", "duration_min": 45,
    }, ctx)
    assert not result.is_error
    saved = ctx.repo.create_task_record.await_args.args[1]
    scheduled = datetime.fromisoformat(saved.scheduled_at_iso)
    assert scheduled.timestamp() - fixed.timestamp() == seconds
    assert saved.duration_min == (seconds + 59) // 60
    assert result.alarm_directive.timer_seconds == seconds
    assert result.alarm_directive.trigger_at_epoch_ms == int(scheduled.timestamp() * 1000)
    assert result.alarm_directive.auto_open_live_mic is False
    assert result.payload["kind"] == "timer"
    assert result.payload["timer_seconds"] == seconds


@pytest.mark.parametrize("update", [
    {"timer_seconds": 0}, {"timer_seconds": 14401}, {"timer_seconds": 1.5}, {"timer_seconds": True},
    {"timer_seconds": None}, {"category": "study_exam"}, {"delegatable_to_ai": True},
    {"escalation_level": "fullscreen_lock"}, {"fallback_action": "Учиться"},
])
async def test_invalid_countdowns_never_create_a_task(ctx: ToolContext, update: dict) -> None:
    result = await dispatch("create_task", {
        "title": "Чай", "kind": "timer", "timer_seconds": 30, "category": "life", **update,
    }, ctx)
    assert result.is_error
    ctx.repo.create_task_record.assert_not_awaited()


async def test_a_timer_word_in_a_task_title_does_not_change_its_intent(ctx: ToolContext) -> None:
    result = await dispatch("create_task", {
        "title": "Купить таймер", "category": "life", "scheduled_at_iso": "2030-01-01T12:00:30",
        "deadline_iso": "2030-01-01T13:00:30", "duration_min": 5,
    }, ctx)
    assert not result.is_error
    assert result.payload["timer_seconds"] is None
    saved = ctx.repo.create_task_record.await_args.args[1]
    assert saved.scheduled_at_iso == "2030-01-01T12:00:30+09:00"
    assert saved.deadline_iso == "2030-01-01T13:00:30+09:00"
    assert result.alarm_directive.timer_seconds is None


async def test_short_task_is_not_a_timer_and_sync_cannot_downgrade_created_timer(ctx: ToolContext) -> None:
    invalid = await dispatch("create_task", {"title": "Работа", "category": "life", "duration_min": 1,
                                           "scheduled_at_iso": "2030-01-01T12:00:00Z"}, ctx)
    assert invalid.is_error
    ctx.repo.create_task_record.assert_not_awaited()
    created = await dispatch("create_task", {"title": "Чай", "kind": "timer", "category": "life", "timer_seconds": 30}, ctx)
    sync = await dispatch("sync_android_alarm_state", {"task_id": created.payload["task_id"],
        "trigger_at_epoch_ms": 1000, "escalation_level": "fullscreen_lock", "tts_kick_script": "Учёба"}, ctx)
    assert sync.is_error and sync.payload["error"] == "timer_already_scheduled"
    assert sync.alarm_directive is None


@pytest.mark.parametrize("local", ["2026-03-08T02:30:00", "2026-11-01T01:30:00"])
def test_ambiguous_or_nonexistent_task_time_requires_offset(local: str) -> None:
    with pytest.raises(ValueError):
        normalize_task_time(local, ZoneInfo("America/New_York"))
    assert normalize_task_time("2026-11-01T01:30:00-05:00", ZoneInfo("America/New_York")).endswith("-05:00")


async def test_rest_returns_timer_directive_without_sync_and_deduplicates_calls(state, tool_app) -> None:
    app, repo = tool_app
    state.settings.orchestrator_fast_confirm_enabled = False
    call = {"type": "function_call", "id": "countdown", "name": "create_task",
            "arguments": {"title": "Чай", "category": "life", "kind": "timer", "timer_seconds": 30}}
    state.genai_client = FakeLLMClient([
        {"id": "timer-turn", "status": "requires_action", "steps": [call, call]}, completed("timer-done"),
    ])
    response = await post_tool_turn(app)
    assert response.status_code == 200
    assert response.json()["alarm_directive"]["timer_seconds"] == 30
    assert response.json()["alarm_directive"]["auto_open_live_mic"] is False
    repo.create_task_record.assert_awaited_once()
    assert len(state.genai_client.requests) == 2


async def test_rest_keeps_every_distinct_timer_effect_in_a_batch(state, tool_app) -> None:
    app, repo = tool_app
    state.settings.orchestrator_fast_confirm_enabled = False
    ids = ["00000000-0000-0000-0000-000000000002", "00000000-0000-0000-0000-000000000003"]
    repo.create_task_record.side_effect = ids
    calls = [{"type": "function_call", "id": f"timer-{i}", "name": "create_task",
              "arguments": {"title": "Таймер", "category": "life", "kind": "timer", "timer_seconds": seconds}}
             for i, seconds in enumerate([30, 180])]
    state.genai_client = FakeLLMClient([
        {"id": "two-timers", "status": "requires_action", "steps": calls}, completed("two-done"),
    ])
    response = await post_tool_turn(app)
    assert response.status_code == 200
    assert [item["task_id"] for item in response.json()["alarm_directives"]] == ids
    assert [item["timer_seconds"] for item in response.json()["alarm_directives"]] == [30, 180]
    assert response.json()["alarm_directive"]["task_id"] == ids[-1]  # Legacy single-directive compatibility.
    assert repo.create_task_record.await_count == 2


async def test_live_returns_the_same_authoritative_timer_directive(setup_live) -> None:
    _, phone, repo, _ = setup_live
    message = tool_message("create_task", "timer-call", {
        "title": "Перерыв", "kind": "timer", "timer_seconds": 180, "category": "life",
    })
    session = await run_bridge(setup_live, [[message, message], []])
    repo.create_task_record.assert_awaited_once()
    frames = [frame for frame in phone.json if frame["type"] == "tool_result"]
    assert frames[0]["result"]["alarm_directive"]["timer_seconds"] == 180
    assert session.responses[0][0].response["device_execution"]["status"] == "confirmed"


@pytest.mark.integration
async def test_timer_identity_survives_rename_and_slice_keeps_seconds(
    database_repo: tuple[MemoryRepository, asyncpg.Connection], ctx: ToolContext
) -> None:
    repo, conn = database_repo
    ctx.repo = repo
    ctx.user_id = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    result = await dispatch("create_task", {"title": "Чай", "kind": "timer", "timer_seconds": 30, "category": "life"}, ctx)
    assert not result.is_error
    from uuid import UUID
    task_id = UUID(result.payload["task_id"])
    legacy_id = await conn.fetchval("""INSERT INTO tasks_state_machine(user_id,title,category,scheduled_at)
        VALUES ($1, 'Таймер старого прототипа', 'life', now()) RETURNING id""", ctx.user_id)
    from app.db.migrate import MIGRATIONS_DIR
    for _ in range(2):
        await conn.execute((MIGRATIONS_DIR / "010_typed_timers.sql").read_text(encoding="utf-8"))
    assert await conn.fetchval("SELECT timer_seconds FROM tasks_state_machine WHERE id=$1", legacy_id) is None
    await conn.execute("UPDATE tasks_state_machine SET title='Любое имя' WHERE id=$1", task_id)
    row = await conn.fetchrow("SELECT timer_seconds, duration_min FROM tasks_state_machine WHERE id=$1", task_id)
    assert (row["timer_seconds"], row["duration_min"]) == (30, 1)
    raw = await conn.fetchval("SELECT get_active_tasks_slice($1, now(), 'Asia/Tokyo')", ctx.user_id)
    entry = next(item for item in json.loads(raw) if item["id"] == str(task_id))
    assert entry["title"] == "Любое имя" and entry["timer_s"] == 30
    assert datetime.fromisoformat(entry["at"]).timestamp() == result.alarm_directive.trigger_at_epoch_ms // 1000
    with pytest.raises(asyncpg.CheckViolationError):
        await conn.execute("UPDATE tasks_state_machine SET category='study_exam' WHERE id=$1", task_id)
