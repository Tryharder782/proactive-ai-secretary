"""B-18: provider cancellation before/during/after dispatch without false rollback claims."""

import asyncio
from collections.abc import AsyncIterator
from typing import Any
from unittest.mock import AsyncMock
from zoneinfo import ZoneInfo

import pytest
from google.genai import types

from app.api import live
from tests.test_interactions import USER_ID, completed
from tests.test_live import FakeLiveClient, FakeLiveSession, run_bridge, tool_message
from tests.test_live import persona as persona
from tests.test_live import setup_live as setup_live
from tests.test_live import state as state
from tests.test_questions import BlockingLLMClient
from tests.test_tools import ARGS


class ControlledSession(FakeLiveSession):
    def __init__(self, events: list) -> None:
        super().__init__([], events)
        self.messages: asyncio.Queue[dict | None] = asyncio.Queue()
        self.responded = asyncio.Event()
        self.ended = False

    async def receive(self) -> AsyncIterator[types.LiveServerMessage]:
        if self.ended:
            return
        try:
            while True:
                raw = await self.messages.get()
                if raw is None:
                    self.ended = True
                    return
                message = types.LiveServerMessage.model_validate(raw)
                yield message
                if message.server_content and message.server_content.turn_complete:
                    return
        except asyncio.CancelledError:
            self.receive_cancelled = True
            raise

    async def send_tool_response(self, *, function_responses: list[types.FunctionResponse]) -> None:
        await super().send_tool_response(function_responses=function_responses)
        self.responded.set()


def cancellation(*ids: str) -> dict:
    return {"tool_call_cancellation": {"ids": list(ids)}}


@pytest.mark.parametrize("order", ["before", "after", "same_frame"])
async def test_cancelled_pending_call_never_executes_or_confirms_success(setup_live: tuple, order: str) -> None:
    _, phone, repo, _ = setup_live
    call, cancel = tool_message("create_task", "cancel-me", ARGS["create_task"]), cancellation("cancel-me")
    frames = [cancel, call] if order == "before" else [call, cancel] if order == "after" else [{**call, **cancel}]
    session = await run_bridge(setup_live, [frames, []])
    repo.create_task_record.assert_not_awaited()
    assert session.responses == []
    assert not any(frame["type"] == "tool_result" for frame in phone.json)
    notice = next(frame for frame in phone.json if frame["type"] == "tool_cancelled")
    assert notice["calls"] == [{"call_id": "cancel-me", "execution_state": "not_started"}]


async def test_cancellation_is_received_while_dispatch_is_running_and_stops_remaining_batch(
    setup_live: tuple,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    runtime, phone, repo, events = setup_live
    session = ControlledSession(events)
    runtime.genai_client = FakeLiveClient(session)
    started, release, cancelled_seen = asyncio.Event(), asyncio.Event(), asyncio.Event()
    original_send = phone.send_json

    async def send(frame: dict) -> None:
        await original_send(frame)
        if frame["type"] == "tool_cancelled":
            cancelled_seen.set()

    async def committed(*args: Any) -> dict:
        started.set()
        await release.wait()
        events.append(("db_committed", "running"))
        return {"snooze_count": 1}

    monkeypatch.setattr(phone, "send_json", send)
    repo.reschedule_task_record.side_effect = committed
    batch = tool_message("reschedule_task", "running", ARGS["reschedule_task"])
    batch["tool_call"]["function_calls"] += tool_message("create_task", "pending", ARGS["create_task"])["tool_call"][
        "function_calls"
    ]
    task = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, runtime))
    try:
        session.messages.put_nowait(batch)
        await asyncio.wait_for(started.wait(), 1)
        session.messages.put_nowait(
            {
                **cancellation("running", "pending"),
                "server_content": {
                    "model_turn": {"parts": [{"inline_data": {"data": b"audio", "mime_type": "audio/pcm;rate=24000"}}]}
                },
            }
        )
        await asyncio.wait_for(cancelled_seen.wait(), 1)
        assert phone.audio == [b"audio"]  # The receiver is not blocked by the database operation.
        assert not any(frame["type"] == "tool_result" for frame in phone.json)
        release.set()
        session.messages.put_nowait(None)
        await asyncio.wait_for(task, 2)
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)
    repo.reschedule_task_record.assert_awaited_once()
    repo.create_task_record.assert_not_awaited()
    assert session.responses == []  # No late function response for a cancelled id.
    notice = next(frame for frame in phone.json if frame["type"] == "tool_cancelled")
    assert [call["execution_state"] for call in notice["calls"]] == ["running", "not_started"]
    result = next(frame for frame in phone.json if frame["type"] == "tool_result")
    assert result["call_id"] == "running" and result["ok"] and result["cancel_requested"]
    assert ("db_committed", "running") in events


async def test_cancel_after_commit_does_not_undo_or_reexecute_a_replayed_call(
    setup_live: tuple, monkeypatch: pytest.MonkeyPatch
) -> None:
    runtime, phone, repo, events = setup_live
    session = ControlledSession(events)
    runtime.genai_client = FakeLiveClient(session)
    notice_seen = asyncio.Event()
    original_send = phone.send_json

    async def send(frame: dict) -> None:
        await original_send(frame)
        if frame["type"] == "tool_cancelled":
            notice_seen.set()

    monkeypatch.setattr(phone, "send_json", send)
    call = tool_message("reschedule_task", "committed", ARGS["reschedule_task"])
    task = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, runtime))
    try:
        session.messages.put_nowait(call)
        await asyncio.wait_for(session.responded.wait(), 1)
        session.messages.put_nowait(cancellation("committed"))
        await asyncio.wait_for(notice_seen.wait(), 1)
        session.messages.put_nowait(call)
        session.messages.put_nowait(None)
        await asyncio.wait_for(task, 2)
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)
    repo.reschedule_task_record.assert_awaited_once()
    assert len(session.responses) == 1
    results = [frame for frame in phone.json if frame["type"] == "tool_result"]
    assert len(results) == 1 and results[0]["ok"]
    notice = next(frame for frame in phone.json if frame["type"] == "tool_cancelled")
    assert notice["calls"] == [{"call_id": "committed", "execution_state": "finished"}]


async def test_audio_interruption_alone_does_not_cancel_a_command(setup_live: tuple) -> None:
    _, phone, repo, _ = setup_live
    await run_bridge(
        setup_live,
        [[tool_message("create_task", "valid", ARGS["create_task"]), {"server_content": {"interrupted": True}}], []],
    )
    repo.create_task_record.assert_awaited_once()
    assert any(frame.get("interrupted") for frame in phone.json)
    assert next(frame for frame in phone.json if frame["type"] == "tool_result")["ok"]


async def test_unknown_cancelled_ids_do_not_cancel_other_commands(setup_live: tuple) -> None:
    _, _, repo, _ = setup_live
    session = await run_bridge(
        setup_live, [[cancellation("other"), tool_message("create_task", "valid", ARGS["create_task"])], []]
    )
    repo.create_task_record.assert_awaited_once()
    assert session.responses[0][0].id == "valid"


async def test_queued_duplicates_do_not_spend_another_round(setup_live: tuple) -> None:
    runtime, _, repo, _ = setup_live
    runtime.settings.max_tool_rounds = 1
    call = tool_message("create_task", "duplicate", ARGS["create_task"])
    session = await run_bridge(setup_live, [[call, call], []])
    repo.create_task_record.assert_awaited_once()
    assert len(session.responses) == 2
    assert all("error" not in response[0].response for response in session.responses)


async def test_disconnect_cleans_up_a_running_dispatch_without_false_confirmation(setup_live: tuple) -> None:
    runtime, phone, repo, events = setup_live
    session = ControlledSession(events)
    runtime.genai_client = FakeLiveClient(session)
    started, stopped = asyncio.Event(), asyncio.Event()

    async def blocked(*args: Any) -> dict:
        started.set()
        try:
            await asyncio.Event().wait()
        finally:
            stopped.set()

    repo.reschedule_task_record.side_effect = blocked
    task = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, runtime))
    try:
        session.messages.put_nowait(tool_message("reschedule_task", "running", ARGS["reschedule_task"]))
        await asyncio.wait_for(started.wait(), 1)
        phone.incoming.put_nowait({"type": "websocket.disconnect"})
        await asyncio.wait_for(task, 1)
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)
    assert stopped.is_set() and session.receive_cancelled and runtime.genai_client.closed
    assert not any(frame["type"] == "tool_result" for frame in phone.json)


async def test_interrupting_readonly_question_cancels_stale_work_and_runs_followup_question(
    setup_live: tuple,
) -> None:
    runtime, phone, repo, events = setup_live
    repo.get_question_timezone = AsyncMock(return_value=ZoneInfo("Asia/Tokyo"))
    session = ControlledSession(events)
    client = FakeLiveClient(session)
    llm = BlockingLLMClient([completed("q-1", "Старый ответ"), completed("q-2", "Новый ответ")], block_on_call=1)
    client.aio.interactions = llm
    client.aio.models = llm.aio.models
    runtime.genai_client = client
    task = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, runtime))
    try:
        session.messages.put_nowait(tool_message("answer_question", "q-call-1", {"question": "Первый вопрос?"}))
        await asyncio.wait_for(llm.started.wait(), 1)
        session.messages.put_nowait(cancellation("q-call-1"))
        session.messages.put_nowait(tool_message("answer_question", "q-call-2", {"question": "Второй вопрос?"}))
        await asyncio.wait_for(session.responded.wait(), 1)
        session.messages.put_nowait({"server_content": {"turn_complete": True}})
        phone.incoming.put_nowait({"type": "websocket.disconnect"})
        await asyncio.wait_for(task, 1)
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)

    assert llm.cancelled.is_set()
    cancelled_frames = [frame for frame in phone.json if frame["type"] == "tool_cancelled"]
    assert any({"call_id": "q-call-1", "execution_state": "running"} in frame["calls"] for frame in cancelled_frames)
    assert any("q-call-1" in frame.get("readonly_aborted_ids", []) for frame in cancelled_frames)
    tool_results = [frame for frame in phone.json if frame["type"] == "tool_result"]
    assert [frame["call_id"] for frame in tool_results] == ["q-call-2"]
    assert len(session.responses) == 1
    assert session.responses[0][0].id == "q-call-2"
    assert session.responses[0][0].response["answer"] == "Новый ответ"


async def test_cancelling_readonly_question_preserves_mutation_commit_fence(setup_live: tuple) -> None:
    runtime, phone, repo, events = setup_live
    repo.get_question_timezone = AsyncMock(return_value=ZoneInfo("Asia/Tokyo"))
    session = ControlledSession(events)
    client = FakeLiveClient(session)
    llm = BlockingLLMClient([completed("q-1", "Старый ответ")], block_on_call=1)
    client.aio.interactions = llm
    client.aio.models = llm.aio.models
    runtime.genai_client = client
    mutation_started, release_mutation = asyncio.Event(), asyncio.Event()

    async def slow_reschedule(*args: Any) -> dict:
        mutation_started.set()
        await release_mutation.wait()
        return {"snooze_count": 2}

    repo.reschedule_task_record.side_effect = slow_reschedule
    task = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, runtime))
    try:
        session.messages.put_nowait(tool_message("answer_question", "q-call", {"question": "Сколько сейчас времени?"}))
        await asyncio.wait_for(llm.started.wait(), 1)
        session.messages.put_nowait(cancellation("q-call"))
        session.messages.put_nowait(tool_message("reschedule_task", "mut-call", ARGS["reschedule_task"]))
        await asyncio.wait_for(mutation_started.wait(), 1)
        session.messages.put_nowait(cancellation("mut-call"))
        release_mutation.set()
        session.messages.put_nowait({"server_content": {"turn_complete": True}})
        phone.incoming.put_nowait({"type": "websocket.disconnect"})
        await asyncio.wait_for(task, 1)
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)

    assert llm.cancelled.is_set()
    repo.reschedule_task_record.assert_awaited_once()
    tool_results = [frame for frame in phone.json if frame["type"] == "tool_result"]
    assert [frame["call_id"] for frame in tool_results] == ["mut-call"]
    assert tool_results[0]["cancel_requested"] is True
    assert not session.responses


async def test_disconnect_cancels_running_readonly_question_without_false_confirmation(setup_live: tuple) -> None:
    runtime, phone, repo, events = setup_live
    repo.get_question_timezone = AsyncMock(return_value=ZoneInfo("Asia/Tokyo"))
    session = ControlledSession(events)
    client = FakeLiveClient(session)
    llm = BlockingLLMClient([completed("q-1", "Старый ответ")], block_on_call=1)
    client.aio.interactions = llm
    client.aio.models = llm.aio.models
    runtime.genai_client = client
    task = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, runtime))
    try:
        session.messages.put_nowait(tool_message("answer_question", "q-running", {"question": "Вопрос?"}))
        await asyncio.wait_for(llm.started.wait(), 1)
        phone.incoming.put_nowait({"type": "websocket.disconnect"})
        await asyncio.wait_for(task, 1)
    finally:
        if not task.done():
            task.cancel()
        await asyncio.gather(task, return_exceptions=True)

    assert llm.cancelled.is_set()
    assert not any(frame["type"] == "tool_result" for frame in phone.json)
    assert session.receive_cancelled and runtime.genai_client.closed
