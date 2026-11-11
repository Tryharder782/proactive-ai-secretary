"""Idempotent, authenticated timer completion for device stops and native AppFunctions."""

from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException

from app.api.auth import get_user_id
from app.api.contracts import TimerCancellation, TimerStopRequest
from app.db.repository import MemoryRepository
from app.runtime import get_db

router = APIRouter()


@router.post("/api/v1/timers/{task_id}/stop", response_model=TimerCancellation)
async def stop_timer(
    task_id: UUID,
    req: TimerStopRequest,
    user_id: UUID = Depends(get_user_id),
    pool: asyncpg.Pool = Depends(get_db),
) -> TimerCancellation:
    result = await MemoryRepository(pool).finish_timer(user_id, str(task_id), req.reason)
    if "error" in result:
        raise HTTPException(404 if result["error"] == "timer_not_found" else 409, result["error"])
    return TimerCancellation(task_id=result["task_id"], end_reason=result["end_reason"])
