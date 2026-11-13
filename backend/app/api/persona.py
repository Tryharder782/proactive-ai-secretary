"""P-31: Authenticated owner persona profile endpoints."""

from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends

from app.api.auth import get_user_id
from app.api.contracts import PersonaProfileResponse, PersonaUpdateRequest
from app.db.repository import MemoryRepository
from app.runtime import get_db

router = APIRouter()


@router.get("/api/v1/persona", response_model=PersonaProfileResponse)
async def handle_get_persona(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> PersonaProfileResponse:
    """Returns the authenticated owner's Layer 1 `UserPersonaState`."""
    repo = MemoryRepository(pool)
    persona, updated_at = await repo.get_persona_profile(user_id)
    return PersonaProfileResponse(
        persona=persona,
        compact_char_count=len(persona.to_compact_prompt_block()),
        updated_at_iso=updated_at.astimezone(persona.timezone_info).isoformat() if updated_at else None,
    )


@router.put("/api/v1/persona", response_model=PersonaProfileResponse)
async def handle_put_persona(
    req: PersonaUpdateRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> PersonaProfileResponse:
    """Replaces the authenticated owner's Layer 1 `UserPersonaState` after schema validation."""
    repo = MemoryRepository(pool)
    persona, updated_at = await repo.save_persona_profile(user_id, req.persona)
    return PersonaProfileResponse(
        persona=persona,
        compact_char_count=len(persona.to_compact_prompt_block()),
        updated_at_iso=updated_at.astimezone(persona.timezone_info).isoformat() if updated_at else None,
    )
