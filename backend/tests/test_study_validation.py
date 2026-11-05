"""B-23 strict tutor output and failed-start signals without network or database access."""

import json
from unittest.mock import AsyncMock, Mock

import httpx
import pytest

from app.main import create_app
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.services.tools import ToolContext, dispatch
from tests.fakes import FakeLLMClient
from tests.test_interactions import TASK_ID, USER_ID, completed
from tests.test_interactions import persona as persona
from tests.test_interactions import state as state

REPORT = {"status": "completed", "mastery_score": 80, "weak_spots": [], "summary_for_orchestrator": "Спринт завершён"}
INVALID_REPORTS = [
    "not JSON",
    "```json\n{}\n```",
    "null",
    "[]",
    '"completed"',
    "42",
    "true",
    "{}",
    *[json.dumps({key: value for key, value in REPORT.items() if key != missing}) for missing in REPORT],
    *[json.dumps({**REPORT, "mastery_score": score}) for score in [-1, 101, 80.5, "80", True, None]],
    *[json.dumps({**REPORT, "weak_spots": spots}) for spots in [None, "BGP", [1], [None], [""]]],
    *[json.dumps({**REPORT, "summary_for_orchestrator": summary}) for summary in [None, 42, "", "   "]],
    json.dumps({**REPORT, "status": "in_progress"}),
    json.dumps({**REPORT, "raw": "unvalidated model text"}),
]


async def study_http(state: AppState, finish: bool) -> httpx.Response:
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        return await client.post(
            "/api/v1/subagent/study-turn",
            headers={"Authorization": "Bearer test-device-token"},
            json={
                "task_id": TASK_ID,
                "subagent_interaction_id": "tutor-1",
                "user_answer": "BGP",
                "finish_sprint": finish,
            },
        )


@pytest.mark.parametrize("text", INVALID_REPORTS)
async def test_invalid_reports_do_not_write_or_report_completion(state: AppState, text: str) -> None:
    state.genai_client = FakeLLMClient([completed("tutor-2", text)])
    response = await study_http(state, True)
    assert response.status_code == 502
    assert set(response.json()) == {"detail"}
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.execute.assert_not_awaited()
    assert text not in response.text


@pytest.mark.parametrize("finish", [False, True])
@pytest.mark.parametrize("status", ["incomplete", "failed", "cancelled", "requires_action", "in_progress"])
async def test_noncompleted_interactions_are_rejected_even_with_valid_text(
    state: AppState, finish: bool, status: str
) -> None:
    reply = completed("tutor-2", json.dumps(REPORT))
    reply["status"] = status
    state.genai_client = FakeLLMClient([reply])
    assert (await study_http(state, finish)).status_code == 502
    state.db_pool.acquire.return_value.__aenter__.return_value.execute.assert_not_awaited()


@pytest.mark.parametrize("finish", [False, True])
@pytest.mark.parametrize("defect", ["empty", "whitespace", "missing_text", "empty_id", "long_id"])
async def test_missing_text_or_unusable_session_id_cannot_advance_session(
    state: AppState, finish: bool, defect: str
) -> None:
    reply = completed("tutor-2", "" if defect == "empty" else "  " if defect == "whitespace" else json.dumps(REPORT))
    if defect == "missing_text":
        reply["steps"] = []
    elif defect == "empty_id":
        reply["id"] = ""
    elif defect == "long_id":
        reply["id"] = "x" * 129
    state.genai_client = FakeLLMClient([reply])
    assert (await study_http(state, finish)).status_code == 502
    state.db_pool.acquire.return_value.__aenter__.return_value.execute.assert_not_awaited()


@pytest.mark.parametrize("score", [0, 100])
async def test_valid_boundary_scores_are_preserved_and_json_schema_is_requested(state: AppState, score: int) -> None:
    report = {**REPORT, "mastery_score": score, "weak_spots": ["BGP"]}
    state.genai_client = FakeLLMClient([completed("tutor-2", json.dumps(report))])
    response = await study_http(state, True)
    assert response.status_code == 200
    assert response.json()["is_completed"] is True and response.json()["final_report"] == report
    schema = state.genai_client.requests[0]["response_format"]["schema"]
    assert set(schema["required"]) == set(REPORT)
    assert schema["additionalProperties"] is False
    assert schema["properties"]["mastery_score"]["minimum"] == 0
    assert schema["properties"]["mastery_score"]["maximum"] == 100


@pytest.mark.parametrize("defect", ["incomplete", "missing_text", "lost_update", "commit_failure"])
async def test_failed_start_has_no_success_action_or_session(
    state: AppState, persona: UserPersonaState, defect: str
) -> None:
    reply = completed("tutor-start", "Первый вопрос")
    if defect == "incomplete":
        reply["status"] = "incomplete"
    elif defect == "missing_text":
        reply["steps"] = []
    state.genai_client = FakeLLMClient([reply])
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchval.side_effect = [True, "row-version"]
    if defect == "lost_update":
        conn.execute.return_value = "UPDATE 0"
    elif defect == "commit_failure":
        conn.transaction.return_value.__aexit__.side_effect = OSError("private commit failure")
    repo = Mock(fetch_study_material_prefix=AsyncMock(return_value="material"))
    result = await dispatch(
        "spawn_study_subagent", {"task_id": TASK_ID, "topic": "BGP"}, ToolContext(USER_ID, persona, repo, state)
    )
    assert result.is_error and result.action is None and result.subagent_session is None
    assert result.alarm_directive is None and result.background_jobs == []
    if defect in {"incomplete", "missing_text"}:
        conn.execute.assert_not_awaited()
