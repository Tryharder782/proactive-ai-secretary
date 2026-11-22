"""B-19: bounded, concurrent-safe expiry cleanup with failure isolation."""

import asyncio
from unittest.mock import AsyncMock, Mock

import asyncpg
import pytest

from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.workers import scheduler
from tests.test_interactions import state as state


async def seed(conn: asyncpg.Connection, expired: int, live: int) -> None:
    owner = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    await conn.execute(
        """
        INSERT INTO orchestrator_sessions(interaction_id,user_id,expires_at)
        SELECT 'expired-'||i::text,$1,NOW()-INTERVAL '1 hour' FROM generate_series(1,$2::int) i
    """,
        owner,
        expired,
    )
    await conn.execute(
        """
        INSERT INTO orchestrator_sessions(interaction_id,user_id,expires_at)
        SELECT 'live-'||i::text,$1,NOW()+INTERVAL '1 hour' FROM generate_series(1,$2::int) i
    """,
        owner,
        live,
    )


@pytest.mark.integration
async def test_cleanup_is_bounded_idempotent_and_preserves_live_records(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    await seed(conn, expired=5, live=3)
    assert await repo.purge_expired_interactions(2) == 2
    assert await repo.purge_expired_interactions(2) == 2
    assert await repo.purge_expired_interactions(2) == 1
    assert await repo.purge_expired_interactions(2) == 0
    assert {r["interaction_id"] for r in await conn.fetch("SELECT interaction_id FROM orchestrator_sessions")} == {
        "live-1",
        "live-2",
        "live-3",
    }


@pytest.mark.integration
async def test_parallel_cleanup_batches_do_not_delete_live_or_double_count(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    await seed(conn, expired=10, live=2)
    counts = await asyncio.gather(repo.purge_expired_interactions(4), repo.purge_expired_interactions(4))
    assert sum(counts) == 8 and all(n <= 4 for n in counts)
    assert await repo.purge_expired_interactions(4) == 2
    assert await conn.fetchval("SELECT count(*) FROM orchestrator_sessions") == 2


@pytest.mark.integration
async def test_cleanup_skips_locked_records_without_waiting(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    await seed(conn, expired=2, live=1)
    async with conn.transaction():
        await conn.fetchval(
            "SELECT interaction_id FROM orchestrator_sessions WHERE interaction_id='expired-1' FOR UPDATE"
        )
        assert await asyncio.wait_for(repo.purge_expired_interactions(), 2) == 1
        assert await conn.fetchval("SELECT count(*) FROM orchestrator_sessions") == 2
    assert await repo.purge_expired_interactions() == 1
    assert await conn.fetchval("SELECT interaction_id FROM orchestrator_sessions") == "live-1"


@pytest.mark.parametrize("timeout", [False, True])
async def test_cleanup_failure_does_not_block_nightly_work(
    state: AppState,
    monkeypatch: pytest.MonkeyPatch,
    caplog: pytest.LogCaptureFixture,
    timeout: bool,
) -> None:
    reached_sleep = asyncio.Event()

    async def blocked() -> int:
        await asyncio.Event().wait()
        return 0

    purge = AsyncMock(side_effect=blocked if timeout else OSError("private connection detail"))
    monkeypatch.setattr(scheduler, "MemoryRepository", Mock(return_value=Mock(purge_expired_interactions=purge)))
    monkeypatch.setattr(scheduler, "CLEANUP_TIMEOUT_SECONDS", 0.01)
    cycle = AsyncMock()
    monkeypatch.setattr(scheduler, "run_archivist_cycle", cycle)

    async def pause(seconds: int) -> None:
        reached_sleep.set()
        await asyncio.Event().wait()

    monkeypatch.setattr(scheduler.asyncio, "sleep", pause)
    task = asyncio.create_task(scheduler.run_archivist_scheduler(state))
    try:
        await asyncio.wait_for(reached_sleep.wait(), 1)
    finally:
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    cycle.assert_awaited_once_with(state)
    assert "Session cleanup failed" in caplog.text and "private connection detail" not in caplog.text


async def test_cleanup_cancellation_propagates(state: AppState, monkeypatch: pytest.MonkeyPatch) -> None:
    purge = AsyncMock(side_effect=asyncio.CancelledError())
    monkeypatch.setattr(scheduler, "MemoryRepository", Mock(return_value=Mock(purge_expired_interactions=purge)))
    with pytest.raises(asyncio.CancelledError):
        await scheduler.cleanup_expired_sessions(state)


@pytest.mark.parametrize("timeout", [False, True])
async def test_expire_missed_tasks_cycle_isolates_errors(
    state: AppState,
    monkeypatch: pytest.MonkeyPatch,
    caplog: pytest.LogCaptureFixture,
    timeout: bool,
) -> None:
    async def blocked() -> int:
        await asyncio.Event().wait()
        return 0

    expire = AsyncMock(side_effect=blocked if timeout else OSError("private task detail"))
    monkeypatch.setattr(scheduler, "MemoryRepository", Mock(return_value=Mock(expire_missed_tasks_all_users=expire)))
    monkeypatch.setattr(scheduler, "CLEANUP_TIMEOUT_SECONDS", 0.01)

    await scheduler.expire_missed_tasks_cycle(state)
    assert "Missed task expiry failed" in caplog.text and "private task detail" not in caplog.text


async def test_expire_missed_tasks_cycle_calls_repo_and_propagates_cancellation(
    state: AppState,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    expire_ok = AsyncMock(return_value=2)
    monkeypatch.setattr(scheduler, "MemoryRepository", Mock(return_value=Mock(expire_missed_tasks_all_users=expire_ok)))
    await scheduler.expire_missed_tasks_cycle(state)
    expire_ok.assert_awaited_once_with()

    expire_cancel = AsyncMock(side_effect=asyncio.CancelledError())
    monkeypatch.setattr(
        scheduler, "MemoryRepository", Mock(return_value=Mock(expire_missed_tasks_all_users=expire_cancel))
    )
    with pytest.raises(asyncio.CancelledError):
        await scheduler.expire_missed_tasks_cycle(state)
