"""Authenticated release inspection; availability is not a Gemini readiness claim."""

from typing import Literal

from fastapi import APIRouter, Depends
from pydantic import BaseModel

from app.api.auth import get_user_id
from app.build_info import BuildInfo, get_build_info

router = APIRouter(dependencies=[Depends(get_user_id)])


class SystemStatusResponse(BaseModel):
    build: BuildInfo
    provider_status: Literal["not_checked"] = "not_checked"


@router.get("/api/v1/system/status", response_model=SystemStatusResponse)
async def system_status() -> SystemStatusResponse:
    """Inspect the deployed image without starting a billable model request."""
    return SystemStatusResponse(build=get_build_info())
