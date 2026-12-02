"""Unit and endpoint tests for P-72 fast confirmations, adaptive thinking_level, and parallel tool dispatch."""

import asyncio
from datetime import datetime, timedelta
from unittest.mock import AsyncMock, Mock
from uuid import UUID
from zoneinfo import ZoneInfo

import httpx
import pytest
from google.genai import types
from pydantic import ValidationError

from app.api import orchestrator
from app.config import Settings
from app.main import create_app
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.services.fast_confirm import FAST_INTERACTION_PREFIX, build_fast_confirmation_reply
from app.services.tools import ToolOutcome
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed, state as state, task_call

USER_ID = UUID("00000000-0000-0000-0000-000000000001")
TASK_ID = "00000000-0000-0000-0000-000000000002"


@pytest.fixture
def persona() -> UserPersonaState:
    return UserPersonaState(
        identity_summary={"timezone": "Asia/Tokyo"},
        priority_matrix={},
        energy_and_procrastination_patterns={},
    )


def test_settings_validates_server_node_id_and_db_pool_bounds() -> None:
    s = Settings(
        _env_file=None,
        gemini_api_key="test-key",
        server_node_id=" PC ",
        db_pool_min_size=1,
        db_pool_max_size=6,
    )
    assert s.server_node_id == "pc"
    assert s.orchestrator_thinking_level == "low"
    assert s.question_thinking_level == "low"

    with pytest.raises(ValidationError):
        Settings(_env_file=None, gemini_api_key="test-key", server_node_id="bad node!")

    with pytest.raises(ValidationError):
        Settings(_env_file=None, gemini_api_key="test-key", db_pool_min_size=12, db_pool_max_size=4)


def test_fast_confirmation_formats_clean_mutations_and_skips_unsafe_cases(persona: UserPersonaState) -> None:
    # 1. answer_question direct short-circuit
    ans = build_fast_confirmation_reply(
        [("answer_question", ToolOutcome({"route": "answer", "answer": "Сегодня +14°C в Кофу."}))],
        persona=persona,
    )
    assert ans == "Сегодня +14°C в Кофу."

    # 2. manage_finance log / update / delete / set_limit (and summary falls back to LLM)
    fin_log = build_fast_confirmation_reply(
        [
            (
                "manage_finance",
                ToolOutcome(
                    {
                        "status": "finance_logged",
                        "kind": "debit",
                        "title": "Рамен",
                        "amount": 650.0,
                        "currency": "JPY",
                        "base_amount": 650.0,
                        "base_currency": "JPY",
                        "category_label_ru": "Еда и кофе",
                    }
                ),
            )
        ],
        persona=persona,
    )
    assert fin_log == "Записал расход: «Рамен» на ¥650 в «Еда и кофе»."

    fin_fx = build_fast_confirmation_reply(
        [
            (
                "manage_finance",
                ToolOutcome(
                    {
                        "status": "finance_logged",
                        "kind": "credit",
                        "title": "Фриланс",
                        "amount": 100.0,
                        "currency": "USD",
                        "base_amount": 15000.0,
                        "base_currency": "JPY",
                        "category_label_ru": "Фриланс и работа",
                    }
                ),
            )
        ],
        persona=persona,
    )
    assert fin_fx == "Записал пополнение: «Фриланс» на $100 (≈ ¥15000) в «Фриланс и работа»."

    assert (
        build_fast_confirmation_reply(
            [
                (
                    "manage_finance",
                    ToolOutcome(
                        {
                            "status": "finance_updated",
                            "title": "Кофе",
                            "amount": 450,
                            "currency": "JPY",
                            "category_label_ru": "Еда и кофе",
                        }
                    ),
                )
            ],
            persona=persona,
        )
        == "Обновил запись: «Кофе» — ¥450 (Еда и кофе)."
    )
    assert (
        build_fast_confirmation_reply(
            [("manage_finance", ToolOutcome({"status": "finance_deleted", "title": "Кофе", "amount": 450, "currency": "JPY"}))],
            persona=persona,
        )
        == "Удалил запись «Кофе» (¥450)."
    )
    assert (
        build_fast_confirmation_reply(
            [
                (
                    "manage_finance",
                    ToolOutcome({"status": "finance_settings_updated", "base_currency": "JPY", "monthly_spending_limit": 80000}),
                )
            ],
            persona=persona,
        )
        == "Обновил бюджет: основная валюта JPY, месячный лимит ¥80000."
    )
    assert build_fast_confirmation_reply([("manage_finance", ToolOutcome({"status": "ok"}))], persona=persona) is None

    # 3. ideas
    assert (
        build_fast_confirmation_reply(
            [("manage_ideas", ToolOutcome({"status": "idea_saved", "title": "Платформа", "tag": "код"}))],
            persona=persona,
        )
        == "Сохранил идею «Платформа» (#код)."
    )

    # 4. create_task (timer, task, and conflict fallback)
    assert (
        build_fast_confirmation_reply(
            [("create_task", ToolOutcome({"status": "created", "kind": "timer", "title": "Пельмени", "timer_seconds": 300}))],
            persona=persona,
        )
        == "Запустил таймер «Пельмени» на 5 мин."
    )
    assert "Поставил задачу «Прочитать статью» на " in (
        build_fast_confirmation_reply(
            [
                (
                    "create_task",
                    ToolOutcome({"status": "created", "kind": "task", "title": "Прочитать статью", "scheduled_at": "2026-12-03T10:30:00+09:00"}),
                )
            ],
            persona=persona,
        )
        or ""
    )
    assert (
        build_fast_confirmation_reply(
            [
                (
                    "create_task",
                    ToolOutcome(
                        {
                            "status": "created",
                            "kind": "task",
                            "title": "Прочитать статью",
                            "scheduled_at": "2026-12-03T10:30:00+09:00",
                            "conflicts": [{"task_id": "x"}],
                        }
                    ),
                )
            ],
            persona=persona,
        )
        is None
    )

    # 5. lifecycle & error guard
    assert (
        build_fast_confirmation_reply(
            [("complete_task", ToolOutcome({"status": "completed", "title": "Зарядка"}))],
            persona=persona,
        )
        == "Отметил задачу «Зарядка» выполненной."
    )
    assert (
        build_fast_confirmation_reply(
            [("cancel_task", ToolOutcome({"status": "cancelled", "title": "Сон", "series_cancelled": True, "cancelled_count": 3}))],
            persona=persona,
        )
        == "Отменил серию задач «Сон» (3)."
    )
    assert (
        build_fast_confirmation_reply(
            [("cancel_timer", ToolOutcome({"end_reason": "cancelled", "title": "Чай"}))],
            persona=persona,
        )
        == "Остановил таймер «Чай»."
    )
    tomorrow = (datetime.now(ZoneInfo("Asia/Tokyo")) + timedelta(days=1)).date()
    tomorrow_iso = tomorrow.isoformat()
    tomorrow_dm = tomorrow.strftime("%d.%m")
    assert (
        build_fast_confirmation_reply(
            [
                (
                    "reschedule_task",
                    ToolOutcome(
                        {
                            "status": "rescheduled",
                            "mode": "bargain",
                            "title": "Экзамен",
                            "new_scheduled_at": f"{tomorrow_iso}T19:00:00+09:00",
                            "fallback_action": "Открыть билет 1",
                        }
                    ),
                )
            ],
            persona=persona,
        )
        == f"Перенёс задачу «Экзамен» на {tomorrow_dm} в 19:00. План Б: Открыть билет 1."
    )
    assert (
        build_fast_confirmation_reply(
            [("update_task", ToolOutcome({"status": "updated", "title": "Отчёт", "schedule_changed": True, "scheduled_at_iso": f"{tomorrow_iso}T15:00:00+09:00"}))],
            persona=persona,
        )
        == f"Обновил задачу «Отчёт» — на {tomorrow_dm} в 15:00."
    )
    assert (
        build_fast_confirmation_reply(
            [("manage_ideas", ToolOutcome({"status": "idea_saved", "title": "Ок"})), ("create_task", ToolOutcome({"error": "bad"}, is_error=True))],
            persona=persona,
        )
        is None
    )


async def test_orchestrator_fast_confirm_skips_second_llm_round_and_chains_safely(
    state: AppState, persona: UserPersonaState, monkeypatch: pytest.MonkeyPatch
) -> None:
    client = FakeLLMClient(
        [
            {"id": "raw-int-1", "status": "requires_action", "steps": [task_call("c-1", "Купить воду")]},
            completed("raw-int-2", "Второй запрос"),
        ]
    )
    state.genai_client = client
    owned: set[str] = set()

    async def fake_owns(_uid: UUID, interaction_id: str) -> bool:
        return interaction_id in owned

    async def fake_record(_uid: UUID, interaction_id: str) -> None:
        owned.add(interaction_id)

    repo = Mock(
        get_persona_and_active_slice=AsyncMock(return_value=(persona, "[]")),
        create_task_record=AsyncMock(return_value=TASK_ID),
        append_episodic_log=AsyncMock(),
        owns_interaction=AsyncMock(side_effect=fake_owns),
        record_interaction=AsyncMock(side_effect=fake_record),
    )
    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", AsyncMock(return_value=None))
    monkeypatch.setattr(orchestrator, "compute_embedding", AsyncMock(return_value=None))
    upd_mock = AsyncMock()
    monkeypatch.setattr(orchestrator, "update_usage_event_details", upd_mock)

    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        r1 = await http.post("/api/v1/orchestrator/voice-turn", json={"voice_transcript": "Поставь купить воду"})
        assert r1.status_code == 200
        body1 = r1.json()
        assert body1["interaction_id"] == f"{FAST_INTERACTION_PREFIX}raw-int-1"
        assert "Поставил задачу «Купить воду»" in body1["spoken_reply"]
        assert len(client.requests) == 1
        assert client.requests[0]["config"].thinking_config.thinking_level == types.ThinkingLevel.LOW
        assert upd_mock.await_args_list[-1].kwargs.get("output_preview") == body1["spoken_reply"]

        # Invalid fast ID must still be rejected with 403
        r_bad = await http.post(
            "/api/v1/orchestrator/voice-turn",
            json={"voice_transcript": "Что я поставил?", "previous_interaction_id": "fast:not-owned"},
        )
        assert r_bad.status_code == 403

        # Valid fast:<id> continuation passes compact session history via contents only
        r2 = await http.post(
            "/api/v1/orchestrator/voice-turn",
            json={"voice_transcript": "И как она называется?", "previous_interaction_id": body1["interaction_id"]},
        )
        assert r2.status_code == 200
        assert len(client.requests) == 2
        req2 = client.requests[1]
        assert req2["transport"] == "generate_content"
        assert len(req2["contents"]) == 3
        assert req2["contents"][0].role == "user" and "Поставь купить воду" in req2["contents"][0].parts[0].text
        assert req2["contents"][1].role == "model" and "Купить воду" in req2["contents"][1].parts[0].text
        assert "И как она называется?" in req2["contents"][2].parts[0].text
        assert "Купить воду" not in req2["config"].system_instruction


async def test_orchestrator_executes_round_tools_concurrently_and_preserves_order(
    state: AppState, persona: UserPersonaState, monkeypatch: pytest.MonkeyPatch
) -> None:
    started: list[str] = []
    both_entered = asyncio.Event()

    async def slow_dispatch(name: str, args: dict, _ctx: object) -> ToolOutcome:
        key = str(args.get("title") or name)
        started.append(key)
        if len(started) == 2:
            both_entered.set()
        await asyncio.wait_for(both_entered.wait(), timeout=1.0)
        if key == "second":
            await asyncio.sleep(0.01)
        return ToolOutcome(
            {"status": "idea_saved", "idea_id": f"id-{key}", "title": key},
            action={"tool": name, "result": {"title": key}},
        )

    client = FakeLLMClient(
        [
            {
                "id": "par-1",
                "status": "requires_action",
                "steps": [
                    {"type": "function_call", "id": "call-1", "name": "manage_ideas", "arguments": {"action": "save", "title": "first"}},
                    {"type": "function_call", "id": "call-2", "name": "manage_ideas", "arguments": {"action": "save", "title": "second"}},
                ],
            }
        ]
    )
    state.genai_client = client
    repo = Mock(
        get_persona_and_active_slice=AsyncMock(return_value=(persona, "[]")),
        append_episodic_log=AsyncMock(),
        owns_interaction=AsyncMock(return_value=True),
        record_interaction=AsyncMock(),
    )
    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "dispatch", slow_dispatch)
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", AsyncMock(return_value=None))
    monkeypatch.setattr(orchestrator, "compute_embedding", AsyncMock(return_value=None))

    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        resp = await http.post("/api/v1/orchestrator/voice-turn", json={"voice_transcript": "Запиши две идеи"})
    assert resp.status_code == 200
    body = resp.json()
    assert [a["result"]["title"] for a in body["executed_actions"]] == ["first", "second"]
    assert body["spoken_reply"] == "Сохранил идею «first». Сохранил идею «second»."
