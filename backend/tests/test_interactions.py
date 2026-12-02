"""B-04: real SDK shapes and isolated, scripted orchestration flows."""

import json
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock
from uuid import UUID

import httpx
import pytest
from fastapi import FastAPI
from google.genai import types
from google.genai._gaos.types import interactions as sdk

from app.api import orchestrator, subagent
from app.api.contracts import SubagentTurnRequest
from app.config import Settings
from app.main import create_app
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.schemas.tools import DelegateHomeworkWorkerArgs, SpawnStudySubagentArgs
from app.services.llm import extract_function_calls, function_result
from app.services.artifacts import LocalArtifactStore
from app.services.study import spawn_isolated_study_subagent
from app.services.tts import synthesize_tts_kick
from app.workers.archivist import run_nightly_archivist_consolidation
from app.workers.homework import run_background_homework_worker
from tests.fakes import FakeLLMClient, wav_audio

USER_ID = UUID("00000000-0000-0000-0000-000000000001")
TASK_ID = "00000000-0000-0000-0000-000000000002"


@pytest.fixture
def persona() -> UserPersonaState:
    return UserPersonaState(identity_summary={}, priority_matrix={}, energy_and_procrastination_patterns={})


@pytest.fixture
def state(tmp_path: Path) -> AppState:
    runtime = AppState()
    runtime.settings = Settings(
        _env_file=None,
        gemini_api_key="test-only",
        device_tokens={USER_ID: ["test-device-token"]},
        internal_api_token="test-internal-token",
    )
    conn = Mock(execute=AsyncMock(return_value="UPDATE 1"), fetchval=AsyncMock(return_value=True), fetch=AsyncMock())
    transaction = Mock()
    transaction.__aenter__ = AsyncMock()
    transaction.__aexit__ = AsyncMock(return_value=False)
    conn.transaction.return_value = transaction
    acquire = Mock()
    acquire.__aenter__ = AsyncMock(return_value=conn)
    acquire.__aexit__ = AsyncMock(return_value=False)
    runtime.db_pool = Mock(acquire=Mock(return_value=acquire))
    runtime.artifact_store = LocalArtifactStore(tmp_path / "artifacts")
    runtime.settings.homework_retry_delay_seconds = 0
    return runtime


def completed(identifier: str, text: str = "Принято.") -> dict:
    return {
        "id": identifier,
        "status": "completed",
        "steps": [
            {"type": "model_output", "content": [{"type": "text", "text": text}]},
        ],
    }


def task_call(identifier: str, title: str = "Сети") -> dict:
    return {
        "type": "function_call",
        "id": identifier,
        "name": "create_task",
        "arguments": {"title": title, "category": "study_exam", "scheduled_at_iso": "2026-11-04T18:00:00+09:00"},
    }


@pytest.mark.parametrize("rounds", [0, 1, 2])
@pytest.mark.parametrize("deep", [False, True])
async def test_orchestrator_tool_rounds_and_chaining(
    rounds: int,
    deep: bool,
    state: AppState,
    persona: UserPersonaState,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = [task_call(f"call-{index}", f"Сети {index}") for index in range(rounds)]
    # Include prior steps in later responses to guard against repeated side effects.
    script = [
        {"id": f"turn-{index}", "status": "requires_action", "steps": calls[: index + 1]} for index in range(rounds)
    ]
    final = completed(f"turn-{rounds}", "Задачи сохранены.")
    final["steps"] = calls + final["steps"]
    script.append(final)
    client = FakeLLMClient(script)
    state.genai_client = client
    state.settings.orchestrator_fast_confirm_enabled = False
    repo = Mock(
        get_persona_and_active_slice=AsyncMock(return_value=(persona, "[]")),
        create_task_record=AsyncMock(return_value=TASK_ID),
        append_episodic_log=AsyncMock(),
        owns_interaction=AsyncMock(return_value=True),
        record_interaction=AsyncMock(),
    )
    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", AsyncMock(return_value=None))
    monkeypatch.setattr(orchestrator, "compute_embedding", AsyncMock(return_value=None))
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        response = await http.post(
            "/api/v1/orchestrator/voice-turn",
            json={
                "voice_transcript": "Запланируй сети",
                "previous_interaction_id": "resume-0",
                "force_deep_planning": deep,
            },
        )
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["interaction_id"] == f"turn-{rounds}"
    assert body["spoken_reply"] == "Задачи сохранены."
    assert len(body["executed_actions"]) == rounds
    assert repo.create_task_record.await_count == rounds
    repo.append_episodic_log.assert_awaited_once()
    assert len(client.requests) == rounds + 1
    expected_level = types.ThinkingLevel.MEDIUM if deep else types.ThinkingLevel.LOW
    initial = client.requests[0]
    assert initial["transport"] == "generate_content"
    assert initial["config"].thinking_config.thinking_level == expected_level
    assert initial["config"].temperature == 0.3
    assert "ACTIVE_TASKS_36H" not in initial["config"].system_instruction
    assert "ACTIVE_TASKS_36H" in initial["contents"][-1].parts[0].text
    assert all("messages" not in request for request in client.requests)
    for index, request in enumerate(client.requests[1:]):
        assert request["transport"] == "generate_content"
        assert request["config"].thinking_config.thinking_level == expected_level
        assert len(request["contents"]) == 1 + 2 * (index + 1)
        fn_parts = request["contents"][-1].parts
        assert len(fn_parts) == 1
        fn_resp = fn_parts[0].function_response
        assert fn_resp.id == f"call-{index}"
        assert fn_resp.name == "create_task"
        assert not fn_resp.response.get("is_error")
        assert fn_resp.response["task_id"] == TASK_ID
    assert not client.responses


def test_function_call_extraction_and_error_result() -> None:
    call = sdk.FunctionCallStep.model_validate(task_call("call-1"))
    interaction = SimpleNamespace(status="requires_action", steps=[SimpleNamespace(type="thought"), call])
    assert extract_function_calls(interaction) == [call]
    result = function_result(call, {"error": "Ошибка команды"}, is_error=True)
    sdk.FunctionResultStep.model_validate(result)
    assert result["is_error"] is True
    assert json.loads(result["result"]) == {"error": "Ошибка команды"}
    assert "Ошибка" in result["result"]
    interaction.status = "completed"
    assert extract_function_calls(interaction) == []
    interaction.status, interaction.steps = "requires_action", None
    assert extract_function_calls(interaction) == []


async def test_tutor_spawn_starts_fresh_with_compact_profile(
    state: AppState,
    persona: UserPersonaState,
) -> None:
    state.genai_client = FakeLLMClient([completed("tutor-1", "Что такое BGP?")])
    repo = Mock(fetch_study_material_prefix=AsyncMock(return_value="BGP study material"))
    result = await spawn_isolated_study_subagent(
        USER_ID,
        persona,
        SpawnStudySubagentArgs(
            task_id=TASK_ID,
            topic="BGP",
        ),
        repo,
        state=state,
    )
    request = state.genai_client.requests[0]
    assert request["previous_interaction_id"] is None
    assert request["model"] == state.settings.model_subagent_tutor
    assert request["generation_config"] == {"thinking_level": "medium", "temperature": 0.3}
    assert "BGP study material" in request["system_instruction"]
    assert persona.extract_subagent_tutor_slice() in request["system_instruction"]
    assert "ACTIVE_TASKS_36H" not in request["system_instruction"]
    assert result.opening_question == "Что такое BGP?"


@pytest.mark.parametrize("finish", [False, True])
async def test_tutor_turn_chains_and_requests_json_only_on_finish(state: AppState, finish: bool) -> None:
    report = {"status": "completed", "summary_for_orchestrator": "Спринт завершён", "mastery_score": 80, "weak_spots": []}
    state.genai_client = FakeLLMClient([completed("tutor-2", json.dumps(report) if finish else "Продолжим")])
    response = await subagent.handle_subagent_study_turn(
        SubagentTurnRequest(
            task_id=UUID(TASK_ID),
            subagent_interaction_id="tutor-1",
            user_answer="BGP",
            finish_sprint=finish,
        ),
        pool=state.db_pool,
        user_id=USER_ID,
        state=state,
    )
    request = state.genai_client.requests[0]
    assert request["previous_interaction_id"] == "tutor-1"
    assert request["response_format"]["mime_type"] == ("application/json" if finish else "text/plain")
    assert response.is_completed is finish
    assert response.final_report == (report if finish else None)


async def test_homework_worker_uses_fresh_interaction(state: AppState, monkeypatch: pytest.MonkeyPatch) -> None:
    from app.workers import homework

    state.genai_client = FakeLLMClient([completed("homework-1", "Draft markdown")])
    repo = Mock(
        claim_homework=AsyncMock(
            return_value={
                "lease_token": USER_ID,
                "attempts": 0,
                "attempt_limit": 3,
                "request_payload": DelegateHomeworkWorkerArgs(
                    task_id=TASK_ID,
                    subject="История",
                    assignment_prompt="Краткий конспект",
                    target_ready_by_iso="2026-11-05T00:00:00Z",
                ).model_dump_json(),
                "artifact_key": None,
                "model_interaction_id": None,
                "task_status": "delegated",
                "category": "study_routine",
            }
        ),
        record_homework_attempt=AsyncMock(return_value=1),
        checkpoint_homework=AsyncMock(return_value=True),
        renew_homework=AsyncMock(return_value=True),
        complete_homework=AsyncMock(return_value=True),
        fail_homework=AsyncMock(),
    )
    monkeypatch.setattr(homework, "MemoryRepository", Mock(return_value=repo))
    await run_background_homework_worker(
        USER_ID,
        DelegateHomeworkWorkerArgs(
            task_id=TASK_ID,
            subject="История",
            assignment_prompt="Краткий конспект",
            target_ready_by_iso="2026-11-05T00:00:00Z",
        ),
        state=state,
        generation=USER_ID,
    )
    request = state.genai_client.requests[0]
    assert request["previous_interaction_id"] is None
    assert request["generation_config"] == {"thinking_level": "medium", "temperature": 0.4}
    repo.complete_homework.assert_awaited_once()


async def test_archivist_uses_persona_json_schema(state: AppState, persona: UserPersonaState) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchval.side_effect = [True, False, persona.model_dump_json()]
    conn.execute.return_value = "UPDATE 1"
    conn.fetch.side_effect = [[], [{"title": "Сети", "status": "completed"}]]
    state.genai_client = FakeLLMClient([completed("archive-1", persona.model_dump_json())])
    result = await run_nightly_archivist_consolidation(USER_ID, state=state)
    request = state.genai_client.requests[0]
    assert request["model"] == state.settings.model_archivist_lite
    assert request["generation_config"] == {"thinking_level": "medium", "temperature": 0.2}
    assert request["response_format"] == {
        "type": "text",
        "mime_type": "application/json",
        "schema": UserPersonaState.model_json_schema(),
    }
    assert result["status"] == "consolidated"
    assert conn.execute.await_count == 2  # Persona and durable daily completion commit together.


@pytest.mark.parametrize("audio", [None, wav_audio()])
async def test_tts_uses_gateway_and_returns_base64(state: AppState, audio: dict | None) -> None:
    state.genai_client = FakeLLMClient(
        [
            {
                "id": "tts-1",
                "status": "completed",
                "steps": [
                    {"type": "model_output", "content": [{"type": "audio", **audio}] if audio else []},
                ],
            }
        ]
    )
    result = await synthesize_tts_kick("Пора заниматься", state=state)
    assert result == (audio["data"] if audio else None)
    assert state.genai_client.requests[0]["response_modalities"] == ["audio"]
    assert state.genai_client.requests[0]["response_format"] == {"type": "audio", "mime_type": "audio/wav"}


def test_only_gateway_touches_interactions_create() -> None:
    from pathlib import Path

    root = Path(__file__).resolve().parents[1] / "app"
    callers = [
        path.relative_to(root).as_posix()
        for path in root.rglob("*.py")
        if ".aio.interactions.create(" in path.read_text(encoding="utf-8")
    ]
    assert callers == ["services/llm.py"]


@pytest.fixture
def tool_app(state: AppState, persona: UserPersonaState, monkeypatch: pytest.MonkeyPatch) -> tuple[FastAPI, Mock]:
    repo = Mock(
        queue_homework=AsyncMock(return_value=USER_ID),
        get_persona_and_active_slice=AsyncMock(return_value=(persona, "[]")),
        create_task_record=AsyncMock(return_value=TASK_ID),
        reschedule_task_record=AsyncMock(),
        append_episodic_log=AsyncMock(),
        owns_interaction=AsyncMock(return_value=True),
        record_interaction=AsyncMock(),
    )
    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", AsyncMock(return_value=None))
    monkeypatch.setattr(orchestrator, "compute_embedding", AsyncMock(return_value=None))
    app = create_app()
    app.state.runtime = state
    return app, repo


async def post_tool_turn(app: FastAPI) -> httpx.Response:
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        return await http.post(
            "/api/v1/orchestrator/voice-turn",
            json={
                "voice_transcript": "Создай задачу",
            },
        )


@pytest.mark.parametrize("limit", [1, 2])
async def test_tool_round_cap_rejects_pending_calls_without_extra_side_effects(
    state: AppState, tool_app: tuple[FastAPI, Mock], limit: int
) -> None:
    app, repo = tool_app
    state.settings.max_tool_rounds = limit
    state.settings.orchestrator_fast_confirm_enabled = False
    script = [
        {"id": f"turn-{i}", "status": "requires_action", "steps": [task_call(f"call-{i}", f"Сети {i}")]} for i in range(limit + 1)
    ] + [completed("limit-closed", "Не следует использовать этот ответ как подтверждение.")]
    client = FakeLLMClient(script)
    state.genai_client = client
    state.settings.orchestrator_fast_confirm_enabled = False
    response = await post_tool_turn(app)
    assert response.status_code == 200
    body = response.json()
    assert "лимит" in body["spoken_reply"]
    assert len(body["executed_actions"]) == limit
    assert body["interaction_id"] == "limit-closed"
    assert repo.create_task_record.await_count == limit
    assert len(client.requests) == limit + 2  # initial, allowed rounds, final rejection
    assert client.requests[-1]["config"].tools is None
    rejected = client.requests[-1]["contents"][-1].parts[0].function_response
    assert rejected.response["is_error"] is True
    assert rejected.id == f"call-{limit}"
    assert rejected.response["error"] == "tool_round_limit"


@pytest.mark.parametrize("failure", ["validation", "not_found", "database", "unknown"])
async def test_tool_errors_are_returned_to_model_and_batch_continues(
    state: AppState, tool_app: tuple[FastAPI, Mock], failure: str
) -> None:
    import asyncpg

    from tests.test_tools import ARGS

    app, repo = tool_app
    bad_call = {**task_call("bad-call"), "arguments": {}}
    if failure in {"not_found", "database"}:
        bad_call.update(name="reschedule_task", arguments=ARGS["reschedule_task"])
        repo.reschedule_task_record.side_effect = (
            ValueError("missing task") if failure == "not_found" else asyncpg.PostgresError("private details")
        )
    elif failure == "unknown":
        bad_call["name"] = "unknown_tool"
    good_call = task_call("good-call")
    client = FakeLLMClient(
        [
            {"id": "batch", "status": "requires_action", "steps": [bad_call, good_call, good_call]},
            completed("batch-done", "Проверьте параметры первой команды."),
        ]
    )
    state.genai_client = client
    state.settings.orchestrator_fast_confirm_enabled = False
    response = await post_tool_turn(app)
    assert response.status_code == 200
    assert len(response.json()["executed_actions"]) == 1
    assert response.json()["alarm_directive"]["task_id"] == TASK_ID
    repo.create_task_record.assert_awaited_once()
    results = [part.function_response for part in client.requests[1]["contents"][-1].parts]
    assert [result.id for result in results] == ["bad-call", "good-call"]
    assert results[0].response["is_error"] is True
    assert not results[1].response.get("is_error")


async def test_dispatcher_background_job_is_scheduled_by_rest(
    state: AppState, tool_app: tuple[FastAPI, Mock], monkeypatch: pytest.MonkeyPatch
) -> None:
    from app.services import tools
    from tests.test_tools import ARGS

    app, _ = tool_app
    worker = AsyncMock()
    monkeypatch.setattr(tools, "run_background_homework_worker", worker)
    client = FakeLLMClient(
        [
            {
                "id": "worker-call",
                "status": "requires_action",
                "steps": [
                    {
                        "type": "function_call",
                        "id": "worker",
                        "name": "delegate_homework_worker",
                        "arguments": ARGS["delegate_homework_worker"],
                    }
                ],
            },
            completed("worker-done"),
        ]
    )
    state.genai_client = client
    state.settings.orchestrator_fast_confirm_enabled = False
    response = await post_tool_turn(app)
    assert response.status_code == 200
    worker.assert_awaited_once()
    assert worker.await_args.args[0] == USER_ID
    assert worker.await_args.kwargs == {"state": state, "generation": USER_ID}


async def test_voice_turn_with_image_forwards_attached_image_to_answer_question_tool(
    state: AppState, tool_app: tuple[FastAPI, Mock], monkeypatch: pytest.MonkeyPatch
) -> None:
    import base64
    from app.services import tools

    app, _ = tool_app
    png_b64 = base64.b64encode(b"\x89PNG\r\n\x1a\norchestrator-img").decode("ascii")
    fake_answer = AsyncMock(return_value={"route": "answer", "answer": "На экране список задач."})
    monkeypatch.setattr(tools, "answer_question", fake_answer)

    state.genai_client = FakeLLMClient(
        [
            {
                "id": "img-step-1",
                "status": "requires_action",
                "steps": [
                    {
                        "type": "function_call",
                        "id": "aq-img",
                        "name": "answer_question",
                        "arguments": {"question": "Что на экране?"},
                    }
                ],
            },
            completed("img-step-2", "На экране список задач."),
        ]
    )
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        resp = await http.post(
            "/api/v1/orchestrator/voice-turn",
            json={
                "voice_transcript": "Что на экране и поставь задачу?",
                "previous_interaction_id": "prev-1",
                "image_base64": png_b64,
                "image_mime_type": "image/png",
                "synthesize_reply_audio": False,
            },
        )
    assert resp.status_code == 200
    assert resp.json()["spoken_reply"] == "На экране список задач."
    fake_answer.assert_awaited_once()
    assert fake_answer.await_args.kwargs["image"] == (png_b64, "image/png")
