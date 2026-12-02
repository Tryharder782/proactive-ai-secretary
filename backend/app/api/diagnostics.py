"""Owner-authenticated endpoint for Android client diagnostic/error telemetry (P-07, P-64)."""

from __future__ import annotations

import logging
from uuid import UUID

from fastapi import APIRouter, Depends

from app.api.auth import get_user_id
from app.api.contracts import ClientDiagnosticEventAck, ClientDiagnosticEventRequest
from app.db.repository import MemoryRepository
from app.runtime import AppState, get_runtime

router = APIRouter()
logger = logging.getLogger(__name__)


@router.post("/api/v1/diagnostics/client-events", response_model=ClientDiagnosticEventAck)
async def ingest_client_diagnostic_event(
    payload: ClientDiagnosticEventRequest,
    user_id: UUID = Depends(get_user_id),
    state: AppState = Depends(get_runtime),
) -> ClientDiagnosticEventAck:
    """Record a client-side error or diagnostic event in memory and Postgres (0 LLM tokens)."""
    state.diagnostics_store.record_client_event(
        user_id=user_id,
        source=payload.source,
        level=payload.level,
        code=payload.code,
        message=payload.message,
        details=payload.details,
        device_info=payload.device_info,
    )
    pool = getattr(state, "db_pool", None)
    if pool is not None:
        try:
            await MemoryRepository(pool).insert_client_diagnostic_event(
                user_id,
                source=payload.source,
                level=payload.level,
                code=payload.code,
                message=payload.message,
                details=payload.details,
                device_info=payload.device_info,
            )
        except Exception as exc:
            logger.warning("Failed to persist client diagnostic event (%s): %s", payload.code, type(exc).__name__)
    return ClientDiagnosticEventAck(accepted=True)
