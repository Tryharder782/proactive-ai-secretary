"""Authenticated single-question endpoint, separate from alarm negotiation and study."""

import asyncio
import json
import logging
from time import monotonic
from typing import Any
from uuid import UUID, uuid4

import asyncpg
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, ConfigDict, Field, PrivateAttr, model_validator

from app.api.auth import get_user_id
from app.db.repository import MemoryRepository
from app.runtime import AppState, get_db, get_runtime
from app.schemas.attachments import (
    ImageMimeType,
    MAX_ATTACHMENTS_PER_TURN,
    MAX_IMAGE_BASE64_CHARS,
    TurnAttachmentRequest,
    ValidatedAttachment,
    validate_turn_attachments,
)
from app.services.questions import answer_question

router = APIRouter()
logger = logging.getLogger("proactive_ai_backend")


class QuestionRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    question: str = Field(default="", max_length=2000)
    image_base64: str | None = Field(default=None, max_length=MAX_IMAGE_BASE64_CHARS)
    image_mime_type: ImageMimeType | None = None
    attachments: list[TurnAttachmentRequest] | None = Field(default=None, max_length=MAX_ATTACHMENTS_PER_TURN)
    _image_bytes: int = PrivateAttr(default=0)
    _validated_attachments: tuple[ValidatedAttachment, ...] = PrivateAttr(default=())

    @model_validator(mode="after")
    def validate_question_and_image(self) -> "QuestionRequest":
        merged = validate_turn_attachments(self.image_base64, self.image_mime_type, self.attachments)
        if self.image_base64 is not None and self.image_mime_type is not None and merged:
            first = merged[0]
            self.image_base64 = first.data_base64
            self.image_mime_type = first.mime_type  # type: ignore[assignment]
            self._image_bytes = first.byte_count
        self._validated_attachments = merged
        cleaned = self.question.strip()
        if not cleaned and not merged:
            raise ValueError("Question must not be blank when no attachment is provided")
        if cleaned:
            self.question = cleaned
        elif len(merged) == 1 and merged[0].is_image:
            self.question = "Что на этом изображении? Ответь кратко и по делу."
        else:
            self.question = "Изучи прикреплённые файлы и ответь кратко и по делу."
        return self

    def validated_attachments(self) -> tuple[ValidatedAttachment, ...]:
        return self._validated_attachments

    def validated_image(self) -> tuple[str, str] | None:
        if self.image_base64 and self.image_mime_type:
            return (self.image_base64, self.image_mime_type)
        first_image = next((item for item in self._validated_attachments if item.is_image), None)
        if first_image is not None:
            return (first_image.data_base64, first_image.mime_type)
        return None

    def image_byte_count(self) -> int:
        if self._image_bytes:
            return self._image_bytes
        return sum(item.byte_count for item in self._validated_attachments if item.is_image)

    def attachment_byte_count(self) -> int:
        return sum(item.byte_count for item in self._validated_attachments)


class QuestionResponse(BaseModel):
    route: str
    answer: str
    model: str
    kind: str | None = None
    weather: list[dict[str, Any]]
    usage: dict[str, int | None]


@router.post("/api/v1/assistant/question", response_model=QuestionResponse)
async def handle_question(
    req: QuestionRequest,
    user_id: UUID = Depends(get_user_id),
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
) -> QuestionResponse:
    user_timezone = await MemoryRepository(pool).get_question_timezone(user_id)
    image = req.validated_image()
    attachments = req.validated_attachments()
    started = monotonic()
    try:
        async with asyncio.timeout(35):
            result = await answer_question(
                req.question,
                state,
                user_timezone,
                image=image,
                attachments=attachments or None,
                user_id=user_id,
                endpoint="/api/v1/assistant/question",
                request_id=str(uuid4()),
            )
    except TimeoutError:
        logger.warning(
            "assistant_question_failed %s",
            json.dumps(
                {
                    "reason": "timeout",
                    "has_image": image is not None,
                    "attachment_count": len(attachments),
                    "latency_ms": round((monotonic() - started) * 1000),
                }
            ),
        )
        raise HTTPException(504, "Ответ не успел прийти. Попробуйте ещё раз.") from None
    except Exception as exc:
        logger.warning(
            "assistant_question_failed %s",
            json.dumps(
                {
                    "reason": type(exc).__name__,
                    "has_image": image is not None,
                    "attachment_count": len(attachments),
                    "latency_ms": round((monotonic() - started) * 1000),
                }
            ),
        )
        raise HTTPException(502, "Сервис ответов временно недоступен.") from None
    weather_items = [item for item in result.get("weather", []) if isinstance(item, dict)]
    logger.info(
        "assistant_question_completed %s",
        json.dumps(
            {
                "route": result.get("route"),
                "kind": result.get("kind"),
                "has_image": image is not None,
                "image_bytes": req.image_byte_count(),
                "attachment_count": len(attachments),
                "attachment_bytes": req.attachment_byte_count(),
                "attachment_mimes": [att.mime_type for att in attachments],
                "weather_calls": len(weather_items),
                "weather_statuses": [item.get("status") for item in weather_items if item.get("status") is not None],
                "weather_sources": [item.get("source") for item in weather_items if item.get("source")],
                "weather_error_stage": next((item.get("error_stage") for item in weather_items if item.get("error_stage")), None),
                "weather_error_type": next((item.get("error_type") for item in weather_items if item.get("error_type")), None),
                "latency_ms": round((monotonic() - started) * 1000),
            }
        ),
    )
    return QuestionResponse.model_validate(result)
