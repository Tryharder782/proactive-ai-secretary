"""P-04: Owner-scoped Today tasks endpoint for the Android phone UI (0 prompt token cost)."""

from datetime import datetime, timezone
from uuid import UUID

import asyncpg
from fastapi import APIRouter, Body, Depends, HTTPException, Query

from app.api.auth import get_user_id
from app.api.contracts import (
    AndroidAlarmDirective,
    CancelTaskRequest,
    CompleteTaskRequest,
    RecurringAnchorItem,
    ScheduleBriefingResponse,
    SchedulePlanResponse,
    SeedAnchorsResponse,
    SnoozeTaskRequest,
    StartTaskRequest,
    TaskLifecycleResponse,
    TasksOverviewResponse,
    TodayTasksResponse,
    UpdateTaskRequest,
)
from app.db.repository import MemoryRepository
from app.runtime import get_db
from app.schemas.tools import (
    CancelTaskArgs,
    CompleteTaskArgs,
    EscalationLevelEnum,
    TaskCategoryEnum,
    UpdateTaskArgs,
)
from app.services.briefing import build_proactive_briefing
from app.services.scheduler import evaluate_schedule_plan
from app.services.task_schedule import normalize_task_time

router = APIRouter()


def _raise_task_error(result: dict) -> None:
    error = result.get("error")
    if error == "task_not_found":
        raise HTTPException(404, result.get("message", "Задача не найдена."))
    raise HTTPException(409, result.get("message", error or "Не удалось обновить задачу."))


@router.get("/api/v1/tasks/today", response_model=TodayTasksResponse)
async def handle_get_today_tasks(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TodayTasksResponse:
    """Returns active tasks in the 36-hour window with local times, snooze history, and escalation levels."""
    repo = MemoryRepository(pool)
    payload = await repo.list_today_tasks(user_id)
    return TodayTasksResponse.model_validate(payload)


@router.get("/api/v1/tasks/overview", response_model=TasksOverviewResponse)
async def handle_get_tasks_overview(
    days_back: int = Query(default=7, ge=1, le=30),
    days_ahead: int = Query(default=7, ge=1, le=14),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TasksOverviewResponse:
    """Returns weekly planned/active, completed, and missed tasks after expiring overdue items."""
    repo = MemoryRepository(pool)
    payload = await repo.list_tasks_overview(user_id, days_back=days_back, days_ahead=days_ahead)
    return TasksOverviewResponse.model_validate(payload)


@router.post("/api/v1/tasks/{task_id}/complete", response_model=TaskLifecycleResponse)
async def handle_complete_task(
    task_id: UUID,
    request: CompleteTaskRequest | None = Body(default=None),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TaskLifecycleResponse:
    """Marks a non-timer task completed and optionally stores actual_duration_min for estimation."""
    repo = MemoryRepository(pool)
    body = request or CompleteTaskRequest()
    result = await repo.complete_task_record(
        user_id,
        CompleteTaskArgs(
            task_id=str(task_id),
            actual_duration_min=body.actual_duration_min,
            completion_note=body.completion_note,
        ),
    )
    if "error" in result:
        _raise_task_error(result)
    return TaskLifecycleResponse.model_validate(result)


@router.post("/api/v1/tasks/{task_id}/start", response_model=TaskLifecycleResponse)
async def handle_start_task(
    task_id: UUID,
    request: StartTaskRequest | None = Body(default=None),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TaskLifecycleResponse:
    """Marks a non-timer task `in_progress` and returns a follow-up check-in alarm directive."""
    repo = MemoryRepository(pool)
    body = request or StartTaskRequest()
    result = await repo.start_task_record(
        user_id,
        str(task_id),
        check_in_after_min=body.check_in_after_min,
    )
    if "error" in result:
        _raise_task_error(result)
    return TaskLifecycleResponse.model_validate(result)


@router.post("/api/v1/tasks/{task_id}/snooze", response_model=TaskLifecycleResponse)
async def handle_snooze_task(
    task_id: UUID,
    request: SnoozeTaskRequest | None = Body(default=None),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TaskLifecycleResponse:
    """Quickly shifts an active non-timer task forward and returns an updated alarm directive."""
    repo = MemoryRepository(pool)
    body = request or SnoozeTaskRequest()
    result = await repo.snooze_task_record(
        user_id,
        str(task_id),
        minutes=body.minutes,
        reason=body.reason,
    )
    if "error" in result:
        _raise_task_error(result)
    return TaskLifecycleResponse.model_validate(result)


@router.patch("/api/v1/tasks/{task_id}", response_model=TaskLifecycleResponse)
async def handle_update_task(
    task_id: UUID,
    request: UpdateTaskRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TaskLifecycleResponse:
    """Updates mutable task attributes without incrementing excuse or snooze counters."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    try:
        tool_fields = request.model_dump(
            exclude={"notes", "clear_notes", "clear_deadline", "clear_fallback_action"}
        )
        args = (
            UpdateTaskArgs(task_id=str(task_id), **tool_fields)
            if any(value is not None for value in tool_fields.values())
            else None
        )
        result = await repo.update_task_record(
            user_id,
            args,
            persona.timezone_info,
            task_id_override=str(task_id),
            user_notes=request.notes,
            clear_user_notes=request.clear_notes,
            clear_deadline=request.clear_deadline,
            clear_fallback_action=request.clear_fallback_action,
        )
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None
    if "error" in result:
        _raise_task_error(result)
    if result.get("schedule_changed") and result.get("scheduled_at_iso"):
        scheduled_dt = datetime.fromisoformat(result["scheduled_at_iso"])
        result["alarm_directive"] = AndroidAlarmDirective(
            task_id=result["task_id"],
            trigger_at_epoch_ms=int(scheduled_dt.timestamp() * 1000),
            escalation_level=EscalationLevelEnum(result["escalation_level"]),
            tts_kick_script="Пора: " + result["title"],
            auto_open_live_mic=True,
            timer_seconds=None,
            category=result.get("category"),
            duration_min=int(result.get("duration_min") or 45),
            has_deadline=bool(result.get("has_deadline", False)),
            task_status=str(result.get("status") or "pending"),
        )
    return TaskLifecycleResponse.model_validate(result)


@router.post("/api/v1/tasks/{task_id}/cancel", response_model=TaskLifecycleResponse)
async def handle_cancel_task(
    task_id: UUID,
    request: CancelTaskRequest | None = Body(default=None),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> TaskLifecycleResponse:
    """Cancels an owned non-timer task cleanly and logs cancellation reason."""
    repo = MemoryRepository(pool)
    body = request or CancelTaskRequest()
    result = await repo.cancel_task_record(
        user_id,
        CancelTaskArgs(task_id=str(task_id), reason=body.reason, cancel_series=body.cancel_series),
    )
    if "error" in result:
        _raise_task_error(result)
    return TaskLifecycleResponse.model_validate(result)


@router.get("/api/v1/schedule/plan", response_model=SchedulePlanResponse)
async def handle_plan_schedule(
    title: str | None = Query(default=None, max_length=255),
    category: TaskCategoryEnum = Query(default=TaskCategoryEnum.PROJECT),
    preferred_start_iso: str | None = Query(default=None),
    duration_min: int | None = Query(default=None, ge=5, le=240),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> SchedulePlanResponse:
    """Returns duration estimate, sleep/conflict checks, recommended free slots, and delegation candidates."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    tz = persona.timezone_info
    try:
        start_iso = (
            normalize_task_time(preferred_start_iso, tz)
            if preferred_start_iso is not None
            else datetime.now(tz).isoformat()
        )
        start_dt = datetime.fromisoformat(start_iso)
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None
    snapshot = await repo.get_schedule_planning_snapshot(user_id, anchor_utc=start_dt.astimezone(timezone.utc))
    plan = evaluate_schedule_plan(
        persona,
        snapshot,
        title=title,
        category=category.value,
        start_local=start_dt,
        duration_min=duration_min,
    )
    return SchedulePlanResponse.model_validate(plan)


@router.get("/api/v1/schedule/briefing", response_model=ScheduleBriefingResponse)
async def handle_schedule_briefing(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> ScheduleBriefingResponse:
    """Returns 'what to do right now + what comes next' proactive Nudge briefing (0 LLM tokens)."""
    repo = MemoryRepository(pool)
    persona, _ = await repo.get_persona_and_active_slice(user_id)
    now_local = datetime.now(persona.timezone_info)
    snap = await repo.get_briefing_snapshot(user_id, now_utc=now_local.astimezone(timezone.utc))
    briefing = build_proactive_briefing(
        persona,
        now_local=now_local,
        active_tasks=snap["active_tasks"],
        delegation_candidates=snap["delegation_candidates"],
    )
    return ScheduleBriefingResponse.model_validate(briefing)


@router.get("/api/v1/schedule/anchors", response_model=list[RecurringAnchorItem])
async def handle_list_recurring_anchors(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> list[RecurringAnchorItem]:
    """Lists active recurring weekly schedule anchors for the authenticated user."""
    repo = MemoryRepository(pool)
    rows = await repo.list_recurring_anchors(user_id)
    return [RecurringAnchorItem.model_validate(r) for r in rows]


@router.post("/api/v1/schedule/anchors/seed-default", response_model=SeedAnchorsResponse)
async def handle_seed_default_anchors(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> SeedAnchorsResponse:
    """Idempotently seeds the demo owner's weekly university & gym schedule anchors and materializes 36h tasks."""
    repo = MemoryRepository(pool)
    res = await repo.seed_default_weekly_anchors(user_id)
    return SeedAnchorsResponse.model_validate(res)
