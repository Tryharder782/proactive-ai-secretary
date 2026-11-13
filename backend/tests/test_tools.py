"""B-06: shared dispatch behavior and transport side effects without real services."""

import json
from unittest.mock import AsyncMock, Mock

import asyncpg
import pytest

from app.api.contracts import ActiveSubagentSession
from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.schemas.tools import ORCHESTRATOR_TOOL_DECLARATIONS
from app.services import tools
from app.services.tools import ToolContext, dispatch
from tests.test_interactions import TASK_ID, USER_ID, task_call
from tests.test_interactions import persona as persona
from tests.test_interactions import state as state


@pytest.fixture
def ctx(state: AppState, persona: UserPersonaState) -> ToolContext:
    repo = Mock(
        queue_homework=AsyncMock(return_value=USER_ID),
        create_task_record=AsyncMock(return_value=TASK_ID),
        finish_timer=AsyncMock(return_value={"status": "server_stopped", "task_id": TASK_ID, "end_reason": "cancelled"}),
        reschedule_task_record=AsyncMock(return_value={"snooze_count": 2}),
        complete_task_record=AsyncMock(
            return_value={
                "status": "completed",
                "task_id": TASK_ID,
                "title": "Сети",
                "actual_duration_min": 50,
                "already_terminal": False,
            }
        ),
        update_task_record=AsyncMock(
            return_value={
                "status": "pending",
                "task_id": TASK_ID,
                "title": "Сети: ОСПФ",
                "scheduled_at_iso": "2026-11-05T15:00:00+09:00",
                "escalation_level": "soft_push",
                "delegatable_to_ai": False,
                "recurrence_rule": "weekdays",
                "changed_fields": ["recurrence_rule", "scheduled_at_iso", "title"],
                "schedule_changed": True,
            }
        ),
        cancel_task_record=AsyncMock(
            return_value={
                "status": "cancelled",
                "task_id": TASK_ID,
                "title": "Сети",
                "already_terminal": False,
            }
        ),
        search_episodic_memory=AsyncMock(return_value=[{"event_type": "task_snoozed"}]),
        update_persona_profile=AsyncMock(return_value=persona),
        get_schedule_planning_snapshot=AsyncMock(
            return_value={"active_tasks": [], "completed_history": [], "delegation_candidates": []}
        ),
        append_episodic_log=AsyncMock(),
    )
    return ToolContext(USER_ID, persona, repo, state)


ARGS = {
    "answer_question": {"question": "Столица Японии?"},
    "update_persona_profile": {"sleep_window": "23:30-07:30", "resistance_level": 2},
    "cancel_timer": {"task_id": TASK_ID},
    "create_task": task_call("test")["arguments"],
    "reschedule_task": {
        "task_id": TASK_ID,
        "new_scheduled_at_iso": "2026-11-05T00:00:00Z",
        "reason": "Устал",
        "next_escalation_level": "fullscreen_lock",
        "fallback_action": "15 минут учёбы",
    },
    "complete_task": {
        "task_id": TASK_ID,
        "actual_duration_min": 50,
        "completion_note": "Решил обе задачи",
    },
    "update_task": {
        "task_id": TASK_ID,
        "title": "Сети: ОСПФ",
        "scheduled_at_iso": "2026-11-05T15:00:00+09:00",
        "recurrence_rule": "weekdays",
    },
    "cancel_task": {
        "task_id": TASK_ID,
        "reason": "Зал закрыт на санитарный день",
    },
    "plan_schedule": {
        "title": "Зал",
        "category": "life",
        "preferred_start_iso": "2026-11-05T18:30:00+09:00",
    },
    "delegate_homework_worker": {
        "task_id": TASK_ID,
        "subject": "История",
        "assignment_prompt": "Конспект",
        "target_ready_by_iso": "2026-11-05T00:00:00Z",
    },
    "sync_android_alarm_state": {
        "task_id": TASK_ID,
        "trigger_at_epoch_ms": 1000,
        "escalation_level": "fullscreen_lock",
        "tts_kick_script": "Пора учиться",
    },
    "spawn_study_subagent": {"task_id": TASK_ID, "topic": "BGP"},
    "search_memory": {"query": "Причины переноса", "category_filter": "task_snoozed", "top_k": 3},
}


async def test_question_timeout_is_not_a_database_error(ctx, monkeypatch):
    monkeypatch.setattr(tools, "answer_question", AsyncMock(side_effect=TimeoutError()))
    result = await dispatch("answer_question", {"question": "Столица Японии?"}, ctx)
    assert result.is_error and result.payload["error"] == "answer_timeout"


@pytest.mark.parametrize("name", list(ARGS))
async def test_each_declared_tool_returns_result_and_side_effects(
    ctx: ToolContext, name: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    assert set(ARGS) == {tool["name"] for tool in ORCHESTRATOR_TOOL_DECLARATIONS}
    tts = AsyncMock(return_value="base64-audio")
    embedding = AsyncMock(return_value=[0.1, 0.2])
    session = ActiveSubagentSession(
        subagent_interaction_id="tutor-1", task_id=TASK_ID, opening_question="Что такое BGP?", time_limit_min=45
    )
    spawn = AsyncMock(return_value=session)
    monkeypatch.setattr(tools, "synthesize_tts_kick", tts)
    monkeypatch.setattr(tools, "compute_embedding", embedding)
    monkeypatch.setattr(tools, "spawn_isolated_study_subagent", spawn)
    monkeypatch.setattr(tools, "answer_question", AsyncMock(return_value={"route": "answer", "answer": "Токио."}))
    result = await dispatch(name, json.dumps(ARGS[name]), ctx)
    assert not result.is_error
    assert result.action["tool"] == name
    if name == "create_task":
        ctx.repo.create_task_record.assert_awaited_once()
        assert ctx.repo.create_task_record.await_args.args[0] == USER_ID
        assert result.payload["task_id"] == TASK_ID
        assert result.payload["title"] == "Сети"
        assert result.payload["scheduled_at"] == "2026-11-04T18:00:00+09:00"
        assert result.payload["timer_seconds"] is None
    elif name == "reschedule_task":
        ctx.repo.reschedule_task_record.assert_awaited_once()
        assert result.payload["fallback_action"] == "15 минут учёбы"
        assert result.payload["snooze_count"] == 2
    elif name == "delegate_homework_worker":
        assert len(result.background_jobs) == 1
        job = result.background_jobs[0]
        assert job.function is tools.run_background_homework_worker
        assert job.args[0] == USER_ID
        assert job.args[1].task_id == TASK_ID
        assert job.kwargs == {"state": ctx.state, "generation": USER_ID}
        ctx.repo.queue_homework.assert_awaited_once_with(USER_ID, job.args[1], attempt_limit=3)
    elif name == "sync_android_alarm_state":
        assert result.alarm_directive.tts_audio_base64 == "base64-audio"
        assert result.alarm_directive.task_id == TASK_ID
        assert result.alarm_directive.escalation_level.value == "fullscreen_lock"
        tts.assert_awaited_once()
    elif name == "spawn_study_subagent":
        assert result.subagent_session is session
        assert result.payload["subagent_interaction_id"] == "tutor-1"
        assert spawn.await_args.kwargs["state"] is ctx.state
    elif name == "search_memory":
        ctx.repo.search_episodic_memory.assert_awaited_once_with(USER_ID, [0.1, 0.2], 3, "task_snoozed")
        assert result.action["matches_count"] == 1
    elif name == "update_persona_profile":
        ctx.repo.update_persona_profile.assert_awaited_once()
        ctx.repo.append_episodic_log.assert_awaited_once()
        assert result.payload["status"] == "updated"
    elif name == "complete_task":
        ctx.repo.complete_task_record.assert_awaited_once()
        assert result.payload["actual_duration_min"] == 50
    elif name == "update_task":
        ctx.repo.update_task_record.assert_awaited_once()
        assert result.alarm_directive is not None
        assert result.alarm_directive.task_id == TASK_ID
    elif name == "cancel_task":
        ctx.repo.cancel_task_record.assert_awaited_once()
        assert result.payload["status"] == "cancelled"
    elif name == "plan_schedule":
        ctx.repo.get_schedule_planning_snapshot.assert_awaited_once()
        assert result.payload["estimated_duration_min"] == 75
        assert result.payload["sleep_window"] == ctx.persona.daily_routine.sleep_window
    if name not in {"sync_android_alarm_state", "create_task", "update_task"}:
        assert result.alarm_directive is None
    if name != "spawn_study_subagent":
        assert result.subagent_session is None
    if name != "delegate_homework_worker":
        assert not result.background_jobs


@pytest.mark.parametrize(
    "name,args,code",
    [
        ("unknown", {}, "unknown_tool"),
        ("create_task", {}, "invalid_arguments"),
        ("create_task", "invalid json", "invalid_arguments"),
        ("search_memory", {"query": "test", "top_k": 0}, "invalid_arguments"),
    ],
)
async def test_invalid_calls_have_no_side_effects(ctx: ToolContext, name: str, args: dict | str, code: str) -> None:
    result = await dispatch(name, args, ctx)
    assert result.is_error and result.payload["error"] == code
    assert result.action is None
    assert result.alarm_directive is None
    assert result.subagent_session is None
    assert not result.background_jobs
    ctx.repo.create_task_record.assert_not_called()


@pytest.mark.parametrize(
    "error,code",
    [
        (ValueError("missing task"), "invalid_arguments"),
        (asyncpg.PostgresError("private database detail"), "database_error"),
        (OSError("connection failed"), "database_error"),
        (RuntimeError("internal detail"), "tool_error"),
    ],
)
async def test_execution_errors_return_error_outcomes(ctx: ToolContext, error: Exception, code: str) -> None:
    ctx.repo.reschedule_task_record.side_effect = error
    result = await dispatch("reschedule_task", ARGS["reschedule_task"], ctx)
    assert result.is_error
    assert result.payload["error"] == code
    assert str(error) not in json.dumps(result.payload)
    assert result.action is None and result.alarm_directive is None


@pytest.mark.parametrize("embedding", [None, []])
async def test_unavailable_embedding_is_an_error_not_empty_success(
    ctx: ToolContext, monkeypatch: pytest.MonkeyPatch, embedding: list | None
) -> None:
    monkeypatch.setattr(tools, "compute_embedding", AsyncMock(return_value=embedding))
    result = await dispatch("search_memory", ARGS["search_memory"], ctx)
    assert result.is_error
    assert result.payload["error"] == "embedding_unavailable"
    ctx.repo.search_episodic_memory.assert_not_called()


@pytest.mark.parametrize("category", [None, "task_snoozed"])
async def test_memory_search_filters_before_final_limit(state: AppState, category: str | None) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetch.return_value = [{"log_id": "match", "event_type": "task_snoozed"}]
    result = await MemoryRepository(state.db_pool).search_episodic_memory(USER_ID, [0.1], 3, category)
    sql, *args = conn.fetch.await_args.args
    assert "WHERE ($4::text IS NULL OR event_type = $4)" in sql
    assert sql.index("WHERE") < sql.index("LIMIT $3")
    assert args == [USER_ID, [0.1], 3, category, 3 if category is None else None]
    assert result == [{"log_id": "match", "event_type": "task_snoozed"}]


async def test_create_task_timer_shifts_now_schedule_and_computes_timer_seconds(ctx: ToolContext) -> None:
    from datetime import datetime, timezone

    now_iso = datetime.now(timezone.utc).isoformat()
    result = await dispatch(
        "create_task",
        {
            "title": "Таймер на 3 минуты",
            "kind": "timer",
            "timer_seconds": 180,
            "category": "life",
            "scheduled_at_iso": now_iso,
            "duration_min": 3,
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not result.is_error
    assert result.payload["status"] == "created"
    assert result.payload["duration_min"] == 3
    assert result.payload["timer_seconds"] == 180
    saved_args = ctx.repo.create_task_record.await_args.args[1]
    assert saved_args.duration_min == 3
    assert datetime.fromisoformat(saved_args.scheduled_at_iso) > datetime.fromisoformat(now_iso)


async def test_create_task_propagates_category_to_payload_and_alarm_directive(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta, timezone

    future_iso = (datetime.now(timezone.utc) + timedelta(hours=1)).isoformat()
    result = await dispatch(
        "create_task",
        {
            "title": "Растяжка",
            "category": "life",
            "scheduled_at_iso": future_iso,
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not result.is_error
    assert result.payload["category"] == "life"
    assert result.alarm_directive is not None
    assert result.alarm_directive.category == "life"
