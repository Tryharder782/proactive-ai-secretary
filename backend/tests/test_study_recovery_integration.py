"""A-14 PostgreSQL integration tests for study session and committed report recovery."""

import json
from uuid import UUID, uuid4

import httpx
import pytest

from app.config import Settings
from app.main import create_app
from app.schemas.persona import UserPersonaState
from app.services.tools import ToolContext, dispatch
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed
from tests.test_repository_integration import reschedule
from tests.test_study_concurrency import REPORT, StudyCase
from tests.test_study_concurrency import case as case

pytestmark = pytest.mark.integration


def _profile() -> UserPersonaState:
    return UserPersonaState(identity_summary={}, priority_matrix={}, energy_and_procrastination_patterns={})


async def _client_request(
    case: StudyCase,
    method: str,
    path: str,
    *,
    token: str = "owner-token",
    other_user: UUID | None = None,
    payload: dict | None = None,
) -> httpx.Response:
    device_tokens = {case.owner: ["owner-token"]}
    if other_user is not None:
        device_tokens[other_user] = ["other-token"]
    case.state.settings = Settings(_env_file=None, gemini_api_key="test", device_tokens=device_tokens)
    app = create_app()
    app.state.runtime = case.state
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app, raise_app_exceptions=False),
        base_url="http://test",
    ) as client:
        return await client.request(
            method,
            path,
            headers={"Authorization": f"Bearer {token}"},
            json=payload,
        )


async def test_full_lifecycle_recovery_from_spawn_through_commit_then_disconnect(case: StudyCase) -> None:
    await case.conn.execute(
        "UPDATE tasks_state_machine SET status='pending', active_interaction_id=NULL, study_session_state=NULL WHERE id=$1",
        case.request.task_id,
    )
    case.state.genai_client = FakeLLMClient([completed("tutor-start", "Первый вопрос по BGP?")])
    started = await dispatch(
        "spawn_study_subagent",
        {"task_id": str(case.request.task_id), "topic": "BGP", "time_limit_min": 30},
        ToolContext(case.owner, _profile(), case.repo, case.state),
    )
    assert not started.is_error and started.subagent_session is not None

    # Fresh entry recovery without and with task_id
    active_resp = await _client_request(case, "GET", "/api/v1/subagent/study-session")
    assert active_resp.status_code == 200
    recovered_start = active_resp.json()
    assert recovered_start["task_id"] == str(case.request.task_id)
    assert recovered_start["status"] == "in_progress"
    assert recovered_start["subagent_session"]["subagent_interaction_id"] == "tutor-start"
    assert recovered_start["subagent_session"]["opening_question"] == "Первый вопрос по BGP?"
    assert recovered_start["subagent_session"]["time_limit_min"] == 30
    assert recovered_start["last_answer"] == ""
    assert 1700 <= recovered_start["remaining_seconds"] <= 1800
    initial_deadline = recovered_start["deadline_epoch_ms"]

    # Simulate answer commit followed by client disconnect:
    # Server commits tutor-step-2, client retries stale tutor-start (gets 403), then recovers tutor-step-2.
    case.state.genai_client = FakeLLMClient([completed("tutor-step-2", "А что происходит в состоянии OpenConfirm?")])
    turn_resp = await _client_request(
        case,
        "POST",
        "/api/v1/subagent/study-turn",
        payload={
            "task_id": str(case.request.task_id),
            "subagent_interaction_id": "tutor-start",
            "user_answer": "Соседи обмениваются OPEN-сообщениями по TCP 179.",
            "finish_sprint": False,
        },
    )
    assert turn_resp.status_code == 200

    stale_retry = await _client_request(
        case,
        "POST",
        "/api/v1/subagent/study-turn",
        payload={
            "task_id": str(case.request.task_id),
            "subagent_interaction_id": "tutor-start",
            "user_answer": "Соседи обмениваются OPEN-сообщениями по TCP 179.",
            "finish_sprint": False,
        },
    )
    assert stale_retry.status_code == 403
    assert len(case.state.genai_client.requests) == 1

    recovered_mid = (
        await _client_request(case, "GET", f"/api/v1/subagent/study-session/{case.request.task_id}")
    ).json()
    assert recovered_mid["status"] == "in_progress"
    assert recovered_mid["subagent_session"]["subagent_interaction_id"] == "tutor-step-2"
    assert recovered_mid["subagent_session"]["opening_question"] == "А что происходит в состоянии OpenConfirm?"
    assert recovered_mid["last_answer"] == "Соседи обмениваются OPEN-сообщениями по TCP 179."
    assert recovered_mid["deadline_epoch_ms"] == initial_deadline

    # Simulate finish commit followed by client disconnect:
    # Server commits completion report, client retries stale tutor-step-2 (gets 403), then recovers completed report.
    case.state.genai_client = FakeLLMClient([completed("tutor-finish", REPORT)])
    finish_resp = await _client_request(
        case,
        "POST",
        "/api/v1/subagent/study-turn",
        payload={
            "task_id": str(case.request.task_id),
            "subagent_interaction_id": "tutor-step-2",
            "user_answer": "Ждем KEEPALIVE перед переходом в Established.",
            "finish_sprint": True,
        },
    )
    assert finish_resp.status_code == 200

    stale_finish = await _client_request(
        case,
        "POST",
        "/api/v1/subagent/study-turn",
        payload={
            "task_id": str(case.request.task_id),
            "subagent_interaction_id": "tutor-step-2",
            "user_answer": "Ждем KEEPALIVE перед переходом в Established.",
            "finish_sprint": True,
        },
    )
    assert stale_finish.status_code == 403
    assert len(case.state.genai_client.requests) == 1

    recovered_done = await _client_request(case, "GET", f"/api/v1/subagent/study-session/{case.request.task_id}")
    assert recovered_done.status_code == 200
    assert recovered_done.json() == {
        "task_id": str(case.request.task_id),
        "status": "completed",
        "subagent_session": None,
        "last_answer": "",
        "deadline_epoch_ms": None,
        "remaining_seconds": None,
        "is_completed": True,
        "final_report": json.loads(REPORT),
    }


async def test_cross_owner_recovery_is_rejected_with_indistinguishable_404(case: StudyCase) -> None:
    other_user = await case.conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    missing_id = uuid4()

    foreign_active = await _client_request(
        case,
        "GET",
        f"/api/v1/subagent/study-session/{case.request.task_id}",
        token="other-token",
        other_user=other_user,
    )
    missing_resp = await _client_request(
        case,
        "GET",
        f"/api/v1/subagent/study-session/{missing_id}",
        token="other-token",
        other_user=other_user,
    )
    assert foreign_active.status_code == 404
    assert foreign_active.json() == missing_resp.json()

    foreign_latest = await _client_request(
        case,
        "GET",
        "/api/v1/subagent/study-session",
        token="other-token",
        other_user=other_user,
    )
    assert foreign_latest.status_code == 404

    # Even after completion, another owner gets the same 404.
    case.state.genai_client = FakeLLMClient([completed("tutor-finish", REPORT)])
    await case.call(case.request.model_copy(update={"finish_sprint": True}))
    foreign_completed = await _client_request(
        case,
        "GET",
        f"/api/v1/subagent/study-session/{case.request.task_id}",
        token="other-token",
        other_user=other_user,
    )
    assert foreign_completed.status_code == 404
    assert foreign_completed.json() == missing_resp.json()


async def test_rescheduled_task_is_not_recoverable_as_active_study_session(case: StudyCase) -> None:
    await case.repo.reschedule_task_record(case.owner, reschedule(str(case.request.task_id)))
    resp = await _client_request(case, "GET", f"/api/v1/subagent/study-session/{case.request.task_id}")
    assert resp.status_code == 409
    latest = await _client_request(case, "GET", "/api/v1/subagent/study-session")
    assert latest.status_code == 404
