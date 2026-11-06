"""A-14 unit tests for study session and completion report recovery contracts."""

from datetime import datetime, timedelta, timezone
import json
from unittest.mock import AsyncMock
from uuid import uuid4

import httpx
import pytest

from app.main import create_app
from app.runtime import AppState
from tests.test_interactions import TASK_ID
from tests.test_interactions import state as state

REPORT = {
    "status": "completed",
    "mastery_score": 88,
    "weak_spots": ["timers"],
    "summary_for_orchestrator": "Разобрали BGP FSM и таймеры Keepalive/Hold.",
}


async def get_recovery(state: AppState, path: str) -> httpx.Response:
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        return await client.get(path, headers={"Authorization": "Bearer test-device-token"})


async def test_recover_in_progress_session_returns_question_answer_and_remaining_time(state: AppState) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    deadline_ms = int((datetime.now(timezone.utc) + timedelta(minutes=25)).timestamp() * 1000)
    conn.fetchrow = AsyncMock(
        return_value={
            "task_id": TASK_ID,
            "title": "Сети BGP",
            "category": "study_exam",
            "status": "in_progress",
            "duration_min": 45,
            "active_interaction_id": "tutor-step-2",
            "study_session_state": json.dumps(
                {
                    "model": "gemini-4-argon",
                    "opening_question": "Какой порт использует BGP и почему?",
                    "last_answer": "TCP 179 для надежной доставки маршрутов",
                    "time_limit_min": 30,
                    "deadline_epoch_ms": deadline_ms,
                }
            ),
            "subagent_result_summary": None,
            "updated_at": datetime.now(timezone.utc),
        }
    )
    response = await get_recovery(state, f"/api/v1/subagent/study-session/{TASK_ID}")
    assert response.status_code == 200
    body = response.json()
    assert body["task_id"] == TASK_ID
    assert body["status"] == "in_progress"
    assert body["is_completed"] is False
    assert body["final_report"] is None
    assert body["last_answer"] == "TCP 179 для надежной доставки маршрутов"
    assert body["deadline_epoch_ms"] == deadline_ms
    assert 1400 <= body["remaining_seconds"] <= 1500
    assert body["subagent_session"] == {
        "subagent_interaction_id": "tutor-step-2",
        "task_id": TASK_ID,
        "model": "gemini-4-argon",
        "opening_question": "Какой порт использует BGP и почему?",
        "time_limit_min": 30,
    }


async def test_recover_completed_session_returns_validated_report(state: AppState) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchrow = AsyncMock(
        return_value={
            "task_id": TASK_ID,
            "title": "Сети BGP",
            "category": "study_exam",
            "status": "completed",
            "duration_min": 45,
            "active_interaction_id": None,
            "study_session_state": None,
            "subagent_result_summary": json.dumps(REPORT),
            "updated_at": datetime.now(timezone.utc),
        }
    )
    response = await get_recovery(state, f"/api/v1/subagent/study-session/{TASK_ID}")
    assert response.status_code == 200
    body = response.json()
    assert body == {
        "task_id": TASK_ID,
        "status": "completed",
        "subagent_session": None,
        "last_answer": "",
        "deadline_epoch_ms": None,
        "remaining_seconds": None,
        "is_completed": True,
        "final_report": REPORT,
    }


@pytest.mark.parametrize("row_kind", ["missing", "study_routine", "life", "project"])
async def test_missing_or_non_exam_task_returns_404(state: AppState, row_kind: str) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchrow = AsyncMock(
        return_value=(
            None
            if row_kind == "missing"
            else {
                "task_id": TASK_ID,
                "title": "Конспект",
                "category": row_kind,
                "status": "in_progress",
                "duration_min": 45,
                "active_interaction_id": "tutor-1",
                "study_session_state": None,
                "subagent_result_summary": None,
                "updated_at": datetime.now(timezone.utc),
            }
        )
    )
    response = await get_recovery(state, f"/api/v1/subagent/study-session/{uuid4()}")
    assert response.status_code == 404


@pytest.mark.parametrize(
    "status,interaction_id,summary",
    [
        ("pending", None, None),
        ("snoozed", "tutor-1", None),
        ("delegated", None, None),
        ("failed_abandoned", None, None),
        ("in_progress", None, None),
        ("in_progress", "   ", None),
        ("completed", None, None),
        ("completed", None, '{"status":"completed","mastery_score":200}'),
    ],
)
async def test_unstarted_snoozed_or_corrupt_session_returns_409(
    state: AppState,
    status: str,
    interaction_id: str | None,
    summary: str | None,
) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchrow = AsyncMock(
        return_value={
            "task_id": TASK_ID,
            "title": "Сети BGP",
            "category": "study_exam",
            "status": status,
            "duration_min": 45,
            "active_interaction_id": interaction_id,
            "study_session_state": None,
            "subagent_result_summary": summary,
            "updated_at": datetime.now(timezone.utc),
        }
    )
    response = await get_recovery(state, f"/api/v1/subagent/study-session/{TASK_ID}")
    assert response.status_code == 409


async def test_active_session_lookup_without_task_id_returns_404_when_none_active(state: AppState) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchrow = AsyncMock(return_value=None)
    response = await get_recovery(state, "/api/v1/subagent/study-session")
    assert response.status_code == 404
