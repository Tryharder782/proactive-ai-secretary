"""Authenticated release inspection and manual APK update endpoints."""

from typing import Literal

from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel

from app.api.auth import get_user_id
from app.build_info import BuildInfo, get_build_info
from app.runtime import AppState, get_runtime
from app.services.app_releases import get_latest_android_apk, get_latest_android_release

router = APIRouter(dependencies=[Depends(get_user_id)])


class SystemStatusResponse(BaseModel):
    build: BuildInfo
    node: str = "gcp"
    provider_status: Literal["not_checked"] = "not_checked"


class AppUpdateInfoResponse(BaseModel):
    available: bool
    version_code: int | None = None
    version_name: str | None = None
    revision: str | None = None
    sha256: str | None = None
    size_bytes: int | None = None
    release_notes: str | None = None
    published_at_iso: str | None = None
    download_path: str | None = None


@router.get("/api/v1/system/status", response_model=SystemStatusResponse)
async def system_status(state: AppState = Depends(get_runtime)) -> SystemStatusResponse:
    """Inspect the deployed image without starting a billable model request."""
    return SystemStatusResponse(build=get_build_info(), node=state.settings.server_node_id)


@router.get("/api/v1/system/app-update", response_model=AppUpdateInfoResponse)
async def get_android_app_update(state: AppState = Depends(get_runtime)) -> AppUpdateInfoResponse:
    """Return latest published Android APK metadata without touching LLM or database."""
    meta = get_latest_android_release(state.settings.artifact_directory)
    if meta is None:
        return AppUpdateInfoResponse(available=False)
    return AppUpdateInfoResponse(
        available=True,
        download_path="/api/v1/system/app-update/apk",
        **meta,
    )


@router.get("/api/v1/system/app-update/apk")
async def download_android_app_update(state: AppState = Depends(get_runtime)) -> FileResponse:
    """Stream the latest universal Android APK from the persistent artifacts volume."""
    found = get_latest_android_apk(state.settings.artifact_directory)
    if found is None:
        raise HTTPException(404, "Обновление APK ещё не опубликовано.")
    apk_path, meta = found
    return FileResponse(
        path=apk_path,
        media_type="application/vnd.android.package-archive",
        filename="assistant-secretary-update.apk",
        headers={
            "X-Apk-Sha256": meta["sha256"],
            "X-Apk-Version-Code": str(meta["version_code"]),
            "X-Apk-Revision": meta["revision"],
            "Cache-Control": "no-store",
        },
    )
