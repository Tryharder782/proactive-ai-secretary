import json
from datetime import datetime, time, timedelta, timezone
from typing import Any, Literal
from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException, Query, Request

from app.api.auth import require_internal_token
from app.api.contracts import (
    AppUsageSummaryResponse,
    DiagnosticsSnapshotResponse,
    TesterReportResponse,
    UsageAnalyticsSummaryResponse,
    UsageTurnItem,
)
from app.api.system import AppUpdateInfoResponse
from app.build_info import get_build_info
from app.db.repository import MemoryRepository
from app.runtime import AppState, get_db, get_runtime
from app.services.app_releases import save_android_release_stream
from app.services.app_usage import aggregate_app_usage, resolve_app_usage_window
from app.services.usage_ledger import aggregate_usage_analytics, group_usage_turns, resolve_analytics_window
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


@router.get("/internal/testers/{user_id}/report", response_model=TesterReportResponse)
async def get_tester_report(
    user_id: UUID,
    range_key: Literal["24h", "7d", "30d"] = Query(default="7d", alias="range"),
    level: Literal["error", "warning", "info"] | None = Query(default=None),
    events_limit: int = Query(default=100, ge=1, le=500),
    turns_limit: int = Query(default=30, ge=1, le=100),
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
) -> TesterReportResponse:
    """Return one user's combined LLM analytics, app usage, durable crashes/errors, and voice telemetry."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    tz = persona.timezone_info
    now_utc = datetime.now(timezone.utc)
    now_local = now_utc.astimezone(tz)

    try:
        start_utc, end_utc, llm_bucket = resolve_analytics_window(
            range_key=range_key, now_utc=now_utc, owner_tz=tz
        )
        app_start_utc, app_end_utc, app_bucket = resolve_app_usage_window(
            range_key=range_key, now_utc=now_utc, owner_tz=tz
        )
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None

    today_start_utc = datetime.combine(now_local.date(), time(0, 0, 0), tzinfo=tz).astimezone(timezone.utc)
    month_start_utc = datetime.combine(now_local.date().replace(day=1), time(0, 0, 0), tzinfo=tz).astimezone(
        timezone.utc
    )
    week_start_utc = datetime.combine(now_local.date() - timedelta(days=6), time(0, 0, 0), tzinfo=tz).astimezone(
        timezone.utc
    )

    window_events = await repo.list_usage_events_in_range(user_id, start_utc=start_utc, end_utc=end_utc)
    today_events = await repo.list_usage_events_in_range(user_id, start_utc=today_start_utc, end_utc=now_utc)
    month_events = await repo.list_usage_events_in_range(user_id, start_utc=month_start_utc, end_utc=now_utc)
    usage_summary_payload = aggregate_usage_analytics(
        window_events,
        today_events=today_events,
        month_events=month_events,
        range_key=range_key,
        start_utc=start_utc,
        end_utc=end_utc,
        bucket_size=llm_bucket,
        owner_tz=tz,
    )
    turns = [UsageTurnItem.model_validate(item) for item in group_usage_turns(window_events, owner_tz=tz)[:turns_limit]]

    app_window_rows = await repo.list_app_usage_in_range(user_id, start_utc=app_start_utc, end_utc=app_end_utc)
    app_today_rows = await repo.list_app_usage_in_range(user_id, start_utc=today_start_utc, end_utc=now_utc)
    app_week_rows = await repo.list_app_usage_in_range(user_id, start_utc=week_start_utc, end_utc=now_utc)
    app_usage_payload = aggregate_app_usage(
        app_window_rows,
        today_rows=app_today_rows,
        week_rows=app_week_rows,
        range_key=range_key,
        start_utc=app_start_utc,
        end_utc=app_end_utc,
        bucket_size=app_bucket,
        owner_tz=tz,
    )

    client_counts = await repo.count_client_diagnostic_events_by_level(user_id, since_utc=start_utc)
    client_events = await repo.list_client_diagnostic_events(
        user_id, level=level, since_utc=start_utc, limit=events_limit
    )

    user_id_str = str(user_id)
    voice_rows = [
        row for row in state.diagnostics_store.recent_voice_recognitions(limit=200) if row.get("user_id") == user_id_str
    ][:events_limit]

    return TesterReportResponse(
        user_id=user_id_str,
        range=range_key,
        timezone=tz.key,
        generated_at_iso=now_local.isoformat(timespec="seconds"),
        build=get_build_info(),
        persona_name=persona.identity_summary.preferred_name,
        persona_location=persona.identity_summary.location,
        persona_timezone=persona.identity_summary.timezone,
        usage_summary=UsageAnalyticsSummaryResponse.model_validate(usage_summary_payload),
        recent_turns=turns,
        app_usage_summary=AppUsageSummaryResponse.model_validate(app_usage_payload),
        client_event_counts=client_counts,
        client_events=client_events,
        recent_server_logs=state.diagnostics_store.recent_server_logs(limit=50),
        voice_recognitions=voice_rows,
    )


@router.put("/internal/app-releases/android", response_model=AppUpdateInfoResponse)
async def publish_android_release(
    request: Request,
    version_code: int = Query(..., ge=1, le=999999),
    version_name: str = Query(..., min_length=1, max_length=40),
    revision: str = Query(..., min_length=7, max_length=40),
    release_notes: str = Query(default="", max_length=1000),
    expected_sha256: str | None = Query(default=None, min_length=64, max_length=64),
    state: AppState = Depends(get_runtime),
) -> AppUpdateInfoResponse:
    """Stream and atomically publish a universal tokenless Android APK update to persistent storage."""
    try:
        meta = await save_android_release_stream(
            state.settings.artifact_directory,
            request.stream(),
            version_code=version_code,
            version_name=version_name,
            revision=revision,
            release_notes=release_notes,
            expected_sha256=expected_sha256,
        )
    except OverflowError as exc:
        raise HTTPException(413, str(exc)) from None
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None
    return AppUpdateInfoResponse(
        available=True,
        download_path="/api/v1/system/app-update/apk",
        **meta,
    )
