"""P-13 multimodal text/screenshot request validation, routing, SDK input shapes, and safe logs."""

import base64
import json
from unittest.mock import AsyncMock, Mock
from zoneinfo import ZoneInfo

import httpx
import pytest

from app.api import questions as questions_api
from app.main import create_app
from app.runtime import AppState
from app.schemas.attachments import MAX_IMAGE_BYTES, validate_image_attachment
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed
from tests.test_interactions import persona as persona
from tests.test_interactions import state as state
from tests.test_interactions import tool_app as tool_app

PNG_BYTES = b"\x89PNG\r\n\x1a\n" + b"\x00" * 16
JPEG_BYTES = b"\xff\xd8\xff\xe0" + b"\x00" * 16
WEBP_BYTES = b"RIFF\x18\x00\x00\x00WEBP" + b"\x00" * 12

PNG_B64 = base64.b64encode(PNG_BYTES).decode("ascii")
JPEG_B64 = base64.b64encode(JPEG_BYTES).decode("ascii")
WEBP_B64 = base64.b64encode(WEBP_BYTES).decode("ascii")


@pytest.mark.parametrize(
    "b64,mime",
    [
        (PNG_B64, "image/png"),
        (JPEG_B64, "image/jpeg"),
        (WEBP_B64, "image/webp"),
    ],
)
def test_valid_image_attachments_pass_validation(b64: str, mime: str) -> None:
    validated = validate_image_attachment(b64, mime)
    assert validated is not None
    canonical, out_mime, byte_len = validated
    assert canonical == b64 and out_mime == mime and byte_len > 0


@pytest.mark.parametrize(
    "b64,mime",
    [
        (PNG_B64, None),
        (None, "image/png"),
        ("not-base64!!!", "image/png"),
        (PNG_B64, "image/jpeg"),
        (JPEG_B64, "image/png"),
        (PNG_B64, "image/gif"),
        (base64.b64encode(b"\x89PNG\r\n\x1a\n" + b"\x00" * MAX_IMAGE_BYTES).decode("ascii"), "image/png"),
    ],
)
def test_invalid_or_oversized_image_attachments_are_rejected(b64: str | None, mime: str | None) -> None:
    with pytest.raises(ValueError):
        validate_image_attachment(b64, mime)


@pytest.mark.parametrize(
    "body,expected_status",
    [
        ({"question": "Что на скриншоте?", "image_base64": PNG_B64, "image_mime_type": "image/png"}, 200),
        ({"image_base64": JPEG_B64, "image_mime_type": "image/jpeg"}, 200),
        ({"question": " ", "image_base64": WEBP_B64, "image_mime_type": "image/webp"}, 200),
        ({"question": " ", "image_base64": None, "image_mime_type": None}, 422),
        ({"question": "Определи", "image_base64": PNG_B64, "image_mime_type": "image/jpeg"}, 422),
        (
            {
                "question": "Большой",
                "image_base64": base64.b64encode(b"\x89PNG\r\n\x1a\n" + b"\x00" * MAX_IMAGE_BYTES).decode("ascii"),
                "image_mime_type": "image/png",
            },
            422,
        ),
    ],
)
async def test_question_route_accepts_multimodal_and_rejects_bad_images(
    state: AppState, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture, body: dict, expected_status: int
) -> None:
    repo = Mock(get_question_timezone=AsyncMock(return_value=ZoneInfo("Asia/Tokyo")))
    monkeypatch.setattr(questions_api, "MemoryRepository", Mock(return_value=repo))
    state.genai_client = FakeLLMClient([completed("q-img-1", "Это расписание.")])
    app = create_app()
    app.state.runtime = state
    caplog.set_level("INFO", logger="proactive_ai_backend")

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        response = await client.post(
            "/api/v1/assistant/question",
            json=body,
            headers={"Authorization": "Bearer test-device-token"},
        )

    assert response.status_code == expected_status
    if expected_status == 200:
        req = state.genai_client.requests[0]
        assert req["transport"] == "generate_content"
        parts = req["contents"][-1].parts
        assert len(parts) == 2
        assert parts[0].text
        assert parts[1].inline_data.mime_type == body["image_mime_type"]
        assert parts[1].inline_data.data == base64.b64decode(body["image_base64"])
        assert PNG_B64 not in caplog.text and JPEG_B64 not in caplog.text and WEBP_B64 not in caplog.text
        assert "assistant_question_completed" in caplog.text
    else:
        assert not state.genai_client.requests


async def test_orchestrator_turn_accepts_screenshot_and_server_session_without_tts(
    state: AppState, tool_app: tuple, caplog: pytest.LogCaptureFixture
) -> None:
    app, repo = tool_app
    state.settings.enable_reply_tts = True
    state.genai_client = FakeLLMClient([completed("turn-img-1", "Добавил задачу со скриншота.")])
    caplog.set_level("INFO", logger="proactive_ai_backend")

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        res = await client.post(
            "/api/v1/orchestrator/voice-turn",
            json={
                "voice_transcript": "Поставь это в план",
                "trigger_source": "text_input",
                "previous_interaction_id": "prev-server-id",
                "image_base64": PNG_B64,
                "image_mime_type": "image/png",
                "synthesize_reply_audio": False,
            },
            headers={"Authorization": "Bearer test-device-token"},
        )
    assert res.status_code == 200
    payload = res.json()
    assert payload["interaction_id"] == "turn-img-1"
    assert payload["tts_audio_base64"] is None
    repo.owns_interaction.assert_awaited_once()
    req = state.genai_client.requests[0]
    assert req["transport"] == "generate_content"
    parts = req["contents"][-1].parts
    assert len(parts) == 2
    assert parts[1].inline_data.mime_type == "image/png"
    assert parts[1].inline_data.data == PNG_BYTES
    assert "Поставь это в план" not in caplog.text and PNG_B64 not in caplog.text
    entries = [
        json.loads(r.message.removeprefix("orchestrator_turn_completed "))
        for r in caplog.records
        if r.message.startswith("orchestrator_turn_completed ")
    ]
    assert len(entries) == 1 and entries[0]["trigger_source"] == "text_input" and entries[0]["has_image"] is True
