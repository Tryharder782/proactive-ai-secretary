"""Owner-authenticated endpoint for Android client diagnostic/error telemetry (P-07)."""

from __future__ import annotations

from uuid import UUID

from fastapi import APIRouter, Depends

from app.api.auth import get_user_id
from app.api.contracts import ClientDiagnosticEventAck, ClientDiagnosticEventRequest
from app.runtime import AppState, get_runtime

router = APIRouter()


@router.post("/api/v1/diagnostics/client-events", response_model=ClientDiagnosticEventAck)
async def ingest_client_diagnostic_event(
    payload: ClientDiagnosticEventRequest,
    user_id: UUID = Depends(get_user_id),
    state: AppState = Depends(get_runtime),
) -> ClientDiagnosticEventAck:
    """Record a client-side error or diagnostic event in the server ring buffer (0 LLM tokens)."""
    state.diagnostics_store.record_client_event(
        user_id=user_id,
        source=payload.source,
        level=payload.level,
        code=payload.code,
        message=payload.message,
        details=payload.details,
        device_info=payload.device_info,
    )
    return ClientDiagnosticEventAck(accepted=True)
