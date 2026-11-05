"""B-11: state slices, semantic memory and transactional rescheduling on real PostgreSQL."""

import asyncio
import json
from datetime import datetime, timedelta, timezone
from uuid import UUID, uuid4

import asyncpg
import pytest
from fastapi import HTTPException

from app.api.contracts import SubagentTurnRequest
from app.api.subagent import handle_subagent_study_turn
from app.config import Settings
from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.schemas.tools import CreateTaskArgs, RescheduleTaskArgs
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed

pytestmark = pytest.mark.integration
NOW = datetime(2026, 11, 4, 0, 0, tzinfo=timezone.utc)
DatabaseRepo = tuple[MemoryRepository, asyncpg.Connection]


def new_task(at: datetime, title: str = "Сети") -> CreateTaskArgs:
    return CreateTaskArgs(title=title, category="study_exam", scheduled_at_iso=at.isoformat())


def reschedule(task_id: str, reason: str = "Устал") -> RescheduleTaskArgs:
    return RescheduleTaskArgs(
        task_id=task_id,
        new_scheduled_at_iso=(NOW + timedelta(hours=3)).isoformat(),
        reason=reason,
        next_escalation_level="fullscreen_lock",
        fallback_action="15 минут BGP",
        resistance_delta=2,
    )


async def seed_owner(conn: asyncpg.Connection) -> UUID:
    return await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")


async def test_interaction_registry_is_owner_scoped_expires_and_cannot_be_reassigned(
    database_repo: DatabaseRepo,
) -> None:
    repo, conn = database_repo
    owner, other = await seed_owner(conn), await seed_owner(conn)
    assert not await repo.owns_interaction(owner, "unknown-session")
    await repo.record_interaction(owner, "session-1")
    assert await repo.owns_interaction(owner, "session-1")
    assert not await repo.owns_interaction(other, "session-1")
    await repo.record_interaction(other, "session-1")
    assert await repo.owns_interaction(owner, "session-1")
    assert not await repo.owns_interaction(other, "session-1")
    await conn.execute("UPDATE orchestrator_sessions SET expires_at=NOW()-INTERVAL '1 second'")
    assert not await repo.owns_interaction(owner, "session-1")
    await repo.record_interaction(owner, "session-1")
    assert not await repo.owns_interaction(owner, "session-1")
    await conn.execute("DELETE FROM user_persona_state WHERE user_id=$1", owner)
    assert await conn.fetchval("SELECT count(*) FROM orchestrator_sessions") == 0


async def test_study_session_owner_task_and_current_interaction_are_all_required(database_repo: DatabaseRepo) -> None:
    repo, conn = database_repo
    owner, other = await seed_owner(conn), await seed_owner(conn)
    task_id = UUID(await repo.create_task_record(owner, new_task(NOW)))
    other_task = UUID(await repo.create_task_record(owner, new_task(NOW)))
    await conn.execute(
        "UPDATE tasks_state_machine SET active_interaction_id='tutor-1',status='in_progress' WHERE id=$1", task_id
    )
    state = AppState()
    state.db_pool = repo.pool
    state.settings = Settings(_env_file=None, gemini_api_key="test")
    client = FakeLLMClient([
        completed("tutor-2", "Next question"),
        completed("tutor-3", '{"status":"completed","mastery_score":80,"weak_spots":[],"summary_for_orchestrator":"Готово"}'),
    ])
    state.genai_client = client
    request = SubagentTurnRequest(task_id=task_id, subagent_interaction_id="tutor-1", user_answer="BGP")
    for supplied_owner, supplied_task, supplied_session in [
        (other, task_id, "tutor-1"),
        (owner, other_task, "tutor-1"),
        (owner, task_id, "foreign-session"),
    ]:
        forged = request.model_copy(update={"task_id": supplied_task, "subagent_interaction_id": supplied_session})
        with pytest.raises(HTTPException) as denied:
            await handle_subagent_study_turn(forged, repo.pool, state, supplied_owner)
        assert denied.value.status_code == 403
    assert client.requests == []
    response = await handle_subagent_study_turn(request, repo.pool, state, owner)
    assert response.subagent_interaction_id == "tutor-2"
    assert (
        await conn.fetchval("SELECT active_interaction_id FROM tasks_state_machine WHERE id=$1", task_id) == "tutor-2"
    )
    with pytest.raises(HTTPException) as stale:
        await handle_subagent_study_turn(request, repo.pool, state, owner)
    assert stale.value.status_code == 403
    finish = request.model_copy(update={"subagent_interaction_id": "tutor-2", "finish_sprint": True})
    assert (await handle_subagent_study_turn(finish, repo.pool, state, owner)).is_completed
    assert await conn.fetchval("SELECT status::text FROM tasks_state_machine WHERE id=$1", task_id) == "completed"
    with pytest.raises(HTTPException) as closed:
        await handle_subagent_study_turn(finish, repo.pool, state, owner)
    assert closed.value.status_code == 403
    assert len(client.requests) == 2


async def test_active_slice_filters_owner_status_window_and_keeps_compact_fields(database_repo: DatabaseRepo) -> None:
    repo, conn = database_repo
    owner, other = await seed_owner(conn), await seed_owner(conn)
    cases = [
        ("overdue", -2, "pending"),
        ("in_progress", 1, "in_progress"),
        ("snoozed", 2, "snoozed"),
        ("delegated", 3, "delegated"),
        ("edge", 36, "pending"),
        ("outside", 37, "pending"),
        ("done", 1, "completed"),
        ("abandoned", 1, "failed_abandoned"),
    ]
    for title, hours, status in cases:
        task = await repo.create_task_record(owner, new_task(NOW + timedelta(hours=hours), title))
        await conn.execute(
            "UPDATE tasks_state_machine SET status=$1::task_status, description='must not enter prompt' WHERE id=$2::uuid",
            status,
            task,
        )
    await repo.create_task_record(other, new_task(NOW, "other owner"))
    raw = await conn.fetchval("SELECT get_active_tasks_slice($1, $2)", owner, NOW)
    rows = json.loads(raw)
    assert [row["title"] for row in rows] == ["overdue", "in_progress", "snoozed", "delegated", "edge"]
    assert set(rows[0]) == {
        "id",
        "title",
        "cat",
        "st",
        "at",
        "dur_m",
        "esc",
        "snoozes",
        "last_excuse",
        "fallback",
        "ai_ready",
    }
    assert "must not enter prompt" not in raw
    assert rows[0]["at"] == "2026-11-03T22:00Z"


async def test_persona_provisioning_and_repository_slice(database_repo: DatabaseRepo) -> None:
    repo, conn = database_repo
    owner = uuid4()
    persona, tasks = await repo.get_persona_and_active_slice(owner)
    assert tasks == "[]" and persona.current_resistance_level == 3
    task_id = await repo.create_task_record(owner, new_task(datetime.now(timezone.utc) + timedelta(hours=1)))
    reread, tasks = await repo.get_persona_and_active_slice(owner)
    assert reread.to_compact_prompt_block() == persona.to_compact_prompt_block()
    assert json.loads(tasks)[0]["id"] == task_id
    assert await conn.fetchval("SELECT count(*) FROM user_persona_state WHERE user_id=$1", owner) == 1


async def test_memory_search_similarity_category_limit_and_user_isolation(database_repo: DatabaseRepo) -> None:
    repo, conn = database_repo
    owner, other = await seed_owner(conn), await seed_owner(conn)

    def vector(x: float, y: float) -> list[float]:
        return [x, y] + [0.0] * 766

    query = vector(1, 0)
    await repo.append_episodic_log(owner, "voice_command", "closest", {}, embedding=query)
    await repo.append_episodic_log(owner, "task_snoozed", "filtered first", {}, embedding=vector(0.99, 0.1))
    await repo.append_episodic_log(owner, "task_snoozed", "filtered second", {}, embedding=vector(0.9, 0.3))
    await repo.append_episodic_log(owner, "task_snoozed", "below threshold", {}, embedding=vector(0, 1))
    await repo.append_episodic_log(owner, "task_snoozed", "without embedding", {})
    await repo.append_episodic_log(other, "task_snoozed", "private other owner", {}, embedding=query)
    direct = await conn.fetch("SELECT * FROM search_episodic_memory($1, $2::vector, 10, 0.60)", owner, query)
    assert [row["raw_transcript"] for row in direct] == ["closest", "filtered first", "filtered second"]
    assert (await repo.search_episodic_memory(owner, query, 1))[0]["raw_transcript"] == "closest"
    filtered = await repo.search_episodic_memory(owner, query, 1, "task_snoozed")
    assert [row["raw_transcript"] for row in filtered] == ["filtered first"]
    assert await repo.search_episodic_memory(owner, query, 5, "unknown_category") == []


async def test_reschedule_commits_task_history_fallback_and_capped_resistance(database_repo: DatabaseRepo) -> None:
    repo, conn = database_repo
    owner = await seed_owner(conn)
    task = await repo.create_task_record(owner, new_task(NOW))
    result = await repo.reschedule_task_record(owner, reschedule(task))
    stored = await conn.fetchrow(
        "SELECT status, scheduled_at, snooze_count, escalation_level, fallback_action, excuse_history FROM tasks_state_machine WHERE id=$1::uuid",
        task,
    )
    assert result["snooze_count"] == stored["snooze_count"] == 1
    assert stored["status"] == "snoozed"
    assert stored["scheduled_at"] == NOW + timedelta(hours=3)
    assert stored["escalation_level"] == "fullscreen_lock" and stored["fallback_action"] == "15 минут BGP"
    history = json.loads(stored["excuse_history"])
    assert history[0]["excuse"] == "Устал"
    assert history[0]["new_scheduled_at"] == (NOW + timedelta(hours=3)).isoformat()
    assert (
        await conn.fetchval(
            "SELECT (persona_payload->>'current_resistance_level')::int FROM user_persona_state WHERE user_id=$1", owner
        )
        == 5
    )
    persona, slice_json = await repo.get_persona_and_active_slice(owner)
    assert persona.current_resistance_level == 5
    assert json.loads(slice_json)[0]["last_excuse"] == "Устал"


async def test_reschedule_rolls_back_task_if_persona_update_fails(database_repo: DatabaseRepo) -> None:
    repo, conn = database_repo
    owner = await seed_owner(conn)
    task = await repo.create_task_record(owner, new_task(NOW))
    before = dict(await conn.fetchrow("SELECT * FROM tasks_state_machine WHERE id=$1::uuid", task))
    await conn.execute("""
        CREATE FUNCTION reject_persona_update() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN RAISE EXCEPTION 'forced integration failure'; END; $$;
        CREATE TRIGGER reject_persona BEFORE UPDATE ON user_persona_state
        FOR EACH ROW EXECUTE FUNCTION reject_persona_update();
    """)
    with pytest.raises(asyncpg.PostgresError, match="forced integration failure"):
        await repo.reschedule_task_record(owner, reschedule(task))
    assert dict(await conn.fetchrow("SELECT * FROM tasks_state_machine WHERE id=$1::uuid", task)) == before
    assert (
        await conn.fetchval(
            "SELECT (persona_payload->>'current_resistance_level')::int FROM user_persona_state WHERE user_id=$1", owner
        )
        == 3
    )


@pytest.mark.parametrize("missing", [False, True])
async def test_reschedule_rejects_foreign_or_missing_task_without_mutation(
    database_repo: DatabaseRepo, missing: bool
) -> None:
    repo, conn = database_repo
    owner, other = await seed_owner(conn), await seed_owner(conn)
    task = await repo.create_task_record(owner, new_task(NOW))
    with pytest.raises(ValueError, match="not found"):
        await repo.reschedule_task_record(other, reschedule(str(uuid4()) if missing else task))
    assert await conn.fetchval("SELECT snooze_count FROM tasks_state_machine WHERE id=$1::uuid", task) == 0
    assert (
        await conn.fetchval("SELECT sum((persona_payload->>'current_resistance_level')::int) FROM user_persona_state")
        == 6
    )


async def test_concurrent_reschedules_do_not_lose_history_or_counter(database_repo: DatabaseRepo) -> None:
    repo, conn = database_repo
    owner = await seed_owner(conn)
    task = await repo.create_task_record(owner, new_task(NOW))
    results = await asyncio.gather(
        repo.reschedule_task_record(owner, reschedule(task, "first")),
        repo.reschedule_task_record(owner, reschedule(task, "second")),
    )
    assert sorted(result["snooze_count"] for result in results) == [1, 2]
    stored = await conn.fetchrow("SELECT snooze_count, excuse_history FROM tasks_state_machine WHERE id=$1::uuid", task)
    assert stored["snooze_count"] == 2
    assert {event["excuse"] for event in json.loads(stored["excuse_history"])} == {"first", "second"}
