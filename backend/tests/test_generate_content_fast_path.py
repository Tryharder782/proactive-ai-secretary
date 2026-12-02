"""P-73 tests: GenerateContent orchestrator/question gateway, bounded session memory, 7d preview, and 1-RTT SQL."""

from datetime import date, datetime, timedelta, timezone
from decimal import Decimal
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock
from uuid import uuid4
from zoneinfo import ZoneInfo

import httpx
import pytest
from google.genai import types

from app.api import orchestrator
from app.db.repository import MemoryRepository, _format_upcoming_week_compact
from app.main import create_app
from app.prompts import build_orchestrator_system_prompt, build_orchestrator_turn_input
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.services.usage_ledger import estimate_call_cost, extract_generate_content_usage
from tests.fakes import FakeGenerateContentResponse, FakeLLMClient
from tests.test_interactions import TASK_ID, USER_ID, persona as persona, state as state


def _scripted_gc_client(responses: list[types.GenerateContentResponse]) -> SimpleNamespace:
    recorded: list[dict] = []
    queue = list(responses)

    async def generate_content(*, model: str, contents: object, config: object = None) -> types.GenerateContentResponse:
        recorded.append({"model": model, "contents": list(contents), "config": config})  # type: ignore[arg-type]
        return queue.pop(0)

    return SimpleNamespace(
        requests=recorded,
        aio=SimpleNamespace(models=SimpleNamespace(generate_content=generate_content)),
    )


def _mock_repo(persona: UserPersonaState, *, history: list[dict[str, str]] | None = None) -> tuple[MemoryRepository, Mock]:
    stored_sessions: dict[str, list[dict[str, str]]] = {}

    class StubRepo(MemoryRepository):
        def __init__(self) -> None:
            pass

        async def get_interaction_history(self, user_id, interaction_id):
            if interaction_id not in stored_sessions:
                return False, []
            return True, list(stored_sessions[interaction_id])

        async def record_interaction_with_history(self, user_id, interaction_id, turn_history):
            stored_sessions[interaction_id] = list(turn_history)

        async def get_orchestrator_turn_context(self, user_id, *, now_utc=None):
            return persona, "[]", "Пт 04.12 10:00-11:15 Алгебра [study_routine] @301"

        async def create_task_record(self, user_id, task):
            return TASK_ID

        async def append_episodic_log(self, *args, **kwargs):
            return None

    repo = StubRepo()
    if history is not None:
        stored_sessions["seed-session"] = list(history)
    return repo, stored_sessions


def test_extract_generate_content_usage_and_cached_pricing() -> None:
    # Missing usage -> all unknown
    assert extract_generate_content_usage(None) == (None, None, None)

    # Cold miss where cached_content_token_count is None normalizes to 0 and is priced cleanly
    cold_um = types.GenerateContentResponseUsageMetadata(
        prompt_token_count=8000,
        cached_content_token_count=None,
        candidates_token_count=50,
        thoughts_token_count=120,
    )
    assert extract_generate_content_usage(cold_um) == (8000, 0, 170)

    # Warm implicit cache hit + tool_use_prompt_token_count
    warm_um = types.GenerateContentResponseUsageMetadata(
        prompt_token_count=8000,
        tool_use_prompt_token_count=200,
        cached_content_token_count=6000,
        candidates_token_count=60,
        thoughts_token_count=140,
    )
    inp, cached, out = extract_generate_content_usage(warm_um)
    assert (inp, cached, out) == (8200, 6000, 200)

    est = estimate_call_cost(
        model="gemini-4-hydrogen",
        modality="text",
        input_tokens=inp,
        cached_tokens=cached,
        output_tokens=out,
    )
    assert est.pricing_status == "priced"
    # uncached 2200 * $1.50/1M + cached 6000 * $0.075/1M + out 200 * $7.50/1M = $0.00525
    assert est.estimated_cost_usd == Decimal("0.00525000")


async def test_thought_parts_are_excluded_from_spoken_reply(
    state: AppState,
    persona: UserPersonaState,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    repo, _ = _mock_repo(persona)
    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", AsyncMock(return_value=None))
    monkeypatch.setattr(orchestrator, "compute_embedding", AsyncMock(return_value=None))

    gc_client = _scripted_gc_client(
        [
            FakeGenerateContentResponse(
                candidates=[
                    types.Candidate(
                        content=types.Content(
                            role="model",
                            parts=[
                                types.Part(text="secret chain of thought", thought=True),
                                types.Part.from_text(text="Вот план на неделю."),
                            ],
                        )
                    )
                ]
            )
        ]
    )
    state.genai_client = gc_client
    app = create_app()
    app.state.runtime = state

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        res = await http.post("/api/v1/orchestrator/voice-turn", json={"voice_transcript": "Какие планы на неделю?"})

    assert res.status_code == 200
    assert res.json()["spoken_reply"] == "Вот план на неделю."
    assert "secret chain of thought" not in res.json()["spoken_reply"]
    sent_text = gc_client.requests[0]["contents"][-1].parts[0].text
    assert "<UPCOMING_WEEK>" in sent_text and "Алгебра" in sent_text


async def test_raw_model_content_with_thought_signature_preserved_across_tool_round(
    state: AppState,
    persona: UserPersonaState,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    repo, _ = _mock_repo(persona)
    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", AsyncMock(return_value=None))
    monkeypatch.setattr(orchestrator, "compute_embedding", AsyncMock(return_value=None))
    state.settings.orchestrator_fast_confirm_enabled = False

    round1_model_content = types.Content(
        role="model",
        parts=[
            types.Part(text="thinking...", thought=True, thought_signature=b"sig-opaque-123"),
            types.Part(
                function_call=types.FunctionCall(
                    id="fc-sig-1",
                    name="create_task",
                    args={"title": "Лаба", "category": "study_routine", "scheduled_at_iso": "2026-12-03T15:00:00+09:00"},
                )
            ),
        ],
    )
    gc_client = _scripted_gc_client(
        [
            FakeGenerateContentResponse(candidates=[types.Candidate(content=round1_model_content)]),
            FakeGenerateContentResponse(
                candidates=[
                    types.Candidate(
                        content=types.Content(role="model", parts=[types.Part.from_text(text="Задача поставлена.")])
                    )
                ]
            ),
        ]
    )
    state.genai_client = gc_client
    app = create_app()
    app.state.runtime = state

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        res = await http.post("/api/v1/orchestrator/voice-turn", json={"voice_transcript": "Поставь лабу"})

    assert res.status_code == 200
    assert len(gc_client.requests) == 2
    r2_contents = gc_client.requests[1]["contents"]
    assert len(r2_contents) == 3
    forwarded_model = r2_contents[1]
    assert forwarded_model.role == "model"
    assert forwarded_model.parts[0].thought is True
    assert forwarded_model.parts[0].thought_signature == b"sig-opaque-123"
    assert r2_contents[2].parts[0].function_response.id == "fc-sig-1"


async def test_bounded_session_history_caps_at_4_turns_and_excludes_tool_json(
    state: AppState,
    persona: UserPersonaState,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    repo, stored_sessions = _mock_repo(persona)
    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", AsyncMock(return_value=None))
    monkeypatch.setattr(orchestrator, "compute_embedding", AsyncMock(return_value=None))

    state.genai_client = FakeLLMClient(
        [
            {"id": f"sess-{i}", "status": "completed", "steps": [{"type": "model_output", "content": [{"type": "text", "text": f"Ответ {i}"}]}]}
            for i in range(6)
        ]
    )
    app = create_app()
    app.state.runtime = state

    prev_id = None
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        for i in range(6):
            res = await http.post(
                "/api/v1/orchestrator/voice-turn",
                json={"voice_transcript": f"Вопрос {i}", "previous_interaction_id": prev_id},
            )
            assert res.status_code == 200
            prev_id = res.json()["interaction_id"]

    # Turn 6 (index 5) carries at most 4 prior {u, a} turns (8 Content items) + 1 current user turn = 9 items
    last_contents = state.genai_client.requests[-1]["contents"]
    assert len(last_contents) == 9
    history_texts = [c.parts[0].text for c in last_contents[:-1]]
    assert history_texts == [
        "Вопрос 1",
        "Ответ 1",
        "Вопрос 2",
        "Ответ 2",
        "Вопрос 3",
        "Ответ 3",
        "Вопрос 4",
        "Ответ 4",
    ]
    assert all("task_id" not in t and "scheduled_at_local_iso" not in t for t in history_texts)
    assert prev_id in stored_sessions and len(stored_sessions[prev_id]) == 4

    # Fresh request with previous_interaction_id=None has 0 history items
    state.genai_client = FakeLLMClient(
        [{"id": "fresh-1", "status": "completed", "steps": [{"type": "model_output", "content": [{"type": "text", "text": "Чисто."}]}]}]
    )
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        fresh = await http.post("/api/v1/orchestrator/voice-turn", json={"voice_transcript": "Новый диалог"})
    assert fresh.status_code == 200
    assert len(state.genai_client.requests[0]["contents"]) == 1


async def test_orchestrator_turn_context_single_sql_and_7day_preview(persona: UserPersonaState) -> None:
    anchor_utc = datetime(2026, 12, 2, 14, 0, tzinfo=timezone.utc)  # 2026-12-02 23:00 JST
    # +36h = 2026-12-04 11:00 JST; +7d = 2026-12-09 23:00 JST
    cancelled_slot_iso = "2026-12-06T02:00:00+00:00"  # 2026-12-06 11:00 JST (Sunday)
    concrete_task = {
        "id": str(uuid4()),
        "title": "Сдать эссе",
        "category": "study_exam",
        "status": "pending",
        "scheduled_at": "2026-12-05T05:00:00+00:00",  # 14:00 JST Sat
        "deadline": "2026-12-07T09:00:00+00:00",  # 18:00 JST Mon
        "duration_min": 60,
        "recurrence_rule": None,
        "recurring_anchor_id": None,
        "location": "Кампус A-201",
    }
    row_payload = {
        "persona_payload": persona.model_dump_json(),
        "active_slice": '[{"id":"t1","title":"Сегодня"}]',
        "week_tasks": [concrete_task],
        "week_existing_keys": [
            {"title": "Сдать эссе", "scheduled_at": concrete_task["scheduled_at"]},
            {"title": "Утренняя растяжка", "scheduled_at": cancelled_slot_iso},
        ],
        "recurring_anchors": [
            {
                "id": str(uuid4()),
                "title": "Утренняя растяжка",
                "category": "life",
                "local_start_time": "11:00:00",
                "duration_min": 20,
                "recurrence_rule": "daily",
                "escalation_level": "soft_push",
                "anchor_date": "2026-11-01",
                "location": None,
            }
        ],
    }
    conn = Mock(fetchrow=AsyncMock(return_value=row_payload), fetch=AsyncMock(), fetchval=AsyncMock())
    acquire = Mock(__aenter__=AsyncMock(return_value=conn), __aexit__=AsyncMock(return_value=False))
    repo = MemoryRepository(Mock(acquire=Mock(return_value=acquire)))

    parsed_persona, active_slice, upcoming_week = await repo.get_orchestrator_turn_context(
        USER_ID,
        now_utc=anchor_utc,
    )
    assert conn.fetchrow.await_count == 1
    assert conn.fetch.await_count == 0
    assert conn.fetchval.await_count == 0
    assert parsed_persona.identity_summary.timezone == persona.identity_summary.timezone
    assert active_slice == '[{"id":"t1","title":"Сегодня"}]'

    # Concrete task includes @location and dl:deadline; cancelled 06.12 slot is omitted while 05.12 & 07.12 appear
    assert "05.12 14:00-15:00 Сдать эссе [study_exam] @Кампус A-201 dl:07.12 18:00" in upcoming_week
    assert "06.12 11:00-11:20 Утренняя растяжка" not in upcoming_week
    assert "05.12 11:00-11:20 Утренняя растяжка [life]" in upcoming_week
    assert "07.12 11:00-11:20 Утренняя растяжка [life]" in upcoming_week

    sys_prompt = build_orchestrator_system_prompt(parsed_persona.to_compact_prompt_block())
    turn_input = build_orchestrator_turn_input(
        current_time_iso="2026-12-02T23:00:00+09:00",
        active_tasks_slice_json=active_slice,
        user_voice_transcript="Какие планы на неделю?",
        upcoming_week_compact=upcoming_week,
    )
    assert "UPCOMING_WEEK" not in sys_prompt and "Сдать эссе" not in sys_prompt
    assert "<UPCOMING_WEEK>" in turn_input and "Сдать эссе" in turn_input

    # Preview lines are strictly capped at 45 items
    many_items = [
        {
            "id": f"id-{i}",
            "title": f"Task {i}",
            "category": "life",
            "scheduled_at": (anchor_utc + timedelta(hours=40 + i)).isoformat(),
            "duration_min": 30,
        }
        for i in range(60)
    ]
    capped = _format_upcoming_week_compact(many_items, tz=ZoneInfo("Asia/Tokyo"))
    assert len(capped.splitlines()) == 45


async def test_list_schedule_range_runs_in_single_sql_round_trip() -> None:
    tz = ZoneInfo("Asia/Tokyo")
    row_payload = {
        "tasks": [
            {
                "id": "task-1",
                "title": "Экзамен",
                "category": "study_exam",
                "status": "pending",
                "scheduled_at": "2026-12-04T01:00:00+00:00",  # 10:00 JST
                "deadline": None,
                "duration_min": 90,
                "recurrence_rule": None,
                "recurring_anchor_id": None,
                "location": "401",
            }
        ],
        "existing_all": [
            {"title": "Пара", "scheduled_at": "2026-12-03T05:05:00+00:00"},  # 14:05 JST Thu cancelled/materialized
        ],
        "anchors": [
            {
                "id": "anchor-1",
                "title": "Пара",
                "category": "study_routine",
                "local_start_time": "14:05:00",
                "duration_min": 75,
                "recurrence_rule": "tue,thu",
                "escalation_level": "soft_push",
                "anchor_date": "2026-10-01",
                "location": "Room B-104",
            }
        ],
    }
    conn = Mock(fetchrow=AsyncMock(return_value=row_payload), fetch=AsyncMock(), fetchval=AsyncMock())
    acquire = Mock(__aenter__=AsyncMock(return_value=conn), __aexit__=AsyncMock(return_value=False))
    repo = MemoryRepository(Mock(acquire=Mock(return_value=acquire)))

    items = await repo.list_schedule_range(
        USER_ID,
        start_date=date(2026, 12, 3),
        end_date=date(2026, 12, 8),
        owner_timezone=tz,
        include_routines=True,
    )
    assert conn.fetchrow.await_count == 1
    assert conn.fetch.await_count == 0
    assert conn.fetchval.await_count == 0
    # Dec 3 (Thu) routine was in existing_all so omitted; Dec 4 exam + Dec 8 (Tue) routine remain
    assert [(it["date"], it["title"], it["start_hhmm"]) for it in items] == [
        ("2026-12-04", "Экзамен", "10:00"),
        ("2026-12-08", "Пара", "14:05"),
    ]
