"""Shared tool execution for REST and Live callers, independent of their transports."""

import json
import asyncio
import logging
import time
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from math import ceil
from typing import Any, Awaitable, Callable
from unittest.mock import AsyncMock
from uuid import UUID

import asyncpg
from pydantic import ValidationError

from app.api.contracts import ActiveSubagentSession, AndroidAlarmDirective, TimerCancellation
from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.schemas.attachments import ValidatedAttachment
from app.schemas.persona import UserPersonaState
from app.schemas.tools import (
    AnswerQuestionArgs,
    CancelTaskArgs,
    CancelTimerArgs,
    CompleteTaskArgs,
    CreateTaskArgs,
    DelegateHomeworkWorkerArgs,
    EscalationLevelEnum,
    ListScheduleArgs,
    LookupPlaceInfoArgs,
    ManageFinanceArgs,
    ManageIdeasArgs,
    ManageSavedPlaceArgs,
    PlanCommuteArgs,
    PlanScheduleArgs,
    ReadWebpageArgs,
    RescheduleTaskArgs,
    SaveIdeaArgs,
    SearchMemoryArgs,
    SearchWebArgs,
    SpawnStudySubagentArgs,
    SyncAndroidAlarmStateArgs,
    UpdatePersonaProfileArgs,
    UpdateTaskArgs,
)
from app.services.briefing import build_proactive_briefing
from app.services.embeddings import compute_embedding
from app.services import finance as finance_service
from app.services.scheduler import evaluate_schedule_plan, is_critical_exam_task
from app.services.study import spawn_isolated_study_subagent
from app.services.tts import synthesize_tts_kick
from app.services.task_dedupe import (
    SPLIT_CONTINUATION_WINDOW_SECONDS,
    RecentTaskCandidate,
    decide_task_merge,
)
from app.services.task_schedule import normalize_task_time
from app.services.timer_labels import creation_labels, cancellation_label
from app.services import transit, web_tools
from app.services.transit import plan_commute_trip, resolve_place_for_save
from app.services.questions import answer_question
from app.services.usage import UsageMeter
from app.workers.homework import run_background_homework_worker

logger = logging.getLogger("proactive_ai_backend")


@dataclass
class ToolContext:
    user_id: UUID
    persona: UserPersonaState
    repo: MemoryRepository
    state: AppState
    created_timers: dict[str, AndroidAlarmDirective] = field(default_factory=dict)
    recognized_text: str = ""
    recognition_complete: bool = True
    usage_meter: UsageMeter | None = None
    recent_created_tasks: list[RecentTaskCandidate] = field(default_factory=list)
    create_task_lock: asyncio.Lock = field(default_factory=asyncio.Lock)
    attached_image: tuple[str, str] | None = None
    attached_files: tuple[ValidatedAttachment, ...] = ()
    request_id: str | None = None
    locked_task_id: str | None = None


def _default_lock_fallback_action(new_dt: datetime, reason: str | None) -> str:
    hhmm = new_dt.strftime("%H:%M")
    clean_reason = " ".join((reason or "").split()).strip()
    if clean_reason:
        return f"Минимум 15 минут фокуса в {hhmm} ({clean_reason[:60]})"
    return f"Минимум 15 минут фокуса в {hhmm}"


def _prepare_lock_reschedule_args(args: Any, ctx: ToolContext) -> Any:
    if not isinstance(args, dict) or not ctx.locked_task_id:
        return args
    raw_args = dict(args)
    if not raw_args.get("task_id") and not raw_args.get("title"):
        raw_args["task_id"] = ctx.locked_task_id
    if raw_args.get("task_id") != ctx.locked_task_id:
        return raw_args
    if raw_args.get("mode") == "shift":
        raw_args["mode"] = "bargain"
        raw_args["resistance_delta"] = 0
    if raw_args.get("next_escalation_level") is None:
        raw_args["next_escalation_level"] = EscalationLevelEnum.FULLSCREEN_LOCK.value
    fallback = raw_args.get("fallback_action")
    if not isinstance(fallback, str) or not fallback.strip():
        preview_dt = datetime.now(ctx.persona.timezone_info)
        raw_iso = raw_args.get("new_scheduled_at_iso")
        if isinstance(raw_iso, str) and raw_iso.strip():
            try:
                norm_iso = normalize_task_time(raw_iso, ctx.persona.timezone_info)
                preview_dt = datetime.fromisoformat(norm_iso)
            except (ValueError, TypeError):
                pass
        raw_args["fallback_action"] = _default_lock_fallback_action(preview_dt, raw_args.get("reason"))
    return raw_args


def _optional_repo_method(repo: Any, name: str) -> Any | None:
    fn = getattr(repo, name, None)
    if getattr(type(repo), name, None) is not None or isinstance(fn, AsyncMock):
        return fn
    return None


def _record_recent_task(ctx: ToolContext, candidate: RecentTaskCandidate) -> None:
    ctx.recent_created_tasks = [c for c in ctx.recent_created_tasks if c.task_id != candidate.task_id]
    ctx.recent_created_tasks.append(candidate)
    if len(ctx.recent_created_tasks) > 10:
        ctx.recent_created_tasks = ctx.recent_created_tasks[-10:]


def _remove_recent_task(ctx: ToolContext, task_id: str | None) -> None:
    if task_id:
        ctx.recent_created_tasks = [c for c in ctx.recent_created_tasks if c.task_id != task_id]


def _sync_recent_task_after_update(ctx: ToolContext, result: dict[str, Any]) -> None:
    task_id = result.get("task_id")
    if not task_id:
        return
    for cand in ctx.recent_created_tasks:
        if cand.task_id != task_id:
            continue
        if result.get("title"):
            cand.title = result["title"]
        if result.get("category"):
            cand.category = result["category"]
        if result.get("scheduled_at_iso"):
            cand.scheduled_dt = datetime.fromisoformat(result["scheduled_at_iso"])
        if result.get("duration_min") is not None:
            cand.duration_min = int(result["duration_min"])
        if result.get("escalation_level"):
            cand.escalation_level = result["escalation_level"]
        if "recurrence_rule" in result:
            cand.recurrence_rule = result.get("recurrence_rule")
        cand.created_monotonic = time.monotonic()
        break


async def _gather_recent_candidates(ctx: ToolContext) -> list[RecentTaskCandidate]:
    session_by_id = {c.task_id: c for c in ctx.recent_created_tasks}
    find_fn = _optional_repo_method(ctx.repo, "find_recent_pending_task_candidates")
    if find_fn is None:
        return list(reversed(ctx.recent_created_tasks))
    rows = await find_fn(
        ctx.user_id,
        window_seconds=int(SPLIT_CONTINUATION_WINDOW_SECONDS),
        owner_timezone=ctx.persona.timezone_info,
    )
    candidates: list[RecentTaskCandidate] = []
    for row in rows:
        sess = session_by_id.get(row["task_id"])
        candidates.append(
            RecentTaskCandidate(
                task_id=row["task_id"],
                title=row["title"],
                category=row["category"],
                scheduled_dt=row["scheduled_dt"],
                duration_min=int(row["duration_min"]),
                escalation_level=row["escalation_level"],
                delegatable_to_ai=bool(row.get("delegatable_to_ai", False)),
                fallback_action=row.get("fallback_action"),
                recurrence_rule=row.get("recurrence_rule"),
                recognized_text=sess.recognized_text if sess is not None else "",
                age_seconds=float(row.get("age_seconds", 0.0)),
                created_monotonic=sess.created_monotonic if sess is not None else None,
            )
        )
    return candidates


async def _try_merge_or_deduplicate_task(
    ctx: ToolContext,
    parsed: CreateTaskArgs,
    scheduled_dt: datetime,
) -> tuple[str | None, CreateTaskArgs, datetime, dict[str, Any] | None, dict[str, Any], "ToolOutcome | None"]:
    candidates = await _gather_recent_candidates(ctx)
    decision = decide_task_merge(
        parsed=parsed,
        scheduled_dt=scheduled_dt,
        candidates=candidates,
        recognized_text=ctx.recognized_text,
    )
    if decision is None:
        return None, parsed, scheduled_dt, None, {}, None

    cand = decision.candidate
    effective_dt = decision.scheduled_dt
    effective_iso = effective_dt.isoformat()
    effective_parsed = parsed.model_copy(
        update={
            "title": decision.title,
            "category": decision.category,
            "scheduled_at_iso": effective_iso,
            "duration_min": decision.duration_min,
            "escalation_level": decision.escalation_level,
            "delegatable_to_ai": cand.delegatable_to_ai,
            "fallback_action": decision.fallback_action,
            "recurrence_rule": decision.recurrence_rule,
        }
    )
    plan, sleep_err = await _evaluate_task_slot(
        ctx,
        title=effective_parsed.title,
        category=effective_parsed.category.value,
        start_dt=effective_dt,
        duration_min=effective_parsed.duration_min,
        allow_sleep_window=effective_parsed.allow_sleep_window,
        exclude_task_id=cand.task_id,
    )
    if sleep_err is not None:
        return None, parsed, scheduled_dt, None, {}, sleep_err

    schedule_changed = abs((effective_dt - cand.scheduled_dt).total_seconds()) >= 1.0
    needs_update = (
        effective_parsed.title != cand.title
        or effective_parsed.category.value != cand.category
        or schedule_changed
        or parsed.deadline_iso is not None
        or parsed.location is not None
        or effective_parsed.duration_min != cand.duration_min
        or effective_parsed.escalation_level.value != cand.escalation_level
        or (effective_parsed.fallback_action is not None and effective_parsed.fallback_action != cand.fallback_action)
        or (effective_parsed.recurrence_rule is not None and effective_parsed.recurrence_rule != cand.recurrence_rule)
    )
    if needs_update:
        update_args = UpdateTaskArgs(
            task_id=cand.task_id,
            title=effective_parsed.title if effective_parsed.title != cand.title else None,
            category=effective_parsed.category if effective_parsed.category.value != cand.category else None,
            scheduled_at_iso=effective_iso if schedule_changed else None,
            deadline_iso=parsed.deadline_iso,
            location=parsed.location,
            duration_min=effective_parsed.duration_min if effective_parsed.duration_min != cand.duration_min else None,
            escalation_level=effective_parsed.escalation_level
            if effective_parsed.escalation_level.value != cand.escalation_level
            else None,
            fallback_action=effective_parsed.fallback_action
            if (effective_parsed.fallback_action is not None and effective_parsed.fallback_action != cand.fallback_action)
            else None,
            recurrence_rule=effective_parsed.recurrence_rule
            if (effective_parsed.recurrence_rule is not None and effective_parsed.recurrence_rule != cand.recurrence_rule)
            else None,
            allow_sleep_window=parsed.allow_sleep_window,
        )
        update_fn = _optional_repo_method(ctx.repo, "update_task_record")
        if update_fn is not None:
            upd = await update_fn(ctx.user_id, update_args, ctx.persona.timezone_info)
            if isinstance(upd, dict) and "error" in upd:
                return None, parsed, scheduled_dt, None, {}, None

    combined_recognition = (
        f"{cand.recognized_text} {ctx.recognized_text}".strip()
        if cand.recognized_text and ctx.recognized_text
        else (ctx.recognized_text or cand.recognized_text)
    )
    _record_recent_task(
        ctx,
        RecentTaskCandidate(
            task_id=cand.task_id,
            title=effective_parsed.title,
            category=effective_parsed.category.value,
            scheduled_dt=effective_dt,
            duration_min=effective_parsed.duration_min,
            escalation_level=effective_parsed.escalation_level.value,
            delegatable_to_ai=cand.delegatable_to_ai,
            fallback_action=effective_parsed.fallback_action,
            recurrence_rule=effective_parsed.recurrence_rule,
            recognized_text=combined_recognition,
            created_monotonic=time.monotonic(),
        ),
    )
    dedupe_meta = {
        "deduplicated": True,
        "merged_with_previous": decision.reason == "merged_fragment",
    }
    return cand.task_id, effective_parsed, effective_dt, plan, dedupe_meta, None


@dataclass
class BackgroundJob:
    function: Callable[..., Awaitable[Any]]
    args: tuple[Any, ...]
    kwargs: dict[str, Any] = field(default_factory=dict)


@dataclass
class ToolOutcome:
    payload: dict[str, Any]
    is_error: bool = False
    action: dict[str, Any] | None = None
    alarm_directive: AndroidAlarmDirective | None = None
    timer_cancellation: TimerCancellation | None = None
    subagent_session: ActiveSubagentSession | None = None
    background_jobs: list[BackgroundJob] = field(default_factory=list)


async def dispatch(name: str, args: Any, ctx: ToolContext) -> ToolOutcome:
    """Validate and execute one command, returning recoverable errors to the model."""
    try:
        return await _dispatch(name, args, ctx)
    except ValidationError as exc:
        fields = [".".join(map(str, error["loc"])) for error in exc.errors()]
        return ToolOutcome(
            {"error": "invalid_arguments", "message": "Проверьте параметры команды.", "fields": fields}, is_error=True
        )
    except (ValueError, TypeError):
        return ToolOutcome(
            {"error": "invalid_arguments", "message": "Проверьте параметры команды и наличие задачи."}, is_error=True
        )
    except (asyncpg.PostgresError, asyncpg.InterfaceError, OSError, TimeoutError):
        logger.warning("Database or connection failure in tool %s", name)
        return ToolOutcome(
            {
                "error": "database_error",
                "message": "Не удалось выполнить команду из-за ошибки соединения или базы данных.",
            },
            is_error=True,
        )
    except Exception:
        logger.warning("Execution failure in tool %s", name)
        return ToolOutcome({"error": "tool_error", "message": "Не удалось выполнить команду."}, is_error=True)


async def _fetch_planning_snapshot(ctx: ToolContext, anchor_utc: datetime) -> dict[str, Any] | None:
    fn = getattr(ctx.repo, "get_schedule_planning_snapshot", None)
    if getattr(type(ctx.repo), "get_schedule_planning_snapshot", None) is not None or isinstance(fn, AsyncMock):
        return await fn(ctx.user_id, anchor_utc=anchor_utc)
    return None


async def _evaluate_task_slot(
    ctx: ToolContext,
    *,
    title: str | None,
    category: str,
    start_dt: datetime,
    duration_min: int | None,
    allow_sleep_window: bool,
    exclude_task_id: str | None = None,
    deadline_dt: datetime | None = None,
) -> tuple[dict[str, Any], ToolOutcome | None]:
    snapshot = await _fetch_planning_snapshot(ctx, start_dt.astimezone(timezone.utc))
    now_local = datetime.now(ctx.persona.timezone_info)
    plan = evaluate_schedule_plan(
        ctx.persona,
        snapshot,
        title=title,
        category=category,
        start_local=start_dt,
        duration_min=duration_min,
        now_local=now_local,
        exclude_task_id=exclude_task_id,
        deadline_local=deadline_dt,
    )
    if plan["sleep_window_conflict"] and not allow_sleep_window:
        return plan, ToolOutcome(
            {
                "error": "sleep_window_protected",
                "sleep_window": plan["sleep_window"],
                "message": (
                    f"Время попадает в окно сна ({plan['sleep_window']}). "
                    "Выбери свободный слот днём или подтверди ночное время явно."
                ),
                "recommended_slots": plan["recommended_slots"],
            },
            is_error=True,
        )
    risk = plan.get("deadline_risk")
    if deadline_dt is not None and risk in {"too_late", "tight", "exam_too_late"}:
        latest_safe = plan.get("latest_safe_start_iso")
        safe_slots = [
            slot for slot in plan.get("recommended_slots") or [] if slot.get("note") != "впритык к дедлайну"
        ]
        if risk == "too_late":
            return plan, ToolOutcome(
                {
                    "error": "deadline_window_insufficient",
                    "estimated_duration_min": plan["estimated_duration_min"],
                    "deadline_local_iso": plan["deadline_local_iso"],
                    "latest_safe_start_iso": latest_safe,
                    "recommended_slots": plan["recommended_slots"],
                    "message": (
                        f"Задача займёт ~{plan['estimated_duration_min']} мин и не успеет до дедлайна "
                        f"({plan['deadline_local_iso']}). Выбери слот не позже {latest_safe}."
                    ),
                },
                is_error=True,
            )
        if risk == "exam_too_late" and safe_slots:
            return plan, ToolOutcome(
                {
                    "error": "exam_prep_too_close_to_exam",
                    "estimated_duration_min": plan["estimated_duration_min"],
                    "deadline_local_iso": plan["deadline_local_iso"],
                    "latest_safe_start_iso": latest_safe,
                    "recommended_slots": safe_slots,
                    "message": (
                        f"Подготовку к экзамену нельзя ставить впритык перед ним ({plan['deadline_local_iso']}). "
                        f"Запланируй старт заранее (до {latest_safe})."
                    ),
                },
                is_error=True,
            )
        # If scheduling hours ahead and safe slots before cutoff exist, avoid cutting it to the final buffer.
        if risk == "tight" and safe_slots and (start_dt.astimezone(ctx.persona.timezone_info) - now_local) > timedelta(hours=2):
            return plan, ToolOutcome(
                {
                    "error": "deadline_too_close_to_cutoff",
                    "estimated_duration_min": plan["estimated_duration_min"],
                    "deadline_local_iso": plan["deadline_local_iso"],
                    "latest_safe_start_iso": latest_safe,
                    "recommended_slots": safe_slots,
                    "message": (
                        f"Слишком близко к дедлайну {plan['deadline_local_iso']}: с учётом ~{plan['estimated_duration_min']} мин "
                        f"работы и запаса лучше начать до {latest_safe}."
                    ),
                },
                is_error=True,
            )
    return plan, None


def _attach_plan_advisories(payload: dict[str, Any], plan: dict[str, Any]) -> None:
    if plan["conflicts"]:
        payload["conflicts"] = plan["conflicts"]
        payload["recommended_slots"] = plan["recommended_slots"]
    if plan["quiet_window_overlap"]:
        payload["quiet_window_overlap"] = True
    if plan.get("deadline_risk") in {"tight", "too_late", "exam_too_late"}:
        payload["deadline_risk"] = plan["deadline_risk"]
        payload["latest_safe_start_iso"] = plan.get("latest_safe_start_iso")
        payload["estimated_duration_min"] = plan.get("estimated_duration_min")
        if plan["recommended_slots"] and "recommended_slots" not in payload:
            payload["recommended_slots"] = plan["recommended_slots"]
    if plan["proactive_delegation_candidates"]:
        payload["proactive_delegation_candidates"] = plan["proactive_delegation_candidates"]


async def _dispatch(name: str, args: Any, ctx: ToolContext) -> ToolOutcome:
    known = {
        "answer_question",
        "update_persona_profile",
        "create_task",
        "cancel_timer",
        "complete_task",
        "update_task",
        "cancel_task",
        "plan_schedule",
        "delegate_homework_worker",
        "reschedule_task",
        "sync_android_alarm_state",
        "spawn_study_subagent",
        "search_memory",
        "save_idea",
        "manage_ideas",
        "list_schedule",
        "lookup_place_info",
        "search_web",
        "read_webpage",
        "plan_commute",
        "manage_saved_place",
        "manage_finance",
    }
    if name not in known:
        return ToolOutcome({"error": "unknown_tool", "message": "Неизвестная команда.", "name": name}, is_error=True)
    if isinstance(args, str):
        args = json.loads(args)
    outcome = ToolOutcome({})

    if name == "answer_question":
        parsed = AnswerQuestionArgs.model_validate(args)
        if not parsed.question.strip():
            raise ValueError("Empty question")
        try:
            async with asyncio.timeout(35):
                answer_kwargs: dict[str, Any] = {
                    "image": ctx.attached_image,
                    "parent_meter": ctx.usage_meter,
                }
                if ctx.attached_files:
                    answer_kwargs["attachments"] = ctx.attached_files
                outcome.payload = await answer_question(
                    parsed.question.strip(),
                    ctx.state,
                    ctx.persona.timezone_info,
                    **answer_kwargs,
                )
        except TimeoutError:
            return ToolOutcome({"error": "answer_timeout", "answer": "Не удалось дождаться ответа. Попробуйте ещё раз."}, is_error=True)
        outcome.payload["has_image"] = ctx.attached_image is not None
        if ctx.attached_files:
            outcome.payload["attachment_count"] = len(ctx.attached_files)
        outcome.is_error = outcome.payload.get("route") == "orchestrator_required"

    elif name == "cancel_timer":
        parsed = CancelTimerArgs.model_validate(args)
        recognized_title = cancellation_label(ctx.recognized_text, complete=ctx.recognition_complete)
        if not ctx.recognition_complete and recognized_title is None and cancellation_label(ctx.recognized_text) is not None:
            return ToolOutcome({"error": "recognition_incomplete", "message": "Название ещё не распознано полностью; уточните таймер."}, is_error=True)
        title = recognized_title or parsed.title
        if title is not None:
            result = await ctx.repo.finish_timer(ctx.user_id, parsed.task_id, title=title)
        else:
            result = await ctx.repo.finish_timer(ctx.user_id, parsed.task_id)
        if "error" in result:
            return ToolOutcome({**result, "message": "Уточните таймер; остановка не подтверждена."}, is_error=True)
        outcome.payload = result
        outcome.timer_cancellation = TimerCancellation(task_id=result["task_id"], end_reason=result["end_reason"])
        ctx.created_timers.pop(result["task_id"], None)

    elif name == "update_persona_profile":
        parsed = UpdatePersonaProfileArgs.model_validate(args)
        updated_persona = await ctx.repo.update_persona_profile(ctx.user_id, parsed)
        ctx.persona = updated_persona
        changed = parsed.model_dump(exclude_none=True)
        await ctx.repo.append_episodic_log(
            ctx.user_id,
            "persona_updated",
            ctx.recognized_text or "Обновление профиля личности",
            {"tool": name, "changed": changed},
        )
        outcome.payload = {
            "status": "updated",
            "changed_fields": sorted(changed.keys()),
            "resistance_level": updated_persona.current_resistance_level,
            "compact_char_count": len(updated_persona.to_compact_prompt_block()),
        }

    elif name == "create_task":
        parsed = CreateTaskArgs.model_validate(args)
        if parsed.kind == "timer":
            labels = creation_labels(ctx.recognized_text, complete=ctx.recognition_complete)
            if len(labels) == 1:
                parsed = parsed.model_copy(update={"title": labels.pop()})
            elif labels:
                matching = [label for label in labels if label.casefold() == parsed.title.casefold()]
                if len(matching) != 1:
                    return ToolOutcome({"error": "ambiguous_timer_label", "message": "Уточните название одного таймера."}, is_error=True)
                parsed = parsed.model_copy(update={"title": matching[0]})
            scheduled_dt = (datetime.now(timezone.utc) + timedelta(seconds=parsed.timer_seconds)).astimezone(ctx.persona.timezone_info)
            updates = {"scheduled_at_iso": scheduled_dt.isoformat(), "duration_min": ceil(parsed.timer_seconds / 60)}
        else:
            updates = {"scheduled_at_iso": normalize_task_time(parsed.scheduled_at_iso, ctx.persona.timezone_info)}
        if parsed.deadline_iso is not None:
            updates["deadline_iso"] = normalize_task_time(parsed.deadline_iso, ctx.persona.timezone_info)
        if is_critical_exam_task(
            parsed.title,
            parsed.category.value,
            kind=parsed.kind,
            recurrence_rule=parsed.recurrence_rule,
            delegatable_to_ai=parsed.delegatable_to_ai,
        ) and parsed.escalation_level != EscalationLevelEnum.FULLSCREEN_LOCK:
            updates["escalation_level"] = EscalationLevelEnum.FULLSCREEN_LOCK
        parsed = CreateTaskArgs.model_validate({**parsed.model_dump(), **updates})
        scheduled_dt = datetime.fromisoformat(parsed.scheduled_at_iso)
        deadline_dt = datetime.fromisoformat(parsed.deadline_iso) if parsed.deadline_iso is not None else None
        explicit_duration = parsed.duration_min if (isinstance(args, dict) and args.get("duration_min") is not None) else None

        plan: dict[str, Any] | None = None
        dedupe_meta: dict[str, Any] = {}
        task_id: str | None = None
        if parsed.kind == "task":
            async with ctx.create_task_lock:
                task_id, parsed, scheduled_dt, plan, dedupe_meta, early_err = await _try_merge_or_deduplicate_task(
                    ctx, parsed, scheduled_dt
                )
                if early_err is not None:
                    return early_err
                if task_id is None:
                    plan, sleep_err = await _evaluate_task_slot(
                        ctx,
                        title=parsed.title,
                        category=parsed.category.value,
                        start_dt=scheduled_dt,
                        duration_min=explicit_duration,
                        allow_sleep_window=parsed.allow_sleep_window,
                        deadline_dt=deadline_dt,
                    )
                    if sleep_err is not None:
                        return sleep_err
                    if explicit_duration is None and plan.get("estimated_duration_min"):
                        parsed = parsed.model_copy(update={"duration_min": int(plan["estimated_duration_min"])})
                    task_id = await ctx.repo.create_task_record(ctx.user_id, parsed)
                    _record_recent_task(
                        ctx,
                        RecentTaskCandidate(
                            task_id=task_id,
                            title=parsed.title,
                            category=parsed.category.value,
                            scheduled_dt=scheduled_dt,
                            duration_min=parsed.duration_min,
                            escalation_level=parsed.escalation_level.value,
                            delegatable_to_ai=parsed.delegatable_to_ai,
                            fallback_action=parsed.fallback_action,
                            recurrence_rule=parsed.recurrence_rule,
                            recognized_text=ctx.recognized_text,
                            created_monotonic=time.monotonic(),
                        ),
                    )
        else:
            task_id = await ctx.repo.create_task_record(ctx.user_id, parsed)
        outcome.payload = {
            "status": "created",
            "task_id": task_id,
            "delegated": parsed.delegatable_to_ai,
            "kind": parsed.kind,
            "category": parsed.category.value,
            "title": parsed.title,
            "scheduled_at": parsed.scheduled_at_iso,
            "duration_min": parsed.duration_min,
            "escalation_level": parsed.escalation_level.value,
            "timer_seconds": parsed.timer_seconds,
            **({"recurrence_rule": parsed.recurrence_rule} if parsed.recurrence_rule else {}),
            **dedupe_meta,
        }
        if plan is not None:
            _attach_plan_advisories(outcome.payload, plan)
        kick_prefix = "Таймер завершён: " if parsed.kind == "timer" else "Пора: "
        outcome.alarm_directive = AndroidAlarmDirective(
            task_id=task_id,
            trigger_at_epoch_ms=int(scheduled_dt.timestamp() * 1000),
            escalation_level=parsed.escalation_level,
            tts_kick_script=kick_prefix + parsed.title,
            auto_open_live_mic=parsed.kind != "timer",
            timer_seconds=parsed.timer_seconds,
            category=parsed.category.value,
            duration_min=parsed.duration_min,
            has_deadline=parsed.deadline_iso is not None,
            task_status="delegated" if parsed.delegatable_to_ai else "pending",
        )
        if parsed.kind == "timer":
            ctx.created_timers[task_id] = outcome.alarm_directive

    elif name == "plan_schedule":
        parsed = PlanScheduleArgs.model_validate(args)
        tz = ctx.persona.timezone_info
        now_local = datetime.now(tz)
        start_iso = (
            normalize_task_time(parsed.preferred_start_iso, tz)
            if parsed.preferred_start_iso is not None
            else now_local.isoformat()
        )
        start_dt = datetime.fromisoformat(start_iso)
        deadline_dt = (
            datetime.fromisoformat(normalize_task_time(parsed.deadline_iso, tz))
            if parsed.deadline_iso is not None
            else None
        )
        snapshot = await _fetch_planning_snapshot(ctx, start_dt.astimezone(timezone.utc))
        payload = evaluate_schedule_plan(
            ctx.persona,
            snapshot,
            title=parsed.title,
            category=parsed.category.value,
            start_local=start_dt,
            duration_min=parsed.duration_min,
            now_local=now_local,
            deadline_local=deadline_dt,
        )
        if parsed.include_briefing or parsed.preferred_start_iso is None:
            brief_fn = _optional_repo_method(ctx.repo, "get_briefing_snapshot")
            if brief_fn is not None:
                brief_snap = await brief_fn(ctx.user_id, now_utc=now_local.astimezone(timezone.utc))
            else:
                brief_snap = snapshot or {"active_tasks": [], "delegation_candidates": []}
            payload["briefing"] = build_proactive_briefing(
                ctx.persona,
                now_local=now_local,
                active_tasks=brief_snap.get("active_tasks") or [],
                delegation_candidates=brief_snap.get("delegation_candidates") or [],
            )
        outcome.payload = payload

    elif name == "delegate_homework_worker":
        parsed = DelegateHomeworkWorkerArgs.model_validate(args)
        generation = await ctx.repo.queue_homework(
            ctx.user_id, parsed, attempt_limit=ctx.state.settings.homework_max_attempts
        )
        outcome.background_jobs.append(
            BackgroundJob(
                run_background_homework_worker, (ctx.user_id, parsed), {"state": ctx.state, "generation": generation}
            )
        )
        outcome.payload = {"status": "worker_queued", "task_id": parsed.task_id, "ready_by": parsed.target_ready_by_iso}

    elif name == "reschedule_task":
        prepared_args = _prepare_lock_reschedule_args(args, ctx)
        parsed = RescheduleTaskArgs.model_validate(prepared_args)
        if datetime.fromisoformat(parsed.new_scheduled_at_iso).tzinfo is None:
            parsed = parsed.model_copy(
                update={"new_scheduled_at_iso": normalize_task_time(parsed.new_scheduled_at_iso, ctx.persona.timezone_info)}
            )
        new_dt = datetime.fromisoformat(parsed.new_scheduled_at_iso)
        plan, sleep_err = await _evaluate_task_slot(
            ctx,
            title=parsed.title,
            category="project",
            start_dt=new_dt,
            duration_min=None,
            allow_sleep_window=parsed.allow_sleep_window,
            exclude_task_id=parsed.task_id,
        )
        if sleep_err is not None:
            return sleep_err
        updated = await ctx.repo.reschedule_task_record(ctx.user_id, parsed)
        if isinstance(updated, dict) and "error" in updated:
            return ToolOutcome(
                {**updated, "message": updated.get("message", "Уточните задачу для переноса.")},
                is_error=True,
            )
        resolved_task_id = str(updated.get("id") or parsed.task_id or "")
        if ctx.locked_task_id and resolved_task_id == ctx.locked_task_id and parsed.mode == "shift":
            raw_fallback = parsed.fallback_action.strip() if isinstance(parsed.fallback_action, str) else ""
            promoted = parsed.model_copy(
                update={
                    "task_id": resolved_task_id,
                    "mode": "bargain",
                    "next_escalation_level": parsed.next_escalation_level or EscalationLevelEnum.FULLSCREEN_LOCK,
                    "fallback_action": raw_fallback or _default_lock_fallback_action(new_dt, parsed.reason),
                    "resistance_delta": 0,
                }
            )
            re_updated = await ctx.repo.reschedule_task_record(ctx.user_id, promoted)
            if isinstance(re_updated, dict) and "error" in re_updated:
                return ToolOutcome(
                    {**re_updated, "message": re_updated.get("message", "Уточните задачу для переноса.")},
                    is_error=True,
                )
            parsed = promoted
            updated = re_updated
        next_level = (
            parsed.next_escalation_level.value
            if parsed.next_escalation_level is not None
            else updated.get("escalation_level")
        )
        outcome.payload = {
            "status": "shifted" if parsed.mode == "shift" else "rescheduled",
            "mode": parsed.mode,
            "task_id": resolved_task_id,
            "new_scheduled_at": parsed.new_scheduled_at_iso,
            "snooze_count": updated["snooze_count"],
            "next_escalation_level": next_level,
            "fallback_action": parsed.fallback_action,
            **({"title": updated["title"]} if updated.get("title") else {}),
            **({"previous_status": updated["previous_status"]} if updated.get("previous_status") else {}),
        }
        if next_level is not None:
            outcome.alarm_directive = AndroidAlarmDirective(
                task_id=resolved_task_id,
                trigger_at_epoch_ms=int(new_dt.timestamp() * 1000),
                escalation_level=EscalationLevelEnum(next_level),
                tts_kick_script="Пора: " + str(updated.get("title") or "задача"),
                auto_open_live_mic=True,
                timer_seconds=None,
                category=updated.get("category"),
                duration_min=int(updated.get("duration_min") or 45),
                has_deadline=bool(updated.get("deadline")),
                task_status=str(updated.get("status") or ("pending" if parsed.mode == "shift" else "snoozed")),
            )
        _attach_plan_advisories(outcome.payload, plan)

    elif name == "complete_task":
        parsed = CompleteTaskArgs.model_validate(args)
        result = await ctx.repo.complete_task_record(ctx.user_id, parsed)
        if "error" in result:
            return ToolOutcome(
                {**result, "message": result.get("message", "Уточните задачу для завершения.")},
                is_error=True,
            )
        _remove_recent_task(ctx, result.get("task_id"))
        outcome.payload = result

    elif name == "update_task":
        parsed = UpdateTaskArgs.model_validate(args)
        if ctx.locked_task_id and parsed.scheduled_at_iso is not None and parsed.task_id == ctx.locked_task_id:
            return ToolOutcome(
                {
                    "error": "use_reschedule_task_for_lock",
                    "task_id": ctx.locked_task_id,
                    "message": (
                        f"Задача {ctx.locked_task_id} на экране блокировки. "
                        f"Для переноса времени вызови reschedule_task(task_id='{ctx.locked_task_id}', "
                        "new_scheduled_at_iso=..., mode='bargain', next_escalation_level='fullscreen_lock', "
                        "fallback_action='...')."
                    ),
                },
                is_error=True,
            )
        plan: dict[str, Any] | None = None
        deadline_dt = (
            datetime.fromisoformat(normalize_task_time(parsed.deadline_iso, ctx.persona.timezone_info))
            if parsed.deadline_iso is not None
            else None
        )
        if parsed.scheduled_at_iso is not None:
            norm_iso = normalize_task_time(parsed.scheduled_at_iso, ctx.persona.timezone_info)
            parsed = parsed.model_copy(update={"scheduled_at_iso": norm_iso})
            plan, sleep_err = await _evaluate_task_slot(
                ctx,
                title=parsed.title or parsed.match_title,
                category=parsed.category.value if parsed.category is not None else "project",
                start_dt=datetime.fromisoformat(norm_iso),
                duration_min=parsed.duration_min,
                allow_sleep_window=parsed.allow_sleep_window,
                exclude_task_id=parsed.task_id,
                deadline_dt=deadline_dt,
            )
            if sleep_err is not None:
                return sleep_err
        result = await ctx.repo.update_task_record(ctx.user_id, parsed, ctx.persona.timezone_info)
        if "error" in result:
            return ToolOutcome(
                {**result, "message": result.get("message", "Уточните задачу для обновления.")},
                is_error=True,
            )
        _sync_recent_task_after_update(ctx, result)
        outcome.payload = result
        if plan is not None:
            _attach_plan_advisories(outcome.payload, plan)
        if result.get("schedule_changed"):
            scheduled_dt = datetime.fromisoformat(result["scheduled_at_iso"])
            outcome.alarm_directive = AndroidAlarmDirective(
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

    elif name == "cancel_task":
        parsed = CancelTaskArgs.model_validate(args)
        result = await ctx.repo.cancel_task_record(ctx.user_id, parsed)
        if "error" in result:
            return ToolOutcome(
                {**result, "message": result.get("message", "Уточните задачу для отмены.")},
                is_error=True,
            )
        _remove_recent_task(ctx, result.get("task_id"))
        outcome.payload = result

    elif name == "sync_android_alarm_state":
        parsed = SyncAndroidAlarmStateArgs.model_validate(args)
        if parsed.task_id in ctx.created_timers:
            return ToolOutcome({"error": "timer_already_scheduled", "message": "Таймер уже получил собственный сигнал; учебный будильник не нужен."}, is_error=True)
        tts_b64 = await synthesize_tts_kick(
            text=parsed.tts_kick_script,
            state=ctx.state,
            style_hint=ctx.persona.identity_summary.communication_style,
            user_id=ctx.user_id,
            request_id=ctx.request_id,
            endpoint="tool:sync_android_alarm_state",
        )
        outcome.alarm_directive = AndroidAlarmDirective(
            task_id=parsed.task_id,
            trigger_at_epoch_ms=parsed.trigger_at_epoch_ms,
            escalation_level=parsed.escalation_level,
            tts_kick_script=parsed.tts_kick_script,
            tts_audio_base64=tts_b64,
            auto_open_live_mic=parsed.auto_open_live_mic,
        )
        outcome.payload = {"status": "alarm_synced_to_device", "trigger_at_epoch_ms": parsed.trigger_at_epoch_ms}

    elif name == "spawn_study_subagent":
        parsed = SpawnStudySubagentArgs.model_validate(args)
        outcome.subagent_session = await spawn_isolated_study_subagent(
            ctx.user_id, ctx.persona, parsed, ctx.repo, state=ctx.state, request_id=ctx.request_id
        )
        outcome.payload = {
            "status": "subagent_spawned",
            "subagent_interaction_id": outcome.subagent_session.subagent_interaction_id,
            "opening_question": outcome.subagent_session.opening_question,
        }

    elif name == "search_memory":
        parsed = SearchMemoryArgs.model_validate(args)
        embedding = await compute_embedding(
            parsed.query,
            state=ctx.state,
            user_id=ctx.user_id,
            request_id=ctx.request_id,
            endpoint="tool:search_memory",
        )
        if embedding is None or len(embedding) == 0:
            return ToolOutcome(
                {"error": "embedding_unavailable", "message": "Поиск памяти временно недоступен."}, is_error=True
            )
        memories = await ctx.repo.search_episodic_memory(ctx.user_id, embedding, parsed.top_k, parsed.category_filter)
        outcome.payload = {"matches": memories}
        outcome.action = {"tool": name, "matches_count": len(memories)}

    elif name == "save_idea":
        parsed = SaveIdeaArgs.model_validate(args)
        saved = await ctx.repo.create_idea_record(
            ctx.user_id,
            title=parsed.title,
            body=parsed.body,
            tag=parsed.tag,
        )
        outcome.payload = {
            "status": "idea_saved",
            "idea_id": saved["id"],
            "title": saved["title"],
            **({"tag": saved["tag"]} if saved.get("tag") else {}),
        }

    elif name == "manage_ideas":
        parsed = ManageIdeasArgs.model_validate(args)
        if parsed.action == "save":
            assert parsed.title is not None
            saved = await ctx.repo.create_idea_record(
                ctx.user_id,
                title=parsed.title,
                body=parsed.body,
                tag=parsed.tag,
            )
            outcome.payload = {
                "status": "idea_saved",
                "idea_id": saved["id"],
                "title": saved["title"],
                **({"tag": saved["tag"]} if saved.get("tag") else {}),
            }
        else:
            ideas = await ctx.repo.list_ideas(
                ctx.user_id,
                include_archived=parsed.include_archived,
                query=parsed.query,
                tag=parsed.tag,
                limit=25,
            )
            outcome.payload = {"status": "ok", "count": len(ideas), "ideas": ideas}

    elif name == "list_schedule":
        from datetime import date as _date

        parsed = ListScheduleArgs.model_validate(args)
        tz = ctx.persona.timezone_info
        start_d = _date.fromisoformat(parsed.start_date_iso) if parsed.start_date_iso else datetime.now(tz).date()
        end_d = _date.fromisoformat(parsed.end_date_iso) if parsed.end_date_iso else (start_d + timedelta(days=6))
        if end_d < start_d:
            raise ValueError("end_date_iso must not precede start_date_iso")
        items = await ctx.repo.list_schedule_range(
            ctx.user_id,
            start_date=start_d,
            end_date=end_d,
            owner_timezone=tz,
            include_routines=parsed.include_routines,
            include_completed=parsed.include_completed,
            category=parsed.category.value if parsed.category else None,
        )
        outcome.payload = {
            "status": "ok",
            "timezone": tz.key,
            "start_date": start_d.isoformat(),
            "end_date": end_d.isoformat(),
            "count": len(items),
            "items": items,
        }

    elif name == "lookup_place_info":
        parsed = LookupPlaceInfoArgs.model_validate(args)
        persona_loc = (ctx.persona.identity_summary.location or "").strip()
        hint = persona_loc or "Кофу, Яманаси"
        hint_lower = hint.lower()
        if any(token in hint_lower for token in ("кофу", "kofu", "яманаси", "yamanashi")):
            lat: float | None = 35.664
            lon: float | None = 138.575
        else:
            lat, lon = None, None
        if parsed.near:
            places_fn = _optional_repo_method(ctx.repo, "list_saved_places")
            saved_places = await places_fn(ctx.user_id) if places_fn is not None else []
            geo = await transit.geocode_place(parsed.near, saved_places=saved_places, timeout_s=3.0)
            if geo.get("status") == "ok":
                place = geo["place"]
                lat, lon, hint = place.latitude, place.longitude, place.label
            else:
                hint = parsed.near
        try:
            async with asyncio.timeout(20):
                outcome.payload = await web_tools.lookup_place_info(
                    parsed.query,
                    ctx.state,
                    latitude=lat,
                    longitude=lon,
                    location_hint=hint,
                    now_local=datetime.now(ctx.persona.timezone_info),
                    parent_meter=ctx.usage_meter,
                    user_id=ctx.user_id,
                    request_id=ctx.request_id,
                )
        except TimeoutError:
            return ToolOutcome(
                {"error": "place_lookup_timeout", "message": "Google Maps не ответил вовремя."},
                is_error=True,
            )

    elif name == "search_web":
        parsed = SearchWebArgs.model_validate(args)
        try:
            async with asyncio.timeout(25):
                outcome.payload = await web_tools.search_web(
                    parsed.query,
                    ctx.state,
                    ctx.persona.timezone_info,
                    now_local=datetime.now(ctx.persona.timezone_info),
                    parent_meter=ctx.usage_meter,
                    user_id=ctx.user_id,
                    request_id=ctx.request_id,
                )
        except TimeoutError:
            return ToolOutcome(
                {"error": "search_timeout", "message": "Поиск не ответил вовремя."},
                is_error=True,
            )

    elif name == "read_webpage":
        parsed = ReadWebpageArgs.model_validate(args)
        try:
            async with asyncio.timeout(10):
                outcome.payload = await web_tools.read_webpage(
                    parsed.url,
                    focus=parsed.focus,
                    timeout_s=ctx.state.settings.transit_http_timeout_seconds,
                )
        except TimeoutError:
            return ToolOutcome(
                {"error": "webpage_timeout", "message": "Страница не загрузилась вовремя."},
                is_error=True,
            )

    elif name == "plan_commute":
        parsed = PlanCommuteArgs.model_validate(args)
        tz = ctx.persona.timezone_info
        now_local = datetime.now(tz)
        if parsed.date_iso is not None:
            from datetime import date as _date, time as _time

            target_day = _date.fromisoformat(parsed.date_iso)
            anchor_local = datetime.combine(target_day, _time(0, 0), tzinfo=tz)
        elif parsed.window_start_iso is not None:
            anchor_local = datetime.fromisoformat(normalize_task_time(parsed.window_start_iso, tz))
        else:
            anchor_local = now_local
        w_start_iso = (
            normalize_task_time(parsed.window_start_iso, tz) if parsed.window_start_iso is not None else None
        )
        w_end_iso = normalize_task_time(parsed.window_end_iso, tz) if parsed.window_end_iso is not None else None
        snapshot = await _fetch_planning_snapshot(ctx, anchor_local.astimezone(timezone.utc))
        places_fn = _optional_repo_method(ctx.repo, "list_saved_places")
        saved_places = await places_fn(ctx.user_id) if places_fn is not None else []
        settings = ctx.state.settings
        outcome.payload = await plan_commute_trip(
            ctx.persona,
            snapshot,
            destination=parsed.destination,
            destination_query_ja=parsed.destination_query_ja,
            origin=parsed.origin,
            origin_query_ja=parsed.origin_query_ja,
            date_iso=parsed.date_iso,
            errand_duration_min=parsed.errand_duration_min,
            round_trip=parsed.round_trip,
            window_start_iso=w_start_iso,
            window_end_iso=w_end_iso,
            include_trains_only=parsed.include_trains_only,
            saved_places=saved_places,
            odpt_api_key=settings.odpt_api_key.get_secret_value(),
            odpt_base_url=settings.odpt_api_base_url,
            repo=ctx.repo,
            now_local=now_local,
            timeout_s=settings.transit_http_timeout_seconds,
        )

    elif name == "manage_saved_place":
        parsed = ManageSavedPlaceArgs.model_validate(args)
        if parsed.action == "list":
            places = await ctx.repo.list_saved_places(ctx.user_id)
            outcome.payload = {"status": "ok", "places": places}
        elif parsed.action == "delete":
            assert parsed.alias is not None
            deleted = await ctx.repo.delete_saved_place(ctx.user_id, alias=parsed.alias)
            outcome.payload = (
                {"status": "deleted", "alias": parsed.alias}
                if deleted
                else {"status": "not_found", "alias": parsed.alias, "message": "Место с таким именем не найдено."}
            )
        else:
            assert parsed.alias is not None
            resolved = await resolve_place_for_save(
                alias=parsed.alias,
                label=parsed.label,
                query=parsed.query,
                query_ja=parsed.query_ja,
                latitude=parsed.latitude,
                longitude=parsed.longitude,
                nearest_station=parsed.nearest_station,
                timeout_s=ctx.state.settings.transit_http_timeout_seconds,
            )
            if resolved["status"] != "ok":
                outcome.payload = resolved
                if outcome.action is None:
                    outcome.action = {"tool": name, "result": outcome.payload}
                return outcome
            saved_place = await ctx.repo.upsert_saved_place(
                ctx.user_id,
                alias=parsed.alias,
                label=resolved["label"],
                latitude=resolved["latitude"],
                longitude=resolved["longitude"],
                query_ja=resolved["query_ja"],
                nearest_station=resolved["nearest_station"],
                walk_to_station_min=parsed.walk_to_station_min,
                is_default_origin=parsed.is_default_origin,
            )
            outcome.payload = {"status": "saved", "place": saved_place}

    elif name == "manage_finance":
        parsed = ManageFinanceArgs.model_validate(args)
        tz = ctx.persona.timezone_info
        if parsed.action == "log":
            assert parsed.amount is not None and parsed.title is not None
            window = finance_service.resolve_finance_window("month", tz)
            settings_row, month_rows = await asyncio.gather(
                ctx.repo.get_finance_settings(ctx.user_id),
                ctx.repo.list_finance_transactions(
                    ctx.user_id,
                    start_utc=window["start_utc"],
                    end_utc=window["end_utc"],
                ),
            )
            base_currency = str(settings_row["base_currency"])
            raw_cat = parsed.category.value if parsed.category is not None else None
            kind = finance_service.infer_kind_from_category(raw_cat, parsed.kind)
            category = finance_service.normalize_category(kind, raw_cat)
            currency = finance_service.normalize_currency(parsed.currency, fallback=base_currency)
            occurred_at = finance_service.parse_occurred_at_iso(parsed.occurred_at_iso, tz)
            base_amount, fx_rate, fx_source = await finance_service.resolve_fx_conversion(
                ctx.repo,
                amount=parsed.amount,
                currency=currency,
                base_currency=base_currency,
            )
            source = (
                "receipt_photo"
                if (ctx.attached_image is not None or any(att.is_image or att.is_pdf for att in ctx.attached_files))
                else "assistant"
            )
            created = await ctx.repo.create_finance_transaction(
                ctx.user_id,
                kind=kind,
                category=category,
                title=parsed.title,
                amount=parsed.amount,
                currency=currency,
                base_amount=base_amount,
                base_currency=base_currency,
                fx_rate=fx_rate,
                fx_source=fx_source,
                note=parsed.note or "",
                source=source,
                occurred_at=occurred_at,
            )
            if (
                window["start_utc"] <= occurred_at < window["end_utc"]
                and created.get("id") not in {row.get("id") for row in month_rows}
            ):
                month_rows = [created, *month_rows]
            overview = finance_service.build_finance_overview(
                settings=settings_row,
                transactions=month_rows,
                range_key="month",
                tz=tz,
            )
            outcome.payload = {
                "status": "finance_logged",
                "transaction_id": created["id"],
                "kind": created["kind"],
                "category": created["category"],
                "category_label_ru": finance_service.category_label_ru(created["category"]),
                "title": created["title"],
                "amount": created["amount"],
                "currency": created["currency"],
                "base_amount": created["base_amount"],
                "base_currency": created["base_currency"],
                "source": created["source"],
                "hero_mode": overview["hero_mode"],
                "hero_amount_base": overview["hero_amount_base"],
                "daily_safe_pace_base": overview["daily_safe_pace_base"],
            }
        else:
            settings_row = await ctx.repo.get_finance_settings(ctx.user_id)
            base_currency = str(settings_row["base_currency"])

        if parsed.action == "summary":
            window = finance_service.resolve_finance_window(parsed.period, tz)
            rows = await ctx.repo.list_finance_transactions(
                ctx.user_id,
                start_utc=window["start_utc"],
                end_utc=window["end_utc"],
            )
            overview = finance_service.build_finance_overview(
                settings=settings_row,
                transactions=rows,
                range_key=parsed.period,
                tz=tz,
            )
            outcome.payload = {
                "status": "ok",
                "period": overview["range"],
                "period_label_ru": overview["period_label_ru"],
                "base_currency": overview["base_currency"],
                "hero_mode": overview["hero_mode"],
                "hero_amount_base": overview["hero_amount_base"],
                "effective_limit_base": overview["effective_limit_base"],
                "total_income_base": overview["total_income_base"],
                "total_expense_base": overview["total_expense_base"],
                "net_balance_base": overview["net_balance_base"],
                "daily_safe_pace_base": overview["daily_safe_pace_base"],
                "tx_count": len(overview["transactions"]),
                "top_expense_categories": overview["expense_categories"][:5],
                "top_income_categories": overview["income_categories"][:3],
            }

        elif parsed.action == "set_limit":
            next_currency = (
                finance_service.normalize_currency(parsed.base_currency, fallback=base_currency)
                if parsed.base_currency
                else base_currency
            )
            clear_limit = parsed.monthly_limit is not None and parsed.monthly_limit <= 0
            limit_val = parsed.monthly_limit if (parsed.monthly_limit is not None and parsed.monthly_limit > 0) else None
            updated_settings = await ctx.repo.upsert_finance_settings(
                ctx.user_id,
                base_currency=next_currency,
                monthly_spending_limit=limit_val,
                clear_monthly_limit=clear_limit,
            )
            if next_currency != base_currency:
                await ctx.repo.reconvert_user_transactions_to_base(
                    ctx.user_id,
                    new_base_currency=next_currency,
                    convert_fn=lambda amt, cur, target: finance_service.resolve_fx_conversion(
                        ctx.repo, amount=amt, currency=cur, base_currency=target
                    ),
                )
            outcome.payload = {
                "status": "finance_settings_updated",
                "base_currency": updated_settings["base_currency"],
                "monthly_spending_limit": updated_settings["monthly_spending_limit"],
            }

        elif parsed.action in ("update", "delete"):
            target_tx: dict[str, Any] | None = None
            if parsed.transaction_id:
                try:
                    target_tx = await ctx.repo.get_finance_transaction(ctx.user_id, UUID(parsed.transaction_id))
                except ValueError:
                    target_tx = None
            else:
                target_tx = await ctx.repo.get_latest_finance_transaction(ctx.user_id, within_hours=48)
            if target_tx is None:
                return ToolOutcome(
                    {"error": "finance_tx_not_found", "message": "Подходящая операция не найдена."},
                    is_error=True,
                )
            target_id = UUID(target_tx["id"])
            if parsed.action == "delete":
                deleted = await ctx.repo.delete_finance_transaction(ctx.user_id, target_id)
                assert deleted is not None
                outcome.payload = {
                    "status": "finance_deleted",
                    "transaction_id": deleted["id"],
                    "title": deleted["title"],
                    "amount": deleted["amount"],
                    "currency": deleted["currency"],
                }
            else:
                next_kind = finance_service.infer_kind_from_category(
                    parsed.category.value if parsed.category is not None else None,
                    parsed.kind or target_tx["kind"],
                )
                next_cat = (
                    finance_service.normalize_category(next_kind, parsed.category.value)
                    if parsed.category is not None
                    else finance_service.normalize_category(next_kind, target_tx["category"])
                )
                next_amount = parsed.amount if parsed.amount is not None else float(target_tx["amount"])
                next_currency = (
                    finance_service.normalize_currency(parsed.currency, fallback=target_tx["currency"])
                    if parsed.currency is not None
                    else str(target_tx["currency"])
                )
                next_occurred = (
                    finance_service.parse_occurred_at_iso(parsed.occurred_at_iso, tz)
                    if parsed.occurred_at_iso
                    else None
                )
                base_amount, fx_rate, fx_source = await finance_service.resolve_fx_conversion(
                    ctx.repo,
                    amount=next_amount,
                    currency=next_currency,
                    base_currency=base_currency,
                )
                updated = await ctx.repo.update_finance_transaction(
                    ctx.user_id,
                    target_id,
                    kind=next_kind,
                    category=next_cat,
                    title=parsed.title,
                    amount=next_amount,
                    currency=next_currency,
                    base_amount=base_amount,
                    base_currency=base_currency,
                    fx_rate=fx_rate,
                    fx_source=fx_source,
                    note=parsed.note,
                    occurred_at=next_occurred,
                )
                assert updated is not None
                outcome.payload = {
                    "status": "finance_updated",
                    "transaction_id": updated["id"],
                    "kind": updated["kind"],
                    "category": updated["category"],
                    "category_label_ru": finance_service.category_label_ru(updated["category"]),
                    "title": updated["title"],
                    "amount": updated["amount"],
                    "currency": updated["currency"],
                    "base_amount": updated["base_amount"],
                    "base_currency": updated["base_currency"],
                }

    if outcome.action is None:
        outcome.action = {"tool": name, "result": outcome.payload}
    return outcome
