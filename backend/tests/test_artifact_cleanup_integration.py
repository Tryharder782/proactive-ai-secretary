"""B-22 actual PostgreSQL guards, filesystem writes and publication/deletion races."""

import asyncio
import os
import threading
from collections.abc import AsyncIterator
from contextlib import aclosing
from uuid import UUID, uuid4

import pytest

from app.services.artifacts import ArtifactCandidate
from app.workers.artifact_cleanup import collect_artifacts
from tests.test_homework_integration import Case, download
from tests.test_homework_integration import case as case

pytestmark = pytest.mark.integration


async def old_file(case: Case, file_id: UUID | None = None) -> str:
    key = await case.state.artifact_store.put(case.owner, UUID(case.args.task_id), file_id or uuid4(), "saved draft")
    os.utime(case.state.artifact_store.root / key, (1, 1))
    return key


@pytest.mark.parametrize("status", ["queued", "running", "failed", "ready"])
async def test_all_checkpoints_and_legacy_ready_files_survive(case: Case, status: str) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    key = await old_file(case, generation)
    orphan = await old_file(case)
    fresh = await case.state.artifact_store.put(case.owner, UUID(case.args.task_id), uuid4(), "new draft")
    await case.conn.execute(
        "UPDATE homework_jobs SET status=$2,artifact_key=$3,model_interaction_id='saved' WHERE task_id=$1::uuid",
        case.args.task_id,
        status,
        key,
    )
    assert await collect_artifacts(case.state) == 1
    assert await case.state.artifact_store.read(key) == "saved draft"
    assert await case.state.artifact_store.read(fresh) == "new draft"
    assert not (case.state.artifact_store.root / orphan).exists()
    if status == "ready":
        response = await download(case)
        assert response.status_code == 200 and response.text == "saved draft"
    await case.conn.execute("DELETE FROM tasks_state_machine WHERE id=$1::uuid", case.args.task_id)
    assert await collect_artifacts(case.state) == 1
    assert not (case.state.artifact_store.root / key).exists()
    assert (case.state.artifact_store.root / fresh).exists()


async def test_live_claim_and_temporary_files_preserved_until_lease_expires(case: Case) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    claim = await case.repo.claim_homework(case.owner, UUID(case.args.task_id), generation)
    key = await old_file(case, claim["lease_token"])
    orphan = await old_file(case)
    temp = (case.state.artifact_store.root / key).parent / "tmpabcdefgh"
    temp.write_text("in flight", encoding="utf-8")
    os.utime(temp, (1, 1))
    assert await collect_artifacts(case.state) == 1
    assert temp.exists() and (case.state.artifact_store.root / key).exists()
    assert not (case.state.artifact_store.root / orphan).exists()
    await case.conn.execute("UPDATE homework_jobs SET lease_expires_at=clock_timestamp()-INTERVAL '1 second'")
    assert await collect_artifacts(case.state) == 2
    assert not temp.exists() and not (case.state.artifact_store.root / key).exists()


async def test_checkpoint_and_publication_after_scan_preserve_file(case: Case, monkeypatch: pytest.MonkeyPatch) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    task_id = UUID(case.args.task_id)
    claim = await case.repo.claim_homework(case.owner, task_id, generation)
    key = await old_file(case, claim["lease_token"])
    scanned, resume = asyncio.Event(), asyncio.Event()
    original = case.state.artifact_store.candidates

    async def candidates(cutoff: float) -> AsyncIterator[ArtifactCandidate]:
        async with aclosing(original(cutoff)) as stream:
            async for candidate in stream:
                scanned.set()
                await resume.wait()
                yield candidate

    monkeypatch.setattr(case.state.artifact_store, "candidates", candidates)
    collector = asyncio.create_task(collect_artifacts(case.state))
    try:
        await asyncio.wait_for(scanned.wait(), 1)
        assert await case.repo.checkpoint_homework(
            case.owner, task_id, generation, key, "saved", lease_token=claim["lease_token"]
        )
        assert await case.repo.complete_homework(
            case.owner, task_id, generation, key, "saved", lease_token=claim["lease_token"]
        )
    finally:
        resume.set()
        removed = await collector
    assert removed == 0 and (await download(case)).status_code == 200


async def test_cancelled_unlink_retains_database_guard_until_thread_finishes(
    case: Case, monkeypatch: pytest.MonkeyPatch
) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    task_id = UUID(case.args.task_id)
    claim = await case.repo.claim_homework(case.owner, task_id, generation)
    key = await old_file(case, claim["lease_token"])
    await case.conn.execute("UPDATE homework_jobs SET lease_expires_at=clock_timestamp()-INTERVAL '1 second'")
    store = case.state.artifact_store
    entered, release = threading.Event(), threading.Event()
    original = store._remove_candidate

    def remove(*args: object) -> bool:
        entered.set()
        assert release.wait(5)
        return original(*args)

    monkeypatch.setattr(store, "_remove_candidate", remove)
    collector = asyncio.create_task(collect_artifacts(case.state))
    try:
        assert await asyncio.to_thread(entered.wait, 1)
        collector.cancel()
        await asyncio.sleep(0)
        assert not collector.done()
        # A replacement cannot take ownership while the old file's unlink is in flight.
        assert await case.repo.claim_homework(case.owner, task_id, generation) is None
    finally:
        release.set()
        with pytest.raises(asyncio.CancelledError):
            await collector
    assert not (store.root / key).exists()
    replacement = await case.repo.claim_homework(case.owner, task_id, generation)
    assert replacement["lease_token"] != claim["lease_token"]
    assert not await case.repo.checkpoint_homework(
        case.owner, task_id, generation, key, "stale", lease_token=claim["lease_token"]
    )


async def test_cancelled_write_finishing_after_task_deletion_is_collected_later(
    case: Case, monkeypatch: pytest.MonkeyPatch
) -> None:
    await case.repo.queue_homework(case.owner, case.args)
    entered, release, finished = threading.Event(), threading.Event(), threading.Event()
    store = case.state.artifact_store
    original = store._write
    file_id = uuid4()

    def write(*args: object) -> None:
        entered.set()
        assert release.wait(5)
        try:
            original(*args)
        finally:
            finished.set()

    monkeypatch.setattr(store, "_write", write)
    writer = asyncio.create_task(store.put(case.owner, UUID(case.args.task_id), file_id, "late draft"))
    try:
        assert await asyncio.to_thread(entered.wait, 1)
        writer.cancel()
        with pytest.raises(asyncio.CancelledError):
            await writer
        await case.conn.execute("DELETE FROM tasks_state_machine WHERE id=$1::uuid", case.args.task_id)
        assert await collect_artifacts(case.state) == 0
    finally:
        release.set()
        assert await asyncio.to_thread(finished.wait, 2)
    key = f"{case.owner}/{case.args.task_id}/{file_id}.md"
    assert await collect_artifacts(case.state) == 0  # Grace starts at the late physical write.
    os.utime(store.root / key, (1, 1))
    assert await collect_artifacts(case.state) == 1
    assert not (store.root / key).exists()


async def test_open_file_error_does_not_prevent_other_collection(
    case: Case, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    first, second = await old_file(case), await old_file(case)
    store = case.state.artifact_store
    original = store._remove_candidate

    def remove(candidate: ArtifactCandidate, cutoff: float) -> bool:
        if candidate.key == first:
            raise PermissionError("private assignment path")
        return original(candidate, cutoff)

    monkeypatch.setattr(store, "_remove_candidate", remove)
    assert await collect_artifacts(case.state) == 1
    assert (store.root / first).exists() and not (store.root / second).exists()
    assert "PermissionError" in caplog.text and "private assignment" not in caplog.text


async def test_concurrent_collectors_only_unlink_once(case: Case) -> None:
    await case.repo.queue_homework(case.owner, case.args)
    key = await old_file(case)
    results = await asyncio.gather(collect_artifacts(case.state), collect_artifacts(case.state))
    assert sum(results) == 1
    assert not (case.state.artifact_store.root / key).exists()


async def test_uncommitted_checkpoint_is_rechecked_after_waiting_for_job_lock(
    case: Case, monkeypatch: pytest.MonkeyPatch
) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    claim = await case.repo.claim_homework(case.owner, UUID(case.args.task_id), generation)
    key = await old_file(case)
    original = case.state.artifact_store.candidates
    scanned = asyncio.Event()

    async def candidates(cutoff: float) -> AsyncIterator[ArtifactCandidate]:
        async with aclosing(original(cutoff)) as stream:
            async for candidate in stream:
                scanned.set()
                yield candidate

    monkeypatch.setattr(case.state.artifact_store, "candidates", candidates)
    transaction = case.conn.transaction()
    await transaction.start()
    collector = None
    try:
        # Simulate checkpoint_homework's UPDATE holding the row until its commit.
        await case.conn.execute(
            "UPDATE homework_jobs SET artifact_key=$1,model_interaction_id='saved' WHERE task_id=$2::uuid",
            key,
            case.args.task_id,
        )
        collector = asyncio.create_task(collect_artifacts(case.state))
        await asyncio.wait_for(scanned.wait(), 1)
        with pytest.raises(TimeoutError):
            await asyncio.wait_for(asyncio.shield(collector), 0.05)
    finally:
        await transaction.commit()
        if collector is not None:
            assert await collector == 0
    assert await case.repo.complete_homework(
        case.owner, UUID(case.args.task_id), generation, key, "saved", lease_token=claim["lease_token"]
    )
    assert (await download(case)).status_code == 200


async def test_locked_job_is_retained_and_retried_without_blocking_other_files(
    case: Case, caplog: pytest.LogCaptureFixture
) -> None:
    await case.repo.queue_homework(case.owner, case.args)
    key = await old_file(case)
    other = await case.state.artifact_store.put(case.owner, uuid4(), uuid4(), "deleted task")
    os.utime(case.state.artifact_store.root / other, (1, 1))
    async with case.conn.transaction():
        await case.conn.fetchval("SELECT task_id FROM homework_jobs FOR UPDATE")
        assert await collect_artifacts(case.state) == 1
        assert (case.state.artifact_store.root / key).exists()
    assert "LockNotAvailableError" in caplog.text
    assert await collect_artifacts(case.state) == 1
