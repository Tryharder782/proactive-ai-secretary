"""Application-owned recovery of persisted queued or expired homework generations."""

import asyncio
import logging
from uuid import UUID

from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.workers.homework import run_homework_generation

logger = logging.getLogger("proactive_ai_backend")


async def run_homework_recovery(state: AppState) -> None:
    active: dict[tuple[UUID, UUID], asyncio.Task[None]] = {}
    try:
        while True:
            for key, task in list(active.items()):
                if task.done():
                    try:
                        if not task.cancelled():
                            task.result()
                    except Exception as exc:
                        logger.warning("Homework recovery worker failed error=%s", type(exc).__name__)
                    del active[key]
            capacity = state.settings.homework_recovery_concurrency - len(active)
            if capacity > 0:
                try:
                    async with asyncio.timeout(5):
                        candidates = await MemoryRepository(state.db_pool).recoverable_homework(
                            state.settings.homework_recovery_concurrency
                        )
                    for row in candidates:
                        key = row["task_id"], row["generation_id"]
                        if key not in active and capacity > 0:
                            active[key] = asyncio.create_task(
                                run_homework_generation(row["user_id"], *key, state=state, requeue_on_cancel=True)
                            )
                            capacity -= 1
                except Exception as exc:
                    logger.warning("Homework recovery poll failed error=%s", type(exc).__name__)
            await asyncio.sleep(state.settings.homework_recovery_poll_seconds)
    finally:
        for task in active.values():
            if not task.done():
                task.cancel()
        if active:
            await asyncio.gather(*active.values(), return_exceptions=True)
