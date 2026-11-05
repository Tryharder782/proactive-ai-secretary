"""B-20: preflight races and HTTP conflict/deadline contracts without real APIs."""

import httpx
import pytest

from app.main import create_app
from app.runtime import AppState
from tests.fakes import FakeLLMClient
from tests.test_interactions import TASK_ID
from tests.test_interactions import state as state


@pytest.mark.parametrize("reads", [[True, False], [True, True, False]])
async def test_concurrent_or_just_changed_session_is_http_conflict_before_model(
    state: AppState, reads: list[bool]
) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchval.side_effect = reads
    state.genai_client = FakeLLMClient([])
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        response = await client.post(
            "/api/v1/subagent/study-turn",
            headers={"Authorization": "Bearer test-device-token"},
            json={"task_id": TASK_ID, "subagent_interaction_id": "tutor-1", "user_answer": "BGP"},
        )
    assert response.status_code == 409
    assert state.genai_client.requests == []
    conn.execute.assert_not_awaited()
