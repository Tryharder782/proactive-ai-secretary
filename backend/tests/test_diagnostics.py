"""Tests for remote client and server diagnostics telemetry (P-07)."""

from __future__ import annotations

from uuid import UUID

import httpx

from app.main import create_app
from app.runtime import AppState
from app.services.diagnostics import DiagnosticsStore
from tests.test_interactions import state as state

DEVICE_HEADERS = {"Authorization": "Bearer test-device-token"}
INTERNAL_HEADERS = {"Authorization": "Bearer test-internal-token"}


async def test_client_diagnostic_event_ingestion_and_internal_snapshot(state: AppState) -> None:
    state.diagnostics_store = DiagnosticsStore(max_entries=10)
    state.diagnostics_store.record_server_log(
        level="warning",
        logger_name="proactive_ai_backend.live",
        message="Live voice session failed",
        exception_type="InvalidStatus",
        exception_detail="HTTP 404 with Bearer secret_token_123 and AIzaSyD12345678901234567890",
    )
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetch.return_value = [
        {
            "id": "11111111-1111-1111-1111-111111111111",
            "user_id": "00000000-0000-0000-0000-000000000001",
            "task_id": None,
            "event_type": "user_reschedule",
            "raw_transcript": "Перенеси задачу",
            "system_action_taken": '{"status":"accepted"}',
            "created_at": "2026-11-08T01:55:00+00:00",
        }
    ]

    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        unauth = await client.post(
            "/api/v1/diagnostics/client-events",
            json={"source": "live_voice", "code": "ws_error", "message": "failed"},
        )
        assert unauth.status_code == 401

        ack = await client.post(
            "/api/v1/diagnostics/client-events",
            headers=DEVICE_HEADERS,
            json={
                "source": "live_voice",
                "level": "error",
                "code": "live_session_error",
                "message": "Голосовая связь прервана. Bearer my_device_secret",
                "details": "WebSocket closed 1011",
                "device_info": "Android 37 / Pixel",
            },
        )
        assert ack.status_code == 200
        assert ack.json() == {"accepted": True}

        forbidden_internal = await client.get("/internal/diagnostics/recent", headers=DEVICE_HEADERS)
        assert forbidden_internal.status_code == 401

        snap = await client.get("/internal/diagnostics/recent?limit=10", headers=INTERNAL_HEADERS)
        assert snap.status_code == 200
        body = snap.json()
        assert body["build"]["google_genai_version"] == "2.34.0"
        assert len(body["client_events"]) == 1
        client_ev = body["client_events"][0]
        assert client_ev["source"] == "live_voice"
        assert client_ev["code"] == "live_session_error"
        assert "my_device_secret" not in client_ev["message"]
        assert "[REDACTED]" in client_ev["message"]

        assert len(body["server_logs"]) == 1
        srv_log = body["server_logs"][0]
        assert srv_log["exception_type"] == "InvalidStatus"
        assert "secret_token_123" not in srv_log["exception_detail"]
        assert "AIzaSyD" not in srv_log["exception_detail"]
        assert len(body["recent_episodic_logs"]) == 1
        assert body["recent_episodic_logs"][0]["event_type"] == "user_reschedule"
        assert body["recent_episodic_logs"][0]["user_id"] == str(UUID("00000000-0000-0000-0000-000000000001"))
