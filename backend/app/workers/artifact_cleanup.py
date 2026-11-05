"""Collect aged private files under a transactionally rechecked homework reference guard."""

import asyncio
import logging
import time
from contextlib import aclosing
from uuid import UUID

from app.db.repository import MemoryRepository
from app.runtime import AppState

logger = logging.getLogger("proactive_ai_backend")


async def collect_artifacts(state: AppState) -> int:
    cutoff = time.time() - state.settings.artifact_cleanup_grace_seconds
    repository = MemoryRepository(state.db_pool)
    removed = 0
    async with aclosing(state.artifact_store.candidates(cutoff)) as candidates:
        async for candidate in candidates:
            try:
                async with repository.unreferenced_homework_file(
                    UUID(candidate.key.split("/")[1]), candidate.key, temporary=candidate.temporary
                ) as unused:
                    if unused:
                        removed += int(await state.artifact_store.remove_candidate(candidate, cutoff))
            except Exception as exc:
                # Locked rows, open Windows files and transient errors are retried next pass.
                logger.warning("Artifact cleanup candidate failed error=%s", type(exc).__name__)
    return removed


async def run_artifact_cleanup(state: AppState) -> None:
    while True:
        try:
            removed = await collect_artifacts(state)
            if removed:
                logger.info("Artifact cleanup removed=%d", removed)
        except Exception as exc:
            logger.warning("Artifact cleanup scan failed error=%s", type(exc).__name__)
        await asyncio.sleep(state.settings.artifact_cleanup_poll_seconds)
