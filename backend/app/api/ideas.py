"""P-57: Owner-scoped Ideas inbox endpoints (0 prompt tokens at rest)."""

from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException, Query

from app.api.auth import get_user_id
from app.api.contracts import (
    IdeaCreateRequest,
    IdeaDeleteResponse,
    IdeaItem,
    IdeasListResponse,
    IdeaUpdateRequest,
)
from app.db.repository import MemoryRepository
from app.runtime import get_db

router = APIRouter()


@router.get("/api/v1/ideas", response_model=IdeasListResponse)
async def handle_list_ideas(
    include_archived: bool = Query(default=True),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> IdeasListResponse:
    """Returns ideas stored for the authenticated owner."""
    repo = MemoryRepository(pool)
    items = await repo.list_ideas(user_id, include_archived=include_archived)
    return IdeasListResponse(items=[IdeaItem(**item) for item in items])


@router.post("/api/v1/ideas", response_model=IdeaItem)
async def handle_create_idea(
    req: IdeaCreateRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> IdeaItem:
    """Stores a new idea for the authenticated owner."""
    repo = MemoryRepository(pool)
    created = await repo.create_idea_record(
        user_id,
        title=req.title,
        body=req.body,
        tag=req.tag,
        pinned=req.pinned,
    )
    return IdeaItem(**created)


@router.patch("/api/v1/ideas/{idea_id}", response_model=IdeaItem)
async def handle_update_idea(
    idea_id: UUID,
    req: IdeaUpdateRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> IdeaItem:
    """Updates an existing owner-scoped idea."""
    repo = MemoryRepository(pool)
    updated = await repo.update_idea_record(
        user_id,
        idea_id,
        title=req.title,
        body=req.body,
        tag=req.tag,
        clear_tag=req.clear_tag,
        pinned=req.pinned,
        archived=req.archived,
    )
    if updated is None:
        raise HTTPException(404, "Идея не найдена.")
    return IdeaItem(**updated)


@router.delete("/api/v1/ideas/{idea_id}", response_model=IdeaDeleteResponse)
async def handle_delete_idea(
    idea_id: UUID,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> IdeaDeleteResponse:
    """Permanently deletes an owner-scoped idea."""
    repo = MemoryRepository(pool)
    deleted = await repo.delete_idea_record(user_id, idea_id)
    if not deleted:
        raise HTTPException(404, "Идея не найдена.")
    return IdeaDeleteResponse(id=str(idea_id), deleted=True)
