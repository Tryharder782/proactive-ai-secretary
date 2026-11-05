"""B-23 owned task start, committed publication and strict final reports on PostgreSQL."""

import asyncio
import json
import os
from typing import Any
from uuid import uuid4

import asyncpg
import httpx
import pytest

from app.config import Settings
from app.db.pool import init_connection
from app.db.repository import MemoryRepository
from app.main import create_app
from app.schemas.persona import UserPersonaState
from app.services.tools import ToolContext, ToolOutcome, dispatch
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed
from tests.test_repository_integration import reschedule
from tests.test_study_concurrency import REPORT, StudyCase, unchanged
from tests.test_study_concurrency import case as case

pytestmark = pytest.mark.integration


async def test_start_reuses_one_connection_for_authorization_materials_and_publication(
    case: StudyCase, database: tuple[asyncpg.Connection, str]
) -> None:
    pool = await asyncpg.create_pool(
        os.environ["TEST_DATABASE_URL"], database=database[1], min_size=1, max_size=1, init=init_connection
    )
    try:
        case.repo, case.state.db_pool = MemoryRepository(pool), pool
        await reset_start(case)
        assert not (await asyncio.wait_for(start(case), 2)).is_error
    finally:
        await pool.close()


def profile() -> UserPersonaState:
    return UserPersonaState(identity_summary={}, priority_matrix={}, energy_and_procrastination_patterns={})


async def start(case: StudyCase, task_id: str | None = None) -> ToolOutcome:
    return await dispatch(
        "spawn_study_subagent",
        {"task_id": task_id or str(case.request.task_id), "topic": "BGP"},
        ToolContext(case.owner, profile(), case.repo, case.state),
    )


def assert_no_start(result: ToolOutcome) -> None:
    assert result.is_error and result.action is None and result.subagent_session is None
    assert result.alarm_directive is None and result.background_jobs == []


async def reset_start(case: StudyCase, status: str = "pending") -> None:
    await case.conn.execute(
        "UPDATE tasks_state_machine SET status=$2::task_status,active_interaction_id=NULL WHERE id=$1",
        case.request.task_id,
        status,
    )
    case.state.genai_client = FakeLLMClient([completed("tutor-start", "Первый вопрос")])


@pytest.mark.parametrize(
    "defect",
    [
        "missing",
        "foreign",
        "routine",
        "life",
        "project",
        "completed",
        "failed_abandoned",
        "delegated",
        "in_progress",
        "invalid_uuid",
    ],
)
async def test_ineligible_start_never_calls_model(case: StudyCase, defect: str) -> None:
    await reset_start(case)
    task_id = str(case.request.task_id)
    if defect == "missing":
        task_id = str(uuid4())
    elif defect == "foreign":
        other = await case.conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
        await case.conn.execute("UPDATE tasks_state_machine SET user_id=$2 WHERE id=$1", case.request.task_id, other)
    elif defect in {"routine", "life", "project"}:
        await case.conn.execute(
            "UPDATE tasks_state_machine SET category=$2::task_category WHERE id=$1",
            case.request.task_id,
            "study_routine" if defect == "routine" else defect,
        )
    elif defect == "invalid_uuid":
        task_id = "not-a-uuid"
    else:
        await case.conn.execute(
            "UPDATE tasks_state_machine SET status=$2::task_status WHERE id=$1", case.request.task_id, defect
        )
    assert_no_start(await start(case, task_id))
    assert case.state.genai_client.requests == []


@pytest.mark.parametrize("status", ["pending", "snoozed"])
async def test_successful_start_is_committed_and_can_continue(case: StudyCase, status: str) -> None:
    await reset_start(case, status)
    result = await start(case)
    assert not result.is_error and result.subagent_session.opening_question == "Первый вопрос"
    row = await case.conn.fetchrow(
        "SELECT status::text,active_interaction_id FROM tasks_state_machine WHERE id=$1", case.request.task_id
    )
    assert dict(row) == {"status": "in_progress", "active_interaction_id": "tutor-start"}
    assert case.state.genai_client.requests[0]["previous_interaction_id"] is None
    case.state.genai_client = FakeLLMClient([completed("tutor-next", "Следующий вопрос")])
    continued = await case.call(case.request.model_copy(update={"subagent_interaction_id": "tutor-start"}))
    assert continued.subagent_interaction_id == "tutor-next" and not continued.is_completed


@pytest.mark.parametrize(
    "change", ["deleted", "completed", "rescheduled", "same_status_rescheduled", "replaced", "category", "owner"]
)
async def test_task_changes_during_start_do_not_publish_session(
    case: StudyCase, monkeypatch: pytest.MonkeyPatch, change: str
) -> None:
    await reset_start(case, "snoozed" if change == "same_status_rescheduled" else "pending")
    create = case.state.genai_client.create

    async def changed(**kwargs: Any) -> Any:
        task_id = case.request.task_id
        if change == "deleted":
            await case.conn.execute("DELETE FROM tasks_state_machine WHERE id=$1", task_id)
        elif change in {"rescheduled", "same_status_rescheduled"}:
            await asyncio.wait_for(case.repo.reschedule_task_record(case.owner, reschedule(str(task_id))), 1)
        elif change == "completed":
            await case.conn.execute("UPDATE tasks_state_machine SET status='completed' WHERE id=$1", task_id)
        elif change == "replaced":
            await case.conn.execute(
                "UPDATE tasks_state_machine SET active_interaction_id='replacement' WHERE id=$1", task_id
            )
        elif change == "category":
            await case.conn.execute("UPDATE tasks_state_machine SET category='study_routine' WHERE id=$1", task_id)
        else:
            other = await case.conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
            await case.conn.execute("UPDATE tasks_state_machine SET user_id=$2 WHERE id=$1", task_id, other)
        return await create(**kwargs)

    monkeypatch.setattr(case.state.genai_client, "create", changed)
    assert_no_start(await start(case))
    row = await case.conn.fetchrow(
        "SELECT status::text,active_interaction_id FROM tasks_state_machine WHERE id=$1", case.request.task_id
    )
    if change == "deleted":
        assert row is None
    else:
        assert row["active_interaction_id"] == ("replacement" if change == "replaced" else None)
        assert row["status"] != "in_progress"


async def test_concurrent_starts_only_call_model_once(case: StudyCase, monkeypatch: pytest.MonkeyPatch) -> None:
    await reset_start(case)
    entered, release = asyncio.Event(), asyncio.Event()
    create = case.state.genai_client.create

    async def blocked(**kwargs: Any) -> Any:
        entered.set()
        await release.wait()
        return await create(**kwargs)

    monkeypatch.setattr(case.state.genai_client, "create", blocked)
    first = asyncio.create_task(start(case))
    try:
        await asyncio.wait_for(entered.wait(), 1)
        assert_no_start(await start(case))
    finally:
        release.set()
        result = await first
    assert not result.is_error and len(case.state.genai_client.requests) == 1
    assert_no_start(await start(case))
    assert len(case.state.genai_client.requests) == 1


@pytest.mark.parametrize("timeout", [False, True])
async def test_start_timeout_or_cancellation_keeps_task_retryable(
    case: StudyCase, monkeypatch: pytest.MonkeyPatch, timeout: bool
) -> None:
    await reset_start(case)
    case.state.settings.study_timeout_seconds = 0.1 if timeout else 10
    entered = asyncio.Event()

    async def blocked(**kwargs: Any) -> Any:
        entered.set()
        await asyncio.Event().wait()

    with monkeypatch.context() as patch:
        patch.setattr(case.state.genai_client, "create", blocked)
        first = asyncio.create_task(start(case))
        try:
            await asyncio.wait_for(entered.wait(), 1)
            if timeout:
                assert_no_start(await first)
            else:
                first.cancel()
                with pytest.raises(asyncio.CancelledError):
                    await first
        finally:
            if not first.done():
                first.cancel()
            await asyncio.gather(first, return_exceptions=True)
    assert not (await start(case)).is_error


@pytest.mark.parametrize("finish", [False, True])
async def test_deferred_commit_failure_cannot_return_success(case: StudyCase, finish: bool) -> None:
    if not finish:
        await reset_start(case)
    await case.conn.execute("""
        CREATE FUNCTION reject_study_commit() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN RAISE EXCEPTION 'private commit failure'; END $$;
        CREATE CONSTRAINT TRIGGER reject_study_commit AFTER UPDATE ON tasks_state_machine
        DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_study_commit();
    """)
    if finish:
        response = await turn_http(case, True)
        assert response.status_code == 500 and "is_completed" not in response.text
        await unchanged(case)
    else:
        assert_no_start(await start(case))
        row = await case.conn.fetchrow(
            "SELECT status::text,active_interaction_id FROM tasks_state_machine WHERE id=$1", case.request.task_id
        )
        assert dict(row) == {"status": "pending", "active_interaction_id": None}


async def turn_http(case: StudyCase, finish: bool) -> httpx.Response:
    case.state.settings = Settings(_env_file=None, gemini_api_key="test", device_tokens={case.owner: ["device"]})
    app = create_app()
    app.state.runtime = case.state
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app, raise_app_exceptions=False), base_url="http://test"
    ) as client:
        return await client.post(
            "/api/v1/subagent/study-turn",
            headers={"Authorization": "Bearer device"},
            json={**case.request.model_dump(mode="json"), "finish_sprint": finish},
        )


@pytest.mark.parametrize(
    "text,status",
    [
        ("invalid JSON", "completed"),
        ("[]", "completed"),
        ('{"mastery_score":80}', "completed"),
        (REPORT, "incomplete"),
        ("", "completed"),
    ],
)
async def test_invalid_finish_leaves_database_and_current_session_intact(
    case: StudyCase, text: str, status: str
) -> None:
    reply = completed("tutor-invalid", text)
    reply["status"] = status
    case.state.genai_client = FakeLLMClient([reply])
    response = await turn_http(case, True)
    assert response.status_code == 502 and set(response.json()) == {"detail"}
    await unchanged(case)
    case.state.genai_client = FakeLLMClient([completed("tutor-finish", REPORT)])
    retried = await turn_http(case, True)
    assert retried.status_code == 200 and retried.json()["is_completed"] is True
    row = await case.conn.fetchrow(
        "SELECT status::text,active_interaction_id,subagent_result_summary FROM tasks_state_machine WHERE id=$1",
        case.request.task_id,
    )
    assert row["status"] == "completed" and row["active_interaction_id"] is None
    assert json.loads(row["subagent_result_summary"]) == json.loads(REPORT)
