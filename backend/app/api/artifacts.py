"""Authenticated download of complete homework drafts."""

from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException, Response

from app.api.auth import get_user_id
from app.db.repository import MemoryRepository
from app.runtime import AppState, get_db, get_runtime

router = APIRouter()


class MarkdownResponse(Response):
    media_type = "text/markdown"


@router.get("/api/v1/tasks/{task_id}/artifact", response_class=MarkdownResponse)
async def get_task_artifact(
    task_id: UUID,
    user_id: UUID = Depends(get_user_id),
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
) -> Response:
    record = await MemoryRepository(pool).get_homework_artifact(user_id, task_id)
    if record is None:
        raise HTTPException(404, "Задача не найдена.")
    if record["status"] != "ready":
        raise HTTPException(
            409,
            {
                "status": record["status"] or "not_requested",
                "attempts": record["attempts"] or 0,
                "error_code": record["error_code"],
                "message": "Черновик ещё не готов или его подготовка завершилась ошибкой.",
            },
        )
    try:
        markdown = await state.artifact_store.read(record["artifact_key"])
    except (OSError, ValueError, UnicodeError):
        raise HTTPException(503, "Файл черновика временно недоступен.") from None
    return MarkdownResponse(
        markdown,
        headers={
            "Content-Disposition": f'attachment; filename="homework_{task_id}.md"',
            "Cache-Control": "private, no-store",
            "X-Content-Type-Options": "nosniff",
        },
    )
