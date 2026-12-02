"""B-10: full-duplex Live transport and server-confirmed commands without API calls."""

import asyncio
import json
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from datetime import datetime, timezone
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock, Mock

import pytest
from google.genai import types

from app.api import live
from app.api.contracts import ActiveSubagentSession, AndroidAlarmDirective
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.services import tools
from app.services.diagnostics import DiagnosticsStore
from tests.test_interactions import TASK_ID, USER_ID
from tests.test_interactions import persona as persona
from tests.test_interactions import state as state
from tests.test_tools import ARGS


class FakePhone:
    def __init__(self, events: list) -> None:
        self.incoming: asyncio.Queue = asyncio.Queue()
        self.json: list[dict] = []
        self.audio: list[bytes] = []
        self.events = events
        self.close_code = None
        self.input_cancelled = False
        self.receipt_enabled = True

    async def accept(self) -> None:
        pass

    async def receive(self) -> dict:
        try:
            return await self.incoming.get()
        except asyncio.CancelledError:
            self.input_cancelled = True
            raise

    async def send_json(self, value: dict) -> None:
        json.dumps(value)  # Match the real WebSocket's JSON serialization boundary.
        self.json.append(value)
        if value["type"] == "tool_result":
            self.events.append(("device_result", value["call_id"]))
            if self.receipt_enabled and value.get("call_id"):
                self.incoming.put_nowait({"type": "websocket.receive", "text": json.dumps({
                    "type": "device_result", "call_id": value["call_id"],
                    "reminder_status": "armed", "clock_status": "not_requested",
                })})

    async def send_bytes(self, value: bytes) -> None:
        self.audio.append(value)

    async def close(self, code: int) -> None:
        self.close_code = code


class FakeLiveSession:
    def __init__(self, batches: list[list[dict]], events: list) -> None:
        self.setup_complete = SimpleNamespace()
        self.batches = [[types.LiveServerMessage.model_validate(value) for value in batch] for batch in batches]
        self.events = events
        self.responses: list[list[types.FunctionResponse]] = []
        self.send_client_content = AsyncMock()
        self.send_realtime_input = AsyncMock()
        self.receive_calls = 0
        self.waiting = asyncio.Event()
        self.receive_cancelled = False

    async def send_tool_response(self, *, function_responses: list[types.FunctionResponse]) -> None:
        self.responses.append(function_responses)
        self.events.extend(("model_result", result.id) for result in function_responses)

    async def receive(self) -> AsyncIterator[types.LiveServerMessage]:
        self.receive_calls += 1
        if self.batches:
            for message in self.batches.pop(0):
                yield message
        else:
            self.waiting.set()
            try:
                await asyncio.Event().wait()
            except asyncio.CancelledError:
                self.receive_cancelled = True
                raise


class FakeLiveClient:
    def __init__(self, session: FakeLiveSession) -> None:
        self.session = session
        self.aio = SimpleNamespace(live=self)
        self.config = None
        self.closed = False

    @asynccontextmanager
    async def connect(self, *, model: str, config: types.LiveConnectConfig) -> AsyncIterator[FakeLiveSession]:
        self.config = config
        try:
            yield self.session
        finally:
            self.closed = True


def tool_message(name: str, call_id: str, args: dict) -> dict:
    return {"tool_call": {"function_calls": [{"id": call_id, "name": name, "args": args}]}}


@pytest.fixture
def setup_live(state: AppState, persona: UserPersonaState, monkeypatch: pytest.MonkeyPatch) -> tuple:
    events = []
    phone = FakePhone(events)
    phone.incoming.put_nowait({"type": "websocket.receive", "text": '{"type":"client_capabilities","device_receipts":1}'})
    repo = Mock(
        queue_homework=AsyncMock(return_value=USER_ID),
        get_persona_and_active_slice=AsyncMock(return_value=(persona, '[{"title":"Сети"}]')),
        reschedule_task_record=AsyncMock(return_value={"snooze_count": 1}),
        create_task_record=AsyncMock(return_value=TASK_ID),
    )
    monkeypatch.setattr(live, "MemoryRepository", Mock(return_value=repo))
    return state, phone, repo, events


async def run_bridge(setup: tuple, batches: list[list[dict]]) -> FakeLiveSession:
    state, phone, _, events = setup
    session = FakeLiveSession(batches, events)
    state.genai_client = FakeLiveClient(session)
    await asyncio.wait_for(live.live_voice_negotiation_ws(phone, USER_ID, state), timeout=2)
    assert state.genai_client.closed
    return session


@pytest.mark.parametrize("languages,owner_terms", [(["ru-RU"], ["Кёто", "Kyoto"]), ([], [])])
async def test_input_asr_hints_are_scoped_to_owner_and_not_added_to_prompt(setup_live, languages, owner_terms):
    from uuid import UUID

    state, _, _, _ = setup_live
    state.settings.voice_transcription_languages = languages
    state.settings.voice_transcription_vocabulary = {
        USER_ID: owner_terms, UUID("00000000-0000-0000-0000-000000000099"): ["Other person's city"]}
    session = await run_bridge(setup_live, [[]])
    config = state.genai_client.config
    assert config.input_audio_transcription.language_codes == languages
    assert config.input_audio_transcription.custom_vocabulary == owner_terms
    assert "Кёто" not in config.system_instruction.parts[0].text
    assert "Other person's city" not in str(config)
    assert session.send_client_content.await_count == 1


@pytest.mark.parametrize("consent", ["off", "other_user", "owner"])
async def test_exact_asr_fragments_are_logged_only_for_authorized_owner(setup_live, caplog, consent):
    from uuid import UUID

    state, _, _, _ = setup_live
    state.diagnostics_store = DiagnosticsStore()
    state.settings.voice_diagnostic_users = (
        {USER_ID} if consent == "owner" else {UUID("00000000-0000-0000-0000-000000000099")} if consent == "other_user" else set()
    )
    session = await run_bridge(setup_live, [
        [{"server_content": {"input_transcription": {"text": "О", "finished": False}}},
         {"server_content": {"input_transcription": {"text": "фу."}, "turn_complete": True}}],
        [{"server_content": {"input_transcription": {"text": "Тофу", "finished": True},
                             "output_transcription": {"text": "Assistant reply"}, "turn_complete": True}}], []])
    records = list(reversed(state.diagnostics_store.recent_voice_recognitions()))
    if consent == "owner":
        assert [row["fragment"] for row in records] == ["О", "фу.", "Тофу"]
        assert [row["recognized_text"] for row in records] == ["О", "Офу.", "Тофу"]
        assert [row["provider_turn"] for row in records] == [1, 1, 2]
        assert [row["sequence"] for row in records] == [1, 2, 3]
        assert records[1]["finished"] is None and records[2]["finished"] is True
        assert len({row["connection_id"] for row in records}) == 1
        assert all(row["model"] == state.settings.model_voice_live for row in records)
    else:
        assert records == []
    assert "Офу" not in caplog.text and "Тофу" not in caplog.text
    assert session.send_client_content.await_count == 1


async def test_audio_transcripts_and_multiple_turns_keep_dynamic_state_out_of_system(setup_live: tuple) -> None:
    state, phone, _, _ = setup_live
    phone.incoming.put_nowait({"type": "websocket.receive", "bytes": b"\x00\x00"})
    phone.incoming.put_nowait({"type": "websocket.receive", "text": '{"type":"audio_stream_end"}'})
    session = await run_bridge(
        setup_live,
        [
            [
                {
                    "server_content": {
                        "model_turn": {
                            "parts": [
                                {"text": "Internal English thought", "thought": True},
                                {
                                    "inline_data": {"data": b"audio", "mime_type": "audio/pcm;rate=24000"},
                                    "text": "Ответ",
                                },
                            ]
                        },
                        "input_transcription": {"text": "Вопрос", "finished": True},
                        "turn_complete": True,
                    }
                }
            ],
            [
                {
                    "server_content": {
                        "output_transcription": {"text": "Второй ответ", "finished": True},
                        "turn_complete": True,
                    }
                }
            ],
            [],
        ],
    )
    config = state.genai_client.config
    assert "ACTIVE_TASKS_36H" not in config.system_instruction.parts[0].text
    assert "RUNTIME_STATE" not in config.system_instruction.parts[0].text
    assert config.thinking_config.include_thoughts is False
    aad = config.realtime_input_config.automatic_activity_detection
    assert aad.silence_duration_ms == 950
    assert aad.end_of_speech_sensitivity == types.EndSensitivity.END_SENSITIVITY_LOW
    assert aad.prefix_padding_ms == 100
    dynamic = session.send_client_content.await_args.kwargs
    assert dynamic["turn_complete"] is False
    assert "ACTIVE_TASKS_36H" in dynamic["turns"].parts[0].text
    assert "Сети" in dynamic["turns"].parts[0].text
    from app.schemas.tools import ORCHESTRATOR_TOOL_DECLARATIONS

    assert len(config.tools[0].function_declarations) == len(ORCHESTRATOR_TOOL_DECLARATIONS)
    assert all(declaration.behavior == types.Behavior.BLOCKING for declaration in config.tools[0].function_declarations)
    create = next(tool for tool in config.tools[0].function_declarations if tool.name == "create_task")
    assert create.parameters_json_schema["properties"]["title"]["type"] == "string"
    assert phone.audio == [b"audio"]
    assert phone.json[0]["type"] == "session_ready"
    assert phone.json[0]["protocol"] == 1
    assert 0 <= phone.json[0]["setup_ms"] < 2000
    assert {"type": "turn_state", "state": "input_ended", "source": "manual"} in phone.json
    assert sum(msg.get("state") == "complete" for msg in phone.json) == 2
    assert {msg.get("text") for msg in phone.json if msg["type"] == "transcript"} == {"Ответ", "Вопрос", "Второй ответ"}
    assert session.receive_calls == 3
    assert session.send_realtime_input.await_args_list[0].kwargs["audio"].mime_type == "audio/pcm;rate=16000"
    assert session.send_realtime_input.await_args_list[1].kwargs == {"audio_stream_end": True}
    assert phone.input_cancelled and phone.close_code == 1000
    assert phone.json[-1] == {"type": "session_end", "reason": "server_closed"}


async def test_optional_provider_activity_signals_are_forwarded_without_inventing_speech_end(setup_live: tuple) -> None:
    _, phone, _, _ = setup_live
    await run_bridge(setup_live, [[
        {"voice_activity": {"voice_activity_type": "ACTIVITY_START"}},
        {"voice_activity": {"voice_activity_type": "ACTIVITY_END"}},
    ], []])
    assert [msg for msg in phone.json if msg["type"] == "turn_state"] == [
        {"type": "turn_state", "state": "speech_start", "source": "provider"},
        {"type": "turn_state", "state": "input_ended", "source": "provider"},
    ]


async def test_missing_provider_setup_never_announces_readiness_or_starts_audio(setup_live: tuple) -> None:
    state, phone, _, events = setup_live
    session = FakeLiveSession([], events)
    session.setup_complete = None
    state.genai_client = FakeLiveClient(session)
    await asyncio.wait_for(live.live_voice_negotiation_ws(phone, USER_ID, state), timeout=2)
    assert all(msg["type"] != "session_ready" for msg in phone.json)
    assert phone.json[0]["type"] == "error"
    session.send_client_content.assert_not_awaited()
    session.send_realtime_input.assert_not_awaited()


async def test_reschedule_is_confirmed_only_after_execution_and_model_response_and_not_replayed(
    setup_live: tuple,
) -> None:
    _, phone, repo, events = setup_live

    async def committed(*args: Any) -> dict:
        events.append(("db_committed", "call-1"))
        return {"snooze_count": 1}

    repo.reschedule_task_record.side_effect = committed
    message = tool_message("reschedule_task", "call-1", ARGS["reschedule_task"])
    session = await run_bridge(setup_live, [[message, message], []])
    repo.reschedule_task_record.assert_awaited_once()
    assert events[:3] == [("db_committed", "call-1"), ("device_result", "call-1"), ("model_result", "call-1")]
    confirmed = [msg for msg in phone.json if msg["type"] == "tool_result"]
    assert all(msg["ok"] and msg["result"]["fallback_action"] == "15 минут учёбы" for msg in confirmed)
    assert session.responses[0][0].response["status"] == "rescheduled"


@pytest.mark.parametrize("kind", ["unknown", "invalid", "database"])
async def test_live_tool_errors_are_sent_to_model_and_phone_without_success(setup_live: tuple, kind: str) -> None:
    import asyncpg

    _, phone, repo, _ = setup_live
    name, args = "reschedule_task", ARGS["reschedule_task"]
    if kind == "unknown":
        name = "unknown"
    elif kind == "invalid":
        args = {}
    else:
        repo.reschedule_task_record.side_effect = asyncpg.PostgresError("internal detail")
    session = await run_bridge(setup_live, [[tool_message(name, "failed", args)], []])
    result = next(msg for msg in phone.json if msg["type"] == "tool_result")
    assert result["ok"] is False and "error" in result["result"]
    assert "alarm_directive" not in result["result"]
    assert "subagent_session" not in result["result"]
    assert "error" in session.responses[0][0].response


async def test_live_round_cap_rejects_without_executing_more_commands(setup_live: tuple) -> None:
    state, phone, repo, _ = setup_live
    state.settings.max_tool_rounds = 1
    session = await run_bridge(
        setup_live,
        [
            [
                tool_message("create_task", "first", ARGS["create_task"]),
                tool_message("create_task", "second", ARGS["create_task"]),
            ]
        ],
    )
    repo.create_task_record.assert_awaited_once()
    assert session.responses[-1][0].response["error"] == "tool_round_limit"
    assert phone.json[-1] == {"type": "session_end", "reason": "tool_round_limit"}


async def test_disconnect_cancels_receiver_and_closes_live_session(setup_live: tuple) -> None:
    state, phone, _, events = setup_live
    session = FakeLiveSession([], events)
    state.genai_client = FakeLiveClient(session)
    turn = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, state))
    await asyncio.wait_for(session.waiting.wait(), timeout=1)
    phone.incoming.put_nowait({"type": "websocket.disconnect"})
    await asyncio.wait_for(turn, timeout=1)
    assert session.receive_cancelled
    assert state.genai_client.closed


async def test_invalid_control_closes_both_pumps_without_leaking_details(setup_live: tuple) -> None:
    _, phone, _, _ = setup_live
    phone.incoming.put_nowait({"type": "websocket.receive", "text": "not json"})
    await run_bridge(setup_live, [])
    assert phone.close_code == 1011
    assert phone.json[-2]["type"] == "error"
    assert phone.json[-1] == {"type": "session_end", "reason": "error"}


async def test_live_jobs_start_once_and_are_awaited_on_disconnect(
    setup_live: tuple, monkeypatch: pytest.MonkeyPatch
) -> None:
    _, _, _, _ = setup_live
    worker = AsyncMock()
    monkeypatch.setattr(tools, "run_background_homework_worker", worker)
    message = tool_message("delegate_homework_worker", "job", ARGS["delegate_homework_worker"])
    await run_bridge(setup_live, [[message, message], []])
    worker.assert_awaited_once()


async def test_memory_result_encodes_database_uuid_and_timestamp(
    setup_live: tuple, monkeypatch: pytest.MonkeyPatch
) -> None:
    from app.services.tools import ToolOutcome

    _, phone, _, _ = setup_live
    monkeypatch.setattr(
        live,
        "dispatch",
        AsyncMock(
            return_value=ToolOutcome(
                {
                    "matches": [
                        {
                            "log_id": USER_ID,
                            "created_at": datetime(2026, 11, 4, tzinfo=timezone.utc),
                        }
                    ]
                }
            )
        ),
    )
    session = await run_bridge(setup_live, [[tool_message("search_memory", "memory", ARGS["search_memory"])], []])
    result = next(msg for msg in phone.json if msg["type"] == "tool_result")
    assert result["ok"] is True
    assert result["result"]["matches"][0]["log_id"] == str(USER_ID)
    assert session.responses[0][0].response["matches"][0]["log_id"] == str(USER_ID)


async def test_round_budget_resets_after_completed_turn(setup_live: tuple) -> None:
    state, phone, repo, _ = setup_live
    state.settings.max_tool_rounds = 1
    await run_bridge(
        setup_live,
        [
            [tool_message("create_task", "first", ARGS["create_task"]), {"server_content": {"turn_complete": True}}],
            [tool_message("create_task", "second", {**ARGS["create_task"], "title": "Проверить почту"})],
            [],
        ],
    )
    assert repo.create_task_record.await_count == 2
    assert all(msg.get("ok", True) for msg in phone.json)


def test_device_results_include_side_effects_only_on_success() -> None:
    from app.services.tools import ToolOutcome

    alarm = AndroidAlarmDirective(**ARGS["sync_android_alarm_state"], tts_audio_base64="audio")
    tutor = ActiveSubagentSession(
        subagent_interaction_id="tutor", task_id=TASK_ID, opening_question="BGP?", time_limit_min=45
    )
    outcome = ToolOutcome({"status": "ok"}, alarm_directive=alarm, subagent_session=tutor)
    frame = live.device_tool_result("test", "id", outcome)
    assert frame["result"]["alarm_directive"]["escalation_level"] == "fullscreen_lock"
    assert frame["result"]["subagent_session"]["opening_question"] == "BGP?"
    outcome.is_error = True
    frame = live.device_tool_result("test", "id", outcome)
    assert frame["ok"] is False
    assert "alarm_directive" not in frame["result"] and "subagent_session" not in frame["result"]


async def test_cancellation_cleans_up_pumps_session_and_live_job(
    setup_live: tuple, monkeypatch: pytest.MonkeyPatch
) -> None:
    state, phone, _, events = setup_live
    started, finished = asyncio.Event(), asyncio.Event()

    async def worker(*args: Any, **kwargs: Any) -> None:
        started.set()
        try:
            await asyncio.Event().wait()
        finally:
            finished.set()

    monkeypatch.setattr(tools, "run_background_homework_worker", worker)
    session = FakeLiveSession(
        [[tool_message("delegate_homework_worker", "job", ARGS["delegate_homework_worker"])]], events
    )
    state.genai_client = FakeLiveClient(session)
    task = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, state))
    try:
        await asyncio.wait_for(started.wait(), timeout=1)
    finally:
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await asyncio.wait_for(task, timeout=1)
    assert state.genai_client.closed
    assert phone.input_cancelled and session.receive_cancelled
    assert finished.is_set()


async def test_live_emits_tool_running_turn_state_when_provider_calls_tool(setup_live: tuple) -> None:
    _, phone, _, _ = setup_live
    await run_bridge(setup_live, [[tool_message("create_task", "call-1", ARGS["create_task"])], []])
    assert {"type": "turn_state", "state": "tool_running", "source": "provider"} in phone.json


async def test_live_merges_pause_split_create_task_turns_into_single_task(setup_live: tuple) -> None:
    from datetime import datetime, timedelta
    from zoneinfo import ZoneInfo

    _, phone, repo, _ = setup_live
    repo.update_task_record = AsyncMock(return_value={"status": "pending", "task_id": TASK_ID})
    tz = ZoneInfo("Asia/Tokyo")
    base_jst = (datetime.now(tz) + timedelta(days=1)).replace(hour=14, minute=0, second=0, microsecond=0)
    t_plus_10 = (base_jst + timedelta(minutes=10)).isoformat()
    t_now = (base_jst + timedelta(minutes=1)).isoformat()

    batches = [
        [
            {"server_content": {"input_transcription": {"text": "Напомни через 10 минут пойти", "finished": True}}},
            tool_message(
                "create_task",
                "call-1",
                {
                    "title": "Пойти",
                    "category": "life",
                    "scheduled_at_iso": t_plus_10,
                    "duration_min": 15,
                    "escalation_level": "soft_push",
                },
            ),
            {"server_content": {"turn_complete": True}},
        ],
        [
            {"server_content": {"input_transcription": {"text": "выкидывать мусор", "finished": True}}},
            tool_message(
                "create_task",
                "call-2",
                {
                    "title": "Выкидывать мусор",
                    "category": "life",
                    "scheduled_at_iso": t_now,
                    "duration_min": 15,
                    "escalation_level": "soft_push",
                },
            ),
            {"server_content": {"turn_complete": True}},
        ],
        [],
    ]
    await run_bridge(setup_live, batches)

    repo.create_task_record.assert_awaited_once()
    repo.update_task_record.assert_awaited_once()
    upd_args = repo.update_task_record.await_args.args[1]
    assert upd_args.task_id == TASK_ID
    assert upd_args.title == "Пойти выкидывать мусор"

    results = [msg for msg in phone.json if msg["type"] == "tool_result"]
    assert len(results) == 2
    assert results[0]["ok"] and results[1]["ok"]
    assert results[1]["result"]["status"] == "created"
    assert results[1]["result"]["task_id"] == TASK_ID
    assert results[1]["result"]["title"] == "Пойти выкидывать мусор"
    assert results[1]["result"]["scheduled_at"] == t_plus_10
    assert results[1]["result"]["merged_with_previous"] is True
    assert results[1]["result"]["deduplicated"] is True
    assert results[1]["result"]["alarm_directive"]["task_id"] == TASK_ID
    assert results[1]["result"]["alarm_directive"]["tts_kick_script"] == "Пора: Пойти выкидывать мусор"


@pytest.mark.asyncio
async def test_live_voice_forwards_locked_task_id_context(setup_live: tuple) -> None:
    state, phone, _, events = setup_live
    session = FakeLiveSession([[]], events)
    state.genai_client = FakeLiveClient(session)

    await asyncio.wait_for(
        live.live_voice_negotiation_ws(phone, USER_ID, state, locked_task_id=TASK_ID),
        timeout=2,
    )

    assert state.genai_client.closed
    session.send_client_content.assert_awaited_once()
    sent_text = session.send_client_content.await_args.kwargs["turns"].parts[0].text
    assert 'trigger="lock_screen_negotiation"' in sent_text
    assert f'<ACTIVE_LOCK_INTERVENTION task_id="{TASK_ID}">' in sent_text
    assert f'reschedule_task(task_id="{TASK_ID}"' in sent_text


async def test_live_ignores_noise_turn_without_intelligible_words_after_audio(setup_live: tuple) -> None:
    _, phone, repo, _ = setup_live
    phone.incoming.put_nowait({"type": "websocket.receive", "bytes": b"\x10\x02" * 40})
    session = await run_bridge(
        setup_live,
        [
            [
                {"voice_activity": {"voice_activity_type": "ACTIVITY_START"}},
                {"server_content": {"input_transcription": {"text": "<noise>", "finished": True}}},
                {"voice_activity": {"voice_activity_type": "ACTIVITY_END"}},
                tool_message("create_task", "noise-call", ARGS["create_task"]),
                {
                    "server_content": {
                        "model_turn": {
                            "parts": [
                                {"inline_data": {"data": b"reply-audio", "mime_type": "audio/pcm;rate=24000"}, "text": "Повторите"}
                            ]
                        },
                        "output_transcription": {"text": "Повторите", "finished": True},
                        "turn_complete": True,
                    }
                },
            ],
            [],
        ],
    )

    assert phone.audio == []
    repo.create_task_record.assert_not_called()
    assert all(msg.get("type") != "tool_result" for msg in phone.json)
    assert all(msg.get("state") not in {"input_ended", "tool_running", "complete"} for msg in phone.json)
    assert {"type": "turn_state", "state": "ignored_noise", "source": "provider"} in phone.json
    assert session.responses[0][0].response["error"] == "unrecognized_speech"


async def test_live_releases_deferred_input_ended_once_intelligible_words_arrive(setup_live: tuple) -> None:
    _, phone, _, _ = setup_live
    phone.incoming.put_nowait({"type": "websocket.receive", "bytes": b"\x20\x05" * 40})
    await run_bridge(
        setup_live,
        [
            [
                {"voice_activity": {"voice_activity_type": "ACTIVITY_START"}},
                {"voice_activity": {"voice_activity_type": "ACTIVITY_END"}},
                {"server_content": {"input_transcription": {"text": "Привет", "finished": True}}},
                {
                    "server_content": {
                        "model_turn": {
                            "parts": [
                                {"inline_data": {"data": b"ok-audio", "mime_type": "audio/pcm;rate=24000"}, "text": "Привет!"}
                            ]
                        },
                        "turn_complete": True,
                    }
                },
            ],
            [],
        ],
    )

    assert phone.audio == [b"ok-audio"]
    assert {"type": "turn_state", "state": "input_ended", "source": "provider"} in phone.json
    assert {"type": "turn_state", "state": "complete", "source": "provider"} in phone.json


async def test_live_tool_turn_persists_recognized_transcript_to_episodic_logs(setup_live: tuple) -> None:
    from unittest.mock import AsyncMock

    _, phone, repo, _ = setup_live
    repo.append_episodic_log = AsyncMock()
    await run_bridge(
        setup_live,
        [
            [
                {"server_content": {"input_transcription": {"text": "Подготовь меня к экзамену по Derivatives", "finished": True}}},
                tool_message("create_task", "call-log-1", ARGS["create_task"]),
                {"server_content": {"turn_complete": True}},
            ],
            [],
        ],
    )

    repo.append_episodic_log.assert_awaited_once()
    kwargs = repo.append_episodic_log.await_args.kwargs
    assert kwargs["user_id"] == USER_ID
    assert kwargs["event_type"] == "voice_command"
    assert "Derivatives" in kwargs["raw_transcript"]
    assert kwargs["task_id"] == TASK_ID
    assert kwargs["system_action"]["source"] == "live_voice"


async def test_live_session_image_routes_attach_forward_to_answer_question_and_clean_up(
    setup_live: tuple, caplog: pytest.LogCaptureFixture, monkeypatch: pytest.MonkeyPatch
) -> None:
    import base64
    from uuid import UUID
    import httpx
    from pydantic import SecretStr
    from app.main import create_app

    state, phone, _, events = setup_live
    other_user = UUID("00000000-0000-0000-0000-000000000099")
    state.settings.device_tokens = {
        USER_ID: [SecretStr("test-device-token")],
        other_user: [SecretStr("other-device-token")],
    }
    app = create_app()
    app.state.runtime = state

    png_b64 = base64.b64encode(b"\x89PNG\r\n\x1a\nfake-png").decode("ascii")
    answer_calls: list[dict[str, Any]] = []

    async def fake_answer(question: str, _state: Any, _tz: Any, *, image=None, parent_meter=None):
        answer_calls.append({"question": question, "image": image})
        return {"route": "answer", "answer": "На экране YouTube."}

    monkeypatch.setattr(tools, "answer_question", fake_answer)
    caplog.set_level("INFO", logger="proactive_ai_backend")

    class ScriptedSession(FakeLiveSession):
        async def receive(self):
            self.receive_calls += 1
            if self.receive_calls == 1:
                yield types.LiveServerMessage.model_validate(
                    {"server_content": {"input_transcription": {"text": "Что на экране?", "finished": True}}}
                )
            else:
                await asyncio.Event().wait()

        async def send_tool_response(self, *, function_responses: list[types.FunctionResponse]) -> None:
            await super().send_tool_response(function_responses=function_responses)
            phone.incoming.put_nowait({"type": "websocket.receive", "text": '{"type":"session_end"}'})

    session = ScriptedSession(batches=[], events=events)
    # Wait to emit tool_call after POST attaches image
    state.genai_client = FakeLiveClient(session)

    async def drive() -> None:
        ws_task = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, state))
        try:
            while not any(m.get("type") == "session_ready" for m in phone.json):
                await asyncio.sleep(0.01)
            ready = next(m for m in phone.json if m.get("type") == "session_ready")
            session_id = ready["live_session_id"]
            assert session_id in state.live_sessions

            async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
                # Auth & validation guards
                assert (
                    await client.post(
                        f"/api/v1/live-voice/{session_id}/image",
                        json={"image_base64": png_b64, "image_mime_type": "image/png"},
                    )
                ).status_code == 401
                assert (
                    await client.post(
                        f"/api/v1/live-voice/{session_id}/image",
                        headers={"Authorization": "Bearer other-device-token"},
                        json={"image_base64": png_b64, "image_mime_type": "image/png"},
                    )
                ).status_code == 404
                assert (
                    await client.post(
                        "/api/v1/live-voice/missing-session/image",
                        headers={"Authorization": "Bearer test-device-token"},
                        json={"image_base64": png_b64, "image_mime_type": "image/png"},
                    )
                ).status_code == 404
                assert (
                    await client.post(
                        f"/api/v1/live-voice/{session_id}/image",
                        headers={"Authorization": "Bearer test-device-token"},
                        json={"image_base64": png_b64, "image_mime_type": "image/gif"},
                    )
                ).status_code == 422

                # Attach valid screenshot to live session
                attached = await client.post(
                    f"/api/v1/live-voice/{session_id}/image",
                    headers={"Authorization": "Bearer test-device-token"},
                    json={"image_base64": png_b64, "image_mime_type": "image/png"},
                )
                assert attached.status_code == 200
                assert attached.json()["has_image"] is True
                _, active_ctx = state.live_sessions[session_id]
                assert active_ctx.attached_image == (png_b64, "image/png")

                # Invoke answer_question on the active session context while screenshot is attached
                first_res = await tools.dispatch("answer_question", {"question": "Что на экране?"}, active_ctx)
                assert first_res.payload["has_image"] is True

                # Clear image via DELETE and confirm subsequent question has no image
                cleared = await client.delete(
                    f"/api/v1/live-voice/{session_id}/image",
                    headers={"Authorization": "Bearer test-device-token"},
                )
                assert cleared.status_code == 200
                assert cleared.json() == {"status": "cleared", "has_image": False}
                second_res = await tools.dispatch("answer_question", {"question": "А сейчас?"}, active_ctx)
                assert second_res.payload["has_image"] is False

                # Re-attach before simulated Live tool_call fires
                assert (
                    await client.post(
                        f"/api/v1/live-voice/{session_id}/image",
                        headers={"Authorization": "Bearer test-device-token"},
                        json={"image_base64": png_b64, "image_mime_type": "image/png"},
                    )
                ).status_code == 200

            # Now simulate the Live tool call executing cleanly via LiveToolQueue
            res = await live.dispatch(
                "answer_question",
                {"question": "Опиши экран"},
                state.live_sessions[session_id][1],
            )
            assert res.payload["has_image"] is True
            phone.incoming.put_nowait({"type": "websocket.receive", "text": '{"type":"session_end"}'})
        finally:
            await asyncio.wait_for(ws_task, timeout=2)

    await drive()
    assert state.live_sessions == {}
    assert [c["image"] for c in answer_calls] == [
        (png_b64, "image/png"),
        None,
        (png_b64, "image/png"),
    ]


async def test_live_websocket_end_to_end_answer_question_uses_attached_image(
    setup_live: tuple, caplog: pytest.LogCaptureFixture, monkeypatch: pytest.MonkeyPatch
) -> None:
    import base64
    import httpx
    from pydantic import SecretStr
    from app.main import create_app

    state, phone, _, events = setup_live
    state.settings.device_tokens = {USER_ID: [SecretStr("test-device-token")]}
    app = create_app()
    app.state.runtime = state
    png_b64 = base64.b64encode(b"\x89PNG\r\n\x1a\nws-png").decode("ascii")
    seen_images: list = []

    async def fake_answer(question: str, _state: Any, _tz: Any, *, image=None, parent_meter=None):
        seen_images.append(image)
        return {"route": "answer", "answer": "YouTube, AE86"}

    monkeypatch.setattr(tools, "answer_question", fake_answer)
    caplog.set_level("INFO", logger="proactive_ai_backend")

    gate = asyncio.Event()

    class PausedSession(FakeLiveSession):
        async def receive(self):
            self.receive_calls += 1
            if self.receive_calls == 1:
                await gate.wait()
                yield types.LiveServerMessage.model_validate(
                    {"server_content": {"input_transcription": {"text": "Что на экране?", "finished": True}}}
                )
                yield types.LiveServerMessage.model_validate(
                    tool_message("answer_question", "aq-1", {"question": "Что на экране?"})
                )
                yield types.LiveServerMessage.model_validate({"server_content": {"turn_complete": True}})
            else:
                await asyncio.Event().wait()

        async def send_tool_response(self, *, function_responses: list[types.FunctionResponse]) -> None:
            await super().send_tool_response(function_responses=function_responses)
            phone.incoming.put_nowait({"type": "websocket.receive", "text": '{"type":"session_end"}'})

    state.genai_client = FakeLiveClient(PausedSession([], events))
    ws_task = asyncio.create_task(live.live_voice_negotiation_ws(phone, USER_ID, state))
    try:
        while not any(m.get("type") == "session_ready" for m in phone.json):
            await asyncio.sleep(0.01)
        session_id = next(m["live_session_id"] for m in phone.json if m.get("type") == "session_ready")
        async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
            resp = await client.post(
                f"/api/v1/live-voice/{session_id}/image",
                headers={"Authorization": "Bearer test-device-token"},
                json={"image_base64": png_b64, "image_mime_type": "image/png"},
            )
            assert resp.status_code == 200
        gate.set()
        await asyncio.wait_for(ws_task, timeout=2)
    except Exception:
        ws_task.cancel()
        raise

    assert seen_images == [(png_b64, "image/png")]
    tool_res = next(m for m in phone.json if m.get("type") == "tool_result")
    assert tool_res["name"] == "answer_question"
    assert tool_res["result"]["has_image"] is True
    assert "has_image=True" in caplog.text
    assert state.live_sessions == {}


@pytest.mark.asyncio
async def test_live_voice_lock_screen_promotes_shift_reschedule_to_bargain(setup_live: tuple) -> None:
    state, phone, repo, events = setup_live
    repo.reschedule_task_record = AsyncMock(
        return_value={
            "id": TASK_ID,
            "title": "Подготовка к экзамену",
            "category": "study_exam",
            "status": "snoozed",
            "snooze_count": 1,
            "duration_min": 60,
            "deadline": "2026-12-01T14:00:00+09:00",
            "escalation_level": "fullscreen_lock",
        }
    )

    class LockRescheduleSession(FakeLiveSession):
        async def receive(self):
            yield types.LiveServerMessage.model_validate(
                tool_message(
                    "reschedule_task",
                    "lock-shift-1",
                    {
                        "task_id": TASK_ID,
                        "new_scheduled_at_iso": "2026-11-30T18:30:00+09:00",
                        "reason": "После пар",
                        "mode": "shift",
                    },
                )
            )
            yield types.LiveServerMessage.model_validate({"server_content": {"turn_complete": True}})
            await asyncio.Event().wait()

        async def send_tool_response(self, *, function_responses: list[types.FunctionResponse]) -> None:
            await super().send_tool_response(function_responses=function_responses)
            phone.incoming.put_nowait({"type": "websocket.receive", "text": '{"type":"session_end"}'})

    session = LockRescheduleSession([], events)
    state.genai_client = FakeLiveClient(session)
    await asyncio.wait_for(
        live.live_voice_negotiation_ws(phone, USER_ID, state, locked_task_id=TASK_ID),
        timeout=2,
    )

    tool_res = next(m for m in phone.json if m.get("type") == "tool_result")
    assert tool_res["ok"] is True
    assert tool_res["name"] == "reschedule_task"
    assert tool_res["result"]["status"] == "rescheduled"
    assert tool_res["result"]["mode"] == "bargain"
    assert tool_res["result"]["next_escalation_level"] == "fullscreen_lock"
    assert tool_res["result"]["fallback_action"]
