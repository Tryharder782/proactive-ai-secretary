"""PostgreSQL, tool dispatcher, and HTTP API tests for P-32 full task lifecycle."""

from datetime import datetime
from uuid import uuid4
from zoneinfo import ZoneInfo

import asyncpg
import httpx
import pytest
from starlette.routing import Mount

from app.api.auth import get_user_id
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState, get_db, get_runtime
from app.schemas.tools import CompleteTaskArgs, CreateTaskArgs, EscalationLevelEnum, TaskCategoryEnum
from app.services.tools import ToolContext, dispatch
from tests.test_interactions import state  # noqa: F401

DatabaseRepo = tuple[MemoryRepository, asyncpg.Connection]


async def _seed_task(
    repo: MemoryRepository,
    user_id,
    title: str = "Project: интеграция платежей",
    *,
    category: TaskCategoryEnum = TaskCategoryEnum.PROJECT,
    kind: str = "task",
    timer_seconds: int | None = None,
    duration_min: int = 45,
) -> str:
    today_jst = datetime.now(ZoneInfo("Asia/Tokyo"))
    scheduled = today_jst.replace(hour=12, minute=0, second=0, microsecond=0).isoformat()
    args = CreateTaskArgs(
        title=title,
        kind=kind,
        timer_seconds=timer_seconds,
        category=TaskCategoryEnum.LIFE if kind == "timer" else category,
        scheduled_at_iso=scheduled if kind == "task" else None,
        duration_min=duration_min,
        escalation_level=EscalationLevelEnum.SOFT_PUSH,
    )
    if kind == "timer":
        args = args.model_copy(update={"scheduled_at_iso": scheduled, "duration_min": 5})
    return await repo.create_task_record(user_id, args)


@pytest.mark.integration
async def test_complete_task_records_actual_duration_and_is_idempotent(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, conn = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    task_id = await _seed_task(repo, owner, "Зал: день ног", category=TaskCategoryEnum.LIFE, duration_min=75)
    ctx = ToolContext(owner, persona, repo, state)

    outcome = await dispatch(
        "complete_task",
        {"title": "  зал:   день ног ", "actual_duration_min": 82, "completion_note": "Отличная тренировка"},
        ctx,
    )
    assert not outcome.is_error
    assert outcome.payload["task_id"] == task_id
    assert outcome.payload["status"] == "completed"
    assert outcome.payload["actual_duration_min"] == 82
    assert outcome.payload["already_terminal"] is False

    today = await repo.list_today_tasks(owner)
    assert today["tasks"] == []

    row = await conn.fetchrow(
        "SELECT status::text, completed_at, actual_duration_min, completion_note FROM tasks_state_machine WHERE id=$1",
        task_id,
    )
    assert row["status"] == "completed"
    assert row["completed_at"] is not None
    assert row["actual_duration_min"] == 82
    assert row["completion_note"] == "Отличная тренировка"

    log = await conn.fetchrow(
        "SELECT event_type, system_action_taken FROM episodic_logs WHERE user_id=$1 AND task_id=$2",
        owner,
        task_id,
    )
    assert log["event_type"] == "task_completed"
    assert '"actual_duration_min": 82' in log["system_action_taken"]
    assert '"estimated_duration_min": 75' in log["system_action_taken"]

    repeat = await dispatch("complete_task", {"task_id": task_id}, ctx)
    assert not repeat.is_error
    assert repeat.payload["already_terminal"] is True


@pytest.mark.integration
async def test_update_task_edits_fields_without_snooze_penalty_and_rejects_timers(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, conn = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    task_id = await _seed_task(repo, owner, "Labor Economics Essay", category=TaskCategoryEnum.STUDY_ROUTINE)
    timer_id = await _seed_task(repo, owner, "Чай", kind="timer", timer_seconds=180, duration_min=3)
    ctx = ToolContext(owner, persona, repo, state)

    new_time = datetime.now(persona.timezone_info).replace(hour=15, minute=0, second=0, microsecond=0).isoformat()
    outcome = await dispatch(
        "update_task",
        {
            "match_title": "Labor Economics Essay",
            "title": "Labor Economics: Draft Review",
            "duration_min": 30,
            "scheduled_at_iso": new_time,
            "recurrence_rule": "weekdays",
        },
        ctx,
    )
    assert not outcome.is_error
    assert outcome.payload["title"] == "Labor Economics: Draft Review"
    assert outcome.payload["recurrence_rule"] == "weekdays"
    assert outcome.alarm_directive is not None
    assert outcome.alarm_directive.task_id == task_id

    row = await conn.fetchrow(
        "SELECT title, snooze_count, duration_min, recurrence_rule FROM tasks_state_machine WHERE id=$1",
        task_id,
    )
    assert row["title"] == "Labor Economics: Draft Review"
    assert row["snooze_count"] == 0
    assert row["duration_min"] == 30
    assert row["recurrence_rule"] == "weekdays"

    today = await repo.list_today_tasks(owner)
    updated_item = next(item for item in today["tasks"] if item["id"] == task_id)
    assert updated_item["recurrence_rule"] == "weekdays"

    timer_err = await dispatch("complete_task", {"task_id": timer_id}, ctx)
    assert timer_err.is_error
    assert timer_err.payload["error"] == "use_cancel_timer"


@pytest.mark.integration
async def test_cancel_task_marks_cancelled_and_handles_ambiguity(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, conn = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    await _seed_task(repo, owner, "Созвон с клиентом")
    await _seed_task(repo, owner, "Созвон с клиентом")
    ctx = ToolContext(owner, persona, repo, state)

    ambiguous = await dispatch("cancel_task", {"title": "Созвон с клиентом"}, ctx)
    assert ambiguous.is_error
    assert ambiguous.payload["error"] == "ambiguous_task"
    assert len(ambiguous.payload["candidates"]) == 2

    target_id = ambiguous.payload["candidates"][0]["task_id"]
    cancelled = await dispatch("cancel_task", {"task_id": target_id, "reason": "Перенесли созвон"}, ctx)
    assert not cancelled.is_error
    assert cancelled.payload["status"] == "cancelled"
    row = await conn.fetchrow(
        "SELECT status::text, cancellation_reason FROM tasks_state_machine WHERE id=$1",
        target_id,
    )
    assert row["status"] == "cancelled"
    assert row["cancellation_reason"] == "Перенесли созвон"


@pytest.mark.integration
async def test_task_lifecycle_http_endpoints_enforce_ownership_and_validation(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, _ = database_repo
    owner = uuid4()
    other_owner = uuid4()
    await repo.get_persona_and_active_slice(owner)
    await repo.get_persona_and_active_slice(other_owner)
    task_id = await _seed_task(repo, owner, "Починить webhook")
    other_task_id = await _seed_task(repo, other_owner, "Чужая задача")

    app = create_app()
    app.router.routes = [r for r in app.router.routes if not isinstance(r, Mount)]
    app.dependency_overrides[get_runtime] = lambda: state
    app.dependency_overrides[get_db] = lambda: repo.pool
    app.dependency_overrides[get_user_id] = lambda: owner

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        foreign = await client.post(f"/api/v1/tasks/{other_task_id}/complete")
        assert foreign.status_code == 404

        patched = await client.patch(
            f"/api/v1/tasks/{task_id}",
            json={"duration_min": 60, "recurrence_rule": "daily"},
        )
        assert patched.status_code == 200
        assert patched.json()["recurrence_rule"] == "daily"

        completed = await client.post(
            f"/api/v1/tasks/{task_id}/complete",
            json={"actual_duration_min": 55, "completion_note": "Готово"},
        )
        assert completed.status_code == 200
        assert completed.json()["status"] == "completed"
        assert completed.json()["actual_duration_min"] == 55

        cancel_closed = await client.post(f"/api/v1/tasks/{task_id}/cancel", json={"reason": "Поздно"})
        assert cancel_closed.status_code == 409


@pytest.mark.integration
async def test_create_task_merges_split_utterances_in_postgres_across_contexts(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    from datetime import timedelta

    repo, conn = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    base_jst = (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1)).replace(
        hour=14, minute=0, second=0, microsecond=0
    )
    t_plus_10 = base_jst + timedelta(minutes=10)
    t_now = base_jst + timedelta(minutes=1)

    ctx1 = ToolContext(owner, persona, repo, state, recognized_text="Напомни через 10 минут пойти")
    first = await dispatch(
        "create_task",
        {
            "title": "Пойти",
            "category": "life",
            "scheduled_at_iso": t_plus_10.isoformat(),
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx1,
    )
    assert not first.is_error
    first_id = first.payload["task_id"]

    ctx2 = ToolContext(owner, persona, repo, state, recognized_text="выкидывать мусор")
    second = await dispatch(
        "create_task",
        {
            "title": "Выкидывать мусор",
            "category": "life",
            "scheduled_at_iso": t_now.isoformat(),
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx2,
    )
    assert not second.is_error
    assert second.payload["task_id"] == first_id
    assert second.payload["title"] == "Пойти выкидывать мусор"
    assert second.payload["merged_with_previous"] is True
    assert second.payload["deduplicated"] is True

    rows = await conn.fetch(
        "SELECT id::text, title, scheduled_at, status::text FROM tasks_state_machine WHERE user_id=$1 ORDER BY created_at ASC",
        owner,
    )
    assert len(rows) == 1
    assert rows[0]["id"] == first_id
    assert rows[0]["title"] == "Пойти выкидывать мусор"
    assert rows[0]["status"] == "pending"
    assert abs((rows[0]["scheduled_at"] - t_plus_10).total_seconds()) < 2


@pytest.mark.integration
async def test_create_task_does_not_merge_cancelled_or_distinct_tasks_in_postgres(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    from datetime import timedelta

    repo, conn = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    base_jst = (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1)).replace(
        hour=14, minute=0, second=0, microsecond=0
    )
    t_slot = (base_jst + timedelta(minutes=20)).isoformat()

    ctx1 = ToolContext(owner, persona, repo, state, recognized_text="Напомни пойти")
    stub = await dispatch(
        "create_task",
        {
            "title": "Пойти",
            "category": "life",
            "scheduled_at_iso": t_slot,
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx1,
    )
    assert not stub.is_error

    cancelled = await dispatch("cancel_task", {"task_id": stub.payload["task_id"], "reason": "Оговорка"}, ctx1)
    assert not cancelled.is_error

    ctx2 = ToolContext(owner, persona, repo, state, recognized_text="Купить молоко")
    milk = await dispatch(
        "create_task",
        {
            "title": "Купить молоко",
            "category": "life",
            "scheduled_at_iso": t_slot,
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx2,
    )
    assert not milk.is_error
    assert milk.payload["task_id"] != stub.payload["task_id"]

    ctx3 = ToolContext(owner, persona, repo, state, recognized_text="Проверить почту")
    mail = await dispatch(
        "create_task",
        {
            "title": "Проверить почту",
            "category": "life",
            "scheduled_at_iso": t_slot,
            "duration_min": 15,
            "escalation_level": "soft_push",
        },
        ctx3,
    )
    assert not mail.is_error
    assert mail.payload["task_id"] != milk.payload["task_id"]

    rows = await conn.fetch(
        "SELECT title, status::text FROM tasks_state_machine WHERE user_id=$1 ORDER BY created_at ASC",
        owner,
    )
    assert [(r["title"], r["status"]) for r in rows] == [
        ("Пойти", "cancelled"),
        ("Купить молоко", "pending"),
        ("Проверить почту", "pending"),
    ]


def test_compute_checkin_at_scales_with_duration_and_clamps_before_deadline() -> None:
    from datetime import timedelta, timezone

    now = datetime(2026, 11, 16, 10, 0, tzinfo=timezone.utc)
    # Initial Start uses full expected duration for one-off tasks.
    target_60, min_60 = MemoryRepository.compute_checkin_at(now, 60, None)
    assert min_60 == 60
    assert target_60 == now + timedelta(minutes=60)

    target_75, min_75 = MemoryRepository.compute_checkin_at(now, 75, None)
    assert min_75 == 75
    assert target_75 == now + timedelta(minutes=75)

    _, min_90 = MemoryRepository.compute_checkin_at(now, 90, None)
    assert min_90 == 90

    _, min_20 = MemoryRepository.compute_checkin_at(now, 20, None)
    assert min_20 == 20

    _, min_10 = MemoryRepository.compute_checkin_at(now, 10, None)
    assert min_10 == 10

    _, min_2 = MemoryRepository.compute_checkin_at(now, 2, None)
    assert min_2 == 5

    # Fixed-schedule classes/anchors check at exact scheduled_at + duration_min (even started early/late).
    class_start = datetime(2026, 11, 26, 10, 25, tzinfo=ZoneInfo("Asia/Tokyo"))
    class_end = class_start + timedelta(minutes=75)  # 11:40 JST
    target_early, _ = MemoryRepository.compute_checkin_at(
        class_start - timedelta(minutes=5),
        75,
        None,
        scheduled_at=class_start,
        is_fixed_schedule=True,
    )
    assert target_early == class_end.astimezone(timezone.utc)

    target_late, min_late = MemoryRepository.compute_checkin_at(
        class_start + timedelta(minutes=10),
        75,
        None,
        scheduled_at=class_start,
        is_fixed_schedule=True,
    )
    assert min_late == 65
    assert target_late == class_end.astimezone(timezone.utc)

    # Near the end of a class (<5m remaining), fall back to full duration instead of an immediate nudge.
    near_end = class_end - timedelta(minutes=2)
    target_near_end, min_near_end = MemoryRepository.compute_checkin_at(
        near_end,
        75,
        None,
        scheduled_at=class_start,
        is_fixed_schedule=True,
    )
    assert min_near_end == 75
    assert target_near_end == near_end.astimezone(timezone.utc) + timedelta(minutes=75)

    # Deadline in 25 min with margin 15 min -> clamped to 10 min from now
    deadline_close = now + timedelta(minutes=25)
    target_close, min_close = MemoryRepository.compute_checkin_at(now, 60, deadline_close)
    assert min_close == 10
    assert target_close == now + timedelta(minutes=10)

    # Very tight deadline in 8 min -> short check-in 5 min <= deadline
    deadline_tight = now + timedelta(minutes=8)
    target_tight, min_tight = MemoryRepository.compute_checkin_at(now, 60, deadline_tight)
    assert min_tight == 5
    assert target_tight <= deadline_tight

    # Explicit requested repeat check-in interval ("Ещё нет — спросить через N мин")
    target_custom, min_custom = MemoryRepository.compute_checkin_at(now, 60, None, requested_min=22)
    assert min_custom == 22
    assert target_custom == now + timedelta(minutes=22)


@pytest.mark.integration
async def test_start_recurring_anchor_preserves_scheduled_at_and_never_clones(
    database_repo: DatabaseRepo,
) -> None:
    import asyncio
    from datetime import timedelta

    repo, conn = database_repo
    owner = uuid4()
    await repo.seed_default_weekly_anchors(owner, horizon_hours=24 * 8)

    anchor = await conn.fetchrow(
        """
        SELECT id::text, title, scheduled_at, check_in_at, duration_min, occurrence_date, recurring_anchor_id
        FROM tasks_state_machine
        WHERE user_id = $1 AND title = 'Derivatives'
        ORDER BY scheduled_at ASC
        LIMIT 1
        """,
        owner,
    )
    assert anchor is not None
    assert anchor["recurring_anchor_id"] is not None
    assert anchor["occurrence_date"] is not None
    assert anchor["check_in_at"] is None
    original_sched = anchor["scheduled_at"]

    # Starting the class keeps scheduled_at unchanged and sets full-duration check_in_at.
    started = await repo.start_task_record(owner, anchor["id"])
    assert started["status"] == "in_progress"
    expected_check_in = original_sched + timedelta(minutes=75)
    assert datetime.fromisoformat(started["scheduled_at_iso"]).timestamp() == pytest.approx(original_sched.timestamp(), abs=60)
    assert datetime.fromisoformat(started["check_in_at_iso"]).timestamp() >= datetime.now(original_sched.tzinfo).timestamp()

    # Concurrent recurring projection/materialization creates zero clones for this slot.
    created_counts = await asyncio.gather(
        repo.ensure_recurring_tasks(owner, horizon_hours=24 * 8),
        repo.ensure_recurring_tasks(owner, horizon_hours=24 * 8),
    )
    assert created_counts == [0, 0]

    same_day_count = await conn.fetchval(
        """
        SELECT count(*)
        FROM tasks_state_machine
        WHERE user_id = $1 AND title = 'Derivatives' AND occurrence_date = $2
        """,
        owner,
        anchor["occurrence_date"],
    )
    assert same_day_count == 1
    assert expected_check_in > original_sched

    # Completing an anchored class does NOT spawn a shifted next_occurrence_id clone.
    completed = await repo.complete_task_record(owner, CompleteTaskArgs(task_id=anchor["id"]))
    assert completed["status"] == "completed"
    assert completed["next_occurrence_id"] is None


async def test_start_and_snooze_task_endpoints_return_updated_alarm_directives(
    state: AppState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    from unittest.mock import AsyncMock, Mock

    from app.api import tasks
    from tests.test_interactions import USER_ID

    task_id = "00000000-0000-0000-0000-000000000077"
    start_payload = {
        "task_id": task_id,
        "title": "Риск-менеджмент: домашка",
        "status": "in_progress",
        "scheduled_at_iso": "2026-11-16T21:30:00+09:00",
        "escalation_level": "fullscreen_lock",
        "delegatable_to_ai": False,
        "recurrence_rule": None,
        "already_terminal": False,
        "alarm_directive": {
            "task_id": task_id,
            "trigger_at_epoch_ms": 1794832200000,
            "escalation_level": "fullscreen_lock",
            "tts_kick_script": "Проверка выполнения: удалось закончить «Риск-менеджмент: домашка»?",
            "auto_open_live_mic": True,
            "category": "study_routine",
            "duration_min": 60,
            "has_deadline": True,
            "task_status": "in_progress",
        },
    }
    snooze_payload = {
        "task_id": task_id,
        "title": "Риск-менеджмент: домашка",
        "status": "snoozed",
        "scheduled_at_iso": "2026-11-16T21:15:00+09:00",
        "escalation_level": "fullscreen_lock",
        "delegatable_to_ai": False,
        "recurrence_rule": None,
        "already_terminal": False,
        "alarm_directive": {
            "task_id": task_id,
            "trigger_at_epoch_ms": 1794831300000,
            "escalation_level": "fullscreen_lock",
            "tts_kick_script": "Пора: Риск-менеджмент: домашка",
            "auto_open_live_mic": True,
            "category": "study_routine",
            "duration_min": 60,
            "has_deadline": True,
            "task_status": "snoozed",
        },
    }
    repo = Mock(
        start_task_record=AsyncMock(return_value=start_payload),
        snooze_task_record=AsyncMock(return_value=snooze_payload),
    )
    monkeypatch.setattr(tasks, "MemoryRepository", Mock(return_value=repo))

    app = create_app()
    app.state.runtime = state

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        start_res = await http.post(f"/api/v1/tasks/{task_id}/start", json={"check_in_after_min": 30})
        assert start_res.status_code == 200
        start_body = start_res.json()
        assert start_body["status"] == "in_progress"
        assert start_body["alarm_directive"]["task_status"] == "in_progress"
        assert start_body["alarm_directive"]["has_deadline"] is True
        repo.start_task_record.assert_awaited_once_with(USER_ID, task_id, check_in_after_min=30)

        snooze_res = await http.post(f"/api/v1/tasks/{task_id}/snooze", json={"minutes": 15})
        assert snooze_res.status_code == 200
        snooze_body = snooze_res.json()
        assert snooze_body["status"] == "snoozed"
        assert snooze_body["alarm_directive"]["task_status"] == "snoozed"
        repo.snooze_task_record.assert_awaited_once_with(USER_ID, task_id, minutes=15, reason=None)


@pytest.mark.integration
async def test_reschedule_and_update_already_started_in_progress_and_missed_tasks(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    from datetime import timedelta

    repo, conn = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    ctx = ToolContext(owner, persona, repo, state)

    tomorrow_16 = (datetime.now(persona.timezone_info) + timedelta(days=1)).replace(
        hour=16, minute=0, second=0, microsecond=0
    )
    tomorrow_18 = tomorrow_16.replace(hour=18)
    tomorrow_20 = tomorrow_16.replace(hour=20)
    tomorrow_21 = tomorrow_16.replace(hour=21)

    task1 = await _seed_task(repo, owner, "Закончить заказ", category=TaskCategoryEnum.PROJECT, duration_min=60)
    await repo.start_task_record(owner, task1)
    started_row = await conn.fetchrow("SELECT status::text, check_in_at FROM tasks_state_machine WHERE id=$1", task1)
    assert started_row["status"] == "in_progress"
    assert started_row["check_in_at"] is not None

    shifted = await dispatch(
        "reschedule_task",
        {
            "title": "Закончить заказ",
            "new_scheduled_at_iso": tomorrow_16.isoformat(),
            "reason": "Отодвинул уже начатую задачу",
            "mode": "shift",
        },
        ctx,
    )
    assert not shifted.is_error
    assert shifted.payload["task_id"] == task1
    assert shifted.payload["previous_status"] == "in_progress"
    assert shifted.alarm_directive is not None
    assert shifted.alarm_directive.task_status == "pending"
    shifted_row = await conn.fetchrow(
        "SELECT status::text, check_in_at, snooze_count, scheduled_at FROM tasks_state_machine WHERE id=$1",
        task1,
    )
    assert shifted_row["status"] == "pending"
    assert shifted_row["check_in_at"] is None
    assert shifted_row["snooze_count"] == 0
    assert shifted_row["scheduled_at"] == tomorrow_16

    await repo.start_task_record(owner, task1)
    bargained = await dispatch(
        "reschedule_task",
        {
            "title": "Закончить заказ",
            "new_scheduled_at_iso": tomorrow_18.isoformat(),
            "reason": "Нужна пауза до вечера",
            "mode": "bargain",
            "next_escalation_level": "voice_nag",
            "fallback_action": "Открыть и написать 10 строк",
        },
        ctx,
    )
    assert not bargained.is_error
    assert bargained.alarm_directive is not None
    assert bargained.alarm_directive.task_status == "snoozed"
    bargained_row = await conn.fetchrow(
        "SELECT status::text, check_in_at, snooze_count FROM tasks_state_machine WHERE id=$1",
        task1,
    )
    assert bargained_row["status"] == "snoozed"
    assert bargained_row["check_in_at"] is None
    assert bargained_row["snooze_count"] == 1

    task2 = await _seed_task(repo, owner, "Ревью PR", category=TaskCategoryEnum.PROJECT, duration_min=45)
    await repo.start_task_record(owner, task2)
    orig_checkin = await conn.fetchval("SELECT check_in_at FROM tasks_state_machine WHERE id=$1", task2)
    assert orig_checkin is not None

    title_only = await dispatch(
        "update_task",
        {"match_title": "Ревью PR", "title": "Ревью PR #2"},
        ctx,
    )
    assert not title_only.is_error
    title_only_row = await conn.fetchrow("SELECT status::text, check_in_at FROM tasks_state_machine WHERE id=$1", task2)
    assert title_only_row["status"] == "in_progress"
    assert title_only_row["check_in_at"] == orig_checkin

    time_move = await dispatch(
        "update_task",
        {"match_title": "Ревью PR #2", "scheduled_at_iso": tomorrow_20.isoformat()},
        ctx,
    )
    assert not time_move.is_error
    assert time_move.payload["status"] == "pending"
    assert time_move.alarm_directive is not None
    assert time_move.alarm_directive.task_status == "pending"
    moved_row = await conn.fetchrow("SELECT status::text, check_in_at FROM tasks_state_machine WHERE id=$1", task2)
    assert moved_row["status"] == "pending"
    assert moved_row["check_in_at"] is None

    task3 = await _seed_task(repo, owner, "Старая задача", category=TaskCategoryEnum.LIFE, duration_min=30)
    await conn.execute(
        """
        UPDATE tasks_state_machine
        SET status = 'failed_abandoned'::task_status,
            check_in_at = NOW() - INTERVAL '3 hours',
            updated_at = NOW() - INTERVAL '2 hours'
        WHERE id = $1
        """,
        task3,
    )
    revived = await dispatch(
        "reschedule_task",
        {
            "title": "Старая задача",
            "new_scheduled_at_iso": tomorrow_21.isoformat(),
            "reason": "Переношу на завтрашний вечер",
            "mode": "shift",
        },
        ctx,
    )
    assert not revived.is_error
    assert revived.payload["task_id"] == task3
    assert revived.payload["previous_status"] == "failed_abandoned"
    revived_row = await conn.fetchrow(
        "SELECT status::text, check_in_at, scheduled_at FROM tasks_state_machine WHERE id=$1",
        task3,
    )
    assert revived_row["status"] == "pending"
    assert revived_row["check_in_at"] is None
    assert revived_row["scheduled_at"] == tomorrow_21

    await dispatch("complete_task", {"task_id": task3}, ctx)
    closed_err = await dispatch(
        "reschedule_task",
        {
            "task_id": task3,
            "new_scheduled_at_iso": tomorrow_21.isoformat(),
            "reason": "Уже сделано",
            "mode": "shift",
        },
        ctx,
    )
    assert closed_err.is_error
    assert closed_err.payload["error"] == "task_already_closed"

    timer_id = await _seed_task(repo, owner, "Таймер 5м", kind="timer", timer_seconds=300, duration_min=5)
    timer_err = await dispatch(
        "reschedule_task",
        {
            "task_id": timer_id,
            "new_scheduled_at_iso": tomorrow_21.isoformat(),
            "reason": "Таймер нельзя",
            "mode": "shift",
        },
        ctx,
    )
    assert timer_err.is_error
    assert timer_err.payload["error"] == "use_cancel_timer"
