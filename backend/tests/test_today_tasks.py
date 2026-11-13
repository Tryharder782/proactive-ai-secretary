"""P-04 unit and PostgreSQL integration tests for the Today tasks endpoint."""

from datetime import datetime, timedelta, timezone
from unittest.mock import AsyncMock, Mock
from uuid import UUID, uuid4

import asyncpg
import httpx
import pytest

from app.api import artifacts, tasks
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.schemas.tools import CreateTaskArgs, DelegateHomeworkWorkerArgs, RescheduleTaskArgs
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
                "recurrence_rule": None,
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


async def test_review_homework_artifact_endpoint_handles_success_missing_and_not_ready(
    state: AppState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    task_id = "00000000-0000-0000-0000-000000000022"
    repo = Mock(
        review_homework_artifact=AsyncMock(
            side_effect=[
                {"task_id": task_id, "status": "completed", "reviewed": True},
                LookupError("missing"),
                ValueError("not ready"),
            ]
        )
    )
    monkeypatch.setattr(artifacts, "MemoryRepository", Mock(return_value=repo))

    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        ok = await http.post(f"/api/v1/tasks/{task_id}/artifact/review")
        assert ok.status_code == 200
        assert ok.json() == {"task_id": task_id, "status": "completed", "reviewed": True}

        missing = await http.post(f"/api/v1/tasks/{task_id}/artifact/review")
        assert missing.status_code == 404

        not_ready = await http.post(f"/api/v1/tasks/{task_id}/artifact/review")
        assert not_ready.status_code == 409


@pytest.mark.integration
async def test_review_homework_artifact_marks_task_completed_and_logs_episodic_event(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    owner = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    other = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    now = datetime.now(timezone.utc).replace(second=0, microsecond=0)
    task_id_str = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Лабораторная по сетям",
            category="study_routine",
            scheduled_at_iso=(now + timedelta(hours=2)).isoformat(),
            delegatable_to_ai=True,
        ),
    )
    task_id = UUID(task_id_str)
    gen = await repo.queue_homework(
        owner,
        DelegateHomeworkWorkerArgs(
            task_id=task_id_str,
            subject="Компьютерные сети",
            assignment_prompt="Напиши отчёт по лабораторной работе",
            target_ready_by_iso=(now + timedelta(hours=1)).isoformat(),
        ),
    )

    # Reviewing before the draft is ready fails with ValueError.
    with pytest.raises(ValueError):
        await repo.review_homework_artifact(owner, task_id)

    claim = await repo.claim_homework(owner, task_id, gen)
    assert claim is not None
    lease = claim["lease_token"]
    assert await repo.checkpoint_homework(owner, task_id, gen, f"{owner}/{task_id}/{lease}.md", "hw-1", lease_token=lease)
    assert await repo.complete_homework(owner, task_id, gen, f"{owner}/{task_id}/{lease}.md", "hw-1", lease_token=lease)

    # Foreign user cannot review another user's draft.
    with pytest.raises(LookupError):
        await repo.review_homework_artifact(other, task_id)

    # Owner reviews the ready draft -> task becomes completed and episodic_logs records homework_reviewed.
    reviewed = await repo.review_homework_artifact(owner, task_id)
    assert reviewed == {"task_id": task_id_str, "status": "completed", "reviewed": True}
    assert await conn.fetchval("SELECT status::text FROM tasks_state_machine WHERE id = $1", task_id) == "completed"
    assert (
        await conn.fetchval(
            "SELECT count(*) FROM episodic_logs WHERE user_id = $1 AND task_id = $2 AND event_type = 'homework_reviewed'",
            owner,
            task_id,
        )
        == 1
    )
    # Repeat review is idempotent and does not duplicate episodic_logs.
    reviewed_again = await repo.review_homework_artifact(owner, task_id)
    assert reviewed_again == {"task_id": task_id_str, "status": "completed", "reviewed": True}
    assert (
        await conn.fetchval(
            "SELECT count(*) FROM episodic_logs WHERE user_id = $1 AND task_id = $2 AND event_type = 'homework_reviewed'",
            owner,
            task_id,
        )
        == 1
    )

