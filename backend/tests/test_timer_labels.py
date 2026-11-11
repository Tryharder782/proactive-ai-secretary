"""P-21: current recognition, label preservation and exact owner-scoped named lookup."""

import json
from uuid import UUID

import pytest

from app.services.timer_labels import CurrentRecognition, creation_labels, cancellation_label
from app.services.tools import dispatch
from tests.fakes import FakeLLMClient
from tests.test_interactions import TASK_ID, completed
from tests.test_interactions import persona as persona, state as state, tool_app as tool_app
from tests.test_tools import ctx as ctx
from tests.test_live import run_bridge, setup_live as setup_live, tool_message


@pytest.mark.parametrize("text,label", [
    ("Поставь таймер Тест на 30 секунд", "Тест"),
    ("Поставь таймер «Чай и кофе» на две минуты", "Чай и кофе"),
    ("Запусти обычный таймер 'Чай' ровно на 30 секунд.", "Чай"),
    ("Поставь таймер на минуту, назови его Тест.", "Тест"),
    ("Поставь таймер под названием Тест на минуту", "Тест"),
    ("Поставь таймер «На потом» на двадцать минут", "На потом"),
])
def test_explicit_names_are_preserved(text, label):
    assert creation_labels(text) == {label}


@pytest.mark.parametrize("text", ["Поставь таймер на 30 секунд", "Поставь таймер на две минуты", "Сколько времени?"])
def test_unnamed_requests_do_not_invent_a_label(text):
    assert creation_labels(text) == set()


def test_multiple_commands_are_not_combined_into_a_timer_name():
    assert creation_labels("Отмени таймер Тест. Поставь таймер Кофе на 60 секунд") == set()
    assert creation_labels("Поставь таймер Чай на 30 секунд и таймер Кофе на минуту") == {"Чай", "Кофе"}


@pytest.mark.parametrize("text,label", [
    ("Отмени таймер Тест.", "Тест"), ("Выключи таймер Тест пожалуйста", "Тест"),
    ("Останови таймер «Чай и кофе»", "Чай и кофе"),
    ("Отмени таймер", None), ("Отмени таймер на две минуты", None),
    ("Отмени таймер «Чай» и таймер «Кофе»", None),
])
def test_named_selector_does_not_guess_durations_or_multiple_commands(text, label):
    assert cancellation_label(text) == label


def test_recognition_is_bounded_fragmented_and_reset_between_turns():
    recognition = CurrentRecognition()
    recognition.append("Поставь таймер Те", False)
    assert not recognition.complete_phrase()
    recognition.append("ст на 30 секунд", True)
    captured = recognition.snapshot()
    assert creation_labels(captured) == {"Тест"}
    assert recognition.complete_phrase()
    recognition.append("Отмени таймер Тест", True)
    assert cancellation_label(recognition.snapshot()) == "Тест"
    assert captured == "Поставь таймер Тест на 30 секунд"
    recognition.complete_turn()
    assert recognition.snapshot() == ""
    recognition.append("x" * 2049, False)
    assert len(recognition.text) == 2048 and recognition.snapshot() == ""


def test_punctuated_live_utterance_and_delimited_name_do_not_need_finished_flag():
    recognition = CurrentRecognition()
    recognition.append("Отмени таймер Тест.", None)
    assert recognition.complete_phrase()
    assert cancellation_label(recognition.snapshot(), complete=recognition.complete_phrase()) == "Тест"
    assert creation_labels("Поставь таймер Тест на 30 секунд", complete=False) == {"Тест"}
    assert creation_labels("Поставь таймер с названием Чай", complete=False) == set()
    assert cancellation_label("Отмени таймер Чай", complete=False) is None


async def test_recognized_name_overrides_generic_create_and_conflicting_cancel_selectors(ctx):
    ctx.recognized_text = "Поставь таймер Тест на 30 секунд"
    result = await dispatch("create_task", {"title": "Таймер на 30 секунд", "kind": "timer", "timer_seconds": 30, "category": "life"}, ctx)
    assert result.payload["title"] == "Тест"
    assert result.alarm_directive.tts_kick_script == "Таймер завершён: Тест"
    ctx.recognized_text = "Отмени таймер Тест"
    await dispatch("cancel_timer", {"task_id": TASK_ID, "title": "Другое имя"}, ctx)
    ctx.repo.finish_timer.assert_awaited_once_with(ctx.user_id, TASK_ID, title="Тест")


async def test_partial_named_cancellation_cannot_fall_back_to_a_different_sole_timer(ctx):
    ctx.recognized_text = "Отмени таймер Чай"
    ctx.recognition_complete = False
    outcome = await dispatch("cancel_timer", {}, ctx)
    assert outcome.is_error and outcome.payload["error"] == "recognition_incomplete"
    ctx.repo.finish_timer.assert_not_awaited()


async def test_rest_preserves_explicit_name_in_actual_request(state, tool_app):
    app, _ = tool_app
    state.genai_client = FakeLLMClient([
        {"id": "create", "status": "requires_action", "steps": [
            {"type": "function_call", "id": "name", "name": "create_task", "arguments": {
                "title": "Таймер", "kind": "timer", "timer_seconds": 30, "category": "life"}}]}, completed("done")])
    import httpx
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test", headers={"Authorization": "Bearer test-device-token"}) as http:
        response = await http.post("/api/v1/orchestrator/voice-turn", json={"voice_transcript": "Поставь таймер Тест на 30 секунд"})
    assert response.status_code == 200
    assert response.json()["alarm_directive"]["tts_kick_script"] == "Таймер завершён: Тест"


async def test_live_captures_recognition_for_the_queued_tool_and_clears_next_turn(setup_live):
    _, phone, repo, _ = setup_live
    call = tool_message("create_task", "named", {"title": "Таймер", "kind": "timer", "timer_seconds": 30, "category": "life"})
    await run_bridge(setup_live, [[
        {"server_content": {"input_transcription": {"text": "Поставь таймер Те", "finished": False}}},
        {"server_content": {"input_transcription": {"text": "ст на 30 секунд", "finished": True}}}, call,
        {"server_content": {"turn_complete": True}},
        tool_message("create_task", "unnamed", {"title": "Перерыв", "kind": "timer", "timer_seconds": 60, "category": "life"}),
    ], []])
    assert [args.args[1].title for args in repo.create_task_record.await_args_list] == ["Тест", "Перерыв"]
    frame = next(item for item in phone.json if item.get("call_id") == "named")
    assert frame["result"]["title"] == "Тест"


async def test_partial_recognition_cannot_replace_complete_model_name(setup_live):
    _, _, repo, _ = setup_live
    await run_bridge(setup_live, [[
        {"server_content": {"input_transcription": {"text": "Поставь таймер с названием Чай", "finished": False}}},
        tool_message("create_task", "partial", {"title": "Чайник", "kind": "timer", "timer_seconds": 30, "category": "life"}),
    ], []])
    assert repo.create_task_record.await_args.args[1].title == "Чайник"


@pytest.mark.integration
async def test_named_lookup_is_exact_owner_scoped_and_duplicate_safe(database_repo, ctx):
    repo, conn = database_repo
    ctx.repo = repo
    ctx.user_id = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    other = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")

    async def create(title):
        result = await dispatch("create_task", {"title": title, "kind": "timer", "timer_seconds": 180, "category": "life"}, ctx)
        return result.payload["task_id"]

    first = await create("Чай")
    second = await create("Кофе")
    duplicate = await create("чай")
    assert (await repo.finish_timer(ctx.user_id, first, title="чай"))["error"] == "ambiguous_timer"
    assert (await repo.finish_timer(ctx.user_id, first, title="Кофе"))["error"] == "timer_selector_mismatch"
    missing = await repo.finish_timer(ctx.user_id, None, title="Тест")
    assert missing["error"] == "timer_name_not_found" and len(missing["candidates"]) == 3
    foreign = await repo.finish_timer(other, None, title="Кофе")
    assert foreign["error"] == "timer_name_not_found" and not foreign["candidates"]
    stopped = await repo.finish_timer(ctx.user_id, None, title="  КОФЕ  ")
    assert stopped["task_id"] == second and stopped["end_reason"] == "cancelled"
    entries = json.loads(await conn.fetchval("SELECT get_active_tasks_slice($1,now())::text", ctx.user_id))
    assert {entry["id"] for entry in entries} == {first, duplicate}
    assert await conn.fetchval("SELECT status::text FROM tasks_state_machine WHERE id=$1", UUID(second)) == "completed"
