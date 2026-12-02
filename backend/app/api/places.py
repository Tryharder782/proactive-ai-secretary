"""P-60: Owner-scoped saved places & zero-LLM-token commute planner endpoints."""

from datetime import date, datetime, time, timezone
from typing import Any
from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException

from app.api.auth import get_user_id
from app.api.contracts import (
    CommutePlanRequest,
    SavedPlaceDeleteResponse,
    SavedPlaceItem,
    SavedPlaceUpsertRequest,
    SavedPlacesListResponse,
)
from app.db.repository import MemoryRepository
from app.runtime import AppState, get_db, get_runtime
from app.services.task_schedule import normalize_task_time
from app.services.transit import plan_commute_trip, resolve_place_for_save

router = APIRouter()


@router.get("/api/v1/places", response_model=SavedPlacesListResponse)
async def handle_list_saved_places(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> SavedPlacesListResponse:
    """Returns frequent saved places for the authenticated owner (0 prompt tokens at rest)."""
    repo = MemoryRepository(pool)
    items = await repo.list_saved_places(user_id)
    return SavedPlacesListResponse(items=[SavedPlaceItem(**item) for item in items])


@router.post("/api/v1/places", response_model=SavedPlaceItem)
async def handle_upsert_saved_place(
    req: SavedPlaceUpsertRequest,
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
    user_id: UUID = Depends(get_user_id),
) -> SavedPlaceItem:
    """Creates or updates a saved place for the authenticated owner."""
    repo = MemoryRepository(pool)
    resolved = await resolve_place_for_save(
        alias=req.alias,
        label=req.label,
        query=req.query,
        query_ja=req.query_ja,
        latitude=req.latitude,
        longitude=req.longitude,
        nearest_station=req.nearest_station,
        timeout_s=state.settings.transit_http_timeout_seconds,
    )
    if resolved["status"] != "ok":
        raise HTTPException(422, resolved.get("message", "Место не найдено на карте."))

    saved = await repo.upsert_saved_place(
        user_id,
        alias=req.alias,
        label=resolved["label"],
        latitude=resolved["latitude"],
        longitude=resolved["longitude"],
        query_ja=resolved["query_ja"],
        nearest_station=resolved["nearest_station"],
        walk_to_station_min=req.walk_to_station_min,
        is_default_origin=req.is_default_origin,
    )
    return SavedPlaceItem(**saved)


@router.delete("/api/v1/places/{place_id}", response_model=SavedPlaceDeleteResponse)
async def handle_delete_saved_place(
    place_id: UUID,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> SavedPlaceDeleteResponse:
    """Deletes one owner-scoped saved place by UUID."""
    repo = MemoryRepository(pool)
    deleted = await repo.delete_saved_place(user_id, place_id=place_id)
    if not deleted:
        raise HTTPException(404, "Сохранённое место не найдено.")
    return SavedPlaceDeleteResponse(id=str(place_id), deleted=True)


@router.post("/api/v1/commute/plan")
async def handle_plan_commute(
    req: CommutePlanRequest,
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
    user_id: UUID = Depends(get_user_id),
) -> dict[str, Any]:
    """Ranks free schedule windows by real walk + JR Sakaori<->Kofu train commute (0 LLM tokens)."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    tz = persona.timezone_info
    now_local = datetime.now(tz)
    try:
        if req.date_iso is not None:
            anchor_local = datetime.combine(date.fromisoformat(req.date_iso), time(0, 0), tzinfo=tz)
        elif req.window_start_iso is not None:
            anchor_local = datetime.fromisoformat(normalize_task_time(req.window_start_iso, tz))
        else:
            anchor_local = now_local
        w_start_iso = normalize_task_time(req.window_start_iso, tz) if req.window_start_iso is not None else None
        w_end_iso = normalize_task_time(req.window_end_iso, tz) if req.window_end_iso is not None else None
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None

    snapshot = await repo.get_schedule_planning_snapshot(user_id, anchor_utc=anchor_local.astimezone(timezone.utc))
    saved_places = await repo.list_saved_places(user_id)
    return await plan_commute_trip(
        persona,
        snapshot,
        destination=req.destination,
        destination_query_ja=req.destination_query_ja,
        origin=req.origin,
        origin_query_ja=req.origin_query_ja,
        date_iso=req.date_iso,
        errand_duration_min=req.errand_duration_min,
        round_trip=req.round_trip,
        window_start_iso=w_start_iso,
        window_end_iso=w_end_iso,
        include_trains_only=req.include_trains_only,
        saved_places=saved_places,
        odpt_api_key=state.settings.odpt_api_key.get_secret_value(),
        odpt_base_url=state.settings.odpt_api_base_url,
        repo=repo,
        now_local=now_local,
        timeout_s=state.settings.transit_http_timeout_seconds,
    )
