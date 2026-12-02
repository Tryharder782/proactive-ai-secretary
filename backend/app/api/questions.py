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
from app.schemas.attachments import ImageMimeType, MAX_IMAGE_BASE64_CHARS, validate_image_attachment
from app.services.questions import answer_question

router = APIRouter()
logger = logging.getLogger("proactive_ai_backend")


class QuestionRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    question: str = Field(default="", max_length=2000)
    image_base64: str | None = Field(default=None, max_length=MAX_IMAGE_BASE64_CHARS)
    image_mime_type: ImageMimeType | None = None
    _image_bytes: int = PrivateAttr(default=0)

    @model_validator(mode="after")
    def validate_question_and_image(self) -> "QuestionRequest":
        validated_image = validate_image_attachment(self.image_base64, self.image_mime_type)
        if validated_image is not None:
            self.image_base64, self.image_mime_type, self._image_bytes = validated_image  # type: ignore[assignment]
        cleaned = self.question.strip()
        if not cleaned and validated_image is None:
            raise ValueError("Question must not be blank when no image is attached")
        self.question = cleaned or "Что на этом изображении? Ответь кратко и по делу."
        return self

    def validated_image(self) -> tuple[str, str] | None:
        if self.image_base64 and self.image_mime_type:
            return (self.image_base64, self.image_mime_type)
        return None

    def image_byte_count(self) -> int:
        return self._image_bytes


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
    started = monotonic()
    try:
        async with asyncio.timeout(35):
            result = await answer_question(
                req.question,
                state,
                user_timezone,
                image=image,
                user_id=user_id,
                endpoint="/api/v1/assistant/question",
                request_id=str(uuid4()),
            )
    except TimeoutError:
        logger.warning(
            "assistant_question_failed %s",
            json.dumps({"reason": "timeout", "has_image": image is not None, "latency_ms": round((monotonic() - started) * 1000)}),
        )
        raise HTTPException(504, "Ответ не успел прийти. Попробуйте ещё раз.") from None
    except Exception as exc:
        logger.warning(
            "assistant_question_failed %s",
            json.dumps(
                {
                    "reason": type(exc).__name__,
                    "has_image": image is not None,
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
