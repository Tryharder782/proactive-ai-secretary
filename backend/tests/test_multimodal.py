"""P-13 multimodal text/screenshot request validation, routing, SDK input shapes, and safe logs."""

import base64
import json
from unittest.mock import AsyncMock, Mock
from uuid import UUID
from zoneinfo import ZoneInfo

import httpx
import pytest

from app.api import questions as questions_api
from app.main import create_app
from app.runtime import AppState
from app.schemas.attachments import (
    MAX_ATTACHMENTS_PER_TURN,
    MAX_IMAGE_BYTES,
    MAX_PDF_BYTES,
    MAX_TEXT_ATTACHMENT_BYTES,
    TurnAttachmentRequest,
    ValidatedAttachment,
    validate_attachment_item,
    validate_image_attachment,
    validate_turn_attachments,
)
from app.schemas.persona import UserPersonaState
from app.services.tools import ToolContext, dispatch
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed
from tests.test_interactions import persona as persona
from tests.test_interactions import state as state
from tests.test_interactions import tool_app as tool_app

PNG_BYTES = b"\x89PNG\r\n\x1a\n" + b"\x00" * 16
JPEG_BYTES = b"\xff\xd8\xff\xe0" + b"\x00" * 16
WEBP_BYTES = b"RIFF\x18\x00\x00\x00WEBP" + b"\x00" * 12
PDF_BYTES = b"%PDF-1.4\n1 0 obj\n<<>>\nendobj\n%%EOF"
TEXT_BYTES = "Чек из магазина: молоко 250¥, хлеб 180¥.".encode("utf-8")
MD_BOM_BYTES = ("\ufeff# Конспект\n- Пункт 1").encode("utf-8")

PNG_B64 = base64.b64encode(PNG_BYTES).decode("ascii")
JPEG_B64 = base64.b64encode(JPEG_BYTES).decode("ascii")
WEBP_B64 = base64.b64encode(WEBP_BYTES).decode("ascii")
PDF_B64 = base64.b64encode(PDF_BYTES).decode("ascii")
TEXT_B64 = base64.b64encode(TEXT_BYTES).decode("ascii")
MD_BOM_B64 = base64.b64encode(MD_BOM_BYTES).decode("ascii")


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


def test_validate_pdf_text_and_multi_attachment_caps() -> None:
    pdf = validate_attachment_item(PDF_B64, "application/pdf", "notes\n2026.pdf\x00")
    assert pdf.is_pdf and pdf.byte_count == len(PDF_BYTES) and pdf.filename == "notes 2026.pdf"

    md = validate_attachment_item(MD_BOM_B64, "text/markdown", "summary.md")
    assert md.is_text and base64.b64decode(md.data_base64) == "# Конспект\n- Пункт 1".encode("utf-8")

    csv_att = validate_attachment_item(base64.b64encode(b"a,b\n1,2").decode("ascii"), "text/csv", "table.csv")
    assert csv_att.is_text
    json_att = validate_attachment_item(base64.b64encode(b'{"k":1}').decode("ascii"), "application/json", "cfg.json")
    assert json_att.is_text

    # Invalid headers / encoding / size limits
    for bad_b64, mime in [
        (base64.b64encode(b"NOTPDF-1.4").decode("ascii"), "application/pdf"),
        (base64.b64encode(b"%PDF-1.4" + b"\x00" * MAX_PDF_BYTES).decode("ascii"), "application/pdf"),
        (base64.b64encode(b"abc\x00def").decode("ascii"), "text/plain"),
        (base64.b64encode(b"\xff\xfe\xfd").decode("ascii"), "text/plain"),
        (base64.b64encode(b"x" * (MAX_TEXT_ATTACHMENT_BYTES + 1)).decode("ascii"), "text/plain"),
        (TEXT_B64, "application/zip"),
    ]:
        with pytest.raises(ValueError):
            validate_attachment_item(bad_b64, mime, "bad")

    # Exceeding count (> 4) and exceeding total byte limit (> 6 MB across PDFs)
    too_many = [TurnAttachmentRequest(data_base64=PDF_B64, mime_type="application/pdf", filename=f"{i}.pdf") for i in range(MAX_ATTACHMENTS_PER_TURN)]
    with pytest.raises(ValueError):
        validate_turn_attachments(PNG_B64, "image/png", too_many)

    large_pdf_b64 = base64.b64encode(b"%PDF-1.4\n" + b"0" * 3_500_000).decode("ascii")
    with pytest.raises(ValueError):
        validate_turn_attachments(
            None,
            None,
            [
                TurnAttachmentRequest(data_base64=large_pdf_b64, mime_type="application/pdf", filename="a.pdf"),
                TurnAttachmentRequest(data_base64=large_pdf_b64, mime_type="application/pdf", filename="b.pdf"),
            ],
        )


async def test_orchestrator_turn_accepts_multiple_attachments_pdf_image_markdown_without_leaks(
    state: AppState, tool_app: tuple, caplog: pytest.LogCaptureFixture
) -> None:
    app, repo = tool_app
    state.settings.enable_reply_tts = False
    state.genai_client = FakeLLMClient([completed("turn-multi-1", "Разобрал чек, PDF и заметку.")])
    caplog.set_level("INFO", logger="proactive_ai_backend")

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        res = await client.post(
            "/api/v1/orchestrator/voice-turn",
            json={
                "voice_transcript": "",
                "trigger_source": "text_input",
                "attachments": [
                    {"data_base64": PNG_B64, "mime_type": "image/png", "filename": "receipt.png"},
                    {"data_base64": PDF_B64, "mime_type": "application/pdf", "filename": "syllabus.pdf"},
                    {"data_base64": MD_BOM_B64, "mime_type": "text/markdown", "filename": "notes.md"},
                ],
            },
            headers={"Authorization": "Bearer test-device-token"},
        )

    assert res.status_code == 200
    assert res.json()["spoken_reply"] == "Разобрал чек, PDF и заметку."
    req = state.genai_client.requests[0]
    assert req["transport"] == "generate_content"
    parts = req["contents"][-1].parts
    assert len(parts) == 4
    assert "<ATTACHED_FILES>1. receipt.png (image/png); 2. syllabus.pdf (application/pdf)</ATTACHED_FILES>" in parts[0].text
    assert parts[1].inline_data.mime_type == "image/png" and parts[1].inline_data.data == PNG_BYTES
    assert parts[2].inline_data.mime_type == "application/pdf" and parts[2].inline_data.data == PDF_BYTES
    assert '<ATTACHED_FILE name="notes.md" mime="text/markdown">' in parts[3].text
    assert "# Конспект\n- Пункт 1" in parts[3].text

    assert PNG_B64 not in caplog.text and PDF_B64 not in caplog.text and "# Конспект" not in caplog.text
    entries = [
        json.loads(r.message.removeprefix("orchestrator_turn_completed "))
        for r in caplog.records
        if r.message.startswith("orchestrator_turn_completed ")
    ]
    assert len(entries) == 1
    assert entries[0]["attachment_count"] == 3
    assert entries[0]["attachment_bytes"] == len(PNG_BYTES) + len(PDF_BYTES) + len("# Конспект\n- Пункт 1".encode("utf-8"))
    assert entries[0]["attachment_mimes"] == ["image/png", "application/pdf", "text/markdown"]

    history = state.get_orchestrator_session_history(
        UUID("00000000-0000-0000-0000-000000000001"),
        "turn-multi-1",
    )
    assert history is not None and len(history) == 1
    assert PDF_B64 not in json.dumps(history)


async def test_question_route_accepts_pdf_and_text_attachments(
    state: AppState, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    repo = Mock(get_question_timezone=AsyncMock(return_value=ZoneInfo("Asia/Tokyo")))
    monkeypatch.setattr(questions_api, "MemoryRepository", Mock(return_value=repo))
    state.genai_client = FakeLLMClient([completed("q-doc-1", "В PDF указана лабораторная №3.")])
    app = create_app()
    app.state.runtime = state
    caplog.set_level("INFO", logger="proactive_ai_backend")

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        res = await client.post(
            "/api/v1/assistant/question",
            json={
                "question": " ",
                "attachments": [
                    {"data_base64": PDF_B64, "mime_type": "application/pdf", "filename": "lab.pdf"},
                    {"data_base64": TEXT_B64, "mime_type": "text/plain", "filename": "list.txt"},
                ],
            },
            headers={"Authorization": "Bearer test-device-token"},
        )

    assert res.status_code == 200
    assert res.json()["answer"] == "В PDF указана лабораторная №3."
    parts = state.genai_client.requests[0]["contents"][-1].parts
    assert len(parts) == 3
    assert "lab.pdf (application/pdf)" in parts[0].text
    assert parts[1].inline_data.mime_type == "application/pdf"
    assert '<ATTACHED_FILE name="list.txt" mime="text/plain">' in parts[2].text
    assert "Чек из магазина" not in caplog.text and PDF_B64 not in caplog.text


async def test_manage_finance_marks_pdf_attachment_as_receipt_photo() -> None:
    from datetime import datetime, timezone
    from types import SimpleNamespace
    from uuid import UUID

    now = datetime(2026, 12, 2, 14, 0, tzinfo=timezone.utc)
    user_id = UUID("00000000-0000-0000-0000-000000000001")
    tx_row = {
        "id": "00000000-0000-0000-0000-000000000099",
        "user_id": str(user_id),
        "kind": "debit",
        "category": "food",
        "title": "Чек PDF",
        "amount": 1200.0,
        "currency": "JPY",
        "base_amount": 1200.0,
        "base_currency": "JPY",
        "fx_rate": 1.0,
        "fx_source": "identity",
        "note": "",
        "source": "receipt_photo",
        "occurred_at": now,
        "created_at": now,
        "updated_at": now,
    }
    repo = Mock(
        get_finance_settings=AsyncMock(
            return_value={
                "user_id": str(user_id),
                "base_currency": "JPY",
                "monthly_spending_limit": 60000.0,
                "nightly_advice_enabled": False,
            }
        ),
        get_fx_rates=AsyncMock(return_value=None),
        upsert_fx_rates=AsyncMock(),
        create_finance_transaction=AsyncMock(return_value=tx_row),
        list_finance_transactions=AsyncMock(return_value=[tx_row]),
    )
    ctx = ToolContext(
        user_id,
        UserPersonaState(identity_summary={}, priority_matrix={}, energy_and_procrastination_patterns={}),
        repo,
        Mock(db_pool=None, settings=SimpleNamespace(max_tool_rounds=8)),
        attached_files=(ValidatedAttachment(data_base64=PDF_B64, mime_type="application/pdf", byte_count=len(PDF_BYTES), filename="receipt.pdf"),),
    )
    logged = await dispatch(
        "manage_finance",
        {"action": "log", "title": "Чек PDF", "amount": 1200, "category": "food"},
        ctx,
    )
    assert not logged.is_error
    assert logged.payload["source"] == "receipt_photo"
