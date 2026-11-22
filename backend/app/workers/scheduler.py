"""Application-owned nightly polling with PostgreSQL-backed per-user deduplication."""

import asyncio
import logging
from datetime import datetime, timezone

from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.schemas.persona import resolve_timezone
from app.workers.archivist import run_nightly_archivist_consolidation

logger = logging.getLogger("proactive_ai_backend")
POLL_SECONDS = 60
CLEANUP_TIMEOUT_SECONDS = 5


async def cleanup_expired_sessions(state: AppState) -> None:
    try:
        async with asyncio.timeout(CLEANUP_TIMEOUT_SECONDS):
            count = await MemoryRepository(state.db_pool).purge_expired_interactions()
        if count:
            logger.info("Expired orchestrator sessions removed count=%s", count)
    except Exception as exc:
        logger.error("Session cleanup failed error=%s", type(exc).__name__)


async def run_archivist_cycle(state: AppState, *, now: datetime | None = None) -> None:
    now = now or datetime.now(timezone.utc)
    default_tz = state.settings.archivist_timezone
    default_zone = resolve_timezone(default_tz)
    default_local = now.astimezone(default_zone)
    default_run_date = default_local.date()
    async with asyncio.timeout(state.settings.archivist_timeout_seconds):
        async with state.db_pool.acquire() as conn:
            users = await conn.fetch(
                """
                SELECT
                    p.user_id,
                    COALESCE(NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''), $3) AS timezone,
                    due.run_date
                FROM user_persona_state p
                CROSS JOIN LATERAL (
                    SELECT user_archivist_due_date($2, p.persona_payload#>>'{identity_summary,timezone}', $3) AS run_date
                ) AS due
                WHERE due.run_date IS NOT NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM archivist_runs r
                      WHERE r.user_id = p.user_id AND r.run_date = COALESCE(due.run_date, $1)
                  )
                ORDER BY p.user_id
                """,
                default_run_date,
                now,
                default_tz,
            )
    for user in users or ():
        user_id = user["user_id"]
        user_tz = user.get("timezone") if hasattr(user, "get") else None
        user_zone = resolve_timezone(user_tz, default_tz)
        user_local = now.astimezone(user_zone)
        if user_local.hour < 3:
            continue
        run_date = (user.get("run_date") if hasattr(user, "get") else None) or user_local.date()
        try:
            async with asyncio.timeout(state.settings.archivist_timeout_seconds):
                result = await run_nightly_archivist_consolidation(user_id, state=state, run_date=run_date)
            logger.info("Nightly archivist user=%s day=%s status=%s", user_id, run_date, result["status"])
        except Exception as exc:
            # Provider/database messages can contain credentials or personal data; log only the type.
            logger.error("Nightly archivist failed user=%s day=%s error=%s", user_id, run_date, type(exc).__name__)


async def expire_missed_tasks_cycle(state: AppState) -> None:
    try:
        async with asyncio.timeout(CLEANUP_TIMEOUT_SECONDS):
            count = await MemoryRepository(state.db_pool).expire_missed_tasks_all_users()
        if count:
            logger.info("Expired missed tasks count=%s", count)
    except Exception as exc:
        logger.error("Missed task expiry failed error=%s", type(exc).__name__)


async def run_archivist_scheduler(state: AppState) -> None:
    while True:
        await cleanup_expired_sessions(state)
        await expire_missed_tasks_cycle(state)
        try:
            await run_archivist_cycle(state)
        except Exception as exc:
            logger.error("Nightly archivist cycle failed error=%s", type(exc).__name__)
        await asyncio.sleep(POLL_SECONDS)
