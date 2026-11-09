"""Shared tool execution for REST and Live callers, independent of their transports."""

import json
import logging
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from typing import Any, Awaitable, Callable
from uuid import UUID

import asyncpg
from pydantic import ValidationError

from app.api.contracts import ActiveSubagentSession, AndroidAlarmDirective
from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.schemas.tools import (
    CreateTaskArgs,
    DelegateHomeworkWorkerArgs,
    RescheduleTaskArgs,
    SearchMemoryArgs,
    SpawnStudySubagentArgs,
    SyncAndroidAlarmStateArgs,
)
from app.services.embeddings import compute_embedding
from app.services.study import spawn_isolated_study_subagent
from app.services.tts import synthesize_tts_kick
from app.workers.homework import run_background_homework_worker

logger = logging.getLogger("proactive_ai_backend")


@dataclass
class ToolContext:
    user_id: UUID
    persona: UserPersonaState
    repo: MemoryRepository
    state: AppState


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


async def _dispatch(name: str, args: Any, ctx: ToolContext) -> ToolOutcome:
    known = {
        "create_task",
        "delegate_homework_worker",
        "reschedule_task",
        "sync_android_alarm_state",
        "spawn_study_subagent",
        "search_memory",
    }
    if name not in known:
        return ToolOutcome({"error": "unknown_tool", "message": "Неизвестная команда.", "name": name}, is_error=True)
    if isinstance(args, str):
        args = json.loads(args)
    outcome = ToolOutcome({})

    if name == "create_task":
        raw_duration_min: int | None = None
        if (
            isinstance(args, dict)
            and isinstance(args.get("duration_min"), (int, float))
            and not isinstance(args.get("duration_min"), bool)
        ):
            requested_min = int(args["duration_min"])
            if 1 <= requested_min < 5:
                raw_duration_min = requested_min
                args = {**args, "duration_min": 5}
        parsed = CreateTaskArgs.model_validate(args)
        if raw_duration_min is not None:
            parsed = parsed.model_copy(update={"duration_min": raw_duration_min})

        scheduled_dt = datetime.fromisoformat(parsed.scheduled_at_iso)
        now_dt = datetime.now(scheduled_dt.tzinfo or ctx.persona.timezone_info)
        title_lower = parsed.title.lower()
        is_timer = any(word in title_lower for word in ("таймер", "timer", "секундомер"))
        if is_timer and scheduled_dt <= now_dt + timedelta(seconds=60):
            scheduled_dt = now_dt + timedelta(minutes=parsed.duration_min)
            parsed = parsed.model_copy(update={"scheduled_at_iso": scheduled_dt.isoformat()})

        timer_seconds: int | None = None
        if is_timer and not parsed.delegatable_to_ai:
            delta_sec = int(round((scheduled_dt - now_dt).total_seconds()))
            timer_seconds = delta_sec if delta_sec > 0 else parsed.duration_min * 60

        task_id = await ctx.repo.create_task_record(ctx.user_id, parsed)
        outcome.payload = {
            "status": "created",
            "task_id": task_id,
            "delegated": parsed.delegatable_to_ai,
            "title": parsed.title,
            "scheduled_at": parsed.scheduled_at_iso,
            "duration_min": parsed.duration_min,
            "escalation_level": parsed.escalation_level.value,
            "timer_seconds": timer_seconds,
        }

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
        parsed = RescheduleTaskArgs.model_validate(args)
        updated = await ctx.repo.reschedule_task_record(ctx.user_id, parsed)
        outcome.payload = {
            "status": "rescheduled",
            "task_id": parsed.task_id,
            "new_scheduled_at": parsed.new_scheduled_at_iso,
            "snooze_count": updated["snooze_count"],
            "next_escalation_level": parsed.next_escalation_level.value,
            "fallback_action": parsed.fallback_action,
        }

    elif name == "sync_android_alarm_state":
        parsed = SyncAndroidAlarmStateArgs.model_validate(args)
        tts_b64 = await synthesize_tts_kick(
            text=parsed.tts_kick_script, state=ctx.state, style_hint=ctx.persona.identity_summary.communication_style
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
            ctx.user_id, ctx.persona, parsed, ctx.repo, state=ctx.state
        )
        outcome.payload = {
            "status": "subagent_spawned",
            "subagent_interaction_id": outcome.subagent_session.subagent_interaction_id,
            "opening_question": outcome.subagent_session.opening_question,
        }

    elif name == "search_memory":
        parsed = SearchMemoryArgs.model_validate(args)
        embedding = await compute_embedding(parsed.query, state=ctx.state)
        if embedding is None or len(embedding) == 0:
            return ToolOutcome(
                {"error": "embedding_unavailable", "message": "Поиск памяти временно недоступен."}, is_error=True
            )
        memories = await ctx.repo.search_episodic_memory(ctx.user_id, embedding, parsed.top_k, parsed.category_filter)
        outcome.payload = {"matches": memories}
        outcome.action = {"tool": name, "matches_count": len(memories)}

    if outcome.action is None:
        outcome.action = {"tool": name, "result": outcome.payload}
    return outcome
