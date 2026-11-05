"""B-21 recovery-loop capacity, retry isolation and application lifecycle without APIs."""

import asyncio
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock
from uuid import UUID, uuid4

import pytest

from app import main
from app.config import Settings
from app.runtime import AppState
from app.workers import homework_recovery as recovery
from tests.test_interactions import TASK_ID, USER_ID
from tests.test_interactions import state as state


async def test_recovery_bounds_active_workers_and_skips_local_duplicates(
    state: AppState, monkeypatch: pytest.MonkeyPatch
) -> None:
    rows = [{"user_id": USER_ID, "task_id": uuid4(), "generation_id": uuid4()} for _ in range(3)]
    repo = Mock(recoverable_homework=AsyncMock(return_value=rows))
    monkeypatch.setattr(recovery, "MemoryRepository", Mock(return_value=repo))
    pause, resume = asyncio.Queue(), asyncio.Queue()
    releases = {row["task_id"]: asyncio.Event() for row in rows}
    two_started, third_started, first_finished = asyncio.Event(), asyncio.Event(), asyncio.Event()
    active, maximum, calls = 0, 0, []

    async def worker(user: UUID, task: UUID, generation: UUID, **kwargs: object) -> None:
        nonlocal active, maximum
        assert kwargs["requeue_on_cancel"] is True
        active += 1
        maximum = max(active, maximum)
        calls.append(task)
        if len(calls) == 2:
            two_started.set()
        if len(calls) == 3:
            third_started.set()
        try:
            await releases[task].wait()
        finally:
            active -= 1
            if task == rows[0]["task_id"]:
                first_finished.set()

    async def sleep(seconds: float) -> None:
        pause.put_nowait(None)
        await resume.get()

    monkeypatch.setattr(recovery, "run_homework_generation", worker)
    monkeypatch.setattr(recovery.asyncio, "sleep", sleep)
    state.settings.homework_recovery_concurrency = 2
    task = asyncio.create_task(recovery.run_homework_recovery(state))
    try:
        await asyncio.wait_for(pause.get(), 1)
        await asyncio.wait_for(two_started.wait(), 1)
        resume.put_nowait(None)
        await asyncio.wait_for(pause.get(), 1)
        assert len(calls) == 2 and repo.recoverable_homework.await_count == 1
        releases[rows[0]["task_id"]].set()
        await asyncio.wait_for(first_finished.wait(), 1)
        # Database reads normally omit ready work. Keep the still-active row in the next result to test deduplication.
        repo.recoverable_homework.return_value = rows[1:]
        resume.put_nowait(None)
        await asyncio.wait_for(third_started.wait(), 1)
    finally:
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    assert len(calls) == 3 and maximum == 2 and active == 0


@pytest.mark.parametrize("cancelled_child", [False, True])
async def test_poll_failure_or_cancelled_child_does_not_kill_recovery(
    state: AppState, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture, cancelled_child: bool
) -> None:
    row = {"user_id": USER_ID, "task_id": UUID(TASK_ID), "generation_id": USER_ID}
    repo = Mock(
        recoverable_homework=AsyncMock(
            side_effect=[[row], [row]] if cancelled_child else [OSError("private DB URI"), [row]]
        )
    )
    monkeypatch.setattr(recovery, "MemoryRepository", Mock(return_value=repo))
    pause, resume = asyncio.Queue(), asyncio.Queue()
    started = asyncio.Event()
    calls = 0

    async def worker(*args: object, **kwargs: object) -> None:
        nonlocal calls
        calls += 1
        if cancelled_child and calls == 1:
            raise asyncio.CancelledError()
        started.set()
        await asyncio.Event().wait()

    async def sleep(seconds: float) -> None:
        pause.put_nowait(None)
        await resume.get()

    monkeypatch.setattr(recovery, "run_homework_generation", worker)
    monkeypatch.setattr(recovery.asyncio, "sleep", sleep)
    task = asyncio.create_task(recovery.run_homework_recovery(state))
    try:
        await asyncio.wait_for(pause.get(), 1)
        resume.put_nowait(None)
        await asyncio.wait_for(started.wait(), 1)
    finally:
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    assert repo.recoverable_homework.await_count == 2
    assert "private DB URI" not in caplog.text


@pytest.mark.parametrize("enabled", [False, True])
@pytest.mark.parametrize("body_failure", [False, True])
async def test_lifespan_stops_recovery_before_database_shutdown(
    monkeypatch: pytest.MonkeyPatch, enabled: bool, body_failure: bool
) -> None:
    settings = Settings(
        _env_file=None, gemini_api_key="test", archivist_enabled=False, homework_recovery_enabled=enabled,
        artifact_cleanup_enabled=False,
    )
    entered, stopped = asyncio.Event(), asyncio.Event()

    async def recover(state: AppState) -> None:
        entered.set()
        try:
            await asyncio.Event().wait()
        finally:
            stopped.set()

    async def close() -> None:
        assert stopped.is_set() == enabled

    pool = SimpleNamespace(close=AsyncMock(side_effect=close))
    monkeypatch.setattr(main, "Settings", Mock(return_value=settings))
    monkeypatch.setattr(main.asyncpg, "create_pool", AsyncMock(return_value=pool))
    monkeypatch.setattr(main.genai, "Client", Mock(return_value=object()))
    worker = AsyncMock(side_effect=recover)
    monkeypatch.setattr(main, "run_homework_recovery", worker)
    try:
        async with main.lifespan(main.create_app()):
            if enabled:
                await asyncio.wait_for(entered.wait(), 1)
            if body_failure:
                raise RuntimeError("body failed")
    except RuntimeError:
        assert body_failure
    assert worker.await_count == int(enabled)
    pool.close.assert_awaited_once()
