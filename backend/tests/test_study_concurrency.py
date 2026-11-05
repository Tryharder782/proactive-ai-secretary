"""B-20: one tutor turn per task and conditional publication against concurrent state changes."""

import asyncio
from dataclasses import dataclass
from typing import Any
from uuid import UUID

import asyncpg
import pytest
import pytest_asyncio
from fastapi import HTTPException

from app.api.contracts import SubagentTurnRequest
from app.api.subagent import handle_subagent_study_turn
from app.config import Settings
from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.schemas.tools import CreateTaskArgs
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed
from tests.test_repository_integration import reschedule

pytestmark = pytest.mark.integration
REPORT = '{"status":"completed","summary_for_orchestrator":"Спринт завершён","mastery_score":80,"weak_spots":[]}'


@dataclass
class StudyCase:
    repo: MemoryRepository
    conn: asyncpg.Connection
    state: AppState
    owner: UUID
    request: SubagentTurnRequest

    async def call(self, request: SubagentTurnRequest | None = None) -> Any:
        return await handle_subagent_study_turn(request or self.request, self.repo.pool, self.state, self.owner)


@pytest_asyncio.fixture
async def case(database_repo: tuple[MemoryRepository, asyncpg.Connection]) -> StudyCase:
    repo, conn = database_repo
    owner = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    task_id = UUID(
        await repo.create_task_record(
            owner, CreateTaskArgs(title="Сети", category="study_exam", scheduled_at_iso="2026-11-05T00:00:00Z")
        )
    )
    await conn.execute(
        "UPDATE tasks_state_machine SET status='in_progress',active_interaction_id='tutor-1' WHERE id=$1", task_id
    )
    state = AppState()
    state.db_pool = repo.pool
    state.settings = Settings(_env_file=None, gemini_api_key="test")
    state.genai_client = FakeLLMClient([completed("tutor-2", REPORT)])
    return StudyCase(
        repo,
        conn,
        state,
        owner,
        SubagentTurnRequest(task_id=task_id, subagent_interaction_id="tutor-1", user_answer="BGP"),
    )


async def unchanged(case: StudyCase) -> None:
    row = await case.conn.fetchrow(
        "SELECT status::text,active_interaction_id,subagent_result_summary FROM tasks_state_machine WHERE id=$1",
        case.request.task_id,
    )
    assert row["status"] == "in_progress" and row["active_interaction_id"] == "tutor-1"
    assert row["subagent_result_summary"] is None


@pytest.mark.parametrize("first_finish,second_finish", [(False, False), (False, True), (True, False), (True, True)])
async def test_parallel_answers_and_finish_requests_use_one_model_call(
    case: StudyCase,
    monkeypatch: pytest.MonkeyPatch,
    first_finish: bool,
    second_finish: bool,
) -> None:
    entered, release = asyncio.Event(), asyncio.Event()
    create, calls = case.state.genai_client.create, 0

    async def blocked(**kwargs: Any) -> Any:
        nonlocal calls
        calls += 1
        entered.set()
        await release.wait()
        return await create(**kwargs)

    monkeypatch.setattr(case.state.genai_client, "create", blocked)
    first_req = case.request.model_copy(update={"finish_sprint": first_finish})
    task = asyncio.create_task(case.call(first_req))
    try:
        await asyncio.wait_for(entered.wait(), 2)
        with pytest.raises(HTTPException) as conflict:
            await case.call(case.request.model_copy(update={"finish_sprint": second_finish}))
        assert conflict.value.status_code == 409 and calls == 1
        release.set()
        result = await asyncio.wait_for(task, 2)
        assert result.is_completed is first_finish
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)
    with pytest.raises(HTTPException) as stale:
        await case.call(first_req)
    assert stale.value.status_code == 403 and calls == 1


@pytest.mark.parametrize("finish", [False, True])
async def test_rescheduling_during_model_call_is_preserved_and_prevents_false_success(
    case: StudyCase,
    monkeypatch: pytest.MonkeyPatch,
    finish: bool,
) -> None:
    create = case.state.genai_client.create

    async def reschedule_during_response(**kwargs: Any) -> Any:
        # This must complete while the tutor advisory lock is held; no task row lock blocks the user.
        await asyncio.wait_for(case.repo.reschedule_task_record(case.owner, reschedule(str(case.request.task_id))), 2)
        return await create(**kwargs)

    monkeypatch.setattr(case.state.genai_client, "create", reschedule_during_response)
    with pytest.raises(HTTPException) as conflict:
        await case.call(case.request.model_copy(update={"finish_sprint": finish}))
    assert conflict.value.status_code == 409
    row = await case.conn.fetchrow(
        "SELECT status::text,active_interaction_id,subagent_result_summary,fallback_action FROM tasks_state_machine WHERE id=$1",
        case.request.task_id,
    )
    assert row["status"] == "snoozed" and row["active_interaction_id"] == "tutor-1"
    assert row["subagent_result_summary"] is None and row["fallback_action"] == "15 минут BGP"


@pytest.mark.parametrize("change", ["completed", "replaced", "deleted"])
async def test_changed_or_deleted_task_cannot_be_finished_by_old_response(
    case: StudyCase, monkeypatch: pytest.MonkeyPatch, change: str
) -> None:
    create = case.state.genai_client.create

    async def change_state(**kwargs: Any) -> Any:
        if change == "deleted":
            await case.conn.execute("DELETE FROM tasks_state_machine WHERE id=$1", case.request.task_id)
        elif change == "replaced":
            await case.conn.execute(
                "UPDATE tasks_state_machine SET active_interaction_id='replacement-session' WHERE id=$1",
                case.request.task_id,
            )
        else:
            await case.conn.execute(
                "UPDATE tasks_state_machine SET status='completed' WHERE id=$1", case.request.task_id
            )
        return await create(**kwargs)

    monkeypatch.setattr(case.state.genai_client, "create", change_state)
    with pytest.raises(HTTPException) as conflict:
        await case.call(case.request.model_copy(update={"finish_sprint": True}))
    assert conflict.value.status_code == 409
    row = await case.conn.fetchrow(
        "SELECT status::text,active_interaction_id,subagent_result_summary FROM tasks_state_machine WHERE id=$1",
        case.request.task_id,
    )
    if change == "deleted":
        assert row is None
    else:
        assert row["active_interaction_id"] == ("replacement-session" if change == "replaced" else "tutor-1")
        assert row["subagent_result_summary"] is None


async def test_unrelated_task_can_continue_while_first_task_is_busy(
    case: StudyCase, monkeypatch: pytest.MonkeyPatch
) -> None:
    other_id = await case.repo.create_task_record(
        case.owner, CreateTaskArgs(title="Другая тема", category="study_exam", scheduled_at_iso="2026-11-05T00:00:00Z")
    )
    await case.conn.execute(
        "UPDATE tasks_state_machine SET status='in_progress',active_interaction_id='other-1' WHERE id=$1::uuid",
        other_id,
    )
    case.state.genai_client = FakeLLMClient(
        [completed("other-2", "Other answer"), completed("tutor-2", "First answer")]
    )
    entered, release = asyncio.Event(), asyncio.Event()
    create = case.state.genai_client.create

    async def blocked(**kwargs: Any) -> Any:
        if kwargs["previous_interaction_id"] == "tutor-1":
            entered.set()
            await release.wait()
        return await create(**kwargs)

    monkeypatch.setattr(case.state.genai_client, "create", blocked)
    task = asyncio.create_task(case.call())
    try:
        await asyncio.wait_for(entered.wait(), 2)
        other_request = case.request.model_copy(
            update={"task_id": UUID(other_id), "subagent_interaction_id": "other-1"}
        )
        assert (await asyncio.wait_for(case.call(other_request), 2)).subagent_interaction_id == "other-2"
        release.set()
        assert (await asyncio.wait_for(task, 2)).subagent_interaction_id == "tutor-2"
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)


@pytest.mark.parametrize("timeout", [False, True])
async def test_timeout_or_cancellation_releases_lock_and_keeps_session_retryable(
    case: StudyCase, monkeypatch: pytest.MonkeyPatch, timeout: bool
) -> None:
    case.state.settings.study_timeout_seconds = 1
    entered = asyncio.Event()

    async def blocked(**kwargs: Any) -> Any:
        entered.set()
        await asyncio.Event().wait()

    monkeypatch.setattr(case.state.genai_client, "create", blocked)
    task = asyncio.create_task(case.call())
    try:
        await asyncio.wait_for(entered.wait(), 2)
        if timeout:
            with pytest.raises(HTTPException) as deadline:
                await task
            assert deadline.value.status_code == 504
        else:
            task.cancel()
            with pytest.raises(asyncio.CancelledError):
                await task
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)
    await unchanged(case)
    case.state.genai_client = FakeLLMClient([completed("tutor-2", "Retry")])
    assert (await case.call()).subagent_interaction_id == "tutor-2"


async def test_failed_database_write_rolls_back_and_releases_lock(case: StudyCase) -> None:
    await case.conn.execute("""
        CREATE FUNCTION reject_study_write() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN IF NEW.active_interaction_id='tutor-2' THEN RAISE EXCEPTION 'test failure'; END IF; RETURN NEW; END $$;
        CREATE TRIGGER reject_study_write BEFORE UPDATE ON tasks_state_machine
        FOR EACH ROW EXECUTE FUNCTION reject_study_write();
    """)
    with pytest.raises(asyncpg.RaiseError):
        await case.call()
    await unchanged(case)
    await case.conn.execute("DROP TRIGGER reject_study_write ON tasks_state_machine")
    case.state.genai_client = FakeLLMClient([completed("tutor-2", "Retry")])
    assert (await case.call()).subagent_interaction_id == "tutor-2"
