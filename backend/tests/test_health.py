"""Readiness reflects PostgreSQL availability without auth, Gemini or private errors."""

import asyncio

import httpx
import pytest

from app.main import create_app
from app.runtime import AppState
from tests.test_interactions import state as state


@pytest.mark.parametrize("failure", [None, "database", "timeout"])
async def test_health_is_public_and_hides_failures(state: AppState, failure: str | None) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchval.return_value = 1
    if failure:
        conn.fetchval.side_effect = TimeoutError("private dsn") if failure == "timeout" else OSError("private dsn")
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        response = await client.get("/healthz")
    assert response.status_code == (503 if failure else 200)
    assert response.json() == {"status": "unavailable" if failure else "ok", "node": "gcp"}
    assert "private" not in response.text


async def test_health_reports_configured_server_node_id(state: AppState) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchval.return_value = 1
    state.settings.server_node_id = "pc"
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        response = await client.get("/healthz")
    assert response.status_code == 200
    assert response.json() == {"status": "ok", "node": "pc"}


async def test_health_propagates_server_shutdown(state: AppState) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetchval.side_effect = asyncio.CancelledError()
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        with pytest.raises(asyncio.CancelledError):
            await client.get("/healthz")
