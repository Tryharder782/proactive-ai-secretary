"""B-22 private filesystem boundaries, cancellation and cleanup lifecycle; no model calls."""

import asyncio
import os
import threading
import time
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock
from uuid import uuid4

import pytest
from pydantic import ValidationError

from app import main
from app.config import Settings
from app.runtime import AppState
from app.services.artifacts import LocalArtifactStore, disk_call
from app.workers import artifact_cleanup as cleanup


async def test_scan_is_private_aged_and_rechecks_replaced_file(tmp_path: Path) -> None:
    store = LocalArtifactStore(tmp_path / "private")
    assert [candidate async for candidate in store.candidates(time.time())] == []
    key = await store.put(uuid4(), uuid4(), uuid4(), "old draft")
    path = store.root / key
    os.utime(path, (1, 1))
    temporary = path.parent / "tmpabcdefgh"
    temporary.write_text("old temporary", encoding="utf-8")
    os.utime(temporary, (1, 1))
    fresh_key = await store.put(uuid4(), uuid4(), uuid4(), "fresh draft")
    foreign = path.parent / "notes.txt"
    foreign.write_text("do not collect", encoding="utf-8")
    os.utime(foreign, (1, 1))
    candidates = [candidate async for candidate in store.candidates(time.time() - 60)]
    assert {candidate.key for candidate in candidates} == {key, temporary.relative_to(store.root).as_posix()}
    original = next(candidate for candidate in candidates if candidate.key == key)
    path.write_text("rewritten after scan", encoding="utf-8")
    assert not await store.remove_candidate(original, time.time())
    temp = next(candidate for candidate in candidates if candidate.temporary)
    assert await store.remove_candidate(temp, time.time())
    assert not await store.remove_candidate(temp, time.time())
    assert await store.read(key) == "rewritten after scan"
    assert await store.read(fresh_key) == "fresh draft"
    assert foreign.exists()


async def test_scan_and_unlink_refuse_symlinks(tmp_path: Path) -> None:
    store = LocalArtifactStore(tmp_path / "private")
    key = await store.put(uuid4(), uuid4(), uuid4(), "private")
    path = store.root / key
    os.utime(path, (1, 1))
    candidate = [candidate async for candidate in store.candidates(time.time())][0]
    outside = tmp_path / "outside.md"
    outside.write_text("outside", encoding="utf-8")
    os.utime(outside, (1, 1))
    path.unlink()
    try:
        path.symlink_to(outside)
    except OSError:
        pytest.skip("Windows account cannot create symlinks")
    assert not await store.remove_candidate(candidate, time.time())
    assert [item async for item in store.candidates(time.time())] == []
    # A directory link back inside the root must not alias an otherwise referenced file.
    linked_owner = store.root / str(uuid4())
    linked_owner.symlink_to(path.parent.parent, target_is_directory=True)
    assert [item async for item in store.candidates(time.time())] == []
    assert outside.read_text(encoding="utf-8") == "outside"


async def test_cancelled_disk_operation_is_drained_even_after_second_cancellation() -> None:
    entered, release, finished = threading.Event(), threading.Event(), threading.Event()

    def operation() -> None:
        entered.set()
        assert release.wait(3)
        finished.set()

    task = asyncio.create_task(disk_call(operation))
    try:
        assert await asyncio.to_thread(entered.wait, 1)
        task.cancel()
        await asyncio.sleep(0)
        task.cancel()
        await asyncio.sleep(0)
        assert not task.done() and not finished.is_set()
    finally:
        release.set()
        with pytest.raises(asyncio.CancelledError):
            await task
    assert finished.is_set()


async def test_cleanup_loop_retries_scan_failure_and_sanitizes_logs(
    monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    reached_second = asyncio.Event()

    async def collect(state: AppState) -> int:
        if collector.await_count == 1:
            raise OSError("private path and credentials")
        reached_second.set()
        await asyncio.Event().wait()
        return 0

    collector = AsyncMock(side_effect=collect)
    monkeypatch.setattr(cleanup, "collect_artifacts", collector)
    state = SimpleNamespace(settings=SimpleNamespace(artifact_cleanup_poll_seconds=0))
    task = asyncio.create_task(cleanup.run_artifact_cleanup(state))
    try:
        await asyncio.wait_for(reached_second.wait(), 1)
    finally:
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    assert "OSError" in caplog.text and "private path" not in caplog.text


@pytest.mark.parametrize("enabled", [False, True])
@pytest.mark.parametrize("body_failure", [False, True])
async def test_lifespan_owns_cleanup_before_pool_shutdown(
    monkeypatch: pytest.MonkeyPatch, enabled: bool, body_failure: bool
) -> None:
    settings = Settings(
        _env_file=None,
        gemini_api_key="test",
        archivist_enabled=False,
        homework_recovery_enabled=False,
        artifact_cleanup_enabled=enabled,
    )
    entered, stopped = asyncio.Event(), asyncio.Event()

    async def run(state: AppState) -> None:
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
    worker = AsyncMock(side_effect=run)
    monkeypatch.setattr(main, "run_artifact_cleanup", worker)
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


@pytest.mark.parametrize("name,value", [("artifact_cleanup_grace_seconds", 0), ("artifact_cleanup_poll_seconds", 0)])
def test_cleanup_intervals_are_positive(name: str, value: int) -> None:
    with pytest.raises(ValidationError, match=name):
        Settings(_env_file=None, gemini_api_key="test", **{name: value})
