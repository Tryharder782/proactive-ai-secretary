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
from app.services import tools, web_tools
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
        create_idea_record=AsyncMock(
            return_value={
                "id": TASK_ID,
                "title": "Бот для трекинга расходов",
                "body": "Через Telegram",
                "tag": "Проект",
                "pinned": False,
                "archived": False,
                "created_at_iso": "2026-11-27T12:00:00+00:00",
                "updated_at_iso": "2026-11-27T12:00:00+00:00",
            }
        ),
        list_ideas=AsyncMock(return_value=[]),
        list_schedule_range=AsyncMock(return_value=[]),
        list_saved_places=AsyncMock(return_value=[]),
        upsert_saved_place=AsyncMock(
            return_value={
                "id": TASK_ID,
                "alias": "дом",
                "label": "Дом у Сакаори",
                "query_ja": None,
                "latitude": 35.657,
                "longitude": 138.600,
                "nearest_station": "sakaori",
                "walk_to_station_min": 5,
                "is_default_origin": True,
                "created_at_iso": "2026-11-28T12:00:00+00:00",
                "updated_at_iso": "2026-11-28T12:00:00+00:00",
            }
        ),
        delete_saved_place=AsyncMock(return_value=True),
        get_finance_settings=AsyncMock(
            return_value={
                "user_id": str(USER_ID),
                "base_currency": "JPY",
                "monthly_spending_limit": None,
                "nightly_advice_enabled": False,
            }
        ),
        upsert_finance_settings=AsyncMock(
            return_value={
                "user_id": str(USER_ID),
                "base_currency": "JPY",
                "monthly_spending_limit": 80000.0,
                "nightly_advice_enabled": False,
            }
        ),
        get_fx_rates=AsyncMock(return_value=None),
        upsert_fx_rates=AsyncMock(),
        create_finance_transaction=AsyncMock(
            return_value={
                "id": TASK_ID,
                "user_id": str(USER_ID),
                "kind": "debit",
                "category": "food",
                "title": "Кофе",
                "amount": 480.0,
                "currency": "JPY",
                "base_amount": 480.0,
                "base_currency": "JPY",
                "fx_rate": 1.0,
                "fx_source": "identity",
                "note": "",
                "source": "assistant",
                "occurred_at": __import__("datetime").datetime(
                    2026, 12, 2, 12, 0, tzinfo=__import__("datetime").timezone.utc
                ),
                "created_at": __import__("datetime").datetime(
                    2026, 12, 2, 12, 0, tzinfo=__import__("datetime").timezone.utc
                ),
                "updated_at": __import__("datetime").datetime(
                    2026, 12, 2, 12, 0, tzinfo=__import__("datetime").timezone.utc
                ),
            }
        ),
        list_finance_transactions=AsyncMock(return_value=[]),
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
    "save_idea": {"title": "Бот для трекинга расходов", "body": "Через Telegram", "tag": "Проект"},
    "manage_ideas": {"action": "list", "query": "бот"},
    "list_schedule": {"start_date_iso": "2026-11-30", "end_date_iso": "2026-12-06"},
    "lookup_place_info": {"query": "Мэрия Кофу"},
    "search_web": {"query": "甲府市役所 日曜窓口 時間"},
    "read_webpage": {"url": "https://example.org/info", "focus": "hours"},
    "plan_commute": {"destination": "Мэрия Кофу", "destination_query_ja": "甲府市役所", "origin": "campus"},
    "manage_saved_place": {
        "action": "save",
        "alias": "дом",
        "label": "Дом у Сакаори",
        "latitude": 35.657,
        "longitude": 138.600,
        "walk_to_station_min": 5,
    },
    "manage_finance": {
        "action": "log",
        "kind": "debit",
        "category": "food",
        "title": "Кофе",
        "amount": 480,
        "currency": "JPY",
    },
}


async def test_question_timeout_is_not_a_database_error(ctx, monkeypatch):
    monkeypatch.setattr(tools, "answer_question", AsyncMock(side_effect=TimeoutError()))
    result = await dispatch("answer_question", {"question": "Столица Японии?"}, ctx)
    assert result.is_error and result.payload["error"] == "answer_timeout"


@pytest.mark.parametrize("name", list(ARGS))
async def test_each_declared_tool_returns_result_and_side_effects(
    ctx: ToolContext, name: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    declared_names = {tool["name"] for tool in ORCHESTRATOR_TOOL_DECLARATIONS}
    assert declared_names < set(ARGS)
    assert declared_names.isdisjoint({"delegate_homework_worker", "spawn_study_subagent"})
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
    monkeypatch.setattr(web_tools, "lookup_place_info", AsyncMock(return_value={"status": "ok", "source": "google_maps", "summary": "Пн–Пт 8:30–17:15"}))
    monkeypatch.setattr(web_tools, "search_web", AsyncMock(return_value={"status": "ok", "source": "google_search", "summary": "Воскресенье 8:45–16:30"}))
    monkeypatch.setattr(web_tools, "read_webpage", AsyncMock(return_value={"status": "ok", "url": "https://example.org/info", "content_excerpt": "Hours: 9-17"}))
    monkeypatch.setattr(
        tools,
        "plan_commute_trip",
        AsyncMock(return_value={"status": "ok", "recommended_option": {"leave_at_iso": "2026-11-05T16:50+09:00"}}),
    )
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
        assert result.alarm_directive is not None
        assert result.alarm_directive.task_id == TASK_ID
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
    elif name == "save_idea":
        ctx.repo.create_idea_record.assert_awaited_once()
        assert result.payload["status"] == "idea_saved"
        assert result.payload["idea_id"] == TASK_ID
        assert result.payload["tag"] == "Проект"
    elif name == "manage_ideas":
        ctx.repo.list_ideas.assert_awaited_once()
        assert result.payload["status"] == "ok"
    elif name == "list_schedule":
        ctx.repo.list_schedule_range.assert_awaited_once()
        assert result.payload["status"] == "ok"
    elif name == "lookup_place_info":
        assert result.payload["status"] == "ok"
    elif name == "search_web":
        assert result.payload["status"] == "ok"
    elif name == "read_webpage":
        assert result.payload["status"] == "ok"
    elif name == "plan_commute":
        ctx.repo.list_saved_places.assert_awaited_once_with(USER_ID)
        assert result.payload["status"] == "ok"
    elif name == "manage_saved_place":
        ctx.repo.upsert_saved_place.assert_awaited_once()
        assert result.payload["status"] == "saved"
    elif name == "manage_finance":
        ctx.repo.create_finance_transaction.assert_awaited_once()
        assert result.payload["status"] == "finance_logged"
        assert result.payload["category"] == "food"
    if name not in {"sync_android_alarm_state", "create_task", "update_task", "reschedule_task"}:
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
    from datetime import datetime, timedelta
    from zoneinfo import ZoneInfo

    future_iso = (
        (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1))
        .replace(hour=14, minute=0, second=0, microsecond=0)
        .isoformat()
    )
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


async def test_create_task_merges_incomplete_stub_continuation_and_preserves_time(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta
    from unittest.mock import AsyncMock
    from zoneinfo import ZoneInfo

    ctx.repo.create_task_record = AsyncMock(return_value="11111111-1111-1111-1111-111111111111")
    ctx.repo.update_task_record = AsyncMock(return_value={"status": "pending", "task_id": "11111111-1111-1111-1111-111111111111"})

    base_jst = (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1)).replace(
        hour=14, minute=0, second=0, microsecond=0
    )
    t_plus_10 = (base_jst + timedelta(minutes=10)).isoformat()
    t_now = (base_jst + timedelta(minutes=1)).isoformat()

    ctx.recognized_text = "Напомни через 10 минут пойти"
    first = await dispatch(
        "create_task",
        {
            "title": "Пойти",
            "category": "life",
            "scheduled_at_iso": t_plus_10,
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not first.is_error
    assert first.payload["task_id"] == "11111111-1111-1111-1111-111111111111"

    ctx.recognized_text = "выкидывать мусор"
    second = await dispatch(
        "create_task",
        {
            "title": "Выкидывать мусор",
            "category": "life",
            "scheduled_at_iso": t_now,
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not second.is_error
    assert ctx.repo.create_task_record.await_count == 1
    assert ctx.repo.update_task_record.await_count == 1
    upd_args = ctx.repo.update_task_record.await_args.args[1]
    assert upd_args.title == "Пойти выкидывать мусор"
    assert second.payload["status"] == "created"
    assert second.payload["task_id"] == "11111111-1111-1111-1111-111111111111"
    assert second.payload["title"] == "Пойти выкидывать мусор"
    assert second.payload["scheduled_at"] == t_plus_10
    assert second.payload["merged_with_previous"] is True
    assert second.payload["deduplicated"] is True
    assert second.alarm_directive is not None
    assert second.alarm_directive.task_id == "11111111-1111-1111-1111-111111111111"
    assert second.alarm_directive.tts_kick_script == "Пора: Пойти выкидывать мусор"


async def test_create_task_updates_time_when_continuation_gives_explicit_time(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta
    from unittest.mock import AsyncMock
    from zoneinfo import ZoneInfo

    ctx.repo.create_task_record = AsyncMock(return_value="22222222-2222-2222-2222-222222222222")
    ctx.repo.update_task_record = AsyncMock(return_value={"status": "pending", "task_id": "22222222-2222-2222-2222-222222222222"})

    base_jst = (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1)).replace(
        hour=14, minute=0, second=0, microsecond=0
    )
    t_initial = (base_jst + timedelta(minutes=2)).isoformat()
    t_explicit = (base_jst + timedelta(minutes=25)).isoformat()

    ctx.recognized_text = "Напомни пойти"
    await dispatch(
        "create_task",
        {
            "title": "Пойти",
            "category": "life",
            "scheduled_at_iso": t_initial,
            "duration_min": 10,
            "escalation_level": "soft_push",
        },
        ctx,
    )

    ctx.recognized_text = "выкинуть мусор через 25 минут"
    second = await dispatch(
        "create_task",
        {
            "title": "Выкинуть мусор",
            "category": "life",
            "scheduled_at_iso": t_explicit,
            "duration_min": 10,
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not second.is_error
    assert ctx.repo.create_task_record.await_count == 1
    assert second.payload["title"] == "Пойти выкинуть мусор"
    assert second.payload["scheduled_at"] == t_explicit
    upd_args = ctx.repo.update_task_record.await_args.args[1]
    assert upd_args.scheduled_at_iso == t_explicit


async def test_create_task_deduplicates_near_duplicate_variants(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta
    from unittest.mock import AsyncMock
    from zoneinfo import ZoneInfo

    ctx.repo.create_task_record = AsyncMock(return_value="33333333-3333-3333-3333-333333333333")
    ctx.repo.update_task_record = AsyncMock(return_value={"status": "pending", "task_id": "33333333-3333-3333-3333-333333333333"})

    base_jst = (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1)).replace(
        hour=14, minute=0, second=0, microsecond=0
    )
    t_slot = (base_jst + timedelta(minutes=10)).isoformat()

    ctx.recognized_text = "Напомни через 10 минут выкинуть мусор"
    await dispatch(
        "create_task",
        {
            "title": "Выкинуть мусор",
            "category": "life",
            "scheduled_at_iso": t_slot,
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx,
    )

    ctx.recognized_text = "выкидывать мусор"
    second = await dispatch(
        "create_task",
        {
            "title": "Выкидывать мусор",
            "category": "life",
            "scheduled_at_iso": t_slot,
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not second.is_error
    assert ctx.repo.create_task_record.await_count == 1
    assert second.payload["task_id"] == "33333333-3333-3333-3333-333333333333"
    assert second.payload["deduplicated"] is True
    assert second.payload["merged_with_previous"] is False


async def test_create_task_keeps_distinct_complete_tasks_separate(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta
    from unittest.mock import AsyncMock
    from zoneinfo import ZoneInfo

    ctx.repo.create_task_record = AsyncMock(side_effect=["id-1", "id-2", "id-3", "id-4", "id-5"])
    base_jst = (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1)).replace(
        hour=14, minute=0, second=0, microsecond=0
    )
    t_slot = (base_jst + timedelta(minutes=15)).isoformat()

    for spoken, title in [
        ("Напомни позвонить другу", "Позвонить другу"),
        ("Проверить почту", "Проверить почту"),
        ("Пойти домой", "Пойти домой"),
        ("Лабораторная работа 1", "Лабораторная работа 1"),
        ("Лабораторная работа 2", "Лабораторная работа 2"),
    ]:
        ctx.recognized_text = spoken
        res = await dispatch(
            "create_task",
            {
                "title": title,
                "category": "life",
                "scheduled_at_iso": t_slot,
                "duration_min": 15,
                "escalation_level": "soft_push",
            },
            ctx,
        )
        assert not res.is_error
        assert "deduplicated" not in res.payload

    assert ctx.repo.create_task_record.await_count == 5


async def test_create_task_merge_preserves_waking_slot_over_sleep_guess(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta
    from unittest.mock import AsyncMock
    from zoneinfo import ZoneInfo

    ctx.repo.create_task_record = AsyncMock(return_value="44444444-4444-4444-4444-444444444444")
    ctx.repo.update_task_record = AsyncMock(
        return_value={"status": "pending", "task_id": "44444444-4444-4444-4444-444444444444"}
    )

    tomorrow_jst = (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1)).replace(
        hour=23, minute=20, second=0, microsecond=0
    )
    sleep_guess_iso = (tomorrow_jst + timedelta(minutes=55)).isoformat()

    ctx.recognized_text = "Напомни в 23:20 пойти"
    first = await dispatch(
        "create_task",
        {
            "title": "Пойти",
            "category": "life",
            "scheduled_at_iso": tomorrow_jst.isoformat(),
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not first.is_error

    ctx.recognized_text = "выкидывать мусор"
    second = await dispatch(
        "create_task",
        {
            "title": "Выкидывать мусор",
            "category": "life",
            "scheduled_at_iso": sleep_guess_iso,
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not second.is_error
    assert second.payload["task_id"] == "44444444-4444-4444-4444-444444444444"
    assert second.payload["title"] == "Пойти выкидывать мусор"
    assert second.payload["scheduled_at"] == tomorrow_jst.isoformat()


async def test_create_task_accepts_subminute_fullscreen_lock_task(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta
    from unittest.mock import AsyncMock
    from zoneinfo import ZoneInfo

    ctx.repo.create_task_record = AsyncMock(return_value="55555555-5555-5555-5555-555555555555")
    now_jst = datetime.now(ZoneInfo("Asia/Tokyo"))
    target_iso = (now_jst + timedelta(seconds=15)).isoformat()

    res = await dispatch(
        "create_task",
        {
            "kind": "task",
            "title": "Срочный дедлайн",
            "category": "life",
            "scheduled_at_iso": target_iso,
            "duration_min": 15,
            "escalation_level": "fullscreen_lock",
            "allow_sleep_window": True,
        },
        ctx,
    )

    assert not res.is_error
    assert res.payload["task_id"] == "55555555-5555-5555-5555-555555555555"
    assert res.payload["kind"] == "task"
    assert res.payload["escalation_level"] == "fullscreen_lock"
    assert res.payload["scheduled_at"] == target_iso
    saved_args = ctx.repo.create_task_record.await_args.args[1]
    assert saved_args.escalation_level.value == "fullscreen_lock"


async def test_delegated_task_retains_alarm_directive_and_rejects_late_deadline_slot(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta
    from unittest.mock import AsyncMock
    from zoneinfo import ZoneInfo

    ctx.repo.create_task_record = AsyncMock(return_value="66666666-6666-6666-6666-666666666666")
    now_jst = datetime.now(ZoneInfo("Asia/Tokyo")).replace(hour=9, minute=0, second=0, microsecond=0)
    future_day = now_jst + timedelta(days=2)
    deadline_iso = future_day.replace(hour=20, minute=0).isoformat()
    late_start_iso = future_day.replace(hour=19, minute=30).isoformat()
    safe_start_iso = future_day.replace(hour=14, minute=0).isoformat()

    too_late = await dispatch(
        "create_task",
        {
            "title": "Midterm: Anthropology of Japan",
            "category": "study_routine",
            "scheduled_at_iso": late_start_iso,
            "deadline_iso": deadline_iso,
            "escalation_level": "soft_push",
            "delegatable_to_ai": True,
        },
        ctx,
    )
    assert too_late.is_error
    assert too_late.payload["error"] == "deadline_window_insufficient"
    assert too_late.payload["estimated_duration_min"] == 90
    ctx.repo.create_task_record.assert_not_called()

    ok = await dispatch(
        "create_task",
        {
            "title": "Midterm: Anthropology of Japan",
            "category": "study_routine",
            "scheduled_at_iso": safe_start_iso,
            "deadline_iso": deadline_iso,
            "escalation_level": "soft_push",
            "delegatable_to_ai": True,
        },
        ctx,
    )
    assert not ok.is_error
    assert ok.payload["duration_min"] == 90
    assert ok.alarm_directive is not None
    assert ok.alarm_directive.task_id == "66666666-6666-6666-6666-666666666666"
    assert ok.alarm_directive.tts_kick_script == "Пора: Midterm: Anthropology of Japan"


async def test_exam_prep_enforces_fullscreen_lock_and_rejects_same_morning_slot(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta
    from unittest.mock import AsyncMock
    from zoneinfo import ZoneInfo

    ctx.repo.create_task_record = AsyncMock(return_value="77777777-7777-7777-7777-777777777777")
    now_jst = datetime.now(ZoneInfo("Asia/Tokyo"))
    tomorrow = now_jst + timedelta(days=2)
    exam_dl = tomorrow.replace(hour=10, minute=25, second=0, microsecond=0).isoformat()
    same_morning = tomorrow.replace(hour=9, minute=0, second=0, microsecond=0).isoformat()
    evening_before = (tomorrow - timedelta(days=1)).replace(hour=19, minute=0, second=0, microsecond=0).isoformat()

    too_late = await dispatch(
        "create_task",
        {
            "title": "Подготовка к экзамену: Derivatives",
            "category": "study_exam",
            "scheduled_at_iso": same_morning,
            "deadline_iso": exam_dl,
            "escalation_level": "voice_nag",
        },
        ctx,
    )
    assert too_late.is_error
    assert too_late.payload["error"] == "exam_prep_too_close_to_exam"
    ctx.repo.create_task_record.assert_not_called()

    created = await dispatch(
        "create_task",
        {
            "title": "Подготовка к экзамену: Derivatives",
            "category": "study_exam",
            "scheduled_at_iso": evening_before,
            "deadline_iso": exam_dl,
            "escalation_level": "voice_nag",
        },
        ctx,
    )
    assert not created.is_error
    assert created.payload["escalation_level"] == "fullscreen_lock"
    assert created.alarm_directive is not None
    assert created.alarm_directive.escalation_level.value == "fullscreen_lock"

    recurring_lecture = await dispatch(
        "create_task",
        {
            "title": "Derivatives",
            "category": "study_exam",
            "scheduled_at_iso": evening_before,
            "recurrence_rule": "tue,thu",
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not recurring_lecture.is_error
    assert recurring_lecture.payload["escalation_level"] == "soft_push"


async def test_answer_question_dispatch_forwards_attached_image(
    ctx: ToolContext, monkeypatch: pytest.MonkeyPatch
) -> None:
    fake_answer = AsyncMock(return_value={"route": "answer", "answer": "На экране видео YouTube."})
    monkeypatch.setattr(tools, "answer_question", fake_answer)
    ctx.attached_image = ("ZmFrZS1pbWFnZQ==", "image/jpeg")

    with_img = await dispatch("answer_question", {"question": "Что на экране?"}, ctx)
    assert not with_img.is_error
    assert with_img.payload["has_image"] is True
    assert fake_answer.await_args.kwargs["image"] == ("ZmFrZS1pbWFnZQ==", "image/jpeg")

    ctx.attached_image = None
    no_img = await dispatch("answer_question", {"question": "Сколько будет 2+2?"}, ctx)
    assert no_img.payload["has_image"] is False
    assert fake_answer.await_args.kwargs["image"] is None


async def test_reschedule_task_emits_alarm_directive_for_shift_and_bargain(ctx: ToolContext) -> None:
    ctx.repo.reschedule_task_record = AsyncMock(
        side_effect=[
            {
                "id": TASK_ID,
                "title": "Забрать вещи со стирки",
                "category": "life",
                "status": "pending",
                "snooze_count": 0,
                "duration_min": 15,
                "deadline": None,
                "escalation_level": "soft_push",
            },
            {
                "id": TASK_ID,
                "title": "Экзамен",
                "category": "study_exam",
                "status": "snoozed",
                "snooze_count": 2,
                "duration_min": 90,
                "deadline": "2026-11-05T10:00:00+09:00",
                "escalation_level": "fullscreen_lock",
            },
        ]
    )
    shifted = await dispatch(
        "reschedule_task",
        {
            "task_id": TASK_ID,
            "new_scheduled_at_iso": "2026-11-05T15:00:00+09:00",
            "reason": "Перенести на 15:00",
            "mode": "shift",
        },
        ctx,
    )
    assert not shifted.is_error
    assert shifted.payload["status"] == "shifted"
    assert shifted.alarm_directive is not None
    assert shifted.alarm_directive.task_id == TASK_ID
    assert shifted.alarm_directive.escalation_level.value == "soft_push"
    assert shifted.alarm_directive.category == "life"
    assert shifted.alarm_directive.duration_min == 15
    assert shifted.alarm_directive.has_deadline is False
    assert shifted.alarm_directive.task_status == "pending"

    bargained = await dispatch(
        "reschedule_task",
        {
            "task_id": TASK_ID,
            "new_scheduled_at_iso": "2026-11-05T16:00:00+09:00",
            "reason": "Отложу на час",
            "mode": "bargain",
            "next_escalation_level": "fullscreen_lock",
            "fallback_action": "15 минут повторения",
        },
        ctx,
    )
    assert not bargained.is_error
    assert bargained.payload["status"] == "rescheduled"
    assert bargained.alarm_directive is not None
    assert bargained.alarm_directive.escalation_level.value == "fullscreen_lock"
    assert bargained.alarm_directive.category == "study_exam"
    assert bargained.alarm_directive.duration_min == 90
    assert bargained.alarm_directive.has_deadline is True
    assert bargained.alarm_directive.task_status == "snoozed"


async def test_create_task_normalizes_interval_recurrence_and_cancel_series(ctx: ToolContext) -> None:
    from datetime import datetime, timedelta
    from unittest.mock import AsyncMock
    from zoneinfo import ZoneInfo

    ctx.repo.create_task_record = AsyncMock(return_value=TASK_ID)
    slot = (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1)).replace(hour=20, minute=0, second=0, microsecond=0)

    created = await dispatch(
        "create_task",
        {
            "title": "Стирка",
            "category": "life",
            "scheduled_at_iso": slot.isoformat(),
            "recurrence_rule": "каждые 3 дня",
            "escalation_level": "soft_push",
        },
        ctx,
    )
    assert not created.is_error
    assert created.payload["recurrence_rule"] == "every:3d"
    assert ctx.repo.create_task_record.await_args.args[1].recurrence_rule == "every:3d"

    cancelled = await dispatch(
        "cancel_task",
        {"title": "Стирка", "cancel_series": True, "reason": "Неактуально"},
        ctx,
    )
    assert not cancelled.is_error
    assert ctx.repo.cancel_task_record.await_args.args[1].cancel_series is True


async def test_reschedule_task_selector_validation_and_dispatch_by_title(ctx: ToolContext) -> None:
    from pydantic import ValidationError

    from app.schemas.tools import RescheduleTaskArgs

    with pytest.raises(ValidationError):
        RescheduleTaskArgs(
            new_scheduled_at_iso="2026-11-27T18:00:00+09:00",
            reason="Перенос",
            mode="shift",
        )

    parsed = RescheduleTaskArgs(
        title="  Закончить   заказ  ",
        new_scheduled_at_iso="2026-11-27T18:00:00+09:00",
        reason="Сдвигаю из-за звонка",
        mode="shift",
        resistance_delta=2,
    )
    assert parsed.task_id is None
    assert parsed.title == "Закончить заказ"
    assert parsed.resistance_delta == 0

    ctx.repo.reschedule_task_record = AsyncMock(
        return_value={
            "id": TASK_ID,
            "title": "Закончить заказ",
            "category": "project",
            "status": "pending",
            "previous_status": "in_progress",
            "snooze_count": 0,
            "duration_min": 60,
            "deadline": None,
            "escalation_level": "voice_nag",
        }
    )
    shifted = await dispatch(
        "reschedule_task",
        {
            "title": "Закончить заказ",
            "new_scheduled_at_iso": "2026-11-27T18:00:00+09:00",
            "reason": "Уже начал, но продолжу вечером",
            "mode": "shift",
        },
        ctx,
    )
    assert not shifted.is_error
    assert shifted.payload["status"] == "shifted"
    assert shifted.payload["task_id"] == TASK_ID
    assert shifted.payload["title"] == "Закончить заказ"
    assert shifted.payload["previous_status"] == "in_progress"
    assert shifted.alarm_directive is not None
    assert shifted.alarm_directive.task_id == TASK_ID
    assert shifted.alarm_directive.task_status == "pending"

    for err_code in ("task_already_closed", "use_cancel_timer", "task_not_found"):
        ctx.repo.reschedule_task_record = AsyncMock(return_value={"error": err_code, "message": err_code})
        failed = await dispatch(
            "reschedule_task",
            {
                "title": "Закончить заказ",
                "new_scheduled_at_iso": "2026-11-27T19:00:00+09:00",
                "reason": "Тест ошибки",
                "mode": "shift",
            },
            ctx,
        )
        assert failed.is_error
        assert failed.payload["error"] == err_code


async def test_update_task_rescheduling_in_progress_emits_pending_alarm_directive(ctx: ToolContext) -> None:
    ctx.repo.update_task_record = AsyncMock(
        return_value={
            "status": "pending",
            "task_id": TASK_ID,
            "title": "Сети: ОСПФ",
            "category": "project",
            "scheduled_at_iso": "2026-11-27T18:00:00+09:00",
            "duration_min": 45,
            "has_deadline": False,
            "escalation_level": "soft_push",
            "delegatable_to_ai": False,
            "recurrence_rule": None,
            "changed_fields": ["scheduled_at_iso"],
            "schedule_changed": True,
        }
    )
    res = await dispatch(
        "update_task",
        {
            "match_title": "Сети: ОСПФ",
            "scheduled_at_iso": "2026-11-27T18:00:00+09:00",
        },
        ctx,
    )
    assert not res.is_error
    assert res.payload["status"] == "pending"
    assert res.alarm_directive is not None
    assert res.alarm_directive.task_id == TASK_ID
    assert res.alarm_directive.task_status == "pending"


async def test_locked_task_reschedule_shift_promotes_to_bargain_and_blocks_update_task(ctx: ToolContext) -> None:
    other_task_id = "22222222-2222-2222-2222-222222222222"
    ctx.locked_task_id = TASK_ID
    ctx.repo.reschedule_task_record = AsyncMock(
        return_value={
            "id": TASK_ID,
            "title": "Подготовка к экзамену",
            "category": "study_exam",
            "status": "snoozed",
            "snooze_count": 1,
            "duration_min": 60,
            "deadline": "2026-12-01T14:00:00+09:00",
            "escalation_level": "fullscreen_lock",
        }
    )

    promoted = await dispatch(
        "reschedule_task",
        {
            "task_id": TASK_ID,
            "new_scheduled_at_iso": "2026-11-30T18:30:00+09:00",
            "reason": "Перенос подготовки на вечер после пар",
            "mode": "shift",
        },
        ctx,
    )
    assert not promoted.is_error
    assert promoted.payload["status"] == "rescheduled"
    assert promoted.payload["mode"] == "bargain"
    assert promoted.payload["next_escalation_level"] == "fullscreen_lock"
    assert isinstance(promoted.payload["fallback_action"], str) and promoted.payload["fallback_action"].strip()
    assert promoted.alarm_directive is not None
    assert promoted.alarm_directive.escalation_level.value == "fullscreen_lock"
    promoted_args = ctx.repo.reschedule_task_record.await_args.args[1]
    assert promoted_args.mode == "bargain"
    assert promoted_args.resistance_delta == 0
    assert promoted_args.next_escalation_level.value == "fullscreen_lock"
    assert promoted_args.fallback_action

    # Title-only selector matching the locked task promotes cleanly on fallback check.
    ctx.repo.reschedule_task_record = AsyncMock(
        side_effect=[
            {
                "id": TASK_ID,
                "title": "Подготовка к экзамену",
                "category": "study_exam",
                "status": "pending",
                "snooze_count": 0,
                "duration_min": 60,
                "deadline": None,
                "escalation_level": "fullscreen_lock",
            },
            {
                "id": TASK_ID,
                "title": "Подготовка к экзамену",
                "category": "study_exam",
                "status": "snoozed",
                "snooze_count": 1,
                "duration_min": 60,
                "deadline": None,
                "escalation_level": "fullscreen_lock",
            },
        ]
    )
    by_title = await dispatch(
        "reschedule_task",
        {
            "title": "Подготовка к экзамену",
            "new_scheduled_at_iso": "2026-11-30T19:00:00+09:00",
            "reason": "Вечером",
            "mode": "shift",
        },
        ctx,
    )
    assert not by_title.is_error
    assert by_title.payload["status"] == "rescheduled"
    assert by_title.payload["mode"] == "bargain"
    assert by_title.payload["fallback_action"]

    # Non-locked task still supports ordinary shift even while lock context is present.
    ctx.repo.reschedule_task_record = AsyncMock(
        return_value={
            "id": other_task_id,
            "title": "Почта",
            "category": "life",
            "status": "pending",
            "snooze_count": 0,
            "duration_min": 15,
            "deadline": None,
            "escalation_level": "soft_push",
        }
    )
    other = await dispatch(
        "reschedule_task",
        {
            "task_id": other_task_id,
            "new_scheduled_at_iso": "2026-11-30T20:00:00+09:00",
            "reason": "Сдвиг другой задачи",
            "mode": "shift",
        },
        ctx,
    )
    assert not other.is_error
    assert other.payload["status"] == "shifted"
    assert other.payload["fallback_action"] is None

    # update_task cannot silently reschedule the locked task.
    ctx.repo.update_task_record = AsyncMock()
    blocked_update = await dispatch(
        "update_task",
        {"task_id": TASK_ID, "scheduled_at_iso": "2026-11-30T18:30:00+09:00"},
        ctx,
    )
    assert blocked_update.is_error
    assert blocked_update.payload["error"] == "use_reschedule_task_for_lock"
    ctx.repo.update_task_record.assert_not_called()
