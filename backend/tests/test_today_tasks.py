"""P-04 unit and PostgreSQL integration tests for the Today tasks endpoint."""

from datetime import datetime, timedelta, timezone
from unittest.mock import AsyncMock, Mock
from uuid import uuid4

import asyncpg
import httpx
import pytest

from app.api import tasks
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.schemas.tools import CreateTaskArgs, RescheduleTaskArgs
from tests.test_interactions import USER_ID, state  # noqa: F401


async def test_today_tasks_endpoint_requires_bearer_and_returns_typed_response(
    state: AppState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    payload = {
        "timezone": "Asia/Tokyo",
        "current_resistance_level": 4,
        "tasks": [
            {
                "id": "00000000-0000-0000-0000-000000000010",
                "title": "Подготовка к экзамену по сетям",
                "category": "study_exam",
                "status": "snoozed",
                "scheduled_at_local_iso": "2026-11-07T21:00+09:00",
                "deadline_local_iso": "2026-11-08T12:00+09:00",
                "duration_min": 60,
                "escalation_level": "fullscreen_lock",
                "snooze_count": 2,
                "excuse_history": [
                    {
                        "timestamp": "2026-11-07T10:00:00+00:00",
                        "excuse": "Устал после пар",
                        "new_scheduled_at": "2026-11-07T21:00:00+09:00",
                    }
                ],
                "fallback_action": "15 минут блиц-вопросов по BGP",
                "delegatable_to_ai": False,
                "homework_ready": False,
            }
        ],
    }
    repo = Mock(list_today_tasks=AsyncMock(return_value=payload))
    monkeypatch.setattr(tasks, "MemoryRepository", Mock(return_value=repo))

    app = create_app()
    app.state.runtime = state

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
    ) as unauth_http:
        assert (await unauth_http.get("/api/v1/tasks/today")).status_code == 401

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        res = await http.get("/api/v1/tasks/today")
        assert res.status_code == 200
        assert res.json() == payload
        repo.list_today_tasks.assert_awaited_once_with(USER_ID)


@pytest.mark.integration
async def test_list_today_tasks_returns_local_times_snooze_history_and_escalation(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    moscow_persona = UserPersonaState(
        identity_summary={"timezone": "Europe/Moscow"},
        priority_matrix={},
        energy_and_procrastination_patterns={},
        current_resistance_level=3,
    )
    owner = await conn.fetchval(
        "INSERT INTO user_persona_state (persona_payload) VALUES ($1::jsonb) RETURNING user_id",
        moscow_persona.model_dump_json(),
    )
    other = uuid4()

    # Brand-new user with no persona row returns default Asia/Tokyo and empty list.
    empty_res = await repo.list_today_tasks(other)
    assert empty_res == {
        "timezone": "Asia/Tokyo",
        "current_resistance_level": 3,
        "tasks": [],
    }

    now = datetime.now(timezone.utc).replace(second=0, microsecond=0)
    task_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Сети: BGP",
            category="study_exam",
            scheduled_at_iso=(now + timedelta(hours=1)).isoformat(),
            deadline_iso=(now + timedelta(hours=12)).isoformat(),
            duration_min=45,
            escalation_level="soft_push",
        ),
    )
    await repo.reschedule_task_record(
        owner,
        RescheduleTaskArgs(
            task_id=task_id,
            new_scheduled_at_iso=(now + timedelta(hours=2)).isoformat(),
            reason="Устал после пар",
            next_escalation_level="fullscreen_lock",
            fallback_action="15 минут разбора BGP",
            resistance_delta=2,
        ),
    )

    result = await repo.list_today_tasks(owner)
    assert result["timezone"] == "Europe/Moscow"
    assert result["current_resistance_level"] == 5
    assert len(result["tasks"]) == 1
    item = result["tasks"][0]
    assert item["id"] == task_id
    assert item["status"] == "snoozed"
    assert item["escalation_level"] == "fullscreen_lock"
    assert item["snooze_count"] == 1
    assert item["fallback_action"] == "15 минут разбора BGP"
    assert item["scheduled_at_local_iso"].endswith("+03:00")
    assert item["deadline_local_iso"].endswith("+03:00")
    assert len(item["excuse_history"]) == 1
    assert item["excuse_history"][0]["excuse"] == "Устал после пар"
