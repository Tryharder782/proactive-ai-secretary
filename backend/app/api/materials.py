"""P-03: Owner-scoped study materials registry endpoints for Gemini 4 Argon prefix caching."""

from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends

from app.api.auth import get_user_id
from app.api.contracts import (
    StudyMaterialListResponse,
    StudyMaterialResponse,
    StudyMaterialUpsertRequest,
)
from app.db.repository import MemoryRepository
from app.runtime import get_db

router = APIRouter()


@router.post("/api/v1/study-materials", response_model=StudyMaterialResponse)
async def handle_upsert_study_material(
    req: StudyMaterialUpsertRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> StudyMaterialResponse:
    """Normalizes and upserts canonical study material for 95% Implicit Prefix Caching."""
    repo = MemoryRepository(pool)
    record = await repo.upsert_study_material(
        user_id,
        subject_tag=req.subject_tag,
        title=req.title,
        content=req.content,
    )
    return StudyMaterialResponse(**record)


@router.get("/api/v1/study-materials", response_model=StudyMaterialListResponse)
async def handle_list_study_materials(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> StudyMaterialListResponse:
    """Returns summary metadata of uploaded study materials for the authenticated user."""
    repo = MemoryRepository(pool)
    items = await repo.list_study_materials(user_id)
    return StudyMaterialListResponse(items=[StudyMaterialResponse(**item) for item in items])
