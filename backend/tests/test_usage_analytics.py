"""P-18 tests for pricing math, zero double-counting ledger writes, Live deltas, and analytics API endpoints."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone
from decimal import Decimal
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock

import httpx
import pytest
from fastapi import FastAPI

from app.api import analytics as analytics_api
from app.api import orchestrator as orchestrator_api
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState, get_db, get_runtime
from app.schemas.persona import UserPersonaState
from app.services import llm, usage_ledger
from app.services.embeddings import compute_embedding
from app.services.tts import synthesize_tts_kick
from app.services.usage import UsageMeter
from tests.test_interactions import USER_ID, completed, persona, post_tool_turn, state, task_call  # noqa: F401
from tests.test_interactions import tool_app as tool_app  # noqa: F401
from tests.fakes import FakeLLMClient, wav_audio


def test_estimate_call_cost_handles_cached_uncached_unknown_and_missing_honestly() -> None:
    # 1M uncached @ $1.50 + 1M cached @ $0.075 + 500k output @ $7.50 = $5.325
    priced = usage_ledger.estimate_call_cost(
        model="gemini-4-hydrogen",
        modality="text",
        input_tokens=2_000_000,
        cached_tokens=1_000_000,
        output_tokens=500_000,
    )
    assert priced.pricing_status == "priced"
    assert priced.estimated_cost_usd == Decimal("5.32500000")
    assert priced.price_snapshot["price_version"] == usage_ledger.PRICE_CATALOG_VERSION

    tts = usage_ledger.estimate_call_cost(
        model="gemini-3.8-flash-tts",
        modality="audio_tts",
        input_tokens=100_000,
        cached_tokens=0,
        output_tokens=200_000,
    )
    assert tts.pricing_status == "priced"
    assert tts.estimated_cost_usd == Decimal("1.85000000")

    live_audio = usage_ledger.estimate_call_cost(
        model="gemini-3.8-live",
        modality="live_audio",
        input_tokens=100_000,
        cached_tokens=0,
        output_tokens=100_000,
    )
    assert live_audio.pricing_status == "priced"
    assert live_audio.estimated_cost_usd == Decimal("1.50000000")

    live_cached_unpriced = usage_ledger.estimate_call_cost(
        model="gemini-3.8-live",
        modality="live_audio",
        input_tokens=1000,
        cached_tokens=200,
        output_tokens=100,
    )
    assert live_cached_unpriced.estimated_cost_usd is None
    assert live_cached_unpriced.pricing_status == "unknown_cached_price"

    emb = usage_ledger.estimate_call_cost(
        model="models/gemini-embedding-001",
        modality="embedding",
        input_tokens=1000,
        cached_tokens=None,
        output_tokens=0,
    )
    assert emb.pricing_status == "priced"
    assert emb.estimated_cost_usd == Decimal("0.00015000")

    unknown_model = usage_ledger.estimate_call_cost(
        model="future-unknown-model",
        modality="text",
        input_tokens=1000,
        cached_tokens=0,
        output_tokens=100,
    )
    assert unknown_model.estimated_cost_usd is None
    assert unknown_model.pricing_status == "unknown_model_price"

    missing_counters = usage_ledger.estimate_call_cost(
        model="gemini-4-hydrogen",
        modality="text",
        input_tokens=None,
        cached_tokens=0,
        output_tokens=0,
    )
    assert missing_counters.estimated_cost_usd is None
    assert missing_counters.pricing_status == "missing_usage_counters"

    failed_zero = usage_ledger.estimate_call_cost(
        model="gemini-4-hydrogen",
        modality="text",
        input_tokens=0,
        cached_tokens=0,
        output_tokens=0,
        outcome="error",
    )
    assert failed_zero.estimated_cost_usd is None
    assert failed_zero.pricing_status == "missing_usage_counters"


async def test_nested_calls_and_turn_record_once_per_provider_request(
    state: AppState,  # noqa: F811
    tool_app: tuple[FastAPI, Mock],  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    app, _ = tool_app
    captured: list[usage_ledger.UsageEventRecord] = []

    async def _capture_write(pool: object, record: usage_ledger.UsageEventRecord) -> None:
        captured.append(record)

    monkeypatch.setattr(usage_ledger, "write_usage_event", _capture_write)
    monkeypatch.setattr(orchestrator_api, "compute_embedding", compute_embedding)

    first = {
        "id": "step-1",
        "status": "requires_action",
        "model": "gemini-4-hydrogen",
        "steps": [task_call("call-1")],
        "usage": {"total_input_tokens": 2000, "total_cached_tokens": 1000, "total_output_tokens": 100},
    }
    second = {
        **completed("step-2", "Готово, поставил задачу."),
        "model": "gemini-4-hydrogen",
        "usage": {"total_input_tokens": 2500, "total_cached_tokens": 1500, "total_output_tokens": 120},
    }
    state.genai_client = FakeLLMClient([first, second])
    state.genai_client.aio.models = SimpleNamespace(
        embed_content=AsyncMock(
            return_value=SimpleNamespace(
                embeddings=[SimpleNamespace(values=[0.1] * 768, statistics=SimpleNamespace(token_count=12))]
            )
        )
    )
    state.settings.enable_reply_tts = False
    state.settings.orchestrator_fast_confirm_enabled = False

    resp = await post_tool_turn(app)
    assert resp.status_code == 200

    # 2 orchestrator rounds + 1 background embedding = 3 events, zero double counting.
    assert [r.purpose for r in captured] == ["orchestrator", "orchestrator", "embedding"]
    assert captured[0].round_index == 1
    assert captured[0].tools_invoked == ("create_task",)
    assert captured[0].input_tokens == 2000
    assert captured[0].cached_tokens == 1000
    assert captured[1].round_index == 2
    assert captured[2].input_tokens == 12
    assert all(r.request_id == captured[0].request_id for r in captured)

    # Direct TTS & nested question meter test
    captured.clear()
    parent_meter = UsageMeter(scope="orchestrator")
    state.genai_client = FakeLLMClient(
        [
            {
                "id": "sub-1",
                "status": "completed",
                "model": "gemini-4-hydrogen",
                "output_text": "Ответ 42",
                "usage": {"total_input_tokens": 500, "total_cached_tokens": 0, "total_output_tokens": 20},
            }
        ]
    )
    with parent_meter:
        await llm.create_interaction(
            state.genai_client,
            usage_meter=parent_meter,
            usage_context={
                "state": state,
                "user_id": USER_ID,
                "purpose": "assistant_question",
                "endpoint": "tool:answer_question",
                "modality": "text",
                "request_id": "req-nested",
            },
            model="gemini-4-hydrogen",
            input="2+2",
        )
    assert len(captured) == 1
    assert captured[0].purpose == "assistant_question"

    # TTS & Embeddings helpers write their own event when user_id is given
    expected_wav = wav_audio()
    tts_client = FakeLLMClient(
        [
            {
                "id": "tts-1",
                "status": "completed",
                "output_audio": expected_wav,
                "usage": {"total_input_tokens": 40, "total_cached_tokens": 0, "total_output_tokens": 120},
            }
        ]
    )
    state.genai_client = tts_client
    state.genai_client.aio.models = SimpleNamespace(
        embed_content=AsyncMock(
            return_value=SimpleNamespace(
                embeddings=[SimpleNamespace(values=[0.2] * 768, statistics=SimpleNamespace(token_count=25))]
            )
        )
    )
    captured.clear()
    wav = await synthesize_tts_kick("Проверка", state=state, user_id=USER_ID, request_id="r-tts")
    vec = await compute_embedding("запрос", state=state, user_id=USER_ID, request_id="r-emb")
    assert wav == expected_wav["data"] and vec is not None
    assert [c.purpose for c in captured] == ["tts", "embedding"]
    assert captured[0].modality == "audio_tts" and captured[1].modality == "embedding"


def test_extract_live_usage_and_embedding_usage() -> None:
    meta = SimpleNamespace(
        prompt_token_count=300,
        tool_use_prompt_token_count=50,
        cached_content_token_count=None,
        response_token_count=80,
        thoughts_token_count=20,
    )
    assert usage_ledger.extract_live_usage(meta) == (350, 0, 100)
    assert usage_ledger.extract_live_usage(SimpleNamespace(prompt_token_count=None)) == (None, None, None)

    emb_resp = SimpleNamespace(
        embeddings=[SimpleNamespace(statistics=SimpleNamespace(token_count=42), values=[0.1])]
    )
    assert usage_ledger.extract_embedding_usage(emb_resp) == (42, None, 0)
    assert usage_ledger.extract_embedding_usage(SimpleNamespace(embeddings=[SimpleNamespace(values=[0.1])])) == (
        None,
        None,
        None,
    )


async def test_analytics_summary_and_history_endpoints(
    state: AppState,  # noqa: F811
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    now = datetime(2026, 11, 28, 12, 0, 0, tzinfo=timezone.utc)  # 21:00 Asia/Tokyo
    persona_obj = persona
    sample_events = [
        {
            "id": "e1",
            "created_at": now - timedelta(minutes=20),
            "purpose": "orchestrator",
            "endpoint": "/api/v1/orchestrator/voice-turn",
            "configured_model": "gemini-4-hydrogen",
            "reported_model": "gemini-4-hydrogen",
            "modality": "text",
            "outcome": "completed",
            "latency_ms": 1200,
            "tools_invoked": ["lookup_place_info", "plan_commute"],
            "request_id": "req-1",
            "session_id": "int-1",
            "round_index": 1,
            "input_tokens": 4000,
            "cached_tokens": 2000,
            "output_tokens": 120,
            "estimated_cost_usd": 0.00405,
            "pricing_status": "priced",
            "price_version": "2026-11-28-v1",
        },
        {
            "id": "e2",
            "created_at": now - timedelta(minutes=10),
            "purpose": "place_lookup",
            "endpoint": "tool:lookup_place_info",
            "configured_model": "gemini-4-hydrogen",
            "reported_model": "gemini-4-hydrogen",
            "modality": "text",
            "outcome": "error",
            "latency_ms": 3400,
            "tools_invoked": ["google_maps"],
            "request_id": "req-1",
            "session_id": None,
            "round_index": 1,
            "input_tokens": None,
            "cached_tokens": None,
            "output_tokens": None,
            "estimated_cost_usd": None,
            "pricing_status": "missing_usage_counters",
            "price_version": "2026-11-28-v1",
        },
        {
            "id": "e3",
            "created_at": now - timedelta(days=3),
            "purpose": "tts",
            "endpoint": "service:tts",
            "configured_model": "gemini-3.8-flash-tts",
            "reported_model": "gemini-3.8-flash-tts",
            "modality": "audio_tts",
            "outcome": "completed",
            "latency_ms": 800,
            "tools_invoked": [],
            "request_id": "req-2",
            "session_id": "tts-1",
            "round_index": 1,
            "input_tokens": 100,
            "cached_tokens": 0,
            "output_tokens": 500,
            "estimated_cost_usd": 0.00455,
            "pricing_status": "priced",
            "price_version": "2026-11-28-v1",
        },
    ]

    class FakeRepo:
        def __init__(self, pool: object) -> None:
            pass

        async def get_persona_and_active_slice(self, user_id: object) -> tuple[object, str]:
            return persona_obj, "[]"

        async def list_usage_events_in_range(
            self,
            user_id: object,
            *,
            start_utc: datetime,
            end_utc: datetime,
            model: str | None = None,
            purpose: str | None = None,
            outcome: str | None = None,
        ) -> list[dict]:
            rows = [e for e in sample_events if start_utc <= e["created_at"] <= end_utc]
            if model:
                rows = [e for e in rows if e["configured_model"] == model]
            if purpose:
                rows = [e for e in rows if e["purpose"] == purpose]
            return rows

        async def list_usage_events_page(
            self,
            user_id: object,
            *,
            start_utc: datetime,
            end_utc: datetime,
            model: str | None = None,
            purpose: str | None = None,
            outcome: str | None = None,
            limit: int = 30,
            offset: int = 0,
        ) -> tuple[list[dict], int]:
            rows = await self.list_usage_events_in_range(
                user_id, start_utc=start_utc, end_utc=end_utc, model=model, purpose=purpose, outcome=outcome
            )
            rows.sort(key=lambda r: r["created_at"], reverse=True)
            return rows[offset : offset + limit], len(rows)

    monkeypatch.setattr(analytics_api, "MemoryRepository", FakeRepo)
    monkeypatch.setattr(
        analytics_api,
        "datetime",
        SimpleNamespace(now=lambda tz=None: now if tz == timezone.utc else now.astimezone(tz), combine=datetime.combine),
    )

    state.settings.device_tokens = {USER_ID: []}
    from pydantic import SecretStr

    state.settings.device_tokens = {USER_ID: [SecretStr("dev-tok")]}
    app = create_app()
    app.state.runtime = state
    app.dependency_overrides[get_runtime] = lambda: state
    app.dependency_overrides[get_db] = lambda: Mock()

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        assert (await client.get("/api/v1/analytics/usage/summary")).status_code == 401
        assert (await client.get("/api/v1/analytics/usage/history")).status_code == 401

        headers = {"Authorization": "Bearer dev-tok"}
        r_24h = await client.get("/api/v1/analytics/usage/summary?range=24h", headers=headers)
        assert r_24h.status_code == 200
        d24 = r_24h.json()
        assert d24["bucket_size"] == "1h"
        assert d24["summary"]["requests_total"] == 2
        assert d24["summary"]["requests_failed"] == 1
        assert d24["summary"]["error_rate_pct"] == 50.0
        assert d24["summary"]["latency_p50_ms"] == 1200
        assert d24["summary"]["latency_p95_ms"] == 3400
        assert d24["summary"]["cache_hit_ratio_pct"] == 50.0
        assert d24["summary"]["cost_completeness"] == "partial"
        assert d24["summary"]["unpriced_requests"] == 1
        assert d24["summary"]["estimated_cost_usd"] == pytest.approx(0.00405)
        assert d24["month_total"]["requests"] == 3
        assert d24["month_total"]["estimated_cost_usd"] == pytest.approx(0.0086)
        assert {b["tool"] for b in d24["by_tool"]} == {"lookup_place_info", "plan_commute", "google_maps"}
        assert "предоплаты" in d24["billing_disclaimer"]

        r_1h = await client.get("/api/v1/analytics/usage/summary?range=1h", headers=headers)
        assert r_1h.status_code == 200 and r_1h.json()["bucket_size"] == "5m"

        r_7d = await client.get("/api/v1/analytics/usage/summary?range=7d", headers=headers)
        assert r_7d.status_code == 200 and r_7d.json()["bucket_size"] == "1d"
        assert r_7d.json()["summary"]["requests_total"] == 3

        r_bad_custom = await client.get(
            "/api/v1/analytics/usage/summary?range=custom&start_iso=2026-11-28&end_iso=2026-11-25",
            headers=headers,
        )
        assert r_bad_custom.status_code == 422

        r_hist = await client.get("/api/v1/analytics/usage/history?range=7d&limit=2&offset=0", headers=headers)
        assert r_hist.status_code == 200
        hd = r_hist.json()
        assert hd["total_count"] == 3
        assert hd["has_more"] is True
        assert len(hd["items"]) == 2
        assert hd["items"][0]["id"] == "e2"
        assert hd["items"][0]["pricing_status"] == "missing_usage_counters"
        assert hd["items"][1]["purpose_label"] == "Оркестратор (планирование и действия)"

    # Verify MemoryRepository SQL builder directly preserves parameterized user/model/purpose scoping
    where_sql, params = MemoryRepository._build_usage_where(
        USER_ID,
        now - timedelta(hours=1),
        now,
        model="gemini-4-hydrogen",
        purpose="orchestrator",
    )
    assert "user_id = $1" in where_sql and "configured_model = $4" in where_sql and "purpose = $5" in where_sql
    assert params[3:] == ["gemini-4-hydrogen", "orchestrator"]


async def test_write_usage_event_inserts_into_non_mock_pool() -> None:
    class _AcquireCtx:
        def __init__(self, conn: SimpleNamespace) -> None:
            self._conn = conn

        async def __aenter__(self) -> SimpleNamespace:
            return self._conn

        async def __aexit__(self, exc_type: object, exc: object, tb: object) -> None:
            return None

    class FakePool:
        def __init__(self, execute_fn: AsyncMock) -> None:
            self._conn = SimpleNamespace(execute=execute_fn)

        def acquire(self) -> _AcquireCtx:
            return _AcquireCtx(self._conn)

    execute_ok = AsyncMock()
    recorded = await usage_ledger.record_usage_event(
        FakePool(execute_ok),
        user_id=USER_ID,
        request_id="r-sql",
        endpoint="POST /api/v1/orchestrator/turn",
        purpose="orchestrator",
        configured_model="gemini-4-hydrogen",
        modality="text",
        outcome="completed",
        input_tokens=100,
        cached_tokens=20,
        output_tokens=30,
        tools_invoked=("create_task",),
        latency_ms=420,
    )
    assert recorded is not None
    assert execute_ok.await_count == 1
    sql_arg = execute_ok.call_args.args[0]
    assert "INSERT INTO llm_usage_events" in sql_arg
    args = execute_ok.call_args.args[1:]
    assert args[1] == USER_ID
    assert args[3] == "orchestrator"
    assert args[4] == "POST /api/v1/orchestrator/turn"
    assert args[5] == "gemini-4-hydrogen"
    assert args[10] == ["create_task"]
    assert args[17] > Decimal("0")
    assert args[18] == "priced"

    # DB errors in telemetry must never propagate to user requests
    failing_pool = FakePool(AsyncMock(side_effect=RuntimeError("db temporarily down")))
    await usage_ledger.record_usage_event(
        failing_pool,
        user_id=USER_ID,
        request_id="r-sql-fail",
        endpoint="POST /api/v1/orchestrator/turn",
        purpose="orchestrator",
        configured_model="gemini-4-hydrogen",
        modality="text",
        outcome="completed",
        input_tokens=100,
        cached_tokens=20,
        output_tokens=30,
        tools_invoked=("create_task",),
        latency_ms=420,
    )


async def test_preview_tool_sanitization_and_update_event_details() -> None:
    sanitized = usage_ledger.sanitize_preview(
        "  Привет\n  AIzaSySecretKey1234567890   Bearer my-secret-token-xyz   token=abc123  "
    )
    assert sanitized is not None
    assert "AIzaSy" not in sanitized and "my-secret-token-xyz" not in sanitized and "abc123" not in sanitized
    assert "[REDACTED_KEY]" in sanitized and "Bearer [REDACTED]" in sanitized

    args_str = usage_ledger.sanitize_tool_args(
        {"title": "Банк Кофу", "image_base64": "AAAA", "token": "secret", "duration_min": 45}
    )
    assert args_str is not None
    assert "Банк Кофу" in args_str and "AAAA" not in args_str and "[omitted]" in args_str

    detail = usage_ledger.build_tool_detail(
        "create_task",
        {"title": "Сходить в банк"},
        payload={"status": "created", "task_id": "t-1", "embedding": [0.1, 0.2]},
        duration_ms=85,
    )
    assert detail["name"] == "create_task"
    assert detail["status"] == "created"
    assert detail["duration_ms"] == 85
    assert "embedding" in (detail["result_summary"] or "") and "[omitted]" in (detail["result_summary"] or "")

    class _AcquireCtx:
        def __init__(self, conn: SimpleNamespace) -> None:
            self._conn = conn

        async def __aenter__(self) -> SimpleNamespace:
            return self._conn

        async def __aexit__(self, exc_type: object, exc: object, tb: object) -> None:
            return None

    class FakePool:
        def __init__(self, execute_fn: AsyncMock) -> None:
            self._conn = SimpleNamespace(execute=execute_fn)

        def acquire(self) -> _AcquireCtx:
            return _AcquireCtx(self._conn)

    execute_upd = AsyncMock()
    ev_id = USER_ID
    await usage_ledger.update_usage_event_details(
        FakePool(execute_upd),
        user_id=USER_ID,
        event_id=ev_id,
        tool_details=[detail],
        output_preview="Обновленный итог",
    )
    assert execute_upd.await_count == 1
    assert "UPDATE llm_usage_events" in execute_upd.call_args.args[0]
    assert execute_upd.call_args.args[1] == ev_id
    assert execute_upd.call_args.args[2] == USER_ID
    assert "create_task" in execute_upd.call_args.args[3]
    assert execute_upd.call_args.args[4] == "Обновленный итог"


async def test_orchestrator_turn_captures_previews_and_groups_into_turn(
    state: AppState,  # noqa: F811
    tool_app: tuple[FastAPI, Mock],  # noqa: F811
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    app, _ = tool_app
    rows: list[dict] = []

    async def _capture_write(pool: object, record: usage_ledger.UsageEventRecord) -> None:
        rows.append(
            {
                "id": str(record.id),
                "created_at": record.created_at,
                "purpose": record.purpose,
                "endpoint": record.endpoint,
                "configured_model": record.configured_model,
                "reported_model": record.reported_model,
                "modality": record.modality,
                "outcome": record.outcome,
                "latency_ms": record.latency_ms,
                "tools_invoked": list(record.tools_invoked),
                "request_id": record.request_id,
                "session_id": record.session_id,
                "round_index": record.round_index,
                "input_tokens": record.input_tokens,
                "cached_tokens": record.cached_tokens,
                "output_tokens": record.output_tokens,
                "estimated_cost_usd": float(record.estimated_cost_usd) if record.estimated_cost_usd is not None else None,
                "pricing_status": record.pricing_status,
                "price_version": record.price_version,
                "input_preview": record.input_preview,
                "output_preview": record.output_preview,
                "tool_details": list(record.tool_details),
            }
        )

    async def _capture_update(
        pool: object,
        *,
        user_id: object,
        event_id: object,
        tool_details: list[dict] | None = None,
        output_preview: str | None = None,
    ) -> None:
        for row in rows:
            if row["id"] == str(event_id):
                if tool_details is not None:
                    row["tool_details"] = tool_details
                if output_preview is not None:
                    row["output_preview"] = output_preview

    monkeypatch.setattr(usage_ledger, "write_usage_event", _capture_write)
    monkeypatch.setattr(usage_ledger, "update_usage_event_details", _capture_update)
    monkeypatch.setattr(orchestrator_api, "update_usage_event_details", _capture_update)
    monkeypatch.setattr(orchestrator_api, "compute_embedding", compute_embedding)

    first = {
        "id": "turn-step-1",
        "status": "requires_action",
        "model": "gemini-4-hydrogen",
        "steps": [task_call("call-1")],
        "usage": {"total_input_tokens": 2000, "total_cached_tokens": 1000, "total_output_tokens": 80},
    }
    second = {
        **completed("turn-step-2", "Задача создана на завтра."),
        "model": "gemini-4-hydrogen",
        "usage": {"total_input_tokens": 2400, "total_cached_tokens": 1200, "total_output_tokens": 60},
    }
    state.genai_client = FakeLLMClient([first, second])
    state.genai_client.aio.models = SimpleNamespace(
        embed_content=AsyncMock(
            return_value=SimpleNamespace(
                embeddings=[SimpleNamespace(values=[0.1] * 768, statistics=SimpleNamespace(token_count=15))]
            )
        )
    )
    state.settings.enable_reply_tts = False
    state.settings.orchestrator_fast_confirm_enabled = False

    resp = await post_tool_turn(app)
    assert resp.status_code == 200
    assert len(rows) == 3

    from zoneinfo import ZoneInfo

    turns = usage_ledger.group_usage_turns(rows, owner_tz=ZoneInfo("Asia/Tokyo"))
    assert len(turns) == 1
    turn = turns[0]
    assert turn["step_count"] == 3
    assert turn["primary_purpose"] == "orchestrator"
    assert turn["input_preview"]
    assert turn["output_preview"] == "Задача создана на завтра."
    assert turn["tools_invoked"] == ["create_task"]
    assert len(turn["tool_details"]) == 1
    assert turn["tool_details"][0]["name"] == "create_task"
    assert turn["tool_details"][0]["status"] == "created"
    assert turn["tool_details"][0]["result_summary"]
    assert turn["cost_completeness"] == "complete"
    assert [s["round_index"] for s in turn["steps"]] == [1, 2, 1]


async def test_analytics_turns_endpoint_groups_and_paginates(
    state: AppState,  # noqa: F811
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    now = datetime(2026, 11, 29, 6, 0, 0, tzinfo=timezone.utc)  # 15:00 Asia/Tokyo
    persona_obj = persona
    events = [
        {
            "id": "ev-r1",
            "created_at": now - timedelta(minutes=3),
            "purpose": "orchestrator",
            "endpoint": "/api/v1/orchestrator/voice-turn",
            "configured_model": "gemini-4-hydrogen",
            "reported_model": "gemini-4-hydrogen",
            "modality": "text",
            "outcome": "completed",
            "latency_ms": 3400,
            "tools_invoked": ["list_schedule"],
            "request_id": "turn-req-1",
            "session_id": "s1",
            "round_index": 1,
            "input_tokens": 8000,
            "cached_tokens": 0,
            "output_tokens": 60,
            "estimated_cost_usd": 0.01245,
            "pricing_status": "priced",
            "price_version": "2026-11-28-v1",
            "input_preview": "Какие планы на понедельник?",
            "output_preview": None,
            "tool_details": [
                {
                    "name": "list_schedule",
                    "status": "ok",
                    "duration_ms": 18,
                    "args_summary": '{"days_ahead": 2}',
                    "result_summary": "Найдено 4 события",
                }
            ],
        },
        {
            "id": "ev-r2",
            "created_at": now - timedelta(minutes=2, seconds=50),
            "purpose": "orchestrator",
            "endpoint": "/api/v1/orchestrator/voice-turn",
            "configured_model": "gemini-4-hydrogen",
            "reported_model": "gemini-4-hydrogen",
            "modality": "text",
            "outcome": "completed",
            "latency_ms": 6800,
            "tools_invoked": [],
            "request_id": "turn-req-1",
            "session_id": "s2",
            "round_index": 2,
            "input_tokens": 11000,
            "cached_tokens": 0,
            "output_tokens": 300,
            "estimated_cost_usd": 0.01875,
            "pricing_status": "priced",
            "price_version": "2026-11-28-v1",
            "input_preview": None,
            "output_preview": "В понедельник пары с 9:00 и зал в 18:00.",
            "tool_details": [],
        },
        {
            "id": "ev-emb",
            "created_at": now - timedelta(minutes=2, seconds=49),
            "purpose": "embedding",
            "endpoint": "/api/v1/orchestrator/voice-turn",
            "configured_model": "gemini-embedding-001",
            "reported_model": None,
            "modality": "embedding",
            "outcome": "completed",
            "latency_ms": 500,
            "tools_invoked": [],
            "request_id": "turn-req-1",
            "session_id": None,
            "round_index": 1,
            "input_tokens": None,
            "cached_tokens": None,
            "output_tokens": None,
            "estimated_cost_usd": None,
            "pricing_status": "missing_usage_counters",
            "price_version": "2026-11-28-v1",
            "input_preview": "Какие планы на понедельник? -> В понедельник пары...",
            "output_preview": "768-d вектор",
            "tool_details": [],
        },
        {
            "id": "ev-arch",
            "created_at": now - timedelta(hours=5),
            "purpose": "archivist",
            "endpoint": "worker:archivist",
            "configured_model": "gemini-4-hydrogen",
            "reported_model": "gemini-4-hydrogen",
            "modality": "text",
            "outcome": "completed",
            "latency_ms": 17000,
            "tools_invoked": [],
            "request_id": "2026-11-29",
            "session_id": "s-arch",
            "round_index": 1,
            "input_tokens": 11500,
            "cached_tokens": 0,
            "output_tokens": 750,
            "estimated_cost_usd": 0.022875,
            "pricing_status": "priced",
            "price_version": "2026-11-28-v1",
            "input_preview": "Ночной разбор 2026-11-29",
            "output_preview": "Профиль обновлён",
            "tool_details": [],
        },
    ]

    class FakeRepo:
        def __init__(self, pool: object) -> None:
            pass

        async def get_persona_and_active_slice(self, user_id: object) -> tuple[object, str]:
            return persona_obj, "[]"

        async def list_usage_events_in_range(
            self,
            user_id: object,
            *,
            start_utc: datetime,
            end_utc: datetime,
            model: str | None = None,
            purpose: str | None = None,
            outcome: str | None = None,
        ) -> list[dict]:
            rows = [e for e in events if start_utc <= e["created_at"] <= end_utc]
            if model:
                rows = [e for e in rows if e["configured_model"] == model]
            if purpose:
                rows = [e for e in rows if e["purpose"] == purpose]
            if outcome:
                rows = [e for e in rows if e["outcome"] == outcome]
            return rows

    monkeypatch.setattr(analytics_api, "MemoryRepository", FakeRepo)
    monkeypatch.setattr(
        analytics_api,
        "datetime",
        SimpleNamespace(now=lambda tz=None: now if tz == timezone.utc else now.astimezone(tz), combine=datetime.combine),
    )

    from pydantic import SecretStr

    state.settings.device_tokens = {USER_ID: [SecretStr("dev-tok")]}
    app = create_app()
    app.state.runtime = state
    app.dependency_overrides[get_runtime] = lambda: state
    app.dependency_overrides[get_db] = lambda: Mock()

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        assert (await client.get("/api/v1/analytics/usage/turns")).status_code == 401
        headers = {"Authorization": "Bearer dev-tok"}

        p1 = await client.get("/api/v1/analytics/usage/turns?range=24h&limit=1&offset=0", headers=headers)
        assert p1.status_code == 200
        d1 = p1.json()
        assert d1["total_count"] == 2
        assert d1["has_more"] is True
        assert len(d1["items"]) == 1
        t1 = d1["items"][0]
        assert t1["turn_id"] == "req:turn-req-1"
        assert t1["step_count"] == 3
        assert t1["primary_purpose"] == "orchestrator"
        assert t1["input_preview"] == "Какие планы на понедельник?"
        assert t1["output_preview"] == "В понедельник пары с 9:00 и зал в 18:00."
        assert t1["tools_invoked"] == ["list_schedule"]
        assert t1["tool_details"][0]["name"] == "list_schedule"
        assert t1["total_latency_ms"] == 10700
        assert t1["cost_completeness"] == "partial"
        assert t1["unpriced_steps"] == 1
        assert t1["estimated_cost_usd"] == pytest.approx(0.0312)
        assert [s["round_index"] for s in t1["steps"]] == [1, 2, 1]

        p2 = await client.get("/api/v1/analytics/usage/turns?range=24h&limit=1&offset=1", headers=headers)
        assert p2.status_code == 200
        d2 = p2.json()
        assert d2["has_more"] is False
        assert d2["items"][0]["primary_purpose"] == "archivist"
        assert d2["items"][0]["output_preview"] == "Профиль обновлён"
