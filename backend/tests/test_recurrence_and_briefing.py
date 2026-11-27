"""Unit, PostgreSQL, tool dispatcher, and HTTP API tests for P-34 recurrence & proactive briefings."""

from datetime import date, datetime, time, timedelta
from uuid import UUID, uuid4
from zoneinfo import ZoneInfo

import asyncpg
import httpx
import pytest
from starlette.routing import Mount

from app.api.auth import get_user_id
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState, get_db, get_runtime
from app.schemas.persona import UserPersonaState
from app.schemas.tools import CreateTaskArgs, EscalationLevelEnum, TaskCategoryEnum
from app.services.briefing import build_proactive_briefing
from app.services.recurrence import (
    materialize_window_occurrences,
    next_occurrence_after,
    normalize_recurrence_rule,
    parse_interval_days,
)
from app.services.tools import ToolContext, dispatch
from tests.test_interactions import state  # noqa: F401

DatabaseRepo = tuple[MemoryRepository, asyncpg.Connection]
JST = ZoneInfo("Asia/Tokyo")
OWNER_DEFAULT_ID = UUID("00000000-0000-0000-0000-000000000001")


def test_recurrence_normalization_and_next_occurrence() -> None:
    assert normalize_recurrence_rule("daily") == "daily"
    assert normalize_recurrence_rule("weekdays") == "weekdays"
    assert normalize_recurrence_rule("fri, mon, wed") == "mon,wed,fri"
    assert normalize_recurrence_rule("пн,ср,пт") == "mon,wed,fri"
    assert normalize_recurrence_rule("days:вт,чт") == "tue,thu"
    assert normalize_recurrence_rule("каждый день") == "daily"
    assert normalize_recurrence_rule("every 1 day") == "daily"
    assert normalize_recurrence_rule("через день") == "every:2d"
    assert normalize_recurrence_rule("every 3 days") == "every:3d"
    assert normalize_recurrence_rule("каждые 4 дня") == "every:4d"
    assert parse_interval_days("every:3d") == 3
    assert parse_interval_days("daily") is None

    with pytest.raises(ValueError):
        normalize_recurrence_rule("every_leap_year")
    with pytest.raises(ValueError):
        normalize_recurrence_rule("every:0d")
    with pytest.raises(ValueError):
        normalize_recurrence_rule("every:400d")

    # Mon 2026-11-16 -> next in mon,wed,fri is Wed 2026-11-18 at exact same local time.
    mon_gym = datetime(2026, 11, 16, 16, 55, tzinfo=JST)
    nxt = next_occurrence_after(mon_gym, "mon,wed,fri")
    assert nxt == datetime(2026, 11, 18, 16, 55, tzinfo=JST)
    assert next_occurrence_after(mon_gym, "every:3d") == datetime(2026, 11, 19, 16, 55, tzinfo=JST)

    # Friday -> next weekday in "weekdays" is Monday.
    fri_task = datetime(2026, 11, 20, 9, 0, tzinfo=JST)
    assert next_occurrence_after(fri_task, "weekdays") == datetime(2026, 11, 23, 9, 0, tzinfo=JST)

    occs = materialize_window_occurrences(
        time(14, 5),
        "mon,wed",
        datetime(2026, 11, 16, 0, 0, tzinfo=JST),
        datetime(2026, 11, 19, 23, 59, tzinfo=JST),
    )
    assert occs == [
        datetime(2026, 11, 16, 14, 5, tzinfo=JST),
        datetime(2026, 11, 18, 14, 5, tzinfo=JST),
    ]

    interval_occs = materialize_window_occurrences(
        time(21, 0),
        "every:3d",
        datetime(2026, 11, 15, 0, 0, tzinfo=JST),
        datetime(2026, 11, 24, 23, 59, tzinfo=JST),
        anchor_date=date(2026, 11, 17),
    )
    assert interval_occs == [
        datetime(2026, 11, 17, 21, 0, tzinfo=JST),
        datetime(2026, 11, 20, 21, 0, tzinfo=JST),
        datetime(2026, 11, 23, 21, 0, tzinfo=JST),
    ]


def test_build_proactive_briefing_respects_quiet_vs_critical_lock() -> None:
    persona = UserPersonaState(
        user_id=str(OWNER_DEFAULT_ID),
        identity_summary={},
        priority_matrix={},
        daily_routine={},
        energy_and_procrastination_patterns={},
    )
    now_local = datetime(2026, 11, 16, 13, 30, tzinfo=JST)
    active = [
        {
            "id": str(uuid4()),
            "title": "Project: интеграция WebSocket",
            "category": "project",
            "status": "pending",
            "scheduled_at": datetime(2026, 11, 16, 13, 0, tzinfo=JST),
            "duration_min": 50,
            "escalation_level": "soft_push",
            "recurrence_rule": None,
        },
        {
            "id": str(uuid4()),
            "title": "Intermediate Microeconomics",
            "category": "study_exam",
            "status": "pending",
            "scheduled_at": datetime(2026, 11, 16, 14, 5, tzinfo=JST),
            "duration_min": 75,
            "escalation_level": "soft_push",
            "recurrence_rule": "mon,wed",
        },
    ]
    briefing = build_proactive_briefing(
        persona,
        now_local=now_local,
        active_tasks=active,
        delegation_candidates=[],
    )
    assert briefing["nudge_mode"] == "soft_nudge"
    assert briefing["current_task"]["title"] == "Project: интеграция WebSocket"
    assert briefing["next_task"]["title"] == "Intermediate Microeconomics"
    assert briefing["free_window_until_next_min"] == 15
    assert "Intermediate Microeconomics" in briefing["spoken_briefing"]

    sleep_brief = build_proactive_briefing(
        persona,
        now_local=datetime(2026, 11, 16, 2, 0, tzinfo=JST),
        active_tasks=active,
        delegation_candidates=[],
    )
    assert sleep_brief["in_quiet_hours"] is True
    assert sleep_brief["nudge_mode"] == "quiet"

    critical_active = [
        {**active[0], "escalation_level": "fullscreen_lock"},
    ]
    critical_brief = build_proactive_briefing(
        persona,
        now_local=now_local,
        active_tasks=critical_active,
        delegation_candidates=[],
    )
    assert critical_brief["nudge_mode"] == "fullscreen_lock"


@pytest.mark.integration
async def test_default_owner_anchors_and_recurring_completion_materialization(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, conn = database_repo
    # Ensure OWNER_DEFAULT_ID trigger seeds 9 anchors cleanly, while random users remain empty.
    _, _ = await repo.get_persona_and_active_slice(OWNER_DEFAULT_ID)
    anchors = await repo.list_recurring_anchors(OWNER_DEFAULT_ID)
    assert len(anchors) == 9
    assert any(a["title"] == "The Anthropology of Japan" and a["recurrence_rule"] == "tue,thu" for a in anchors)
    assert any(a["title"] == "Зал (пятница + дорога)" and a["recurrence_rule"] == "fri" for a in anchors)

    random_owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(random_owner)
    assert await repo.list_recurring_anchors(random_owner) == []

    # Recurring tasks created via create_task auto-register in recurring_schedules, materialize the
    # 7-day window immediately, keep completion idempotent without clones, and support single vs series cancel.
    start_slot = (datetime.now(JST) + timedelta(days=1)).replace(hour=10, minute=0, second=0, microsecond=0)
    task_id = await repo.create_task_record(
        random_owner,
        CreateTaskArgs(
            title="Витамины через день",
            category=TaskCategoryEnum.LIFE,
            scheduled_at_iso=start_slot.isoformat(),
            duration_min=10,
            escalation_level=EscalationLevelEnum.SOFT_PUSH,
            recurrence_rule="через день",
        ),
    )
    created_anchors = await repo.list_recurring_anchors(random_owner)
    assert len(created_anchors) == 1
    assert created_anchors[0]["recurrence_rule"] == "every:2d"
    assert created_anchors[0]["anchor_date"] == start_slot.date().isoformat()
    materialized_count = await conn.fetchval(
        "SELECT count(*) FROM tasks_state_machine WHERE user_id=$1 AND title='Витамины через день'",
        random_owner,
    )
    assert materialized_count == 4  # days +1, +3, +5, +7 within 7-day projection horizon

    ctx = ToolContext(random_owner, persona, repo, state)
    completed = await dispatch("complete_task", {"task_id": task_id, "actual_duration_min": 8}, ctx)
    assert not completed.is_error
    assert completed.payload["next_occurrence_id"] is None

    # Repeat completion is idempotent; total occurrences remain 4.
    repeat = await dispatch("complete_task", {"task_id": task_id}, ctx)
    assert repeat.payload["already_terminal"] is True
    assert (
        await conn.fetchval(
            "SELECT count(*) FROM tasks_state_machine WHERE user_id=$1 AND title='Витамины через день'",
            random_owner,
        )
        == 4
    )

    # Cancelling by title without cancel_series cancels only the earliest upcoming slot;
    # re-running ensure_recurring_tasks never resurrects that cancelled day.
    single_cancel = await dispatch("cancel_task", {"title": "Витамины через день", "reason": "Пропущу один раз"}, ctx)
    assert not single_cancel.is_error
    assert single_cancel.payload["series_cancelled"] is False
    assert single_cancel.payload["cancelled_count"] == 1
    assert await repo.ensure_recurring_tasks(random_owner, horizon_hours=7 * 24, now_utc=start_slot.astimezone(ZoneInfo("UTC"))) == 0

    # Cancelling with cancel_series=True disables the template and cancels all remaining pending slots.
    series_cancel = await dispatch(
        "cancel_task",
        {"title": "Витамины через день", "reason": "Больше не нужно", "cancel_series": True},
        ctx,
    )
    assert not series_cancel.is_error
    assert series_cancel.payload["series_cancelled"] is True
    assert series_cancel.payload["cancelled_count"] == 2
    assert (
        await conn.fetchval(
            "SELECT is_active FROM recurring_schedules WHERE user_id=$1 AND title='Витамины через день'",
            random_owner,
        )
        is False
    )
    assert (
        await conn.fetchval(
            "SELECT count(*) FROM tasks_state_machine WHERE user_id=$1 AND status IN ('pending', 'in_progress', 'snoozed', 'delegated')",
            random_owner,
        )
        == 0
    )


@pytest.mark.integration
async def test_anchor_seeding_conflict_projection_and_briefing_http(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, conn = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)

    app = create_app()
    app.router.routes = [r for r in app.router.routes if not isinstance(r, Mount)]
    app.dependency_overrides[get_runtime] = lambda: state
    app.dependency_overrides[get_db] = lambda: repo.pool
    app.dependency_overrides[get_user_id] = lambda: owner

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        seeded = await client.post("/api/v1/schedule/anchors/seed-default")
        assert seeded.status_code == 200
        assert seeded.json()["seeded_count"] == 9
        assert len(seeded.json()["anchors"]) == 9

        # Calling list anchors + seed again is idempotent.
        seeded_again = await client.post("/api/v1/schedule/anchors/seed-default")
        assert seeded_again.status_code == 200
        assert seeded_again.json()["seeded_count"] == 0

        anchors_resp = await client.get("/api/v1/schedule/anchors")
        assert anchors_resp.status_code == 200
        assert len(anchors_resp.json()) == 9

        # Verify plan_schedule detects Tue 10:25 Derivatives conflict from projected weekly anchor!
        # Find next Tuesday from now in JST.
        now_jst = datetime.now(JST)
        days_to_tue = (1 - now_jst.weekday()) % 7 or 7
        next_tue = (now_jst + timedelta(days=days_to_tue)).replace(hour=10, minute=30, second=0, microsecond=0)
        plan_resp = await client.get(
            "/api/v1/schedule/plan",
            params={
                "title": "Project звонок",
                "category": "project",
                "preferred_start_iso": next_tue.isoformat(),
                "duration_min": 45,
            },
        )
        assert plan_resp.status_code == 200
        assert any(c["title"] == "Derivatives" for c in plan_resp.json()["conflicts"])

        briefing_resp = await client.get("/api/v1/schedule/briefing")
        assert briefing_resp.status_code == 200
        brief_json = briefing_resp.json()
        assert brief_json["timezone"] == "Asia/Tokyo"
        assert brief_json["spoken_briefing"]
        assert brief_json["nudge_mode"] in {"quiet", "soft_nudge", "fullscreen_lock"}

    # Tool plan_schedule with include_briefing=True returns briefing too.
    ctx = ToolContext(owner, persona, repo, state)
    tool_out = await dispatch("plan_schedule", {"title": "Project задача", "include_briefing": True}, ctx)
    assert not tool_out.is_error
    assert "briefing" in tool_out.payload
    assert tool_out.payload["briefing"]["spoken_briefing"]
