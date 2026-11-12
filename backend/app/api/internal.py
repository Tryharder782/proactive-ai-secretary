import json
from typing import Any
from uuid import UUID

from fastapi import APIRouter, Depends, Query

from app.api.auth import require_internal_token
from app.api.contracts import DiagnosticsSnapshotResponse
from app.build_info import get_build_info
from app.runtime import AppState, get_runtime
from app.workers.archivist import run_nightly_archivist_consolidation

router = APIRouter(dependencies=[Depends(require_internal_token)])


# =============================================================================
# 10. INTERNAL CRON TRIGGER FOR NIGHTLY ARCHIVIST (03:00 AM) & DIAGNOSTICS
# =============================================================================


@router.post("/internal/cron/nightly-archivist/{user_id}")
async def trigger_nightly_archivist(user_id: UUID, state: AppState = Depends(get_runtime)):
    """Manually run the latest due local day; shares deduplication with the scheduler."""
    return await run_nightly_archivist_consolidation(user_id, state=state)


@router.get("/internal/diagnostics/recent", response_model=DiagnosticsSnapshotResponse)
async def get_recent_diagnostics(
    limit: int = Query(default=50, ge=1, le=200),
    state: AppState = Depends(get_runtime),
) -> DiagnosticsSnapshotResponse:
    """Return recent server logs, Android client telemetry, and episodic logs for remote debugging."""
    episodic: list[dict[str, Any]] = []
    pool = getattr(state, "db_pool", None)
    if pool is not None:
        try:
            async with pool.acquire() as conn:
                rows = await conn.fetch(
                    """
                    SELECT
                        id::text AS id,
                        user_id::text AS user_id,
                        task_id::text AS task_id,
                        event_type,
                        LEFT(COALESCE(raw_transcript, ''), 500) AS raw_transcript,
                        system_action_taken,
                        created_at
                    FROM episodic_logs
                    ORDER BY created_at DESC
                    LIMIT $1
                    """,
                    min(limit, 50),
                )
                for row in rows:
                    action_raw = row["system_action_taken"]
                    if isinstance(action_raw, str):
                        try:
                            action_parsed = json.loads(action_raw)
                        except ValueError:
                            action_parsed = {"raw": action_raw}
                    else:
                        action_parsed = action_raw
                    created_at = row["created_at"]
                    episodic.append(
                        {
                            "id": row["id"],
                            "user_id": row["user_id"],
                            "task_id": row["task_id"],
                            "event_type": row["event_type"],
                            "raw_transcript": row["raw_transcript"],
                            "system_action_taken": action_parsed,
                            "created_at_iso": (
                                created_at.isoformat() if hasattr(created_at, "isoformat") else str(created_at)
                            ),
                        }
                    )
        except Exception:
            pass

    return DiagnosticsSnapshotResponse(
        build=get_build_info(),
        server_logs=state.diagnostics_store.recent_server_logs(limit=limit),
        client_events=state.diagnostics_store.recent_client_events(limit=limit),
        voice_recognitions=state.diagnostics_store.recent_voice_recognitions(limit=limit),
        recent_episodic_logs=episodic,
    )
