"""Release identity cannot be confused with credentials or provider readiness."""

from pathlib import Path

import httpx
import pytest
from unittest.mock import Mock

from app import build_info
from app.main import create_app
from app.runtime import AppState
from tests.test_interactions import state as state


@pytest.mark.parametrize("stamp", [None, b"secret-token", b"\xff", b"a" * 40])
def test_only_a_baked_full_revision_is_returned(monkeypatch, tmp_path: Path, stamp: bytes | None) -> None:
    monkeypatch.setattr(build_info, "__file__", str(tmp_path / "build_info.py"))
    monkeypatch.setenv("BUILD_REVISION", "b" * 40)
    if stamp is not None:
        (tmp_path / "_revision.txt").write_bytes(stamp)
    info = build_info.get_build_info()
    assert info.revision == ("a" * 40 if stamp == b"a" * 40 else "unknown")
    assert info.google_genai_version != "not_installed"


async def test_authenticated_status_reports_identity_without_a_model_call(state: AppState) -> None:
    state.genai_client = Mock()
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        assert (await client.get("/api/v1/system/status")).status_code == 401
        response = await client.get(
            "/api/v1/system/status", headers={"Authorization": "Bearer test-device-token"}
        )
    assert response.status_code == 200
    assert response.json() == {
        "build": build_info.get_build_info().model_dump(),
        "node": "gcp",
        "provider_status": "not_checked",
    }
    state.genai_client.aio.interactions.create.assert_not_called()
