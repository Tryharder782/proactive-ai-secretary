"""Tests for P-64 durable client diagnostics persistence and remote tester report endpoint."""

from __future__ import annotations

from datetime import datetime, timezone
from uuid import UUID, uuid4

import pytest
from httpx import ASGITransport, AsyncClient

from app import main
from app.api import diagnostics as diagnostics_api
from app.api import internal as internal_api
from app.build_info import BuildInfo
from app.config import Settings
from app.runtime import AppState, get_db
from app.schemas.persona import IdentitySummary, UserPersonaState
from app.services.diagnostics import DiagnosticsStore


def _make_state(settings: Settings, *, db_pool: object | None = None) -> AppState:
    state = AppState()
    state.settings = settings
    state.diagnostics_store = DiagnosticsStore()
    if db_pool is not None:
        state.db_pool = db_pool  # type: ignore[assignment]
    return state


async def test_client_event_persists_to_postgres_and_redacts_secrets(monkeypatch: pytest.MonkeyPatch) -> None:
    user_id = uuid4()
    device_token = "tok-tester-123"
    settings = Settings(
        _env_file=None,
        gemini_api_key="test-key",
        device_tokens={user_id: [device_token]},
        internal_api_token="internal-secret",
    )
    app = main.create_app()
    fake_pool = object()
    state = _make_state(settings, db_pool=fake_pool)
    app.state.runtime = state

    recorded_calls: list[dict[str, object]] = []

    class FakeRepo:
        def __init__(self, pool: object) -> None:
            assert pool is fake_pool

        async def insert_client_diagnostic_event(self, uid: UUID, **kwargs: object) -> int:
            recorded_calls.append({"user_id": uid, **kwargs})
            return 42

    monkeypatch.setattr(diagnostics_api, "MemoryRepository", FakeRepo)

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        unauth = await client.post(
            "/api/v1/diagnostics/client-events",
            json={"source": "uncaught_exception", "code": "NPE", "message": "boom"},
        )
        assert unauth.status_code == 401

        res = await client.post(
            "/api/v1/diagnostics/client-events",
            headers={"Authorization": f"Bearer {device_token}"},
            json={
                "source": "uncaught_exception",
                "level": "error",
                "code": "IllegalStateException",
                "message": "Crash with Bearer supersecret123",
                "details": "stack AIzaSyA1234567890123456789012345",
                "device_info": "APK 95e406b / debug / POCO",
            },
        )
        assert res.status_code == 200
        assert res.json() == {"accepted": True}

    assert len(recorded_calls) == 1
    assert recorded_calls[0]["user_id"] == user_id
    assert recorded_calls[0]["code"] == "IllegalStateException"
    recent = state.diagnostics_store.recent_client_events(limit=5)
    assert recent[0]["message"] == "Crash with Bearer [REDACTED]"
    assert "[REDACTED_API_KEY]" in (recent[0]["details"] or "")


async def test_client_event_persistence_fails_open_when_db_raises(monkeypatch: pytest.MonkeyPatch) -> None:
    user_id = uuid4()
    device_token = "tok-tester-failopen"
    settings = Settings(
        _env_file=None,
        gemini_api_key="test-key",
        device_tokens={user_id: [device_token]},
        internal_api_token="internal-secret",
    )
    app = main.create_app()
    state = _make_state(settings, db_pool=object())
    app.state.runtime = state

    class BrokenRepo:
        def __init__(self, pool: object) -> None:
            pass

        async def insert_client_diagnostic_event(self, uid: UUID, **kwargs: object) -> int:
            raise RuntimeError("db unavailable")

    monkeypatch.setattr(diagnostics_api, "MemoryRepository", BrokenRepo)

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        res = await client.post(
            "/api/v1/diagnostics/client-events",
            headers={"Authorization": f"Bearer {device_token}"},
            json={"source": "main_home", "level": "warning", "code": "warn_1", "message": "minor issue"},
        )
    assert res.status_code == 200
    assert res.json() == {"accepted": True}


async def test_tester_report_requires_internal_token_and_aggregates_user_telemetry(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    tester_id = uuid4()
    other_id = uuid4()
    device_token = "tok-device"
    internal_token = "tok-internal"
    settings = Settings(
        _env_file=None,
        gemini_api_key="test-key",
        device_tokens={tester_id: [device_token]},
        internal_api_token=internal_token,
    )
    app = main.create_app()
    fake_pool = object()
    state = _make_state(settings, db_pool=fake_pool)
    state.diagnostics_store.record_voice_recognition(
        user_id=tester_id,
        connection_id="conn-1",
        provider_turn=1,
        sequence=1,
        fragment="привет",
        recognized_text="привет",
        finished=True,
        truncated=False,
        model="gemini-3.8-live",
        api_revision="rev-p64",
    )
    state.diagnostics_store.record_voice_recognition(
        user_id=other_id,
        connection_id="conn-2",
        provider_turn=1,
        sequence=1,
        fragment="чужой",
        recognized_text="чужой",
        finished=True,
        truncated=False,
        model="gemini-3.8-live",
        api_revision="rev-p64",
    )
    app.state.runtime = state
    app.dependency_overrides[get_db] = lambda: fake_pool

    persona = UserPersonaState(
        identity_summary=IdentitySummary(
            preferred_name="Пользователь",
            location="Кофу, Яманаси, Япония",
            timezone="Asia/Tokyo",
        ),
        priority_matrix={},
        daily_routine={"weekly_anchors": []},
        energy_and_procrastination_patterns={},
    )
    now_utc = datetime.now(timezone.utc)

    class FakeReportRepo:
        def __init__(self, pool: object) -> None:
            assert pool is fake_pool

        async def get_persona_and_active_slice(self, uid: UUID) -> tuple[UserPersonaState, str]:
            assert uid == tester_id
            return persona, "[]"

        async def list_usage_events_in_range(self, uid: UUID, **kwargs: object) -> list[dict[str, object]]:
            return []

        async def list_app_usage_in_range(self, uid: UUID, **kwargs: object) -> list[dict[str, object]]:
            return []

        async def count_client_diagnostic_events_by_level(
            self, uid: UUID, **kwargs: object
        ) -> dict[str, int]:
            return {"error": 1, "warning": 0, "info": 1}

        async def list_client_diagnostic_events(
            self, uid: UUID, **kwargs: object
        ) -> list[dict[str, object]]:
            return [
                {
                    "id": 7,
                    "user_id": str(tester_id),
                    "source": "uncaught_exception",
                    "level": "error",
                    "code": "RuntimeException",
                    "message": "crash sample",
                    "details": "stack",
                    "device_info": "APK rev-p64 / debug / Pixel",
                    "created_at_iso": now_utc.isoformat(),
                }
            ]

    monkeypatch.setattr(internal_api, "MemoryRepository", FakeReportRepo)
    monkeypatch.setattr(
        internal_api,
        "get_build_info",
        lambda: BuildInfo(api_version="2026.11.1", revision="rev-p64", google_genai_version="2.34.0"),
    )

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        unauth = await client.get(f"/internal/testers/{tester_id}/report")
        assert unauth.status_code == 401

        device_res = await client.get(
            f"/internal/testers/{tester_id}/report",
            headers={"Authorization": f"Bearer {device_token}"},
        )
        assert device_res.status_code == 401

        ok_res = await client.get(
            f"/internal/testers/{tester_id}/report?range=7d",
            headers={"Authorization": f"Bearer {internal_token}"},
        )
        assert ok_res.status_code == 200
        body = ok_res.json()

    assert body["user_id"] == str(tester_id)
    assert body["persona_name"] == "Пользователь"
    assert body["persona_location"] == "Кофу, Яманаси, Япония"
    assert body["client_event_counts"] == {"error": 1, "warning": 0, "info": 1}
    assert body["client_events"][0]["code"] == "RuntimeException"
    assert len(body["voice_recognitions"]) == 1
    assert body["voice_recognitions"][0]["user_id"] == str(tester_id)
