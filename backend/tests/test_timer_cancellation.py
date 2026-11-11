"""P-16: exact owner-scoped completion, ambiguity, retries, REST effects and receipt ordering."""

import asyncio
import json
from unittest.mock import AsyncMock
from uuid import UUID, uuid4

import httpx
import pytest
from google.genai import types

from app.api import timers
from app.api.live import LiveToolQueue
from app.api.contracts import TimerCancellation
from app.services.tools import dispatch, ToolOutcome
from tests.fakes import FakeLLMClient
from tests.test_interactions import TASK_ID, USER_ID, completed, post_tool_turn
from tests.test_interactions import persona as persona, state as state, tool_app as tool_app
from tests.test_tools import ctx as ctx
from tests.test_live import setup_live as setup_live, run_bridge, tool_message, FakeLiveSession, FakePhone


@pytest.mark.integration
async def test_exact_cancel_is_owner_scoped_idempotent_and_excludes_study(database_repo, ctx):
    repo, conn = database_repo
    ctx.repo = repo
    ctx.user_id = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    other = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    ids = []
    for label in ("Чай", "Яйца"):
        result = await dispatch("create_task", {"title": label, "kind": "timer", "timer_seconds": 30, "category": "life"}, ctx)
        ids.append(result.payload["task_id"])
    study = await conn.fetchval("""INSERT INTO tasks_state_machine(user_id,title,category,scheduled_at)
        VALUES ($1,'Учёба','study_exam',now()) RETURNING id::text""", ctx.user_id)
    ambiguous = await dispatch("cancel_timer", {}, ctx)
    assert ambiguous.is_error and ambiguous.payload["error"] == "ambiguous_timer"
    assert {x["id"] for x in ambiguous.payload["candidates"]} == set(ids)
    for owner, identifier in ((other, ids[0]), (ctx.user_id, study), (ctx.user_id, str(uuid4()))):
        assert (await repo.finish_timer(owner, identifier))["error"] == "timer_not_found"
    early = await repo.finish_timer(ctx.user_id, ids[0], "elapsed")
    assert early["error"] == "timer_not_due"
    outcomes = await asyncio.gather(*(repo.finish_timer(ctx.user_id, ids[0]) for _ in range(2)))
    assert {item["already_finished"] for item in outcomes} == {True, False}
    assert all(item["end_reason"] == "cancelled" for item in outcomes)
    repeated = await repo.finish_timer(ctx.user_id, ids[0], "elapsed")
    assert repeated["end_reason"] == "cancelled"
    entries = json.loads(await conn.fetchval("SELECT get_active_tasks_slice($1,now())::text", ctx.user_id))
    assert ids[0] not in {item["id"] for item in entries}
    assert ids[1] in {item["id"] for item in entries} and study in {item["id"] for item in entries}
    sole = await dispatch("cancel_timer", {}, ctx)
    assert str(sole.timer_cancellation.task_id) == ids[1]
    assert await conn.fetchval("SELECT status::text FROM tasks_state_machine WHERE id=$1", UUID(study)) == "pending"


@pytest.mark.integration
async def test_expiry_stop_retains_terminal_outcome(database_repo, ctx):
    repo, conn = database_repo
    ctx.repo = repo
    ctx.user_id = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    result = await dispatch("create_task", {"title": "Чай", "kind": "timer", "timer_seconds": 1, "category": "life"}, ctx)
    task = result.payload["task_id"]
    await conn.execute("UPDATE tasks_state_machine SET scheduled_at=now()-interval '1 second' WHERE id=$1", UUID(task))
    expired = await repo.finish_timer(ctx.user_id, task, "elapsed")
    cancelled = await repo.finish_timer(ctx.user_id, task)
    assert expired["end_reason"] == cancelled["end_reason"] == "elapsed"
    assert cancelled["already_finished"]


@pytest.mark.parametrize("reminder,status", [("cancelled", "confirmed"), ("failed", "failed"), ("armed", "unconfirmed")])
async def test_cancellation_requires_the_correct_receipt_kind(reminder, status):
    phone = FakePhone([])
    phone.receipt_enabled = False
    queue = LiveToolQueue(FakeLiveSession([], []), phone, None, [])
    queue.receipts_supported = True
    outcome = ToolOutcome({"status": "server_stopped"}, timer_cancellation=TimerCancellation(task_id=TASK_ID, end_reason="cancelled"))
    pending = asyncio.create_task(queue.notify_device(types.FunctionCall(id="stop", name="cancel_timer"), outcome))
    await asyncio.sleep(0)
    assert not pending.done()
    queue.receive_receipt({"type": "device_result", "call_id": "stop", "reminder_status": reminder, "clock_status": "not_requested"})
    assert (await pending)["status"] == status


async def test_rest_cancellation_returns_typed_effect_without_arming_an_alarm(state, tool_app):
    app, repo = tool_app
    repo.finish_timer = AsyncMock(return_value={"status": "server_stopped", "task_id": TASK_ID, "end_reason": "cancelled"})
    state.genai_client = FakeLLMClient([
        {"id": "cancel-1", "status": "requires_action", "steps": [
            {"type": "function_call", "id": "stop-1", "name": "cancel_timer", "arguments": {"task_id": TASK_ID}}]},
        completed("cancel-2"),
    ])
    response = await post_tool_turn(app)
    assert response.status_code == 200
    assert response.json()["timer_cancellations"] == [{"task_id": TASK_ID, "end_reason": "cancelled"}]
    assert not response.json()["alarm_directives"]
    repo.finish_timer.assert_awaited_once_with(USER_ID, TASK_ID)


async def test_stop_endpoint_auth_scope_and_response(state, tool_app, monkeypatch):
    app, repo = tool_app
    monkeypatch.setattr(timers, "MemoryRepository", lambda _: repo)
    repo.finish_timer = AsyncMock(return_value={"status": "server_stopped", "task_id": TASK_ID, "end_reason": "elapsed"})
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as http:
        path = f"/api/v1/timers/{TASK_ID}/stop"
        assert (await http.post(path, json={})).status_code == 401
        response = await http.post(path, json={"reason": "elapsed"}, headers={"Authorization": "Bearer test-device-token"})
        assert response.json() == {"task_id": TASK_ID, "end_reason": "elapsed"}
        repo.finish_timer.assert_awaited_once_with(USER_ID, TASK_ID, "elapsed")
        repo.finish_timer.return_value = {"error": "timer_not_found"}
        assert (await http.post(path, json={}, headers={"Authorization": "Bearer test-device-token"})).status_code == 404


async def test_live_cancellation_waits_for_device_receipt(setup_live):
    _, phone, repo, _ = setup_live
    repo.finish_timer = AsyncMock(return_value={"status": "server_stopped", "task_id": TASK_ID, "end_reason": "cancelled"})
    original = phone.send_json

    async def send(frame):
        if frame.get("name") == "cancel_timer":
            enabled, phone.receipt_enabled = phone.receipt_enabled, False
            await original(frame)
            phone.receipt_enabled = enabled
            phone.incoming.put_nowait({"type": "websocket.receive", "text": json.dumps({
                "type": "device_result", "call_id": frame["call_id"], "reminder_status": "cancelled", "clock_status": "not_requested"})})
        else:
            await original(frame)

    phone.send_json = send
    message = tool_message("cancel_timer", "cancel-live", {"task_id": TASK_ID})
    session = await run_bridge(setup_live, [[message, message], []])
    assert session.responses[0][0].response["device_execution"]["reminder_status"] == "cancelled"
    frame = next(frame for frame in phone.json if frame.get("name") == "cancel_timer")
    assert frame["result"]["timer_cancellation"] == TimerCancellation(task_id=TASK_ID, end_reason="cancelled").model_dump(mode="json")
    repo.finish_timer.assert_awaited_once()
