"""Unit, PostgreSQL, tool dispatcher, and HTTP API tests for P-34 recurrence & proactive briefings."""

from datetime import datetime, time, timedelta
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

    with pytest.raises(ValueError):
        normalize_recurrence_rule("every_leap_year")

    # Mon 2026-11-16 -> next in mon,wed,fri is Wed 2026-11-18 at exact same local time.
    mon_gym = datetime(2026, 11, 16, 16, 55, tzinfo=JST)
    nxt = next_occurrence_after(mon_gym, "mon,wed,fri")
    assert nxt == datetime(2026, 11, 18, 16, 55, tzinfo=JST)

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

    # Ad-hoc recurring task materializes next occurrence upon completion (and stays idempotent on repeat).
    mon_slot = datetime(2026, 11, 16, 10, 0, tzinfo=JST)
    task_id = await repo.create_task_record(
        random_owner,
        CreateTaskArgs(
            title="Английский созвон",
            category=TaskCategoryEnum.PROJECT,
            scheduled_at_iso=mon_slot.isoformat(),
            duration_min=30,
            escalation_level=EscalationLevelEnum.SOFT_PUSH,
            recurrence_rule="mon,wed,fri",
        ),
    )
    ctx = ToolContext(random_owner, persona, repo, state)
    completed = await dispatch("complete_task", {"task_id": task_id, "actual_duration_min": 28}, ctx)
    assert not completed.is_error
    assert completed.payload["next_occurrence_id"] is not None
    next_id = completed.payload["next_occurrence_id"]
    assert completed.payload["next_scheduled_at_iso"].startswith("2026-11-18T10:00")

    next_row = await conn.fetchrow(
        "SELECT title, status::text, recurrence_rule FROM tasks_state_machine WHERE id=$1",
        UUID(next_id),
    )
    assert next_row["title"] == "Английский созвон"
    assert next_row["status"] == "pending"
    assert next_row["recurrence_rule"] == "mon,wed,fri"

    # Re-completing same task is idempotent and creates no duplicate occurrence.
    repeat = await dispatch("complete_task", {"task_id": task_id}, ctx)
    assert repeat.payload["already_terminal"] is True
    assert await conn.fetchval("SELECT count(*) FROM tasks_state_machine WHERE user_id=$1", random_owner) == 2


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
