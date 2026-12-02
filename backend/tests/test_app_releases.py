"""Tests for self-hosted streaming Android APK releases and manual update endpoints."""

import hashlib
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock
from uuid import UUID

import httpx

from app.config import Settings
from app.main import create_app
from app.runtime import AppState
from app.services.app_releases import releases_dir


def _build_app(tmp_path: Path):
    app = create_app()
    state = AppState()
    state.settings = Settings(
        _env_file=None,
        gemini_api_key="test",
        device_tokens={UUID("00000000-0000-0000-0000-000000000001"): ["test-device-token"]},
        internal_api_token="test-internal-token",
        artifact_directory=tmp_path,
    )
    state.db_pool = Mock()
    state.artifact_store = SimpleNamespace()
    app.state.runtime = state
    return app


async def test_app_release_auth_validation_publish_and_download(tmp_path: Path) -> None:
    app = _build_app(tmp_path)
    apk_bytes = b"PK\x03\x04fake-android-apk-payload" + b"\x00" * 128
    apk_sha = hashlib.sha256(apk_bytes).hexdigest()

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        # Unauthenticated / wrong-token checks
        assert (await client.get("/api/v1/system/app-update")).status_code == 401
        assert (
            await client.get("/api/v1/system/app-update", headers={"Authorization": "Bearer test-internal-token"})
        ).status_code == 401
        assert (
            await client.get("/api/v1/system/app-update/apk", headers={"Authorization": "Bearer test-internal-token"})
        ).status_code == 401
        assert (
            await client.put(
                "/internal/app-releases/android?version_code=2&version_name=2026.11.2&revision=abcdef1",
                headers={"Authorization": "Bearer test-device-token"},
                content=apk_bytes,
            )
        ).status_code == 401

        # Empty release state
        empty_meta = await client.get(
            "/api/v1/system/app-update", headers={"Authorization": "Bearer test-device-token"}
        )
        assert empty_meta.status_code == 200
        assert empty_meta.json()["available"] is False
        assert (
            await client.get("/api/v1/system/app-update/apk", headers={"Authorization": "Bearer test-device-token"})
        ).status_code == 404

        # Reject non-ZIP payload
        bad_zip = await client.put(
            "/internal/app-releases/android?version_code=2&version_name=2026.11.2&revision=abcdef1",
            headers={"Authorization": "Bearer test-internal-token"},
            content=b"NOT_A_ZIP_FILE",
        )
        assert bad_zip.status_code == 422

        # Reject SHA mismatch
        bad_sha = await client.put(
            f"/internal/app-releases/android?version_code=2&version_name=2026.11.2&revision=abcdef1&expected_sha256={'0' * 64}",
            headers={"Authorization": "Bearer test-internal-token"},
            content=apk_bytes,
        )
        assert bad_sha.status_code == 422
        assert not [p for p in releases_dir(tmp_path).iterdir() if p.suffix == ".tmp"]

        # Valid publish
        published = await client.put(
            f"/internal/app-releases/android?version_code=2&version_name=2026.11.2&revision=abcdef1234&expected_sha256={apk_sha}&release_notes=OTA+fix",
            headers={"Authorization": "Bearer test-internal-token"},
            content=apk_bytes,
        )
        assert published.status_code == 200
        body = published.json()
        assert body["available"] is True
        assert body["version_code"] == 2
        assert body["version_name"] == "2026.11.2"
        assert body["revision"] == "abcdef1234"
        assert body["sha256"] == apk_sha
        assert body["size_bytes"] == len(apk_bytes)
        assert body["release_notes"] == "OTA fix"
        assert body["download_path"] == "/api/v1/system/app-update/apk"

        # Authenticated device fetches metadata and downloads exact APK bytes
        meta = await client.get("/api/v1/system/app-update", headers={"Authorization": "Bearer test-device-token"})
        assert meta.status_code == 200
        assert meta.json()["sha256"] == apk_sha
        assert meta.json()["available"] is True

        downloaded = await client.get(
            "/api/v1/system/app-update/apk", headers={"Authorization": "Bearer test-device-token"}
        )
        assert downloaded.status_code == 200
        assert downloaded.headers["X-Apk-Sha256"] == apk_sha
        assert downloaded.headers["X-Apk-Version-Code"] == "2"
        assert downloaded.content == apk_bytes
