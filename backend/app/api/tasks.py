"""P-04: Owner-scoped Today tasks endpoint for the Android phone UI (0 prompt token cost)."""

from uuid import UUID

import asyncpg
from fastapi import APIRouter, Body, Depends, HTTPException

from app.api.auth import get_user_id
from app.api.contracts import (
    CancelTaskRequest,
    CompleteTaskRequest,
    TaskLifecycleResponse,
    TodayTasksResponse,
    UpdateTaskRequest,
)
from app.db.repository import MemoryRepository
from app.runtime import get_db
from app.schemas.tools import CancelTaskArgs, CompleteTaskArgs, UpdateTaskArgs

router = APIRouter()


def _raise_task_error(result: dict) -> None:
    error = result.get("error")
    if error == "task_not_found":
        raise HTTPException(404, result.get("message", "Задача не найдена."))
    raise HTTPException(409, result.get("message", error or "Не удалось обновить задачу."))


@router.get("/api/v1/tasks/today", response_model=TodayTasksResponse)
async def handle_get_today_tasks(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TodayTasksResponse:
    """Returns active tasks in the 36-hour window with local times, snooze history, and escalation levels."""
    repo = MemoryRepository(pool)
    payload = await repo.list_today_tasks(user_id)
    return TodayTasksResponse.model_validate(payload)


@router.post("/api/v1/tasks/{task_id}/complete", response_model=TaskLifecycleResponse)
async def handle_complete_task(
    task_id: UUID,
    request: CompleteTaskRequest | None = Body(default=None),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TaskLifecycleResponse:
    """Marks a non-timer task completed and optionally stores actual_duration_min for estimation."""
    repo = MemoryRepository(pool)
    body = request or CompleteTaskRequest()
    result = await repo.complete_task_record(
        user_id,
        CompleteTaskArgs(
            task_id=str(task_id),
            actual_duration_min=body.actual_duration_min,
            completion_note=body.completion_note,
        ),
    )
    if "error" in result:
        _raise_task_error(result)
    return TaskLifecycleResponse.model_validate(result)


@router.patch("/api/v1/tasks/{task_id}", response_model=TaskLifecycleResponse)
async def handle_update_task(
    task_id: UUID,
    request: UpdateTaskRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TaskLifecycleResponse:
    """Updates mutable task attributes without incrementing excuse or snooze counters."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    try:
        args = UpdateTaskArgs(task_id=str(task_id), **request.model_dump())
        result = await repo.update_task_record(user_id, args, persona.timezone_info)
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None
    if "error" in result:
        _raise_task_error(result)
    return TaskLifecycleResponse.model_validate(result)


@router.post("/api/v1/tasks/{task_id}/cancel", response_model=TaskLifecycleResponse)
async def handle_cancel_task(
    task_id: UUID,
    request: CancelTaskRequest | None = Body(default=None),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TaskLifecycleResponse:
    """Cancels an owned non-timer task cleanly and logs cancellation reason."""
    repo = MemoryRepository(pool)
    body = request or CancelTaskRequest()
    result = await repo.cancel_task_record(
        user_id,
        CancelTaskArgs(task_id=str(task_id), reason=body.reason),
    )
    if "error" in result:
        _raise_task_error(result)
    return TaskLifecycleResponse.model_validate(result)
