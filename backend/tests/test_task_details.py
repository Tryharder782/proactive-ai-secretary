"""P-58 unit and PostgreSQL integration tests for task details, user vs agent notes, and manual PATCH updates."""

from datetime import datetime, timedelta, timezone
from unittest.mock import AsyncMock, Mock
from uuid import uuid4

import asyncpg
import httpx
import pytest
from pydantic import ValidationError

from app.api import tasks
from app.api.contracts import UpdateTaskRequest
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState
from app.schemas.tools import CreateTaskArgs, UpdateTaskArgs
from tests.test_interactions import USER_ID, persona, state  # noqa: F401


def test_update_task_request_supports_notes_and_clear_flags() -> None:
    notes_only = UpdateTaskRequest(notes="  Подготовить презентацию  ")
    assert notes_only.notes == "Подготовить презентацию"
    assert notes_only.clear_notes is False

    blank_clears = UpdateTaskRequest(notes="   ", fallback_action=" ")
    assert blank_clears.notes is None
    assert blank_clears.clear_notes is True
    assert blank_clears.fallback_action is None
    assert blank_clears.clear_fallback_action is True

    clear_deadline = UpdateTaskRequest(clear_deadline=True, deadline_iso="2026-11-30T10:00:00+09:00")
    assert clear_deadline.clear_deadline is True
    assert clear_deadline.deadline_iso is None

    with pytest.raises(ValidationError):
        UpdateTaskRequest()


async def test_patch_task_endpoint_updates_notes_and_emits_alarm_directive(
    state: AppState,  # noqa: F811
    persona,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    task_id = "00000000-0000-0000-0000-000000000088"
    notes_result = {
        "status": "pending",
        "task_id": task_id,
        "title": "Курсовая по экономике",
        "category": "project",
        "scheduled_at_iso": "2026-11-28T14:00:00+09:00",
        "duration_min": 90,
        "has_deadline": False,
        "escalation_level": "soft_push",
        "delegatable_to_ai": False,
        "recurrence_rule": None,
        "changed_fields": ["notes"],
        "schedule_changed": False,
    }
    moved_result = {
        **notes_result,
        "escalation_level": "fullscreen_lock",
        "scheduled_at_iso": "2026-11-28T16:30:00+09:00",
        "has_deadline": True,
        "changed_fields": ["escalation_level", "scheduled_at_iso"],
        "schedule_changed": True,
    }
    repo = Mock(
        get_persona_and_active_slice=AsyncMock(return_value=(persona, "[]")),
        update_task_record=AsyncMock(side_effect=[notes_result, moved_result]),
    )
    monkeypatch.setattr(tasks, "MemoryRepository", Mock(return_value=repo))

    app = create_app()
    app.state.runtime = state

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        res_notes = await http.patch(
            f"/api/v1/tasks/{task_id}",
            json={"notes": "Проверить статистику МОТ"},
        )
        assert res_notes.status_code == 200
        body_notes = res_notes.json()
        assert body_notes["alarm_directive"] is None
        first_call = repo.update_task_record.await_args_list[0]
        assert first_call.args[0] == USER_ID
        assert first_call.args[1] is None
        assert first_call.kwargs["user_notes"] == "Проверить статистику МОТ"
        assert first_call.kwargs["clear_user_notes"] is False

        res_move = await http.patch(
            f"/api/v1/tasks/{task_id}",
            json={
                "scheduled_at_iso": "2026-11-28T16:30:00+09:00",
                "escalation_level": "fullscreen_lock",
                "clear_notes": True,
            },
        )
        assert res_move.status_code == 200
        body_move = res_move.json()
        assert body_move["alarm_directive"]["task_id"] == task_id
        assert body_move["alarm_directive"]["escalation_level"] == "fullscreen_lock"
        second_call = repo.update_task_record.await_args_list[1]
        assert isinstance(second_call.args[1], UpdateTaskArgs)
        assert second_call.kwargs["clear_user_notes"] is True


@pytest.mark.integration
async def test_overview_exposes_user_vs_agent_notes_location_created_at_and_keeps_slice_clean(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    owner = uuid4()
    owner_persona, _ = await repo.get_persona_and_active_slice(owner)
    tz = owner_persona.timezone_info
    now = datetime.now(tz).replace(second=0, microsecond=0)

    await repo.seed_default_weekly_anchors(owner, horizon_hours=24 * 8)

    task_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Сделать графики Labor Economics",
            category="study_exam",
            scheduled_at_iso=(now + timedelta(hours=3)).isoformat(),
            deadline_iso=(now + timedelta(days=2)).isoformat(),
            duration_min=60,
            escalation_level="fullscreen_lock",
            notes="Заметка агента: сравнить медианные зарплаты по главам 3-4",
            allow_sleep_window=True,
        ),
    )

    updated = await repo.update_task_record(
        owner,
        None,
        tz,
        task_id_override=task_id,
        user_notes="Моё примечание: графики в PDF",
    )
    assert updated["status"] == "pending"

    overview = await repo.list_tasks_overview(owner, days_back=1, days_ahead=7, now_utc=now.astimezone(timezone.utc))
    by_id = {item["id"]: item for item in overview["tasks"]}
    custom = by_id[task_id]
    assert custom["notes"] == "Моё примечание: графики в PDF"
    assert custom["agent_notes"] == "Заметка агента: сравнить медианные зарплаты по главам 3-4"
    assert custom["created_at_local_iso"] is not None
    assert custom["location"] is None

    routine = next(item for item in overview["tasks"] if item["recurrence_rule"])
    assert routine["agent_notes"] is not None
    assert routine["location"] is not None

    # User notes and agent notes stay 0 prompt tokens at rest in get_active_tasks_slice().
    _, active_slice = await repo.get_persona_and_active_slice(owner)
    assert "Моё примечание" not in active_slice
    assert "Заметка агента" not in active_slice

    cleared = await repo.update_task_record(
        owner,
        None,
        tz,
        task_id_override=task_id,
        clear_user_notes=True,
        clear_deadline=True,
    )
    assert cleared["has_deadline"] is False
    overview_after = await repo.list_tasks_overview(owner, days_back=1, days_ahead=7, now_utc=now.astimezone(timezone.utc))
    refreshed = next(item for item in overview_after["tasks"] if item["id"] == task_id)
    assert refreshed["notes"] is None
    assert refreshed["agent_notes"] == "Заметка агента: сравнить медианные зарплаты по главам 3-4"
    assert refreshed["deadline_local_iso"] is None
