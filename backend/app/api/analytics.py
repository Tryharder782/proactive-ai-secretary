"""P-18: Authenticated GCP-style usage metrics & USD spend analytics endpoints (0 prompt tokens at rest)."""

from __future__ import annotations

from datetime import datetime, time, timedelta, timezone
from typing import Literal
from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException, Query

from app.api.auth import get_user_id
from app.api.contracts import (
    AppUsageDeleteResponse,
    AppUsageSummaryResponse,
    AppUsageSyncRequest,
    AppUsageSyncResponse,
    UsageAnalyticsSummaryResponse,
    UsageEventItem,
    UsageHistoryResponse,
    UsageTurnItem,
    UsageTurnsResponse,
)
from app.db.repository import MemoryRepository
from app.runtime import get_db
from app.services.app_usage import aggregate_app_usage, resolve_app_usage_window
from app.services.usage_ledger import (
    BILLING_DISCLAIMER_RU,
    aggregate_usage_analytics,
    group_usage_turns,
    resolve_analytics_window,
    serialize_usage_event_api,
)

router = APIRouter()


@router.get("/api/v1/analytics/usage/summary", response_model=UsageAnalyticsSummaryResponse)
async def handle_usage_analytics_summary(
    range_key: Literal["1h", "24h", "7d", "30d", "custom"] = Query(default="24h", alias="range"),
    start_iso: str | None = Query(default=None, max_length=40),
    end_iso: str | None = Query(default=None, max_length=40),
    model: str | None = Query(default=None, max_length=80),
    purpose: str | None = Query(default=None, max_length=48),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> UsageAnalyticsSummaryResponse:
    """Returns time-bucketed metrics, latency percentiles, cache hit ratio, breakdowns, and estimated USD."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    tz = persona.timezone_info
    now_utc = datetime.now(timezone.utc)
    now_local = now_utc.astimezone(tz)
    try:
        start_utc, end_utc, bucket_size = resolve_analytics_window(
            range_key=range_key,
            now_utc=now_utc,
            owner_tz=tz,
            start_iso=start_iso,
            end_iso=end_iso,
        )
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None

    today_start_utc = datetime.combine(now_local.date(), time(0, 0, 0), tzinfo=tz).astimezone(timezone.utc)
    month_start_utc = datetime.combine(now_local.date().replace(day=1), time(0, 0, 0), tzinfo=tz).astimezone(
        timezone.utc
    )

    window_events = await repo.list_usage_events_in_range(
        user_id, start_utc=start_utc, end_utc=end_utc, model=model, purpose=purpose
    )
    today_events = await repo.list_usage_events_in_range(user_id, start_utc=today_start_utc, end_utc=now_utc)
    month_events = await repo.list_usage_events_in_range(user_id, start_utc=month_start_utc, end_utc=now_utc)

    payload = aggregate_usage_analytics(
        window_events,
        today_events=today_events,
        month_events=month_events,
        range_key=range_key,
        start_utc=start_utc,
        end_utc=end_utc,
        bucket_size=bucket_size,
        owner_tz=tz,
    )
    return UsageAnalyticsSummaryResponse.model_validate(payload)


@router.get("/api/v1/analytics/usage/history", response_model=UsageHistoryResponse)
async def handle_usage_analytics_history(
    range_key: Literal["1h", "24h", "7d", "30d", "custom"] = Query(default="24h", alias="range"),
    start_iso: str | None = Query(default=None, max_length=40),
    end_iso: str | None = Query(default=None, max_length=40),
    model: str | None = Query(default=None, max_length=80),
    purpose: str | None = Query(default=None, max_length=48),
    outcome: str | None = Query(default=None, max_length=24),
    limit: int = Query(default=30, ge=1, le=100),
    offset: int = Query(default=0, ge=0, le=10000),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> UsageHistoryResponse:
    """Returns paginated owner-scoped LLM request history with versioned USD snapshots."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    tz = persona.timezone_info
    now_utc = datetime.now(timezone.utc)
    try:
        start_utc, end_utc, _ = resolve_analytics_window(
            range_key=range_key,
            now_utc=now_utc,
            owner_tz=tz,
            start_iso=start_iso,
            end_iso=end_iso,
        )
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None

    rows, total_count = await repo.list_usage_events_page(
        user_id,
        start_utc=start_utc,
        end_utc=end_utc,
        model=model,
        purpose=purpose,
        outcome=outcome,
        limit=limit,
        offset=offset,
    )
    items: list[UsageEventItem] = [
        UsageEventItem.model_validate(serialize_usage_event_api(row, tz)) for row in rows
    ]
    return UsageHistoryResponse(
        timezone=tz.key,
        start_iso=start_utc.astimezone(tz).isoformat(timespec="minutes"),
        end_iso=end_utc.astimezone(tz).isoformat(timespec="minutes"),
        total_count=total_count,
        limit=limit,
        offset=offset,
        has_more=(offset + len(items)) < total_count,
        billing_disclaimer=BILLING_DISCLAIMER_RU,
        items=items,
    )


@router.get("/api/v1/analytics/usage/turns", response_model=UsageTurnsResponse)
async def handle_usage_analytics_turns(
    range_key: Literal["1h", "24h", "7d", "30d", "custom"] = Query(default="24h", alias="range"),
    start_iso: str | None = Query(default=None, max_length=40),
    end_iso: str | None = Query(default=None, max_length=40),
    model: str | None = Query(default=None, max_length=80),
    purpose: str | None = Query(default=None, max_length=48),
    outcome: str | None = Query(default=None, max_length=24),
    limit: int = Query(default=20, ge=1, le=100),
    offset: int = Query(default=0, ge=0, le=10000),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> UsageTurnsResponse:
    """Returns grouped turn history (steps merged by request_id) with sanitized prompt/reply & tool details."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    tz = persona.timezone_info
    now_utc = datetime.now(timezone.utc)
    try:
        start_utc, end_utc, _ = resolve_analytics_window(
            range_key=range_key,
            now_utc=now_utc,
            owner_tz=tz,
            start_iso=start_iso,
            end_iso=end_iso,
        )
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None

    rows = await repo.list_usage_events_in_range(
        user_id,
        start_utc=start_utc,
        end_utc=end_utc,
        model=model,
        purpose=purpose,
        outcome=outcome,
    )
    all_turns = group_usage_turns(rows, owner_tz=tz)
    page_items = [UsageTurnItem.model_validate(item) for item in all_turns[offset : offset + limit]]
    return UsageTurnsResponse(
        timezone=tz.key,
        start_iso=start_utc.astimezone(tz).isoformat(timespec="minutes"),
        end_iso=end_utc.astimezone(tz).isoformat(timespec="minutes"),
        total_count=len(all_turns),
        limit=limit,
        offset=offset,
        has_more=(offset + len(page_items)) < len(all_turns),
        billing_disclaimer=BILLING_DISCLAIMER_RU,
        items=page_items,
    )


@router.post("/api/v1/analytics/app-usage/sync", response_model=AppUsageSyncResponse)
async def handle_app_usage_sync(
    req: AppUsageSyncRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> AppUsageSyncResponse:
    """Idempotently ingest hourly app-usage durations when owner consent is enabled on device."""
    repo = MemoryRepository(pool)
    payload = [item.model_dump() for item in req.buckets]
    upserted = await repo.upsert_app_usage_buckets(user_id, payload)
    return AppUsageSyncResponse(accepted_buckets=len(req.buckets), upserted_rows=upserted)


@router.get("/api/v1/analytics/app-usage/summary", response_model=AppUsageSummaryResponse)
async def handle_app_usage_summary(
    range_key: Literal["today", "24h", "7d", "30d", "custom"] = Query(default="today", alias="range"),
    start_iso: str | None = Query(default=None, max_length=40),
    end_iso: str | None = Query(default=None, max_length=40),
    package_name: str | None = Query(default=None, max_length=160),
    category: str | None = Query(default=None, max_length=32),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> AppUsageSummaryResponse:
    """Return owner-scoped screen time KPIs, hourly/daily time-series, 24h profile, and top apps/categories."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    tz = persona.timezone_info
    now_utc = datetime.now(timezone.utc)
    now_local = now_utc.astimezone(tz)
    try:
        start_utc, end_utc, bucket_size = resolve_app_usage_window(
            range_key=range_key,
            now_utc=now_utc,
            owner_tz=tz,
            start_iso=start_iso,
            end_iso=end_iso,
        )
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None

    today_start_utc = datetime.combine(now_local.date(), time(0, 0, 0), tzinfo=tz).astimezone(timezone.utc)
    week_start_utc = datetime.combine(now_local.date() - timedelta(days=6), time(0, 0, 0), tzinfo=tz).astimezone(
        timezone.utc
    )

    window_rows = await repo.list_app_usage_in_range(
        user_id,
        start_utc=start_utc,
        end_utc=end_utc,
        package_name=package_name,
        category=category,
    )
    today_rows = await repo.list_app_usage_in_range(user_id, start_utc=today_start_utc, end_utc=now_utc)
    week_rows = await repo.list_app_usage_in_range(user_id, start_utc=week_start_utc, end_utc=now_utc)

    payload = aggregate_app_usage(
        window_rows,
        today_rows=today_rows,
        week_rows=week_rows,
        range_key=range_key,
        start_utc=start_utc,
        end_utc=end_utc,
        bucket_size=bucket_size,
        owner_tz=tz,
    )
    return AppUsageSummaryResponse.model_validate(payload)


@router.delete("/api/v1/analytics/app-usage", response_model=AppUsageDeleteResponse)
async def handle_app_usage_delete(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> AppUsageDeleteResponse:
    """Erase all persisted app-usage activity rows for the authenticated owner."""
    repo = MemoryRepository(pool)
    deleted = await repo.delete_all_app_usage(user_id)
    return AppUsageDeleteResponse(deleted_rows=deleted)
