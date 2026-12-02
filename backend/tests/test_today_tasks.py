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
from app.schemas.tools import (
    CancelTaskArgs,
    CompleteTaskArgs,
    CreateTaskArgs,
    DelegateHomeworkWorkerArgs,
    RescheduleTaskArgs,
)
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
                "check_in_at_local_iso": None,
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
                "notes": None,
                "agent_notes": None,
                "location": None,
                "created_at_local_iso": None,
                "completion_note": None,
                "actual_duration_min": None,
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


async def test_tasks_overview_endpoint_requires_bearer_and_forwards_bounds(
    state: AppState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    payload = {
        "timezone": "Asia/Tokyo",
        "generated_at_local_iso": "2026-11-22T19:30+09:00",
        "expired_count": 1,
        "tasks": [
            {
                "id": "00000000-0000-0000-0000-000000000033",
                "title": "Проверить тест",
                "category": "study_routine",
                "status": "completed",
                "scheduled_at_local_iso": "2026-11-22T18:00+09:00",
                "check_in_at_local_iso": None,
                "deadline_local_iso": None,
                "completed_at_local_iso": "2026-11-22T18:20+09:00",
                "duration_min": 20,
                "escalation_level": "soft_push",
                "snooze_count": 0,
                "excuse_history": [],
                "fallback_action": None,
                "delegatable_to_ai": False,
                "homework_ready": False,
                "recurrence_rule": None,
                "notes": None,
                "agent_notes": None,
                "location": None,
                "created_at_local_iso": None,
                "completion_note": None,
                "actual_duration_min": None,
            }
        ],
    }
    repo = Mock(list_tasks_overview=AsyncMock(return_value=payload))
    monkeypatch.setattr(tasks, "MemoryRepository", Mock(return_value=repo))

    app = create_app()
    app.state.runtime = state

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
    ) as unauth_http:
        assert (await unauth_http.get("/api/v1/tasks/overview")).status_code == 401

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        res = await http.get("/api/v1/tasks/overview?days_back=10&days_ahead=5")
        assert res.status_code == 200
        assert res.json() == payload
        repo.list_tasks_overview.assert_awaited_once_with(USER_ID, days_back=10, days_ahead=5)


@pytest.mark.integration
async def test_expire_missed_tasks_and_overview_lifecycle(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    owner = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    now = datetime.now(timezone.utc).replace(second=0, microsecond=0)

    # Create tasks whose slots already ended earlier, plus one future deadline and one completed/cancelled item.
    pending_overdue_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Забрать вещи",
            category="life",
            scheduled_at_iso=(now - timedelta(hours=3)).isoformat(),
            duration_min=15,
            escalation_level="soft_push",
        ),
    )
    deadline_open_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Домашка с дедлайном",
            category="study_routine",
            scheduled_at_iso=(now - timedelta(hours=2)).isoformat(),
            deadline_iso=(now + timedelta(hours=2)).isoformat(),
            duration_min=30,
            escalation_level="voice_nag",
        ),
    )
    in_progress_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Код в работе",
            category="project",
            scheduled_at_iso=(now - timedelta(minutes=30)).isoformat(),
            duration_min=30,
            escalation_level="soft_push",
        ),
    )
    await repo.start_task_record(owner, in_progress_id, check_in_after_min=5)
    upcoming_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Завтрашний зал",
            category="life",
            scheduled_at_iso=(now + timedelta(days=2)).isoformat(),
            duration_min=75,
            escalation_level="soft_push",
        ),
    )
    completed_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Сделано сегодня",
            category="project",
            scheduled_at_iso=(now - timedelta(hours=1)).isoformat(),
            duration_min=20,
            escalation_level="soft_push",
        ),
    )
    await repo.complete_task_record(owner, CompleteTaskArgs(task_id=completed_id))
    cancelled_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Отменённая",
            category="life",
            scheduled_at_iso=(now + timedelta(hours=4)).isoformat(),
            duration_min=15,
            escalation_level="soft_push",
        ),
    )
    await repo.cancel_task_record(owner, CancelTaskArgs(task_id=cancelled_id))

    # Just-created/updated rows are protected from instant expiry by GREATEST(..., updated_at).
    assert await repo.expire_missed_tasks(owner, now_utc=now) == 0

    # At now + 45m: pending_overdue (past slot+30m & updated_at+30m) expires; deadline_open & in_progress (<2h) stay active.
    t_45m = now + timedelta(minutes=45)
    assert await repo.expire_missed_tasks(owner, now_utc=t_45m) == 1
    assert await conn.fetchval("SELECT status::text FROM tasks_state_machine WHERE id=$1", pending_overdue_id) == "failed_abandoned"
    assert await conn.fetchval("SELECT status::text FROM tasks_state_machine WHERE id=$1", deadline_open_id) == "pending"
    assert await conn.fetchval("SELECT status::text FROM tasks_state_machine WHERE id=$1", in_progress_id) == "in_progress"
    assert (
        await conn.fetchval(
            "SELECT count(*) FROM episodic_logs WHERE user_id=$1 AND task_id=$2 AND event_type='task_auto_missed'",
            owner,
            pending_overdue_id,
        )
        == 1
    )

    # At now + 3h: deadline_open (+30m past deadline) and in_progress (+2h past slot end) both expire in list_tasks_overview.
    overview = await repo.list_tasks_overview(owner, now_utc=now + timedelta(hours=3))
    assert overview["expired_count"] == 2
    by_id = {item["id"]: item for item in overview["tasks"]}
    assert cancelled_id not in by_id
    assert by_id[pending_overdue_id]["status"] == "failed_abandoned"
    assert by_id[deadline_open_id]["status"] == "failed_abandoned"
    assert by_id[in_progress_id]["status"] == "failed_abandoned"
    assert by_id[upcoming_id]["status"] == "pending"
    assert by_id[completed_id]["status"] == "completed"
    assert by_id[completed_id]["completed_at_local_iso"] is not None

    # A missed task can still be recovered as completed when the user marks it done.
    recovered = await repo.complete_task_record(owner, CompleteTaskArgs(task_id=pending_overdue_id))
    assert recovered["status"] == "completed"

