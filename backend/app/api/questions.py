"""Authenticated single-question endpoint, separate from alarm negotiation and study."""

import asyncio
from typing import Any
from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, ConfigDict, Field, field_validator

from app.api.auth import get_user_id
from app.db.repository import MemoryRepository
from app.runtime import AppState, get_db, get_runtime
from app.services.questions import answer_question

router = APIRouter()


class QuestionRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    question: str = Field(min_length=1, max_length=2000)

    @field_validator("question")
    @classmethod
    def nonblank(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("Question must not be blank")
        return value.strip()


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
    try:
        async with asyncio.timeout(35):
            result = await answer_question(req.question, state, user_timezone)
    except TimeoutError:
        raise HTTPException(504, "Ответ не успел прийти. Попробуйте ещё раз.") from None
    except Exception:
        raise HTTPException(502, "Сервис ответов временно недоступен.") from None
    return QuestionResponse.model_validate(result)
