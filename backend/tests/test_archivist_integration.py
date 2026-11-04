"""B-13: persistent daily deduplication, rollback and multi-process safety on PostgreSQL."""

import asyncio
import json
from datetime import date, datetime, timedelta, timezone
from typing import Any
from uuid import UUID, uuid4

import asyncpg
import pytest
import pytest_asyncio
from pydantic import ValidationError

from app.config import Settings
from app.db.migrate import MIGRATIONS_DIR
from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.workers.archivist import run_nightly_archivist_consolidation as consolidate
from app.workers.scheduler import run_archivist_cycle
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed

pytestmark = pytest.mark.integration
DAY = date(2026, 11, 4)
CUTOFF = datetime(2026, 11, 3, 18, tzinfo=timezone.utc)
ArchiveCase = tuple[AppState, asyncpg.Connection, UUID, UserPersonaState]


@pytest_asyncio.fixture
async def archive_case(database_repo: tuple[MemoryRepository, asyncpg.Connection]) -> ArchiveCase:
    repo, conn = database_repo
    owner = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    raw = await conn.fetchval("SELECT persona_payload FROM user_persona_state WHERE user_id=$1", owner)
    persona = UserPersonaState.model_validate_json(raw)
    state = AppState()
    state.db_pool = repo.pool
    state.settings = Settings(_env_file=None, gemini_api_key="test-only")
    state.genai_client = FakeLLMClient([completed("archive-1", persona.model_dump_json())])
    return state, conn, owner, persona


async def log(conn: asyncpg.Connection, owner: UUID, text: str = "before", at: datetime | None = None) -> UUID:
    return await conn.fetchval(
        "INSERT INTO episodic_logs(user_id,event_type,raw_transcript,created_at) VALUES($1,'voice_command',$2,$3) RETURNING id",
        owner,
        text,
        at or CUTOFF - timedelta(hours=1),
    )


async def assert_uncommitted(conn: asyncpg.Connection, owner: UUID, persona: UserPersonaState) -> None:
    assert await conn.fetchval("SELECT count(*) FROM archivist_runs") == 0
    assert not await conn.fetchval("SELECT bool_or(consolidated_by_archivist) FROM episodic_logs")
    raw = await conn.fetchval("SELECT persona_payload FROM user_persona_state WHERE user_id=$1", owner)
    assert UserPersonaState.model_validate_json(raw) == persona


async def test_daily_completion_is_persistent_and_only_pre_cutoff_data_is_processed(archive_case: ArchiveCase) -> None:
    state, conn, owner, persona = archive_case
    old = await log(conn, owner)
    after = await log(conn, owner, "after", CUTOFF)
    for title, offset in [("inside", -1), ("too-old", -25), ("after", 0)]:
        await conn.execute(
            "INSERT INTO tasks_state_machine(user_id,title,category,scheduled_at,updated_at) VALUES($1,$2,'life',$3,$3)",
            owner,
            title,
            CUTOFF + timedelta(hours=offset),
        )
    assert (await consolidate(owner, state=state, run_date=DAY))["logs_processed"] == 1
    client = state.genai_client
    digest = json.loads(client.requests[0]["input"])
    assert [item["transcript"] for item in digest["episodic_events"]] == ["before"]
    assert [item["title"] for item in digest["tasks_last_24h"]] == ["inside"]
    assert await conn.fetchval("SELECT consolidated_by_archivist FROM episodic_logs WHERE id=$1", old)
    assert not await conn.fetchval("SELECT consolidated_by_archivist FROM episodic_logs WHERE id=$1", after)
    # A fresh runtime models a process restart; completion remains in PostgreSQL.
    restarted = AppState()
    restarted.settings, restarted.db_pool = state.settings, state.db_pool
    restarted.genai_client = FakeLLMClient([])
    assert (await consolidate(owner, state=restarted, run_date=DAY))["status"] == "skipped_already_processed"
    assert restarted.genai_client.requests == []
    restarted.genai_client = FakeLLMClient([completed("archive-next", persona.model_dump_json())])
    assert (await consolidate(owner, state=restarted, run_date=DAY + timedelta(days=1)))["logs_processed"] == 1
    assert await conn.fetchval("SELECT count(*) FROM archivist_runs") == 2


async def test_no_activity_is_recorded_without_model_and_migration_is_idempotent(archive_case: ArchiveCase) -> None:
    state, conn, owner, _ = archive_case
    state.genai_client = FakeLLMClient([])
    assert (await consolidate(owner, state=state, run_date=DAY))["status"] == "skipped_no_activity"
    assert (await consolidate(owner, state=state, run_date=DAY))["status"] == "skipped_already_processed"
    await conn.execute((MIGRATIONS_DIR / "004_archivist_runs.sql").read_text(encoding="utf-8"))
    assert await conn.fetchval("SELECT count(*) FROM archivist_runs") == 1
    assert state.genai_client.requests == []


async def test_parallel_workers_use_one_model_call(archive_case: ArchiveCase, monkeypatch: pytest.MonkeyPatch) -> None:
    state, conn, owner, _ = archive_case
    await log(conn, owner)
    entered, release = asyncio.Event(), asyncio.Event()
    create = state.genai_client.create

    async def blocked(**kwargs: Any) -> Any:
        entered.set()
        await release.wait()
        return await create(**kwargs)

    monkeypatch.setattr(state.genai_client, "create", blocked)
    first = asyncio.create_task(consolidate(owner, state=state, run_date=DAY))
    try:
        await asyncio.wait_for(entered.wait(), 2)
        second = await consolidate(owner, state=state, run_date=DAY)
        assert second["status"] == "skipped_running"
    finally:
        release.set()
        await first
    assert len(state.genai_client.requests) == 1
    assert await conn.fetchval("SELECT count(*) FROM archivist_runs") == 1


@pytest.mark.parametrize("invalid_json", [False, True])
async def test_failed_model_response_leaves_day_retryable(
    archive_case: ArchiveCase,
    monkeypatch: pytest.MonkeyPatch,
    invalid_json: bool,
) -> None:
    state, conn, owner, persona = archive_case
    await log(conn, owner)
    if invalid_json:
        state.genai_client = FakeLLMClient([completed("bad", "not JSON")])
        expected = ValidationError
    else:

        async def fail(**kwargs: Any) -> Any:
            raise RuntimeError("provider failure")

        monkeypatch.setattr(state.genai_client, "create", fail)
        expected = RuntimeError
    with pytest.raises(expected):
        await consolidate(owner, state=state, run_date=DAY)
    await assert_uncommitted(conn, owner, persona)
    state.genai_client = FakeLLMClient([completed("retry", persona.model_dump_json())])
    assert (await consolidate(owner, state=state, run_date=DAY))["status"] == "consolidated"


async def test_database_failure_rolls_back_profile_logs_and_completion(archive_case: ArchiveCase) -> None:
    state, conn, owner, persona = archive_case
    await log(conn, owner)
    changed = persona.model_copy(update={"current_resistance_level": 5})
    state.genai_client = FakeLLMClient(
        [completed("first", changed.model_dump_json()), completed("retry", changed.model_dump_json())]
    )
    await conn.execute("""
        CREATE FUNCTION reject_archivist_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN RAISE EXCEPTION 'test failure at final write'; END $$;
        CREATE TRIGGER reject_receipt BEFORE INSERT ON archivist_runs
        FOR EACH ROW EXECUTE FUNCTION reject_archivist_receipt();
    """)
    with pytest.raises(asyncpg.RaiseError):
        await consolidate(owner, state=state, run_date=DAY)
    await assert_uncommitted(conn, owner, persona)
    await conn.execute("DROP TRIGGER reject_receipt ON archivist_runs")
    assert (await consolidate(owner, state=state, run_date=DAY))["new_resistance_level"] == 5


@pytest.mark.parametrize("timeout", [False, True])
async def test_cancellation_or_timeout_rolls_back_and_releases_lock(
    archive_case: ArchiveCase,
    monkeypatch: pytest.MonkeyPatch,
    timeout: bool,
) -> None:
    state, conn, owner, persona = archive_case
    await log(conn, owner)
    state.settings.archivist_timeout_seconds = 1
    entered = asyncio.Event()

    async def blocked(**kwargs: Any) -> Any:
        entered.set()
        await asyncio.Event().wait()

    monkeypatch.setattr(state.genai_client, "create", blocked)
    task = asyncio.create_task(consolidate(owner, state=state, run_date=DAY))
    try:
        await asyncio.wait_for(entered.wait(), 2)
        if not timeout:
            task.cancel()
        with pytest.raises(TimeoutError if timeout else asyncio.CancelledError):
            await task
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)
    await assert_uncommitted(conn, owner, persona)
    state.genai_client = FakeLLMClient([completed("retry", persona.model_dump_json())])
    assert (await consolidate(owner, state=state, run_date=DAY))["status"] == "consolidated"


async def test_concurrent_profile_edit_is_preserved_and_retried(
    archive_case: ArchiveCase, monkeypatch: pytest.MonkeyPatch
) -> None:
    state, conn, owner, persona = archive_case
    await log(conn, owner)
    create = state.genai_client.create

    async def edit_during_model(**kwargs: Any) -> Any:
        await conn.execute(
            "UPDATE user_persona_state SET persona_payload=jsonb_set(persona_payload,'{current_resistance_level}','4') WHERE user_id=$1",
            owner,
        )
        return await create(**kwargs)

    monkeypatch.setattr(state.genai_client, "create", edit_during_model)
    assert (await consolidate(owner, state=state, run_date=DAY))["status"] == "skipped_persona_changed"
    changed = persona.model_copy(update={"current_resistance_level": 4})
    await assert_uncommitted(conn, owner, changed)
    state.genai_client = FakeLLMClient([completed("retry", changed.model_dump_json())])
    assert (await consolidate(owner, state=state, run_date=DAY))["status"] == "consolidated"
    assert json.loads(state.genai_client.requests[0]["input"])["current_persona"]["current_resistance_level"] == 4


async def test_cycle_handles_all_database_users_and_retries_only_failures(
    archive_case: ArchiveCase, monkeypatch: pytest.MonkeyPatch
) -> None:
    state, conn, good, persona = archive_case
    bad = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    idle = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    await log(conn, good, "good")
    await log(conn, bad, "bad")
    create = state.genai_client.create

    async def fail_one(**kwargs: Any) -> Any:
        digest = json.loads(kwargs["input"])
        if digest["episodic_events"][0]["transcript"] == "bad":
            raise RuntimeError("test failed owner")
        return await create(**kwargs)

    monkeypatch.setattr(state.genai_client, "create", fail_one)
    await run_archivist_cycle(state, now=CUTOFF)
    assert {r["user_id"] for r in await conn.fetch("SELECT user_id FROM archivist_runs")} == {good, idle}
    state.genai_client = FakeLLMClient([completed("retry-bad", persona.model_dump_json())])
    await run_archivist_cycle(state, now=CUTOFF + timedelta(minutes=1))
    assert await conn.fetchval("SELECT count(*) FROM archivist_runs") == 3
    assert len(state.genai_client.requests) == 1


async def test_missing_user_does_not_call_model_or_create_receipt(archive_case: ArchiveCase) -> None:
    state, conn, _, _ = archive_case
    assert (await consolidate(uuid4(), state=state, run_date=DAY))["status"] == "skipped_missing_user"
    assert state.genai_client.requests == []
    assert await conn.fetchval("SELECT count(*) FROM archivist_runs") == 0
