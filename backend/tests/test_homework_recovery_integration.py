"""B-21: crash/restart boundaries, fencing, checkpoints and persistent attempt limits."""

import asyncio
import json
from typing import Any
from uuid import UUID, uuid4

import pytest

from app.db.migrate import MIGRATIONS_DIR
from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.workers.homework import run_homework_generation
from app.workers.homework_recovery import run_homework_recovery
from tests.fakes import FakeLLMClient
from tests.test_homework_integration import DRAFT, Case, download
from tests.test_homework_integration import case as case
from tests.test_interactions import completed

pytestmark = pytest.mark.integration


async def expire(case: Case) -> None:
    await case.conn.execute("UPDATE homework_jobs SET lease_expires_at=clock_timestamp()-INTERVAL '1 second'")


async def claim(case: Case, generation: UUID) -> dict[str, Any]:
    result = await case.repo.claim_homework(case.owner, UUID(case.args.task_id), generation)
    assert result is not None
    return result


@pytest.mark.parametrize("processes", [1, 2])
async def test_queued_work_is_recovered_without_a_request_background_task(
    case: Case,
    monkeypatch: pytest.MonkeyPatch,
    processes: int,
) -> None:
    await case.repo.queue_homework(case.owner, case.args)
    published = asyncio.Event()
    original = MemoryRepository.complete_homework

    async def complete(self: MemoryRepository, *args: Any, **kwargs: Any) -> bool:
        result = await original(self, *args, **kwargs)
        if result:
            published.set()
        return result

    monkeypatch.setattr(MemoryRepository, "complete_homework", complete)
    case.state.settings.archivist_enabled = False
    tasks = [asyncio.create_task(run_homework_recovery(case.state)) for _ in range(processes)]
    try:
        await asyncio.wait_for(published.wait(), 3)
    finally:
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
    assert (await download(case)).text == DRAFT
    assert len(case.state.genai_client.requests) == 1
    assert await case.conn.fetchval("SELECT count(*) FROM episodic_logs WHERE event_type='homework_drafted'") == 1


async def test_expired_running_claim_resumes_with_attempt_count_preserved(case: Case) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    old = await claim(case, generation)
    assert (
        await case.repo.record_homework_attempt(
            case.owner, UUID(case.args.task_id), generation, lease_token=old["lease_token"]
        )
        == 1
    )
    await expire(case)
    case.state.settings.homework_max_attempts = (
        1  # Changing configuration cannot reset an existing generation's budget.
    )
    await run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    row = await case.conn.fetchrow("SELECT attempts,attempt_limit,status,lease_token FROM homework_jobs")
    assert row["attempts"] == 2 and row["attempt_limit"] == 3 and row["status"] == "ready"
    assert row["lease_token"] is None


async def test_locked_job_is_skipped_by_discovery_and_claim(case: Case) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    async with case.conn.transaction():
        await case.conn.fetchval("SELECT task_id FROM homework_jobs FOR UPDATE")
        assert await asyncio.wait_for(case.repo.recoverable_homework(2), 2) == []
        assert await asyncio.wait_for(case.repo.claim_homework(case.owner, UUID(case.args.task_id), generation), 2) is None
    assert len(await case.repo.recoverable_homework(2)) == 1
    assert await case.repo.claim_homework(case.owner, UUID(case.args.task_id), generation) is not None


async def test_stale_worker_cannot_write_fail_publish_or_overwrite_current_file(case: Case) -> None:
    task_id = UUID(case.args.task_id)
    generation = await case.repo.queue_homework(case.owner, case.args)
    old = await claim(case, generation)
    old_key = await case.state.artifact_store.put(case.owner, task_id, old["lease_token"], "Old draft")
    assert await case.repo.checkpoint_homework(
        case.owner, task_id, generation, old_key, "old-model", lease_token=old["lease_token"]
    )
    await expire(case)
    new = await claim(case, generation)
    assert new["lease_token"] != old["lease_token"]
    assert not await case.repo.renew_homework(case.owner, task_id, generation, old["lease_token"], 60)
    assert (
        await case.repo.record_homework_attempt(case.owner, task_id, generation, lease_token=old["lease_token"]) is None
    )
    assert not await case.repo.checkpoint_homework(
        case.owner, task_id, generation, old_key, "late", lease_token=old["lease_token"]
    )
    await case.repo.release_homework(case.owner, task_id, generation, lease_token=old["lease_token"])
    await case.repo.fail_homework(case.owner, task_id, generation, "stale", lease_token=old["lease_token"])
    assert not await case.repo.complete_homework(
        case.owner, task_id, generation, old_key, "old-model", lease_token=old["lease_token"]
    )
    key = await case.state.artifact_store.put(case.owner, task_id, new["lease_token"], DRAFT)
    assert await case.repo.checkpoint_homework(
        case.owner, task_id, generation, key, "new-model", lease_token=new["lease_token"]
    )
    assert await case.repo.complete_homework(
        case.owner, task_id, generation, key, "new-model", lease_token=new["lease_token"]
    )
    # A late thread can only finish its own claim's file, never the new owner's file.
    await case.state.artifact_store.put(case.owner, task_id, old["lease_token"], "Late old write")
    assert (await download(case)).text == DRAFT
    assert await case.conn.fetchval("SELECT count(*) FROM episodic_logs") == 1


async def test_repeated_crashes_cannot_reset_the_attempt_budget(case: Case) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    for attempt in range(1, 4):
        owner = await claim(case, generation)
        assert (
            await case.repo.record_homework_attempt(
                case.owner, UUID(case.args.task_id), generation, lease_token=owner["lease_token"]
            )
            == attempt
        )
        await expire(case)
    case.state.genai_client = FakeLLMClient([])
    await run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    await run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    row = await case.conn.fetchrow("SELECT status,attempts,error_code FROM homework_jobs")
    assert dict(row) == {"status": "failed", "attempts": 3, "error_code": "attempts_exhausted"}
    assert case.state.genai_client.requests == []
    assert await case.conn.fetchval("SELECT count(*) FROM episodic_logs WHERE event_type='homework_failed'") == 1


async def test_checkpoint_after_last_attempt_publishes_after_restart_without_model(case: Case) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args, attempt_limit=1)
    owner = await claim(case, generation)
    task_id = UUID(case.args.task_id)
    await case.repo.record_homework_attempt(case.owner, task_id, generation, lease_token=owner["lease_token"])
    key = await case.state.artifact_store.put(case.owner, task_id, owner["lease_token"], DRAFT)
    await case.repo.checkpoint_homework(
        case.owner, task_id, generation, key, "paid-response", lease_token=owner["lease_token"]
    )
    await expire(case)
    restarted = AppState()
    restarted.settings, restarted.db_pool, restarted.artifact_store = (
        case.state.settings,
        case.state.db_pool,
        case.state.artifact_store,
    )
    restarted.genai_client = FakeLLMClient([])
    await run_homework_generation(case.owner, task_id, generation, state=restarted)
    assert restarted.genai_client.requests == []
    assert (await download(case)).text == DRAFT
    assert await case.conn.fetchval("SELECT attempts FROM homework_jobs") == 1


async def test_lost_commit_ack_does_not_duplicate_publication_or_mark_ready_work_failed(
    case: Case, monkeypatch: pytest.MonkeyPatch
) -> None:
    original = MemoryRepository.complete_homework

    async def lost_ack(self: MemoryRepository, *args: Any, **kwargs: Any) -> bool:
        await original(self, *args, **kwargs)
        raise OSError("lost commit acknowledgment")

    monkeypatch.setattr(MemoryRepository, "complete_homework", lost_ack)
    generation = await case.repo.queue_homework(case.owner, case.args)
    await run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    assert (await download(case)).text == DRAFT
    assert len(case.state.genai_client.requests) == 1
    assert await case.conn.fetchval("SELECT count(*) FROM episodic_logs") == 1


async def test_heartbeat_keeps_a_long_model_call_owned(case: Case, monkeypatch: pytest.MonkeyPatch) -> None:
    case.state.settings.homework_lease_seconds = 0.6
    generation = await case.repo.queue_homework(case.owner, case.args)
    renewed, release = asyncio.Event(), asyncio.Event()
    original_create, original_renew = case.state.genai_client.create, MemoryRepository.renew_homework
    count = 0

    async def blocked(**kwargs: Any) -> Any:
        await release.wait()
        return await original_create(**kwargs)

    async def renew(self: MemoryRepository, *args: Any) -> bool:
        nonlocal count
        result = await original_renew(self, *args)
        count += int(result)
        if count == 2:
            renewed.set()
        return result

    monkeypatch.setattr(case.state.genai_client, "create", blocked)
    monkeypatch.setattr(MemoryRepository, "renew_homework", renew)
    task = asyncio.create_task(
        run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    )
    try:
        await asyncio.wait_for(renewed.wait(), 3)
        assert await case.repo.claim_homework(case.owner, UUID(case.args.task_id), generation) is None
        release.set()
        await asyncio.wait_for(task, 3)
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)
    assert (await download(case)).text == DRAFT


@pytest.mark.parametrize("database_error", [False, True])
async def test_heartbeat_loss_stops_old_worker_without_failing_a_new_claim(
    case: Case, monkeypatch: pytest.MonkeyPatch, database_error: bool
) -> None:
    case.state.settings.homework_lease_seconds = 0.3
    generation = await case.repo.queue_homework(case.owner, case.args)
    entered, stopped = asyncio.Event(), asyncio.Event()

    async def blocked(**kwargs: Any) -> Any:
        entered.set()
        try:
            await asyncio.Event().wait()
        finally:
            stopped.set()

    monkeypatch.setattr(case.state.genai_client, "create", blocked)
    if database_error:

        async def failed_heartbeat(*args: Any) -> bool:
            raise OSError("private database error")

        monkeypatch.setattr(MemoryRepository, "renew_homework", failed_heartbeat)
    task = asyncio.create_task(
        run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    )
    replacement = None
    try:
        await asyncio.wait_for(entered.wait(), 2)
        if not database_error:
            await expire(case)
            replacement = await claim(case, generation)
        await asyncio.wait_for(task, 3)
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)
    assert stopped.is_set()
    assert await case.conn.fetchval("SELECT status FROM homework_jobs") == "running"
    assert await case.conn.fetchval("SELECT count(*) FROM episodic_logs") == 0
    if replacement:
        assert await case.conn.fetchval("SELECT lease_token FROM homework_jobs") == replacement["lease_token"]


@pytest.mark.parametrize("wrong_task", [False, True])
async def test_invalid_persisted_request_fails_without_spending_attempts(case: Case, wrong_task: bool) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    payload: Any = {**case.args.model_dump(), "task_id": str(uuid4())} if wrong_task else "invalid request"
    await case.conn.execute("UPDATE homework_jobs SET request_payload=$1::jsonb", json.dumps(payload))
    case.state.genai_client = FakeLLMClient([])
    await run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    row = await case.conn.fetchrow("SELECT status,error_code,attempts FROM homework_jobs")
    assert dict(row) == {"status": "failed", "error_code": "invalid_request", "attempts": 0}
    assert case.state.genai_client.requests == []


async def test_completed_task_is_not_generated_by_recovery(case: Case) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    await case.conn.execute("UPDATE tasks_state_machine SET status='completed'")
    case.state.genai_client = FakeLLMClient([])
    await run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    assert await case.conn.fetchval("SELECT status FROM homework_jobs") == "failed"
    assert await case.conn.fetchval("SELECT status::text FROM tasks_state_machine") == "completed"
    assert case.state.genai_client.requests == []


async def test_legacy_running_without_lease_recovers_and_migration_is_idempotent(case: Case) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    await case.conn.execute("UPDATE homework_jobs SET status='running',lease_token=NULL,lease_expires_at=NULL")
    await case.conn.execute((MIGRATIONS_DIR / "006_homework_leases.sql").read_text(encoding="utf-8"))
    await run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    assert (await download(case)).text == DRAFT


async def test_recovery_shutdown_requeues_without_resetting_budget(case: Case, monkeypatch: pytest.MonkeyPatch) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args)
    entered = asyncio.Event()

    async def blocked(**kwargs: Any) -> Any:
        entered.set()
        await asyncio.Event().wait()

    monkeypatch.setattr(case.state.genai_client, "create", blocked)
    task = asyncio.create_task(run_homework_recovery(case.state))
    try:
        await asyncio.wait_for(entered.wait(), 2)
    finally:
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    row = await case.conn.fetchrow("SELECT status,attempts,lease_token FROM homework_jobs")
    assert dict(row) == {"status": "queued", "attempts": 1, "lease_token": None}
    case.state.genai_client = FakeLLMClient([completed("resumed", DRAFT)])
    await run_homework_generation(case.owner, UUID(case.args.task_id), generation, state=case.state)
    assert await case.conn.fetchval("SELECT attempts FROM homework_jobs") == 2


@pytest.mark.parametrize("budget", [1, 3])
async def test_missing_checkpoint_file_uses_only_remaining_budget(case: Case, budget: int) -> None:
    generation = await case.repo.queue_homework(case.owner, case.args, attempt_limit=budget)
    owner = await claim(case, generation)
    task_id = UUID(case.args.task_id)
    await case.repo.record_homework_attempt(case.owner, task_id, generation, lease_token=owner["lease_token"])
    key = f"{case.owner}/{task_id}/{owner['lease_token']}.md"
    await case.repo.checkpoint_homework(
        case.owner, task_id, generation, key, "saved-but-missing", lease_token=owner["lease_token"]
    )
    await expire(case)
    case.state.genai_client = FakeLLMClient([] if budget == 1 else [completed("regenerated", DRAFT)])
    await run_homework_generation(case.owner, task_id, generation, state=case.state)
    assert await case.conn.fetchval("SELECT status FROM homework_jobs") == ("failed" if budget == 1 else "ready")
    assert len(case.state.genai_client.requests) == (0 if budget == 1 else 1)
