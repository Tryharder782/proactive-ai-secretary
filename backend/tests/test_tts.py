"""B-07: WAV directives, optional reply speech and concurrent archive logging."""

import asyncio
import base64
import io
import wave
from typing import Any
from unittest.mock import AsyncMock, Mock

import pytest
from fastapi import BackgroundTasks, FastAPI

from app.api import orchestrator
from app.api.contracts import VoiceTurnRequest
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.services.tts import synthesize_tts_kick
from tests.fakes import FakeLLMClient, wav_audio
from tests.test_interactions import USER_ID, completed, post_tool_turn
from tests.test_interactions import persona as persona
from tests.test_interactions import state as state
from tests.test_interactions import tool_app as tool_app
from tests.test_tools import ARGS


async def test_alarm_directive_carries_valid_wav_with_reply_tts_disabled(
    state: AppState,
    tool_app: tuple[FastAPI, Mock],
) -> None:
    app, _ = tool_app
    state.settings.enable_reply_tts = False
    audio = wav_audio()
    state.genai_client = FakeLLMClient(
        [
            {
                "id": "alarm-request",
                "status": "requires_action",
                "steps": [
                    {
                        "type": "function_call",
                        "id": "alarm-call",
                        "name": "sync_android_alarm_state",
                        "arguments": ARGS["sync_android_alarm_state"],
                    }
                ],
            },
            {
                "id": "wav-result",
                "status": "completed",
                "steps": [
                    {
                        "type": "model_output",
                        "content": [{"type": "audio", **audio}],
                    }
                ],
            },
            completed("alarm-done"),
        ]
    )
    response = await post_tool_turn(app)
    assert response.status_code == 200
    data = response.json()
    assert data["tts_audio_base64"] is None
    encoded = data["alarm_directive"]["tts_audio_base64"]
    assert encoded == audio["data"]
    wav = base64.b64decode(encoded, validate=True)
    assert wav[:4] == b"RIFF" and wav[8:12] == b"WAVE"
    with wave.open(io.BytesIO(wav), "rb") as source:
        assert source.getnchannels() == 1
        assert source.getsampwidth() == 2
        assert source.getnframes() == 24
    requests = state.genai_client.requests
    assert len(requests) == 3
    assert requests[1]["model"] == state.settings.model_voice_tts
    assert requests[1]["response_format"] == {"type": "audio", "mime_type": "audio/wav"}


@pytest.mark.parametrize("enabled", [False, True])
async def test_reply_tts_setting_controls_sdk_calls(
    enabled: bool,
    state: AppState,
    tool_app: tuple[FastAPI, Mock],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    app, repo = tool_app
    state.settings.enable_reply_tts = enabled
    audio = wav_audio()
    script = [completed("reply", "Пора учиться")]
    if enabled:
        script.append(
            {
                "id": "tts",
                "status": "completed",
                "steps": [
                    {
                        "type": "model_output",
                        "content": [{"type": "audio", **audio}],
                    }
                ],
            }
        )
    state.genai_client = FakeLLMClient(script)
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", synthesize_tts_kick)
    response = await post_tool_turn(app)
    assert response.status_code == 200
    assert response.json()["tts_audio_base64"] == (audio["data"] if enabled else None)
    assert len(state.genai_client.requests) == (2 if enabled else 1)
    repo.append_episodic_log.assert_awaited_once()


async def test_archive_overlaps_tts_and_does_not_delay_reply(
    state: AppState,
    persona: UserPersonaState,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    state.settings.enable_reply_tts = True
    state.genai_client = FakeLLMClient([completed("reply")])
    archive_started, release_archive = asyncio.Event(), asyncio.Event()

    async def embedding(*args: Any, **kwargs: Any) -> None:
        archive_started.set()
        await release_archive.wait()

    async def tts(*args: Any, **kwargs: Any) -> str:
        await asyncio.wait_for(archive_started.wait(), timeout=1)
        return "audio"

    repo = Mock(
        get_persona_and_active_slice=AsyncMock(return_value=(persona, "[]")),
        append_episodic_log=AsyncMock(),
        record_interaction=AsyncMock(),
    )
    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "compute_embedding", embedding)
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", tts)
    background = BackgroundTasks()
    try:
        response = await asyncio.wait_for(
            orchestrator.handle_orchestrator_voice_turn(
                VoiceTurnRequest(voice_transcript="Учёба"),
                background,
                pool=state.db_pool,
                user_id=USER_ID,
                state=state,
            ),
            timeout=1,
        )
        assert response.tts_audio_base64 == "audio"
        assert not release_archive.is_set()
        repo.append_episodic_log.assert_not_awaited()
    finally:
        release_archive.set()
        await background()
    repo.append_episodic_log.assert_awaited_once()


async def test_archive_failure_does_not_fail_voice_response(state: AppState, tool_app: tuple[FastAPI, Mock]) -> None:
    app, repo = tool_app
    repo.append_episodic_log.side_effect = RuntimeError("archive unavailable")
    state.genai_client = FakeLLMClient([completed("reply")])
    response = await post_tool_turn(app)
    assert response.status_code == 200
    assert response.json()["spoken_reply"] == "Принято."


async def test_tts_failure_preserves_text_reply_and_archive(
    state: AppState,
    tool_app: tuple[FastAPI, Mock],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    from app.services import tts

    app, repo = tool_app
    state.settings.enable_reply_tts = True
    state.genai_client = FakeLLMClient([completed("reply", "Задача сохранена.")])
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", synthesize_tts_kick)
    monkeypatch.setattr(tts, "create_interaction", AsyncMock(side_effect=RuntimeError("TTS unavailable")))
    response = await post_tool_turn(app)
    assert response.status_code == 200
    assert response.json()["spoken_reply"] == "Задача сохранена."
    assert response.json()["tts_audio_base64"] is None
    repo.append_episodic_log.assert_awaited_once()


async def test_cancelled_turn_cancels_and_awaits_archive_task(
    state: AppState,
    persona: UserPersonaState,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    state.settings.enable_reply_tts = True
    state.genai_client = FakeLLMClient([completed("reply")])
    archive_started, archive_finished = asyncio.Event(), asyncio.Event()
    repo = Mock(get_persona_and_active_slice=AsyncMock(return_value=(persona, "[]")), record_interaction=AsyncMock())

    async def embedding(*args: Any, **kwargs: Any) -> None:
        archive_started.set()
        try:
            await asyncio.Event().wait()
        finally:
            archive_finished.set()

    async def tts(*args: Any, **kwargs: Any) -> None:
        await asyncio.Event().wait()

    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "compute_embedding", embedding)
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", tts)
    turn = asyncio.create_task(
        orchestrator.handle_orchestrator_voice_turn(
            VoiceTurnRequest(voice_transcript="Учёба"),
            BackgroundTasks(),
            pool=state.db_pool,
            user_id=USER_ID,
            state=state,
        )
    )
    try:
        await asyncio.wait_for(archive_started.wait(), timeout=1)
    finally:
        turn.cancel()
        with pytest.raises(asyncio.CancelledError):
            await turn
    assert archive_finished.is_set()
