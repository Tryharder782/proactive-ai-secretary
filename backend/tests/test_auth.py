"""B-12: credentials, identity isolation and session ownership without real LLM calls."""

from unittest.mock import AsyncMock, Mock
from uuid import UUID
from typing import Any

import httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from pydantic import ValidationError
from starlette.websockets import WebSocketDisconnect

from app.api import internal, live
from app.config import Settings
from app.main import create_app
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from tests.fakes import FakeLLMClient
from tests.test_interactions import TASK_ID, USER_ID, completed
from tests.test_interactions import persona as persona
from tests.test_interactions import state as state
from tests.test_interactions import tool_app as tool_app
from tests.test_live import FakeLiveClient, FakeLiveSession

OTHER_ID = UUID("00000000-0000-0000-0000-000000000003")
VOICE_PATH = "/api/v1/orchestrator/voice-turn"
STUDY_PATH = "/api/v1/subagent/study-turn"
INTERNAL_PATH = f"/internal/cron/nightly-archivist/{USER_ID}"
STUDY_BODY = {"task_id": TASK_ID, "subagent_interaction_id": "tutor-1", "user_answer": "BGP"}


async def post(app: FastAPI, path: str, token: str | None, body: dict[str, Any]) -> httpx.Response:
    headers = {"Authorization": token} if token is not None else {}
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        return await client.post(path, headers=headers, json=body)


@pytest.mark.parametrize("token", [None, "Bearer wrong", "Bearer test-internal-token", "Basic test-device-token"])
@pytest.mark.parametrize("path,body", [(VOICE_PATH, {"voice_transcript": "Привет"}), (STUDY_PATH, STUDY_BODY)])
async def test_device_routes_deny_invalid_credentials_before_data_or_model(
    state: AppState, token: str | None, path: str, body: dict[str, Any]
) -> None:
    app = create_app()
    app.state.runtime = state
    state.genai_client = FakeLLMClient([])
    response = await post(app, path, token, body)
    assert response.status_code == 401
    assert response.headers["www-authenticate"] == "Bearer"
    state.db_pool.acquire.assert_not_called()
    assert state.genai_client.requests == []


@pytest.mark.parametrize("token", [None, "Bearer wrong", "Bearer test-device-token"])
async def test_internal_routes_require_separate_secret(
    state: AppState, monkeypatch: pytest.MonkeyPatch, token: str | None
) -> None:
    app = create_app()
    app.state.runtime = state
    worker = AsyncMock()
    monkeypatch.setattr(internal, "run_nightly_archivist_consolidation", worker)
    response = await post(app, INTERNAL_PATH, token, {})
    assert response.status_code == 401
    worker.assert_not_awaited()


async def test_internal_secret_authorizes_service_call_only(state: AppState, monkeypatch: pytest.MonkeyPatch) -> None:
    app = create_app()
    app.state.runtime = state
    worker = AsyncMock(return_value={"status": "ok"})
    monkeypatch.setattr(internal, "run_nightly_archivist_consolidation", worker)
    assert (await post(app, INTERNAL_PATH, "Bearer test-internal-token", {})).status_code == 200
    worker.assert_awaited_once_with(USER_ID, state=state)


@pytest.mark.parametrize("path,body", [(VOICE_PATH, {"voice_transcript": "Привет"}), (STUDY_PATH, STUDY_BODY)])
async def test_client_cannot_supply_user_identity(state: AppState, path: str, body: dict[str, Any]) -> None:
    app = create_app()
    app.state.runtime = state
    response = await post(app, path, "Bearer test-device-token", {**body, "user_id": str(OTHER_ID)})
    assert response.status_code == 422
    state.db_pool.acquire.assert_not_called()


async def test_owner_from_token_controls_persona_and_new_session(
    state: AppState, tool_app: tuple[FastAPI, Mock]
) -> None:
    app, repo = tool_app
    state.settings = Settings(_env_file=None, gemini_api_key="test", device_tokens={OTHER_ID: ["second-device"]})
    state.genai_client = FakeLLMClient([completed("new-session")])
    response = await post(app, VOICE_PATH, "Bearer second-device", {"voice_transcript": "Привет"})
    assert response.status_code == 200
    repo.get_persona_and_active_slice.assert_awaited_once_with(OTHER_ID)
    repo.record_interaction.assert_awaited_once_with(OTHER_ID, "new-session")
    assert repo.append_episodic_log.await_args.kwargs["user_id"] == OTHER_ID


@pytest.mark.parametrize("owned", [False, True])
async def test_voice_continuation_checks_owner_before_model(
    state: AppState, tool_app: tuple[FastAPI, Mock], owned: bool
) -> None:
    app, repo = tool_app
    repo.owns_interaction.return_value = owned
    state.genai_client = FakeLLMClient([completed("next-session")] if owned else [])
    response = await post(
        app,
        VOICE_PATH,
        "Bearer test-device-token",
        {
            "voice_transcript": "Продолжим",
            "previous_interaction_id": "previous-session",
        },
    )
    repo.owns_interaction.assert_awaited_once_with(USER_ID, "previous-session")
    assert response.status_code == (200 if owned else 403)
    if not owned:
        repo.get_persona_and_active_slice.assert_not_awaited()
        assert state.genai_client.requests == []


@pytest.mark.parametrize("finish", [False, True])
async def test_study_rejects_unowned_or_stale_session_before_model(state: AppState, finish: bool) -> None:
    app = create_app()
    app.state.runtime = state
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchval.return_value = False
    state.genai_client = FakeLLMClient([])
    response = await post(app, STUDY_PATH, "Bearer test-device-token", {**STUDY_BODY, "finish_sprint": finish})
    assert response.status_code == 403
    assert conn.fetchval.await_args.args[1:] == (UUID(TASK_ID), USER_ID, "tutor-1")
    conn.execute.assert_not_awaited()
    assert state.genai_client.requests == []


@pytest.mark.parametrize("token", [None, "Bearer wrong", "Bearer test-internal-token", "Basic test-device-token"])
def test_live_rejects_before_accept_and_does_not_accept_query_token(
    state: AppState, monkeypatch: pytest.MonkeyPatch, token: str | None
) -> None:
    app = create_app()
    app.state.runtime = state
    connect = Mock()
    monkeypatch.setattr(live, "connect_live", connect)
    headers = {"Authorization": token} if token else {}
    client = TestClient(app)
    with pytest.raises(WebSocketDisconnect) as denied:
        with client.websocket_connect("/ws/v1/live-voice?token=test-device-token", headers=headers):
            pytest.fail("Unauthorized connection accepted")
    assert denied.value.code == 1008
    connect.assert_not_called()
    state.db_pool.acquire.assert_not_called()


def test_live_header_resolves_owner_and_opens_bridge(
    state: AppState, persona: UserPersonaState, monkeypatch: pytest.MonkeyPatch
) -> None:
    app = create_app()
    app.state.runtime = state
    repo = Mock(get_persona_and_active_slice=AsyncMock(return_value=(persona, "[]")))
    monkeypatch.setattr(live, "MemoryRepository", Mock(return_value=repo))
    state.genai_client = FakeLiveClient(FakeLiveSession([[]], []))
    client = TestClient(app)
    with client.websocket_connect("/ws/v1/live-voice", headers={"Authorization": "Bearer test-device-token"}) as ws:
        assert ws.receive_json()["type"] == "session_ready"
        assert ws.receive_json()["type"] == "session_end"
    repo.get_persona_and_active_slice.assert_awaited_once_with(USER_ID)
    assert state.genai_client.closed


async def test_empty_auth_configuration_denies_every_route(state: AppState) -> None:
    state.settings = Settings(_env_file=None, gemini_api_key="test")
    app = create_app()
    app.state.runtime = state
    assert (await post(app, VOICE_PATH, "Bearer anything", {"voice_transcript": "Hi"})).status_code == 401
    assert (await post(app, INTERNAL_PATH, "Bearer anything", {})).status_code == 401


@pytest.mark.parametrize(
    "mapping,internal_token",
    [
        ({USER_ID: [""]}, ""),
        ({USER_ID: ["   "]}, ""),
        ({USER_ID: ["duplicate", "duplicate"]}, ""),
        ({USER_ID: ["duplicate"], OTHER_ID: ["duplicate"]}, ""),
        ({USER_ID: ["shared"]}, "shared"),
        ({}, "   "),
    ],
)
def test_invalid_credential_configuration_is_rejected(mapping: dict[UUID, list[str]], internal_token: str) -> None:
    with pytest.raises(ValidationError):
        Settings(_env_file=None, gemini_api_key="test", device_tokens=mapping, internal_api_token=internal_token)


def test_multiple_device_credentials_are_redacted() -> None:
    settings = Settings(
        _env_file=None,
        gemini_api_key="test",
        device_tokens={USER_ID: ["first-device", "second-device"]},
        internal_api_token="internal-secret",
    )
    assert "first-device" not in repr(settings)
    assert "second-device" not in settings.model_dump_json()
    assert "internal-secret" not in settings.model_dump_json()
