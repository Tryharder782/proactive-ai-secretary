"""P-04: Owner-scoped Today tasks endpoint for the Android phone UI (0 prompt token cost)."""

from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends

from app.api.auth import get_user_id
from app.api.contracts import TodayTasksResponse
from app.db.repository import MemoryRepository
from app.runtime import get_db

router = APIRouter()


@router.get("/api/v1/tasks/today", response_model=TodayTasksResponse)
async def handle_get_today_tasks(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TodayTasksResponse:
    """Returns active tasks in the 36-hour window with local times, snooze history, and escalation levels."""
    repo = MemoryRepository(pool)
    payload = await repo.list_today_tasks(user_id)
    return TodayTasksResponse.model_validate(payload)
