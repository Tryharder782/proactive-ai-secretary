"""Unit, PostgreSQL, tool dispatcher, and HTTP API tests for P-33 smart scheduler & shift-vs-bargain mode."""

from datetime import datetime, timedelta
from uuid import uuid4
from zoneinfo import ZoneInfo

import asyncpg
import httpx
import pytest
from pydantic import ValidationError
from starlette.routing import Mount

from app.api.auth import get_user_id
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState, get_db, get_runtime
from app.schemas.persona import UserPersonaState
from app.schemas.tools import CompleteTaskArgs, CreateTaskArgs, EscalationLevelEnum, RescheduleTaskArgs, TaskCategoryEnum
from app.services.scheduler import estimate_task_duration, evaluate_schedule_plan, interval_overlaps_daily_window
from app.services.tools import ToolContext, dispatch
from tests.test_interactions import state  # noqa: F401

DatabaseRepo = tuple[MemoryRepository, asyncpg.Connection]
JST = ZoneInfo("Asia/Tokyo")


def test_sleep_window_detection_handles_overnight_and_daytime_slots() -> None:
    assert interval_overlaps_daily_window(datetime(2026, 11, 14, 1, 30, tzinfo=JST), 45, "00:00-08:00")
    assert interval_overlaps_daily_window(datetime(2026, 11, 13, 23, 30, tzinfo=JST), 60, "00:00-08:00")
    assert interval_overlaps_daily_window(datetime(2026, 11, 14, 23, 45, tzinfo=JST), 45, "23:30-07:30")
    assert not interval_overlaps_daily_window(datetime(2026, 11, 14, 10, 0, tzinfo=JST), 60, "00:00-08:00")


def test_duration_estimation_precedence_and_slot_recommendations() -> None:
    persona = UserPersonaState(
        user_id="00000000-0000-0000-0000-000000000001",
        identity_summary={},
        priority_matrix={},
        daily_routine={"typical_durations_min": {"gym_total": 75, "meal": 30, "shower": 10}},
        energy_and_procrastination_patterns={},
    )
    assert estimate_task_duration("Зал после пар", "life", persona, []) == (75, "routine_profile:gym_total")
    assert estimate_task_duration("Поесть суп", "life", persona, []) == (30, "routine_profile:meal")
    assert estimate_task_duration("Быстрый душ", "life", persona, []) == (10, "routine_profile:shower")
    history = [
        {"title": "Зал ноги", "category": "life", "actual_duration_min": 88},
        {"title": "Зал спина", "category": "life", "actual_duration_min": 84},
    ]
    assert estimate_task_duration("Зал грудь", "life", persona, history) == (85, "history_title")
    assert estimate_task_duration("Unknown project", "project", persona, []) == (60, "category_default")

    anchor = datetime(2026, 11, 14, 14, 0, tzinfo=JST)
    snapshot = {
        "active_tasks": [
            {"id": str(uuid4()), "title": "Созвон с клиентом", "scheduled_at": anchor, "duration_min": 60}
        ],
        "completed_history": [],
        "delegation_candidates": [],
    }
    persona_with_quiet = persona.model_copy(
        update={
            "daily_routine": persona.daily_routine.model_copy(update={"quiet_hours": ["00:00-08:00", "21:00-23:59"]})
        }
    )
    plan = evaluate_schedule_plan(
        persona_with_quiet,
        snapshot,
        title="Project фикс",
        category="project",
        start_local=anchor,
        duration_min=60,
        now_local=datetime(2026, 11, 14, 13, 0, tzinfo=JST),
    )
    assert len(plan["conflicts"]) == 1
    assert plan["conflicts"][0]["title"] == "Созвон с клиентом"
    assert len(plan["recommended_slots"]) == 3
    assert all(slot["note"] == "свободное окно" for slot in plan["recommended_slots"])
    assert plan["recommended_slots"][0]["start_iso"].startswith("2026-11-14T15:00")


def test_reschedule_args_validates_shift_vs_bargain() -> None:
    with pytest.raises(ValidationError):
        RescheduleTaskArgs(
            task_id="00000000-0000-0000-0000-000000000010",
            new_scheduled_at_iso="2026-11-14T16:00:00+09:00",
            reason="Хочу позже",
        )

    shift_args = RescheduleTaskArgs(
        task_id="00000000-0000-0000-0000-000000000010",
        new_scheduled_at_iso="2026-11-14T16:00:00+09:00",
        reason="Клиент перенёс звонок",
        mode="shift",
        resistance_delta=2,
    )
    assert shift_args.mode == "shift"
    assert shift_args.resistance_delta == 0


@pytest.mark.integration
async def test_reschedule_shift_vs_bargain_persistence(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, conn = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    start_daytime = (datetime.now(JST) + timedelta(days=1)).replace(hour=14, minute=0, second=0, microsecond=0)
    task_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Project: лендинг",
            category=TaskCategoryEnum.PROJECT,
            scheduled_at_iso=start_daytime.isoformat(),
            duration_min=60,
            escalation_level=EscalationLevelEnum.SOFT_PUSH,
        ),
    )
    ctx = ToolContext(owner, persona, repo, state)

    shift_target = start_daytime.replace(hour=16).isoformat()
    shift_out = await dispatch(
        "reschedule_task",
        {
            "task_id": task_id,
            "new_scheduled_at_iso": shift_target,
            "reason": "Освободилось более удобное окно",
            "mode": "shift",
        },
        ctx,
    )
    assert not shift_out.is_error
    assert shift_out.payload["mode"] == "shift"
    assert shift_out.payload["snooze_count"] == 0
    assert shift_out.payload["next_escalation_level"] == "soft_push"

    row = await conn.fetchrow(
        "SELECT status::text, snooze_count, excuse_history FROM tasks_state_machine WHERE id=$1",
        task_id,
    )
    assert row["status"] == "pending"
    assert row["snooze_count"] == 0
    assert row["excuse_history"] == "[]"
    persona_after_shift, _ = await repo.get_persona_and_active_slice(owner)
    assert persona_after_shift.current_resistance_level == persona.current_resistance_level
    shift_log = await conn.fetchval("SELECT event_type FROM episodic_logs WHERE task_id=$1", task_id)
    assert shift_log == "task_shifted"

    bargain_target = start_daytime.replace(hour=18).isoformat()
    bargain_out = await dispatch(
        "reschedule_task",
        {
            "task_id": task_id,
            "new_scheduled_at_iso": bargain_target,
            "reason": "Нет настроения сейчас",
            "mode": "bargain",
            "next_escalation_level": "fullscreen_lock",
            "fallback_action": "Открыть репозиторий и прочесть ТЗ",
            "resistance_delta": 1,
        },
        ctx,
    )
    assert not bargain_out.is_error
    assert bargain_out.payload["mode"] == "bargain"
    assert bargain_out.payload["snooze_count"] == 1
    row_after = await conn.fetchrow("SELECT status::text, snooze_count FROM tasks_state_machine WHERE id=$1", task_id)
    assert row_after["status"] == "snoozed"
    assert row_after["snooze_count"] == 1
    persona_after_bargain, _ = await repo.get_persona_and_active_slice(owner)
    assert persona_after_bargain.current_resistance_level == persona.current_resistance_level + 1


@pytest.mark.integration
async def test_sleep_protection_conflict_advisories_and_plan_endpoint(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, _ = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    ctx = ToolContext(owner, persona, repo, state)

    tomorrow = (datetime.now(JST) + timedelta(days=1)).replace(second=0, microsecond=0)
    sleep_time = tomorrow.replace(hour=2, minute=0).isoformat()
    blocked = await dispatch(
        "create_task",
        {
            "title": "Ночной деплой",
            "category": "project",
            "scheduled_at_iso": sleep_time,
            "duration_min": 45,
        },
        ctx,
    )
    assert blocked.is_error
    assert blocked.payload["error"] == "sleep_window_protected"
    assert blocked.payload["sleep_window"] == "00:00-08:00"
    assert len(blocked.payload["recommended_slots"]) > 0

    allowed = await dispatch(
        "create_task",
        {
            "title": "Экстренный деплой",
            "category": "project",
            "scheduled_at_iso": sleep_time,
            "duration_min": 45,
            "allow_sleep_window": True,
        },
        ctx,
    )
    assert not allowed.is_error

    # Seed conflict task, completed gym history, and approaching study_routine delegation candidate.
    existing_start = tomorrow.replace(hour=14, minute=0)
    await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Встреча по Project",
            category=TaskCategoryEnum.PROJECT,
            scheduled_at_iso=existing_start.isoformat(),
            duration_min=60,
        ),
    )
    past_gym_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Зал ноги",
            category=TaskCategoryEnum.LIFE,
            scheduled_at_iso=(datetime.now(JST) - timedelta(days=2)).replace(hour=17, minute=0).isoformat(),
            duration_min=75,
        ),
    )
    await repo.complete_task_record(
        owner,
        CompleteTaskArgs(task_id=past_gym_id, actual_duration_min=85),
    )

    anthro_due = (datetime.now(JST) + timedelta(hours=18)).replace(minute=0, second=0, microsecond=0)
    if 0 <= anthro_due.hour < 8:
        anthro_due = anthro_due.replace(hour=12)
    await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Anthropology reflection essay",
            category=TaskCategoryEnum.STUDY_ROUTINE,
            scheduled_at_iso=anthro_due.isoformat(),
            duration_min=60,
            delegatable_to_ai=False,
        ),
    )

    overlapping = await dispatch(
        "create_task",
        {
            "title": "Зал грудь",
            "category": "life",
            "scheduled_at_iso": existing_start.replace(minute=30).isoformat(),
            "duration_min": 75,
        },
        ctx,
    )
    assert not overlapping.is_error
    assert len(overlapping.payload["conflicts"]) == 1
    assert overlapping.payload["conflicts"][0]["title"] == "Встреча по Project"
    assert len(overlapping.payload["recommended_slots"]) > 0
    assert any(c["title"] == "Anthropology reflection essay" for c in overlapping.payload["proactive_delegation_candidates"])

    app = create_app()
    app.router.routes = [r for r in app.router.routes if not isinstance(r, Mount)]
    app.dependency_overrides[get_runtime] = lambda: state
    app.dependency_overrides[get_db] = lambda: repo.pool
    app.dependency_overrides[get_user_id] = lambda: owner

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        resp = await client.get(
            "/api/v1/schedule/plan",
            params={
                "title": "Зал плечи",
                "category": "life",
                "preferred_start_iso": existing_start.isoformat(),
            },
        )
        assert resp.status_code == 200
        body = resp.json()
        assert body["estimated_duration_min"] == 85
        assert body["duration_source"] == "history_title"
        assert body["sleep_window_conflict"] is False
        assert len(body["conflicts"]) == 2
        assert len(body["recommended_slots"]) > 0
        assert any(c["title"] == "Anthropology reflection essay" for c in body["proactive_delegation_candidates"])


def test_deadline_risk_complexity_estimation_and_briefing_deadline_alerts() -> None:
    from app.services.briefing import build_proactive_briefing

    persona = UserPersonaState(
        user_id="00000000-0000-0000-0000-000000000001",
        identity_summary={},
        priority_matrix={},
        daily_routine={"sleep_window": "00:00-08:00"},
        energy_and_procrastination_patterns={},
    )
    est_midterm, source_midterm = estimate_task_duration("Midterm: Anthropology of Japan", "study_routine", persona, [])
    est_hw, source_hw = estimate_task_duration("Домашка по Risk Management", "study_routine", persona, [])
    assert est_midterm == 90 and source_midterm == "complexity_estimate:heavy"
    assert est_hw == 60 and source_hw == "complexity_estimate:study"

    now_local = datetime(2026, 11, 16, 10, 0, tzinfo=JST)
    deadline_local = datetime(2026, 11, 16, 23, 59, tzinfo=JST)
    tight_plan = evaluate_schedule_plan(
        persona,
        {"active_tasks": [], "completed_history": [], "delegation_candidates": []},
        title="Закончить ассайнмент по риск-менеджменту",
        category="study_routine",
        start_local=datetime(2026, 11, 16, 22, 0, tzinfo=JST),
        now_local=now_local,
        deadline_local=deadline_local,
    )
    assert tight_plan["estimated_duration_min"] == 90
    assert tight_plan["deadline_risk"] == "tight"
    assert tight_plan["latest_safe_start_iso"].startswith("2026-11-16T20:59")
    assert all(slot["note"] != "впритык к дедлайну" for slot in tight_plan["recommended_slots"])

    too_late_plan = evaluate_schedule_plan(
        persona,
        {"active_tasks": [], "completed_history": [], "delegation_candidates": []},
        title="Закончить ассайнмент по риск-менеджменту",
        category="study_routine",
        start_local=datetime(2026, 11, 16, 23, 0, tzinfo=JST),
        now_local=now_local,
        deadline_local=deadline_local,
    )
    assert too_late_plan["deadline_risk"] == "too_late"

    briefing = build_proactive_briefing(
        persona,
        now_local=datetime(2026, 11, 16, 20, 20, tzinfo=JST),
        active_tasks=[
            {
                "id": str(uuid4()),
                "title": "Закончить ассайнмент по риск-менеджменту",
                "category": "study_routine",
                "status": "delegated",
                "scheduled_at": datetime(2026, 11, 16, 10, 0, tzinfo=JST),
                "deadline": deadline_local,
                "duration_min": 60,
                "escalation_level": "soft_push",
                "delegatable_to_ai": True,
                "homework_ready": False,
            }
        ],
        delegation_candidates=[],
    )
    assert len(briefing["deadline_alerts"]) == 1
    assert "23:59" in briefing["spoken_briefing"]
    assert "риск-менеджменту" in briefing["spoken_briefing"]
