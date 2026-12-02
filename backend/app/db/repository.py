import json
from collections.abc import AsyncIterator, Awaitable, Callable, Sequence
from contextlib import asynccontextmanager, nullcontext
from datetime import date, datetime, time, timedelta, timezone
from typing import Any, Dict, List, Optional
from uuid import UUID, uuid4
from zoneinfo import ZoneInfo

import asyncpg

from app.api.contracts import (
    IMPLICIT_CACHE_MIN_TOKENS,
    AndroidAlarmDirective,
    canonicalize_study_material_content,
    normalize_material_header,
)
from app.runtime import normalize_session_history
from app.schemas.persona import UserPersonaState, resolve_timezone
from app.schemas.tools import (
    CancelTaskArgs,
    CompleteTaskArgs,
    CreateTaskArgs,
    DelegateHomeworkWorkerArgs,
    EscalationLevelEnum,
    RescheduleTaskArgs,
    UpdatePersonaProfileArgs,
    UpdateTaskArgs,
)
from app.services.diagnostics import redact_secrets
from app.services.recurrence import (
    DEFAULT_OWNER_WEEKLY_ANCHORS,
    materialize_window_occurrences,
    next_occurrence_after,
    normalize_recurrence_rule,
)
from app.services.task_schedule import normalize_task_time

_SHORT_WEEKDAY_RU = ("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")


def _parse_dt(raw: Any) -> datetime:
    dt = datetime.fromisoformat(raw) if isinstance(raw, str) else raw
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt


def _project_recurring_schedules_from_anchors(
    anchors: Sequence[Any],
    *,
    window_start: datetime,
    window_end: datetime,
    tz: ZoneInfo,
) -> list[dict[str, Any]]:
    if not anchors:
        return []
    start_local = window_start.astimezone(tz)
    end_local = window_end.astimezone(tz)
    projected: list[dict[str, Any]] = []
    for anchor in anchors:
        raw_time = anchor["local_start_time"]
        local_start_time = time.fromisoformat(raw_time) if isinstance(raw_time, str) else raw_time
        raw_anchor_date = anchor["anchor_date"]
        anchor_date = date.fromisoformat(raw_anchor_date) if isinstance(raw_anchor_date, str) else raw_anchor_date
        for occ in materialize_window_occurrences(
            local_start_time,
            anchor["recurrence_rule"],
            start_local,
            end_local,
            anchor_date=anchor_date,
        ):
            projected.append(
                {
                    "id": f"{anchor['id']}@{occ.date().isoformat()}",
                    "anchor_id": anchor["id"],
                    "title": anchor["title"],
                    "category": anchor["category"],
                    "scheduled_at": occ,
                    "duration_min": anchor["duration_min"],
                    "escalation_level": anchor["escalation_level"],
                    "recurrence_rule": anchor["recurrence_rule"],
                    "location": anchor["location"],
                }
            )
    return projected


def _merge_projected_anchors(
    rows: list[dict[str, Any]],
    existing_all: Sequence[Any],
    anchors: Sequence[Any],
    *,
    window_start: datetime,
    window_end: datetime,
    tz: ZoneInfo,
    category: str | None = None,
) -> list[dict[str, Any]]:
    combined: list[dict[str, Any]] = [dict(row) for row in rows]
    existing_keys = {
        (r["title"], _parse_dt(r["scheduled_at"]).astimezone(timezone.utc).replace(second=0, microsecond=0))
        for r in existing_all
    }
    projected = _project_recurring_schedules_from_anchors(
        anchors,
        window_start=window_start,
        window_end=window_end,
        tz=tz,
    )
    for proj in projected:
        if category and proj["category"] != category:
            continue
        key = (proj["title"], _parse_dt(proj["scheduled_at"]).astimezone(timezone.utc).replace(second=0, microsecond=0))
        if key not in existing_keys:
            combined.append(
                {
                    **proj,
                    "status": "pending",
                    "deadline": None,
                    "recurring_anchor_id": proj.get("anchor_id"),
                }
            )
    return combined


def _format_upcoming_week_compact(
    items: list[dict[str, Any]],
    *,
    tz: ZoneInfo,
    max_items: int = 45,
) -> str:
    if not items:
        return ""
    sortable = [(_parse_dt(item["scheduled_at"]).astimezone(tz), str(item["id"]), item) for item in items]
    sortable.sort(key=lambda entry: (entry[0], entry[1]))
    lines: list[str] = []
    for local_start, _, item in sortable[:max_items]:
        dur = int(item.get("duration_min") or 45)
        local_end = local_start + timedelta(minutes=dur)
        wd = _SHORT_WEEKDAY_RU[local_start.weekday()]
        line = f"{wd} {local_start.strftime('%d.%m %H:%M')}-{local_end.strftime('%H:%M')} {item['title']} [{item['category']}]"
        loc = item.get("location")
        clean_loc = str(loc).strip() if isinstance(loc, str) and str(loc).strip() else ""
        if clean_loc:
            line += f" @{clean_loc}"
        raw_dl = item.get("deadline")
        if raw_dl is not None:
            dl_local = _parse_dt(raw_dl).astimezone(tz)
            line += f" dl:{dl_local.strftime('%d.%m %H:%M')}"
        lines.append(line)
    return "\n".join(lines)


# =============================================================================
# 3. DATABASE REPOSITORY LAYER (3-Layer Memory Operations)
# =============================================================================


def _build_expire_missed_sql(*, by_user: bool) -> str:
    user_filter = "user_id = $1 AND " if by_user else ""
    ts_param = "$2" if by_user else "$1"
    return f"""
        WITH expired AS (
            UPDATE tasks_state_machine
            SET status = 'failed_abandoned'::task_status,
                updated_at = NOW()
            WHERE {user_filter}timer_seconds IS NULL
              AND status IN ('pending', 'snoozed', 'in_progress', 'delegated')
              AND (
                  (deadline IS NOT NULL AND GREATEST(deadline, updated_at) + INTERVAL '30 minutes' < {ts_param})
                  OR (
                      deadline IS NULL
                      AND status IN ('pending', 'snoozed', 'delegated')
                      AND GREATEST(scheduled_at + make_interval(mins => duration_min), updated_at) + INTERVAL '30 minutes' < {ts_param}
                  )
                  OR (
                      deadline IS NULL
                      AND status = 'in_progress'
                      AND GREATEST(
                          COALESCE(check_in_at, scheduled_at + make_interval(mins => duration_min)),
                          scheduled_at + make_interval(mins => duration_min),
                          updated_at
                      ) + INTERVAL '2 hours' < {ts_param}
                  )
              )
            RETURNING user_id, id, scheduled_at, deadline
        )
        INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken)
        SELECT
            e.user_id,
            e.id,
            'task_auto_missed',
            'Задача не выполнена в срок и перенесена в пропущенные.',
            jsonb_build_object(
                'reason', 'auto_missed_timeout',
                'scheduled_at', e.scheduled_at,
                'deadline', e.deadline
            )
        FROM expired e
        RETURNING task_id::text
    """


def _extract_zone_and_resistance(persona_raw: Any) -> tuple[ZoneInfo, int]:
    persona_dict = json.loads(persona_raw) if isinstance(persona_raw, str) else persona_raw
    raw_tz = (
        persona_dict.get("identity_summary", {}).get("timezone")
        if isinstance(persona_dict, dict) and isinstance(persona_dict.get("identity_summary"), dict)
        else None
    )
    zone = resolve_timezone(str(raw_tz) if raw_tz is not None else None)
    resistance = (
        int(persona_dict.get("current_resistance_level", 3))
        if isinstance(persona_dict, dict) and str(persona_dict.get("current_resistance_level", "")).isdigit()
        else 3
    )
    return zone, max(1, min(5, resistance))


def _merge_agent_notes(task_agent_notes: Any, anchor_notes: Any) -> str | None:
    parts: list[str] = []
    for raw in (task_agent_notes, anchor_notes):
        if isinstance(raw, str):
            cleaned = raw.strip()
            if cleaned and cleaned not in parts:
                parts.append(cleaned)
    return "\n".join(parts) if parts else None


def _serialize_task_list_rows(rows: Sequence[Any], *, include_completed_at: bool = False) -> list[dict[str, Any]]:
    tasks: list[dict[str, Any]] = []
    for row in rows:
        raw_history = row["excuse_history"]
        parsed_history = json.loads(raw_history) if isinstance(raw_history, str) else (raw_history or [])
        excuse_entries = [
            {
                "timestamp": str(entry.get("timestamp") or ""),
                "excuse": str(entry.get("excuse") or ""),
                "new_scheduled_at": str(entry.get("new_scheduled_at") or ""),
            }
            for entry in parsed_history
            if isinstance(entry, dict)
        ]
        raw_notes = row.get("notes")
        clean_notes = raw_notes.strip() if isinstance(raw_notes, str) and raw_notes.strip() else None
        raw_location = row.get("location")
        clean_location = raw_location.strip() if isinstance(raw_location, str) and raw_location.strip() else None
        raw_completion = row.get("completion_note")
        clean_completion = (
            raw_completion.strip() if isinstance(raw_completion, str) and raw_completion.strip() else None
        )
        raw_actual = row.get("actual_duration_min")
        item: dict[str, Any] = {
            "id": row["id"],
            "title": row["title"],
            "category": row["category"],
            "status": row["status"],
            "scheduled_at_local_iso": row["scheduled_at_local_iso"],
            "check_in_at_local_iso": row.get("check_in_at_local_iso"),
            "deadline_local_iso": row["deadline_local_iso"],
            "duration_min": int(row["duration_min"]),
            "escalation_level": row["escalation_level"],
            "snooze_count": int(row["snooze_count"]),
            "excuse_history": excuse_entries,
            "fallback_action": row["fallback_action"],
            "delegatable_to_ai": bool(row["delegatable_to_ai"]),
            "homework_ready": bool(row["homework_ready"]),
            "recurrence_rule": row["recurrence_rule"],
            "notes": clean_notes,
            "agent_notes": _merge_agent_notes(row.get("agent_notes"), row.get("anchor_notes")),
            "location": clean_location,
            "created_at_local_iso": row.get("created_at_local_iso"),
            "completion_note": clean_completion,
            "actual_duration_min": int(raw_actual) if raw_actual is not None else None,
        }
        if include_completed_at:
            item["completed_at_local_iso"] = row["completed_at_local_iso"]
        tasks.append(item)
    return tasks


def _append_bounded_unique(items: list[str], value: str, *, limit: int) -> list[str]:
    cleaned = value.strip()
    if not cleaned:
        raise ValueError("Profile list item must not be empty")
    filtered = [item for item in items if item.casefold() != cleaned.casefold()]
    filtered.append(cleaned)
    return filtered[-limit:]


def _apply_persona_patch(persona: UserPersonaState, patch: UpdatePersonaProfileArgs) -> UserPersonaState:
    """Applies validated field-level updates to `UserPersonaState` while keeping list sizes compact."""
    identity = persona.identity_summary.model_copy()
    priorities = persona.priority_matrix.model_copy()
    routine = persona.daily_routine.model_copy()
    patterns = persona.energy_and_procrastination_patterns.model_copy()
    nudge = persona.nudge_preferences.model_copy()
    resistance = persona.current_resistance_level

    if patch.preferred_name is not None:
        cleaned = patch.preferred_name.strip()
        if not cleaned:
            raise ValueError("preferred_name must not be empty")
        identity.preferred_name = cleaned
    if patch.communication_style is not None:
        cleaned = patch.communication_style.strip()
        if not cleaned:
            raise ValueError("communication_style must not be empty")
        identity.communication_style = cleaned
    if patch.study_language is not None:
        cleaned = patch.study_language.strip().lower()
        if not cleaned:
            raise ValueError("study_language must not be empty")
        identity.study_language = cleaned
    if patch.timezone is not None:
        identity = type(identity).model_validate({**identity.model_dump(), "timezone": patch.timezone})

    if patch.sleep_window is not None:
        cleaned = patch.sleep_window.strip()
        if not cleaned:
            raise ValueError("sleep_window must not be empty")
        routine.sleep_window = cleaned

    anchors = list(routine.weekly_anchors)
    if patch.remove_anchor is not None:
        needle = patch.remove_anchor.strip().casefold()
        if not needle:
            raise ValueError("remove_anchor must not be empty")
        anchors = [item for item in anchors if needle not in item.casefold()]
    if patch.weekly_anchor is not None:
        anchors = _append_bounded_unique(anchors, patch.weekly_anchor, limit=8)
    routine.weekly_anchors = anchors

    if patch.quiet_window is not None:
        routine.quiet_hours = _append_bounded_unique(list(routine.quiet_hours), patch.quiet_window, limit=6)
    if patch.peak_focus_window is not None:
        patterns.peak_focus_windows = _append_bounded_unique(
            list(patterns.peak_focus_windows), patch.peak_focus_window, limit=6
        )

    if patch.duration_activity is not None and patch.duration_min is not None:
        key = patch.duration_activity.strip()
        if not key:
            raise ValueError("duration_activity must not be empty")
        durations = dict(routine.typical_durations_min)
        durations[key] = patch.duration_min
        if len(durations) > 10:
            raise ValueError("Too many duration_activity keys (max 10)")
        routine.typical_durations_min = durations

    if patch.priority_key is not None and patch.priority_rule is not None:
        rule = patch.priority_rule.strip()
        if not rule:
            raise ValueError("priority_rule must not be empty")
        setattr(priorities, patch.priority_key, rule)

    if patch.proactive_delegation_offers is not None:
        nudge.proactive_delegation_offers = patch.proactive_delegation_offers
    if patch.resistance_level is not None:
        resistance = patch.resistance_level

    return UserPersonaState(
        identity_summary=identity,
        priority_matrix=priorities,
        daily_routine=routine,
        energy_and_procrastination_patterns=patterns,
        nudge_preferences=nudge,
        current_resistance_level=resistance,
    )


class MemoryRepository:
    def __init__(self, pool: asyncpg.Pool):
        self.pool = pool

    @asynccontextmanager
    async def unreferenced_homework_file(self, task_id: UUID, key: str, *, temporary: bool) -> AsyncIterator[bool]:
        """Serialize the final reference/lease check and unlink with all job mutations."""
        async with self.pool.acquire() as conn, conn.transaction():
            await conn.execute("SET LOCAL lock_timeout='1s'")
            row = await conn.fetchrow(
                """
                SELECT artifact_key,lease_token,status='running' AND lease_expires_at > clock_timestamp() AS live
                FROM homework_jobs WHERE task_id=$1 FOR UPDATE
            """,
                task_id,
            )
            referenced = row is not None and row["artifact_key"] == key
            live_write = row is not None and row["live"] and (
                temporary or key.rsplit("/", 1)[-1] == f"{row['lease_token']}.md"
            )
            yield not (referenced or live_write)

    async def queue_homework(self, user_id: UUID, args: DelegateHomeworkWorkerArgs, *, attempt_limit: int = 3) -> UUID:
        task_id, generation = UUID(args.task_id), uuid4()
        async with self.pool.acquire() as conn, conn.transaction():
            task = await conn.fetchrow(
                "SELECT category::text,status::text FROM tasks_state_machine WHERE id=$1 AND user_id=$2 FOR UPDATE",
                task_id,
                user_id,
            )
            if (
                not task
                or task["category"] != "study_routine"
                or task["status"] not in {"pending", "snoozed", "delegated"}
            ):
                raise ValueError("An active routine task owned by this user is required")
            status = await conn.fetchval("SELECT status FROM homework_jobs WHERE task_id=$1", task_id)
            if status in {"queued", "running", "ready"}:
                raise ValueError("Homework is already queued or ready")
            await conn.execute(
                """
                INSERT INTO homework_jobs(task_id,generation_id,status,request_payload,attempt_limit)
                VALUES($1,$2,'queued',$3::jsonb,$4)
                ON CONFLICT(task_id) DO UPDATE SET generation_id=EXCLUDED.generation_id,status='queued',
                    attempts=0,error_code=NULL,artifact_key=NULL,model_interaction_id=NULL,lease_token=NULL,lease_expires_at=NULL,
                    attempt_limit=EXCLUDED.attempt_limit,request_payload=EXCLUDED.request_payload,updated_at=NOW()
            """,
                task_id,
                generation,
                args.model_dump_json(),
                attempt_limit,
            )
            await conn.execute(
                "UPDATE tasks_state_machine SET status='delegated',ai_worker_artifact_url=NULL WHERE id=$1", task_id
            )
        return generation

    async def recoverable_homework(self, limit: int) -> list[dict[str, Any]]:
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                """
                SELECT j.task_id,j.generation_id,t.user_id FROM homework_jobs j
                JOIN tasks_state_machine t ON t.id=j.task_id
                WHERE j.status='queued' OR (j.status='running' AND
                    (j.lease_expires_at IS NULL OR j.lease_expires_at <= clock_timestamp()))
                ORDER BY j.updated_at,j.task_id LIMIT $1 FOR UPDATE OF j SKIP LOCKED
            """,
                limit,
            )
            return [dict(row) for row in rows]

    async def claim_homework(
        self,
        user_id: UUID,
        task_id: UUID,
        generation: UUID,
        *,
        lease_seconds: float = 60,
    ) -> dict[str, Any] | None:
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                WITH candidate AS (
                    SELECT j.task_id FROM homework_jobs j JOIN tasks_state_machine t ON t.id=j.task_id
                    WHERE t.id=$1 AND t.user_id=$2 AND j.generation_id=$3
                        AND (j.status='queued' OR (j.status='running' AND
                            (j.lease_expires_at IS NULL OR j.lease_expires_at <= clock_timestamp())))
                    FOR UPDATE OF j SKIP LOCKED
                )
                UPDATE homework_jobs j SET status='running',lease_token=$4,
                    lease_expires_at=clock_timestamp()+$5::double precision*INTERVAL '1 second',updated_at=NOW()
                FROM candidate c JOIN tasks_state_machine t ON t.id=c.task_id LEFT JOIN user_persona_state u ON u.user_id=t.user_id
                WHERE j.task_id=c.task_id AND t.user_id=$2 AND j.generation_id=$3
                RETURNING j.lease_token,j.attempts,j.attempt_limit,j.request_payload,j.artifact_key,
                    j.model_interaction_id,t.status::text AS task_status,t.category::text AS category,COALESCE(u.persona_payload->'identity_summary'->>'study_language', 'en') AS study_language,COALESCE(u.persona_payload->'identity_summary'->>'language', 'ru') AS summary_language
            """,
                task_id,
                user_id,
                generation,
                uuid4(),
                lease_seconds,
            )
            return dict(row) if row else None

    async def renew_homework(
        self, user_id: UUID, task_id: UUID, generation: UUID, lease_token: UUID, lease_seconds: float
    ) -> bool:
        async with self.pool.acquire() as conn:
            return bool(
                await conn.fetchval(
                    """
                UPDATE homework_jobs j SET lease_expires_at=clock_timestamp()+$5::double precision*INTERVAL '1 second',updated_at=NOW()
                FROM tasks_state_machine t WHERE j.task_id=t.id AND t.id=$1 AND t.user_id=$2 AND j.generation_id=$3
                    AND j.status='running' AND j.lease_token=$4 AND j.lease_expires_at > clock_timestamp()
                RETURNING j.task_id
            """,
                    task_id,
                    user_id,
                    generation,
                    lease_token,
                    lease_seconds,
                )
            )

    async def record_homework_attempt(
        self, user_id: UUID, task_id: UUID, generation: UUID, *, lease_token: UUID
    ) -> int | None:
        async with self.pool.acquire() as conn:
            return await conn.fetchval(
                """
                UPDATE homework_jobs j SET attempts=attempts+1,updated_at=NOW() FROM tasks_state_machine t
                WHERE j.task_id=t.id AND t.id=$1 AND t.user_id=$2 AND j.generation_id=$3
                    AND j.status='running' AND j.lease_token=$4 AND j.lease_expires_at > clock_timestamp()
                    AND j.attempts < j.attempt_limit AND t.category='study_routine'
                    AND t.status IN ('pending','snoozed','delegated') RETURNING j.attempts
            """,
                task_id,
                user_id,
                generation,
                lease_token,
            )

    async def checkpoint_homework(
        self,
        user_id: UUID,
        task_id: UUID,
        generation: UUID,
        artifact_key: str | None,
        interaction_id: str | None,
        *,
        lease_token: UUID,
    ) -> bool:
        async with self.pool.acquire() as conn:
            return bool(
                await conn.fetchval(
                    """
                UPDATE homework_jobs j SET artifact_key=$5,model_interaction_id=$6,updated_at=NOW()
                FROM tasks_state_machine t WHERE j.task_id=t.id AND t.id=$1 AND t.user_id=$2 AND j.generation_id=$3
                    AND j.status='running' AND j.lease_token=$4 AND j.lease_expires_at > clock_timestamp()
                RETURNING j.task_id
            """,
                    task_id,
                    user_id,
                    generation,
                    lease_token,
                    artifact_key,
                    interaction_id,
                )
            )

    async def release_homework(self, user_id: UUID, task_id: UUID, generation: UUID, *, lease_token: UUID) -> None:
        async with self.pool.acquire() as conn:
            await conn.execute(
                """
                UPDATE homework_jobs j SET status='queued',lease_token=NULL,lease_expires_at=NULL,updated_at=NOW()
                FROM tasks_state_machine t WHERE j.task_id=t.id AND t.id=$1 AND t.user_id=$2 AND j.generation_id=$3
                    AND j.status='running' AND j.lease_token=$4 AND j.lease_expires_at > clock_timestamp()
            """,
                task_id,
                user_id,
                generation,
                lease_token,
            )

    async def complete_homework(
        self,
        user_id: UUID,
        task_id: UUID,
        generation: UUID,
        artifact_key: str,
        interaction_id: str,
        *,
        lease_token: UUID,
    ) -> bool:
        url = f"/api/v1/tasks/{task_id}/artifact"
        async with self.pool.acquire() as conn, conn.transaction():
            status = await conn.fetchval(
                "SELECT status::text FROM tasks_state_machine WHERE id=$1 AND user_id=$2 FOR UPDATE", task_id, user_id
            )
            if status is None:
                return False
            if status not in {"pending", "snoozed", "delegated"}:
                raise ValueError("Task is no longer active")
            updated = await conn.fetchval(
                """
                UPDATE homework_jobs SET status='ready',error_code=NULL,lease_token=NULL,lease_expires_at=NULL,updated_at=NOW()
                WHERE task_id=$1 AND generation_id=$2 AND status='running' AND artifact_key=$3
                    AND lease_token=$4 AND model_interaction_id=$5 AND lease_expires_at > clock_timestamp() RETURNING task_id
            """,
                task_id,
                generation,
                artifact_key,
                lease_token,
                interaction_id,
            )
            if not updated:
                return False
            await conn.execute("UPDATE tasks_state_machine SET ai_worker_artifact_url=$1 WHERE id=$2", url, task_id)
            await conn.execute(
                """
                INSERT INTO episodic_logs(user_id,task_id,event_type,raw_transcript,system_action_taken)
                VALUES($1,$2,'homework_drafted','Черновик готов.',$3::jsonb)
            """,
                user_id,
                task_id,
                json.dumps({"artifact_url": url, "interaction_id": interaction_id}),
            )
        return True

    async def fail_homework(
        self, user_id: UUID, task_id: UUID, generation: UUID, error_code: str, *, lease_token: UUID
    ) -> None:
        async with self.pool.acquire() as conn, conn.transaction():
            exists = await conn.fetchval(
                "SELECT id FROM tasks_state_machine WHERE id=$1 AND user_id=$2 FOR UPDATE", task_id, user_id
            )
            if not exists:
                return
            attempts = await conn.fetchval(
                """
                UPDATE homework_jobs SET status='failed',error_code=$3,lease_token=NULL,lease_expires_at=NULL,updated_at=NOW()
                WHERE task_id=$1 AND generation_id=$2 AND status='running' AND lease_token=$4
                    AND lease_expires_at > clock_timestamp() RETURNING attempts
            """,
                task_id,
                generation,
                error_code,
                lease_token,
            )
            if attempts is None:
                return
            await conn.execute(
                """
                UPDATE tasks_state_machine SET status=CASE WHEN status='delegated' THEN 'pending'::task_status ELSE status END,
                    ai_worker_artifact_url=NULL WHERE id=$1
            """,
                task_id,
            )
            await conn.execute(
                """
                INSERT INTO episodic_logs(user_id,task_id,event_type,raw_transcript,system_action_taken)
                VALUES($1,$2,'homework_failed','Не удалось подготовить черновик.',$3::jsonb)
            """,
                user_id,
                task_id,
                json.dumps({"error_code": error_code, "attempts": attempts}),
            )

    async def get_homework_artifact(self, user_id: UUID, task_id: UUID) -> dict[str, Any] | None:
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT j.status,j.artifact_key,j.error_code,j.attempts FROM tasks_state_machine t
                LEFT JOIN homework_jobs j ON j.task_id=t.id WHERE t.id=$1 AND t.user_id=$2
            """,
                task_id,
                user_id,
            )
            return dict(row) if row else None

    async def owns_interaction(self, user_id: UUID, interaction_id: str) -> bool:
        async with self.pool.acquire() as conn:
            return await conn.fetchval(
                "SELECT EXISTS(SELECT 1 FROM orchestrator_sessions WHERE user_id=$1 AND interaction_id=$2 AND expires_at > NOW())",
                user_id,
                interaction_id,
            )

    async def get_interaction_history(self, user_id: UUID, interaction_id: str) -> tuple[bool, list[dict[str, str]]]:
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT turn_history
                FROM orchestrator_sessions
                WHERE user_id = $1 AND interaction_id = $2 AND expires_at > NOW()
                """,
                user_id,
                interaction_id,
            )
        if row is None:
            return False, []
        raw_hist = row["turn_history"]
        parsed = json.loads(raw_hist) if isinstance(raw_hist, str) else raw_hist
        return True, normalize_session_history(parsed if isinstance(parsed, list) else [])

    async def purge_expired_interactions(self, batch_size: int = 500) -> int:
        if batch_size < 1:
            raise ValueError("Cleanup batch size must be positive")
        async with self.pool.acquire() as conn:
            return await conn.fetchval(
                """
                WITH expired AS (
                    SELECT interaction_id FROM orchestrator_sessions WHERE expires_at <= NOW()
                    ORDER BY expires_at,interaction_id LIMIT $1 FOR UPDATE SKIP LOCKED
                ), deleted AS (
                    DELETE FROM orchestrator_sessions s USING expired e
                    WHERE s.interaction_id=e.interaction_id AND s.expires_at <= NOW() RETURNING 1
                ) SELECT count(*) FROM deleted
            """,
                batch_size,
            )

    async def record_interaction(self, user_id: UUID, interaction_id: str) -> None:
        async with self.pool.acquire() as conn:
            await conn.execute(
                "INSERT INTO orchestrator_sessions(interaction_id,user_id) VALUES($1,$2) ON CONFLICT (interaction_id) DO NOTHING",
                interaction_id,
                user_id,
            )

    async def record_interaction_with_history(
        self,
        user_id: UUID,
        interaction_id: str,
        turn_history: list[dict[str, str]],
    ) -> None:
        normalized = normalize_session_history(turn_history)
        async with self.pool.acquire() as conn:
            await conn.execute(
                """
                INSERT INTO orchestrator_sessions (interaction_id, user_id, turn_history, expires_at)
                VALUES ($1, $2, $3::jsonb, NOW() + INTERVAL '1 hour')
                ON CONFLICT (interaction_id) DO UPDATE
                SET turn_history = EXCLUDED.turn_history,
                    expires_at = EXCLUDED.expires_at
                WHERE orchestrator_sessions.user_id = EXCLUDED.user_id
                """,
                interaction_id,
                user_id,
                json.dumps(normalized, ensure_ascii=False),
            )

    async def get_question_timezone(self, user_id: UUID) -> ZoneInfo:
        """Read only the owner's timezone; general questions do not load tasks or cold memory."""
        async with self.pool.acquire() as conn:
            name = await conn.fetchval(
                "SELECT persona_payload#>>'{identity_summary,timezone}' FROM user_persona_state WHERE user_id=$1",
                user_id,
            )
        return resolve_timezone(name)

    async def get_persona_profile(self, user_id: UUID) -> tuple[UserPersonaState, datetime | None]:
        """Returns the owner's Layer 1 persona state and its last DB update timestamp."""
        persona, _ = await self.get_persona_and_active_slice(user_id)
        async with self.pool.acquire() as conn:
            updated_at = await conn.fetchval(
                "SELECT updated_at FROM user_persona_state WHERE user_id = $1",
                user_id,
            )
        return persona, updated_at

    async def save_persona_profile(
        self, user_id: UUID, persona: UserPersonaState
    ) -> tuple[UserPersonaState, datetime | None]:
        """Persists a validated full `UserPersonaState` for the owner."""
        async with self.pool.acquire() as conn, conn.transaction():
            updated_at = await conn.fetchval(
                """
                INSERT INTO user_persona_state (user_id, persona_payload)
                VALUES ($1, $2::jsonb)
                ON CONFLICT (user_id) DO UPDATE
                SET persona_payload = EXCLUDED.persona_payload
                RETURNING updated_at
                """,
                user_id,
                persona.model_dump_json(),
            )
        return persona, updated_at

    async def update_persona_profile(
        self, user_id: UUID, patch: UpdatePersonaProfileArgs
    ) -> UserPersonaState:
        """Applies targeted preference/schedule updates inside a row-locked transaction."""
        async with self.pool.acquire() as conn, conn.transaction():
            row = await conn.fetchrow(
                "SELECT persona_payload FROM user_persona_state WHERE user_id = $1 FOR UPDATE",
                user_id,
            )
            if row is None:
                current = UserPersonaState(
                    identity_summary={},
                    priority_matrix={},
                    energy_and_procrastination_patterns={},
                )
            else:
                raw = json.loads(row["persona_payload"]) if isinstance(row["persona_payload"], str) else row["persona_payload"]
                current = UserPersonaState.model_validate(raw)

            updated = _apply_persona_patch(current, patch)
            await conn.execute(
                """
                INSERT INTO user_persona_state (user_id, persona_payload)
                VALUES ($1, $2::jsonb)
                ON CONFLICT (user_id) DO UPDATE
                SET persona_payload = EXCLUDED.persona_payload
                """,
                user_id,
                updated.model_dump_json(),
            )
        return updated

    @staticmethod
    def _parse_persona_state(raw_payload: Any) -> UserPersonaState:
        persona_dict = json.loads(raw_payload) if isinstance(raw_payload, str) else raw_payload
        if isinstance(persona_dict, dict) and isinstance(persona_dict.get("identity_summary"), dict):
            raw_tz = persona_dict["identity_summary"].get("timezone")
            if raw_tz is not None:
                persona_dict = {
                    **persona_dict,
                    "identity_summary": {
                        **persona_dict["identity_summary"],
                        "timezone": resolve_timezone(str(raw_tz)).key,
                    },
                }
        return UserPersonaState.model_validate(persona_dict)

    @staticmethod
    def _decode_json_list(raw_value: Any) -> list[dict[str, Any]]:
        parsed = json.loads(raw_value) if isinstance(raw_value, str) else raw_value
        if not isinstance(parsed, list):
            return []
        return [dict(item) for item in parsed if isinstance(item, dict)]

    async def get_persona_and_active_slice(self, user_id: UUID) -> tuple[UserPersonaState, str]:
        """Fetches Layer 1 (Persona) and Layer 2 (36-hour compact task slice) in a single round-trip."""
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT
                    p.persona_payload,
                    get_active_tasks_slice(
                        p.user_id,
                        NOW(),
                        COALESCE(NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''), 'Asia/Tokyo')
                    ) AS active_slice
                FROM user_persona_state p
                WHERE p.user_id = $1
                """,
                user_id,
            )
            if not row:
                # Auto-provision default persona if new user
                default_persona = UserPersonaState(
                    identity_summary={},
                    priority_matrix={},
                    energy_and_procrastination_patterns={},
                    current_resistance_level=3,
                )
                await conn.execute(
                    "INSERT INTO user_persona_state (user_id, persona_payload) VALUES ($1, $2::jsonb)",
                    user_id,
                    default_persona.model_dump_json(),
                )
                return default_persona, "[]"

            persona = self._parse_persona_state(row["persona_payload"])
            active_slice_str = (
                row["active_slice"]
                if isinstance(row["active_slice"], str)
                else json.dumps(row["active_slice"], ensure_ascii=False)
            )
            return persona, active_slice_str

    async def get_orchestrator_turn_context(
        self,
        user_id: UUID,
        *,
        now_utc: datetime | None = None,
    ) -> tuple[UserPersonaState, str, str]:
        """Fetch persona, 36h active slice, and compact (36h..7d] preview in one SQL round-trip."""
        anchor_utc = now_utc or datetime.now(timezone.utc)
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                WITH owner AS (
                    SELECT
                        p.user_id,
                        p.persona_payload,
                        COALESCE(NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''), 'Asia/Tokyo') AS tz_name
                    FROM user_persona_state p
                    WHERE p.user_id = $1
                )
                SELECT
                    o.persona_payload,
                    get_active_tasks_slice(o.user_id, $2::timestamptz, o.tz_name) AS active_slice,
                    COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'id', t.id::text,
                                'title', t.title,
                                'category', t.category::text,
                                'status', t.status::text,
                                'scheduled_at', t.scheduled_at,
                                'deadline', t.deadline,
                                'duration_min', t.duration_min,
                                'recurrence_rule', t.recurrence_rule,
                                'recurring_anchor_id', t.recurring_anchor_id,
                                'location', COALESCE(t.location, rs.location)
                            )
                            ORDER BY t.scheduled_at ASC, t.id ASC
                        )
                        FROM tasks_state_machine t
                        LEFT JOIN recurring_schedules rs ON rs.id = t.recurring_anchor_id
                        WHERE t.user_id = o.user_id
                          AND t.timer_seconds IS NULL
                          AND t.status IN ('pending', 'in_progress', 'snoozed', 'delegated')
                          AND t.scheduled_at > ($2::timestamptz + INTERVAL '36 hours')
                          AND t.scheduled_at <= ($2::timestamptz + INTERVAL '7 days')
                    ), '[]'::jsonb) AS week_tasks,
                    COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'title', t.title,
                                'scheduled_at', t.scheduled_at
                            )
                        )
                        FROM tasks_state_machine t
                        WHERE t.user_id = o.user_id
                          AND t.timer_seconds IS NULL
                          AND t.scheduled_at > ($2::timestamptz + INTERVAL '36 hours')
                          AND t.scheduled_at <= ($2::timestamptz + INTERVAL '7 days')
                    ), '[]'::jsonb) AS week_existing_keys,
                    COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'id', rs.id::text,
                                'title', rs.title,
                                'category', rs.category::text,
                                'local_start_time', rs.local_start_time,
                                'duration_min', rs.duration_min,
                                'recurrence_rule', rs.recurrence_rule,
                                'escalation_level', rs.escalation_level::text,
                                'anchor_date', rs.anchor_date,
                                'location', rs.location
                            )
                            ORDER BY rs.local_start_time ASC, rs.id ASC
                        )
                        FROM recurring_schedules rs
                        WHERE rs.user_id = o.user_id AND rs.is_active = TRUE
                    ), '[]'::jsonb) AS recurring_anchors
                FROM owner o
                """,
                user_id,
                anchor_utc,
            )
            if not row:
                default_persona = UserPersonaState(
                    identity_summary={},
                    priority_matrix={},
                    energy_and_procrastination_patterns={},
                    current_resistance_level=3,
                )
                await conn.execute(
                    "INSERT INTO user_persona_state (user_id, persona_payload) VALUES ($1, $2::jsonb)",
                    user_id,
                    default_persona.model_dump_json(),
                )
                return default_persona, "[]", ""

        persona = self._parse_persona_state(row["persona_payload"])
        active_slice_str = (
            row["active_slice"]
            if isinstance(row["active_slice"], str)
            else json.dumps(row["active_slice"], ensure_ascii=False)
        )
        tz = persona.timezone_info
        week_tasks = self._decode_json_list(row["week_tasks"])
        week_existing = self._decode_json_list(row["week_existing_keys"])
        anchors = self._decode_json_list(row["recurring_anchors"])
        window_start = anchor_utc + timedelta(hours=36, seconds=1)
        window_end = anchor_utc + timedelta(days=7)
        combined = _merge_projected_anchors(
            week_tasks,
            week_existing,
            anchors,
            window_start=window_start,
            window_end=window_end,
            tz=tz,
        )
        upcoming_compact = _format_upcoming_week_compact(combined, tz=tz)
        return persona, active_slice_str, upcoming_compact

    async def expire_missed_tasks(
        self,
        user_id: UUID,
        *,
        conn: asyncpg.Connection | None = None,
        now_utc: datetime | None = None,
    ) -> int:
        """Marks timed-out non-timer active tasks as failed_abandoned and logs episodic records."""
        anchor_utc = now_utc or datetime.now(timezone.utc)
        sql = _build_expire_missed_sql(by_user=True)
        async with nullcontext(conn) if conn is not None else self.pool.acquire() as active_conn:
            rows = await active_conn.fetch(sql, user_id, anchor_utc)
        return len(rows)

    async def expire_missed_tasks_all_users(self, *, now_utc: datetime | None = None) -> int:
        """Background sweep moving overdue missed non-timer tasks across all users to failed_abandoned."""
        anchor_utc = now_utc or datetime.now(timezone.utc)
        sql = _build_expire_missed_sql(by_user=False)
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(sql, anchor_utc)
        return len(rows)

    async def list_today_tasks(self, user_id: UUID) -> dict[str, Any]:
        """Returns explicit active task fields, snooze/excuse history, and local timestamps for the Today UI."""
        async with self.pool.acquire() as conn:
            persona_raw = await conn.fetchval(
                "SELECT persona_payload FROM user_persona_state WHERE user_id = $1",
                user_id,
            )
            if persona_raw is None:
                default_persona = UserPersonaState(
                    identity_summary={},
                    priority_matrix={},
                    energy_and_procrastination_patterns={},
                    current_resistance_level=3,
                )
                return {
                    "timezone": default_persona.identity_summary.timezone,
                    "current_resistance_level": default_persona.current_resistance_level,
                    "tasks": [],
                }
            zone, resistance = _extract_zone_and_resistance(persona_raw)

            await self.expire_missed_tasks(user_id, conn=conn)
            await self.ensure_recurring_tasks(user_id, conn=conn, horizon_hours=36)

            rows = await conn.fetch(
                """
                SELECT
                    t.id::text AS id,
                    t.title,
                    t.category::text AS category,
                    t.status::text AS status,
                    format_local_iso_minute(t.scheduled_at, $2) AS scheduled_at_local_iso,
                    CASE
                        WHEN t.check_in_at IS NOT NULL THEN format_local_iso_minute(t.check_in_at, $2)
                        ELSE NULL
                    END AS check_in_at_local_iso,
                    CASE
                        WHEN t.deadline IS NOT NULL THEN format_local_iso_minute(t.deadline, $2)
                        ELSE NULL
                    END AS deadline_local_iso,
                    t.duration_min,
                    t.escalation_level::text AS escalation_level,
                    t.snooze_count,
                    t.excuse_history,
                    t.fallback_action,
                    t.delegatable_to_ai,
                    (t.ai_worker_artifact_url IS NOT NULL) AS homework_ready,
                    t.recurrence_rule,
                    t.description AS notes,
                    t.agent_notes,
                    rs.notes AS anchor_notes,
                    COALESCE(t.location, rs.location) AS location,
                    format_local_iso_minute(t.created_at, $2) AS created_at_local_iso,
                    t.completion_note,
                    t.actual_duration_min
                FROM tasks_state_machine t
                LEFT JOIN recurring_schedules rs ON rs.id = t.recurring_anchor_id
                WHERE t.user_id = $1
                  AND t.timer_seconds IS NULL
                  AND t.status IN ('pending', 'in_progress', 'snoozed', 'delegated')
                  AND t.scheduled_at <= (NOW() + INTERVAL '36 hours')
                ORDER BY t.scheduled_at ASC, t.created_at ASC
                """,
                user_id,
                zone.key,
            )

        return {
            "timezone": zone.key,
            "current_resistance_level": resistance,
            "tasks": _serialize_task_list_rows(rows),
        }

    async def list_tasks_overview(
        self,
        user_id: UUID,
        *,
        days_back: int = 7,
        days_ahead: int = 7,
        now_utc: datetime | None = None,
    ) -> dict[str, Any]:
        """Returns structured 7-day plan, recent completed, and auto-missed non-timer tasks."""
        anchor_utc = now_utc or datetime.now(timezone.utc)
        async with self.pool.acquire() as conn:
            persona_raw = await conn.fetchval(
                "SELECT persona_payload FROM user_persona_state WHERE user_id = $1",
                user_id,
            )
            if persona_raw is None:
                default_persona = UserPersonaState(
                    identity_summary={},
                    priority_matrix={},
                    energy_and_procrastination_patterns={},
                    current_resistance_level=3,
                )
                return {
                    "timezone": default_persona.identity_summary.timezone,
                    "generated_at_local_iso": anchor_utc.astimezone(default_persona.timezone_info).isoformat(
                        timespec="minutes"
                    ),
                    "expired_count": 0,
                    "tasks": [],
                }
            zone, _ = _extract_zone_and_resistance(persona_raw)

            expired_count = await self.expire_missed_tasks(user_id, conn=conn, now_utc=anchor_utc)
            await self.ensure_recurring_tasks(
                user_id,
                conn=conn,
                horizon_hours=days_ahead * 24,
                now_utc=anchor_utc,
            )

            rows = await conn.fetch(
                """
                SELECT
                    t.id::text AS id,
                    t.title,
                    t.category::text AS category,
                    t.status::text AS status,
                    format_local_iso_minute(t.scheduled_at, $2) AS scheduled_at_local_iso,
                    CASE
                        WHEN t.check_in_at IS NOT NULL THEN format_local_iso_minute(t.check_in_at, $2)
                        ELSE NULL
                    END AS check_in_at_local_iso,
                    CASE
                        WHEN t.deadline IS NOT NULL THEN format_local_iso_minute(t.deadline, $2)
                        ELSE NULL
                    END AS deadline_local_iso,
                    CASE
                        WHEN t.completed_at IS NOT NULL THEN format_local_iso_minute(t.completed_at, $2)
                        ELSE NULL
                    END AS completed_at_local_iso,
                    t.duration_min,
                    t.escalation_level::text AS escalation_level,
                    t.snooze_count,
                    t.excuse_history,
                    t.fallback_action,
                    t.delegatable_to_ai,
                    (t.ai_worker_artifact_url IS NOT NULL) AS homework_ready,
                    t.recurrence_rule,
                    t.description AS notes,
                    t.agent_notes,
                    rs.notes AS anchor_notes,
                    COALESCE(t.location, rs.location) AS location,
                    format_local_iso_minute(t.created_at, $2) AS created_at_local_iso,
                    t.completion_note,
                    t.actual_duration_min
                FROM tasks_state_machine t
                LEFT JOIN recurring_schedules rs ON rs.id = t.recurring_anchor_id
                WHERE t.user_id = $1
                  AND t.timer_seconds IS NULL
                  AND t.status <> 'cancelled'
                  AND (
                      (
                          t.status IN ('pending', 'in_progress', 'snoozed', 'delegated')
                          AND t.scheduled_at <= ($3::timestamptz + make_interval(days => $5::int))
                      )
                      OR (
                          t.status = 'completed'
                          AND COALESCE(t.completed_at, t.scheduled_at) >= ($3::timestamptz - make_interval(days => $4::int))
                      )
                      OR (
                          t.status = 'failed_abandoned'
                          AND t.scheduled_at >= ($3::timestamptz - make_interval(days => $4::int))
                      )
                  )
                ORDER BY t.scheduled_at ASC, t.created_at ASC
                """,
                user_id,
                zone.key,
                anchor_utc,
                days_back,
                days_ahead,
            )

        return {
            "timezone": zone.key,
            "generated_at_local_iso": anchor_utc.astimezone(zone).isoformat(timespec="minutes"),
            "expired_count": expired_count,
            "tasks": _serialize_task_list_rows(rows, include_completed_at=True),
        }

    async def review_homework_artifact(self, user_id: UUID, task_id: UUID) -> dict[str, Any]:
        """Marks a ready homework draft as reviewed by the user and completes the task."""
        async with self.pool.acquire() as conn, conn.transaction():
            row = await conn.fetchrow(
                """
                SELECT
                    t.status::text AS task_status,
                    t.ai_worker_artifact_url,
                    j.status AS job_status,
                    j.artifact_key
                FROM tasks_state_machine t
                LEFT JOIN homework_jobs j ON j.task_id = t.id
                WHERE t.id = $1 AND t.user_id = $2
                FOR UPDATE OF t
                """,
                task_id,
                user_id,
            )
            if row is None:
                raise LookupError("Task not found")
            if row["job_status"] != "ready" and not row["ai_worker_artifact_url"]:
                raise ValueError("Homework draft is not ready")
            if row["task_status"] != "completed":
                await conn.execute(
                    """
                    UPDATE tasks_state_machine
                    SET status = 'completed'::task_status, updated_at = NOW()
                    WHERE id = $1 AND user_id = $2
                    """,
                    task_id,
                    user_id,
                )
                await conn.execute(
                    """
                    INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken)
                    VALUES ($1, $2, 'homework_reviewed', 'Черновик проверен и принят пользователем.', $3::jsonb)
                    """,
                    user_id,
                    task_id,
                    json.dumps({"task_id": str(task_id), "artifact_key": row["artifact_key"]}),
                )
            return {
                "task_id": str(task_id),
                "status": "completed",
                "reviewed": True,
            }

    async def _upsert_recurring_anchor(
        self,
        conn: asyncpg.Connection,
        *,
        user_id: UUID,
        title: str,
        category: str,
        local_start_time: time,
        duration_min: int,
        recurrence_rule: str,
        escalation_level: str,
        anchor_date: date,
        anchor_id: UUID | None = None,
    ) -> UUID:
        """Create or update an active recurring_schedules template with anchor_date for N-day intervals."""
        clamped_duration = max(5, min(240, int(duration_min)))
        clean_time = local_start_time.replace(tzinfo=None, second=0, microsecond=0)
        if anchor_id is not None:
            updated_id = await conn.fetchval(
                """
                UPDATE recurring_schedules
                SET title = $3,
                    category = $4::task_category,
                    local_start_time = $5,
                    duration_min = $6,
                    recurrence_rule = $7,
                    escalation_level = $8::escalation_level,
                    anchor_date = $9,
                    is_active = TRUE,
                    updated_at = NOW()
                WHERE id = $1 AND user_id = $2
                RETURNING id
                """,
                anchor_id,
                user_id,
                title,
                category,
                clean_time,
                clamped_duration,
                recurrence_rule,
                escalation_level,
                anchor_date,
            )
            if updated_id is not None:
                return updated_id
        return await conn.fetchval(
            """
            INSERT INTO recurring_schedules (
                user_id, title, category, local_start_time, duration_min,
                recurrence_rule, escalation_level, criticality, anchor_date, is_active
            )
            VALUES ($1, $2, $3::task_category, $4, $5, $6, $7::escalation_level, 'ordinary', $8, TRUE)
            ON CONFLICT (user_id, title, local_start_time, recurrence_rule)
            DO UPDATE SET
                is_active = TRUE,
                category = EXCLUDED.category,
                duration_min = EXCLUDED.duration_min,
                escalation_level = EXCLUDED.escalation_level,
                anchor_date = EXCLUDED.anchor_date,
                updated_at = NOW()
            RETURNING id
            """,
            user_id,
            title,
            category,
            clean_time,
            clamped_duration,
            recurrence_rule,
            escalation_level,
            anchor_date,
        )

    async def create_task_record(self, user_id: UUID, args: CreateTaskArgs) -> str:
        async with self.pool.acquire() as conn, conn.transaction():
            if args.scheduled_at_iso is None:
                raise ValueError("Normalize the schedule before persistence")
            scheduled_dt = datetime.fromisoformat(args.scheduled_at_iso)
            deadline_dt = datetime.fromisoformat(args.deadline_iso) if args.deadline_iso else None
            status_val = "delegated" if args.delegatable_to_ai else "pending"
            if args.timer_seconds is None and args.recurrence_rule:
                raw_tz = await conn.fetchval(
                    "SELECT persona_payload#>>'{identity_summary,timezone}' FROM user_persona_state WHERE user_id = $1",
                    user_id,
                )
                tz = resolve_timezone(raw_tz)
                scheduled_local = scheduled_dt.astimezone(tz)
                anchor_d = scheduled_local.date()
                canonical_rule = normalize_recurrence_rule(args.recurrence_rule) or args.recurrence_rule
                anchor_id = await self._upsert_recurring_anchor(
                    conn,
                    user_id=user_id,
                    title=args.title,
                    category=args.category.value,
                    local_start_time=scheduled_local.timetz(),
                    duration_min=args.duration_min,
                    recurrence_rule=canonical_rule,
                    escalation_level=args.escalation_level.value,
                    anchor_date=anchor_d,
                )
                task_id = await conn.fetchval(
                    """
                    INSERT INTO tasks_state_machine (
                        user_id, title, category, status, scheduled_at, deadline,
                        duration_min, escalation_level, delegatable_to_ai, fallback_action, timer_seconds,
                        recurrence_rule, recurring_anchor_id, occurrence_date, agent_notes, location
                    )
                    VALUES ($1, $2, $3::task_category, $4::task_status, $5, $6, $7, $8::escalation_level, $9, $10, NULL, $11, $12, $13, $14, $15)
                    ON CONFLICT (user_id, recurring_anchor_id, occurrence_date)
                    WHERE recurring_anchor_id IS NOT NULL AND occurrence_date IS NOT NULL
                    DO UPDATE SET
                        title = EXCLUDED.title,
                        category = EXCLUDED.category,
                        status = EXCLUDED.status,
                        scheduled_at = EXCLUDED.scheduled_at,
                        deadline = EXCLUDED.deadline,
                        duration_min = EXCLUDED.duration_min,
                        escalation_level = EXCLUDED.escalation_level,
                        delegatable_to_ai = EXCLUDED.delegatable_to_ai,
                        fallback_action = EXCLUDED.fallback_action,
                        recurrence_rule = EXCLUDED.recurrence_rule,
                        agent_notes = COALESCE(EXCLUDED.agent_notes, tasks_state_machine.agent_notes),
                        location = COALESCE(EXCLUDED.location, tasks_state_machine.location),
                        cancelled_at = NULL,
                        cancellation_reason = NULL,
                        updated_at = NOW()
                    RETURNING id::text
                    """,
                    user_id,
                    args.title,
                    args.category.value,
                    status_val,
                    scheduled_dt,
                    deadline_dt,
                    args.duration_min,
                    args.escalation_level.value,
                    args.delegatable_to_ai,
                    args.fallback_action,
                    canonical_rule,
                    anchor_id,
                    anchor_d,
                    args.notes,
                    args.location,
                )
                await self.ensure_recurring_tasks(
                    user_id,
                    conn=conn,
                    horizon_hours=7 * 24,
                    now_utc=scheduled_dt.astimezone(timezone.utc),
                )
                return task_id

            task_id = await conn.fetchval(
                """
                INSERT INTO tasks_state_machine (
                    user_id, title, category, status, scheduled_at, deadline,
                    duration_min, escalation_level, delegatable_to_ai, fallback_action, timer_seconds,
                    recurrence_rule, agent_notes, location
                )
                VALUES ($1, $2, $3::task_category, $4::task_status, $5, $6, $7, $8::escalation_level, $9, $10, $11, $12, $13, $14)
                RETURNING id::text
                """,
                user_id,
                args.title,
                args.category.value,
                status_val,
                scheduled_dt,
                deadline_dt,
                args.duration_min,
                args.escalation_level.value,
                args.delegatable_to_ai,
                args.fallback_action,
                args.timer_seconds,
                args.recurrence_rule,
                args.notes,
                args.location,
            )
            return task_id

    async def finish_timer(self, user_id: UUID, task_id: str | None, reason: str = "cancelled", *, title: str | None = None) -> dict[str, Any]:
        """End one immutable timer identity; repeat calls retain the first terminal outcome."""
        if reason not in {"cancelled", "elapsed"}:
            raise ValueError("Invalid timer outcome")
        identifier = UUID(task_id) if task_id is not None else None
        async with self.pool.acquire() as conn, conn.transaction():
            if title is not None:
                title = " ".join(title.split())
                if not title or len(title) > 255:
                    raise ValueError("Invalid timer label")
                matches = await conn.fetch(r"""
                    SELECT id::text, title FROM tasks_state_machine
                    WHERE user_id=$1 AND timer_seconds IS NOT NULL AND status='pending'
                      AND lower(regexp_replace(btrim(title), '\s+', ' ', 'g'))=lower($2)
                    ORDER BY scheduled_at, id LIMIT 2 FOR UPDATE
                """, user_id, title)
                if len(matches) != 1:
                    candidates = matches if matches else await conn.fetch("""
                        SELECT id::text, title FROM tasks_state_machine
                        WHERE user_id=$1 AND timer_seconds IS NOT NULL AND status='pending'
                        ORDER BY scheduled_at, id LIMIT 10
                    """, user_id)
                    return {"error": "ambiguous_timer" if matches else "timer_name_not_found",
                            "candidates": [dict(row) for row in candidates]}
                matched_id = UUID(matches[0]["id"])
                if identifier is not None and identifier != matched_id:
                    return {"error": "timer_selector_mismatch", "candidates": [dict(matches[0])]}
                identifier = matched_id
            if identifier is None:
                candidates = await conn.fetch("""
                    SELECT id::text, title FROM tasks_state_machine
                    WHERE user_id=$1 AND timer_seconds IS NOT NULL AND status='pending'
                    ORDER BY scheduled_at, id LIMIT 10
                """, user_id)
                if len(candidates) != 1:
                    return {"error": "ambiguous_timer" if candidates else "timer_not_found",
                            "candidates": [dict(row) for row in candidates]}
                identifier = UUID(candidates[0]["id"])
            row = await conn.fetchrow("""
                SELECT id::text, title, status::text, timer_end_reason, scheduled_at
                FROM tasks_state_machine WHERE id=$1 AND user_id=$2 AND timer_seconds IS NOT NULL
                FOR UPDATE
            """, identifier, user_id)
            if not row:
                return {"error": "timer_not_found"}
            repeated = row["status"] == "completed"
            if not repeated:
                if row["status"] != "pending":
                    return {"error": "timer_not_active"}
                if reason == "elapsed" and row["scheduled_at"] > datetime.now(timezone.utc):
                    return {"error": "timer_not_due"}
                await conn.execute("""
                    UPDATE tasks_state_machine SET status='completed', timer_end_reason=$3
                    WHERE id=$1 AND user_id=$2
                """, identifier, user_id, reason)
            return {"status": "server_stopped", "task_id": str(identifier), "title": row["title"],
                    "end_reason": (row["timer_end_reason"] or "elapsed") if repeated else reason,
                    "already_finished": repeated}

    async def reschedule_task_record(self, user_id: UUID, args: RescheduleTaskArgs) -> Dict[str, Any]:
        async with self.pool.acquire() as conn:
            async with conn.transaction():
                new_dt = datetime.fromisoformat(args.new_scheduled_at_iso)
                if args.task_id is not None:
                    identifier = UUID(args.task_id)
                    row = await conn.fetchrow(
                        """
                        SELECT id, id::text AS task_id_text, title, status::text AS status, timer_seconds
                        FROM tasks_state_machine
                        WHERE id = $1 AND user_id = $2
                        FOR UPDATE
                        """,
                        identifier,
                        user_id,
                    )
                    if not row:
                        raise ValueError(f"Task {args.task_id} not found for user {user_id}")
                    if row["timer_seconds"] is not None:
                        return {"error": "use_cancel_timer", "message": "Для таймера используйте cancel_timer."}
                    if (
                        args.title is not None
                        and " ".join(row["title"].split()).casefold() != args.title.casefold()
                    ):
                        return {
                            "error": "task_selector_mismatch",
                            "candidates": [{"task_id": row["task_id_text"], "title": row["title"]}],
                        }
                else:
                    row, err = await self._resolve_non_timer_task(
                        conn,
                        user_id,
                        None,
                        args.title,
                        allow_recent_missed=True,
                    )
                    if err:
                        return err
                assert row is not None
                if row["status"] in {"completed", "cancelled"}:
                    return {
                        "error": "task_already_closed",
                        "message": "Нельзя переносить уже завершённую или отменённую задачу.",
                    }
                target_id = row["id"]
                previous_status = row["status"]

                if args.mode == "shift":
                    updated_row = await conn.fetchrow(
                        """
                        UPDATE tasks_state_machine
                        SET scheduled_at = $1,
                            check_in_at = NULL,
                            status = CASE
                                WHEN status = 'delegated'::task_status THEN 'delegated'::task_status
                                ELSE 'pending'::task_status
                            END,
                            escalation_level = COALESCE($2::escalation_level, escalation_level),
                            fallback_action = COALESCE($3, fallback_action),
                            updated_at = NOW()
                        WHERE id = $4 AND user_id = $5
                        RETURNING id::text, title, category::text AS category, status::text AS status, snooze_count,
                            scheduled_at, check_in_at, deadline, duration_min, escalation_level::text AS escalation_level
                        """,
                        new_dt,
                        args.next_escalation_level.value if args.next_escalation_level is not None else None,
                        args.fallback_action,
                        target_id,
                        user_id,
                    )
                    await conn.execute(
                        """
                        INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken)
                        VALUES ($1, $2, 'task_shifted', $3, $4::jsonb)
                        """,
                        user_id,
                        target_id,
                        args.reason,
                        json.dumps(
                            {
                                "tool": "reschedule_task",
                                "mode": "shift",
                                "previous_status": previous_status,
                                "new_scheduled_at": args.new_scheduled_at_iso,
                            },
                            ensure_ascii=False,
                        ),
                    )
                    return {**dict(updated_row), "previous_status": previous_status}

                assert args.next_escalation_level is not None and args.fallback_action is not None
                excuse_entry = json.dumps(
                    {
                        "timestamp": datetime.now(timezone.utc).isoformat(),
                        "excuse": args.reason,
                        "new_scheduled_at": args.new_scheduled_at_iso,
                    },
                    ensure_ascii=False,
                )

                updated_row = await conn.fetchrow(
                    """
                    UPDATE tasks_state_machine
                    SET scheduled_at = $1,
                        check_in_at = NULL,
                        status = 'snoozed'::task_status,
                        snooze_count = snooze_count + 1,
                        escalation_level = $2::escalation_level,
                        fallback_action = $3,
                        excuse_history = excuse_history || $4::jsonb,
                        updated_at = NOW()
                    WHERE id = $5 AND user_id = $6
                    RETURNING id::text, title, category::text AS category, status::text AS status, snooze_count,
                        scheduled_at, check_in_at, deadline, duration_min, escalation_level::text AS escalation_level
                    """,
                    new_dt,
                    args.next_escalation_level.value,
                    args.fallback_action,
                    f"[{excuse_entry}]",
                    target_id,
                    user_id,
                )

                if args.resistance_delta > 0:
                    await conn.execute(
                        """
                        UPDATE user_persona_state
                        SET persona_payload = jsonb_set(
                            persona_payload,
                            '{current_resistance_level}',
                            to_jsonb(LEAST(5, ((persona_payload->>'current_resistance_level')::int + $1)))
                        )
                        WHERE user_id = $2
                        """,
                        args.resistance_delta,
                        user_id,
                    )

                return {**dict(updated_row), "previous_status": previous_status}

    async def _resolve_non_timer_task(
        self,
        conn: asyncpg.Connection,
        user_id: UUID,
        task_id: str | None,
        title: str | None,
        *,
        allow_recent_missed: bool = False,
    ) -> tuple[asyncpg.Record | None, dict[str, Any] | None]:
        """Resolve one owner non-timer task row under FOR UPDATE by UUID or exact title."""
        columns = """
            id, id::text AS task_id_text, title, category::text AS category, status::text AS status,
            duration_min, snooze_count, scheduled_at, deadline, escalation_level::text AS escalation_level,
            delegatable_to_ai, fallback_action, recurrence_rule, timer_seconds,
            completed_at, cancelled_at, actual_duration_min, check_in_at, recurring_anchor_id,
            description, agent_notes, location
        """
        if task_id is not None:
            identifier = UUID(task_id)
            row = await conn.fetchrow(
                f"SELECT {columns} FROM tasks_state_machine WHERE id=$1 AND user_id=$2 FOR UPDATE",
                identifier,
                user_id,
            )
            if not row:
                return None, {"error": "task_not_found", "message": "Задача не найдена."}
            if row["timer_seconds"] is not None:
                return None, {"error": "use_cancel_timer", "message": "Для таймера используйте cancel_timer."}
            if title is not None and " ".join(row["title"].split()).casefold() != title.casefold():
                return None, {
                    "error": "task_selector_mismatch",
                    "candidates": [{"task_id": row["task_id_text"], "title": row["title"]}],
                }
            return row, None

        assert title is not None
        status_phases: list[tuple[str, str]] = [
            ("status IN ('pending', 'in_progress', 'snoozed', 'delegated')", "scheduled_at ASC, id ASC"),
        ]
        if allow_recent_missed:
            status_phases.append(
                (
                    "status = 'failed_abandoned'::task_status AND COALESCE(updated_at, scheduled_at) >= NOW() - INTERVAL '48 hours'",
                    "scheduled_at DESC, id DESC",
                )
            )

        matches: list[asyncpg.Record] = []
        for status_cond, order_by in status_phases:
            matches = await conn.fetch(
                rf"""
                SELECT {columns} FROM tasks_state_machine
                WHERE user_id=$1 AND timer_seconds IS NULL
                  AND {status_cond}
                  AND lower(regexp_replace(btrim(title), '\s+', ' ', 'g')) = lower($2)
                ORDER BY {order_by} LIMIT 2 FOR UPDATE
                """,
                user_id,
                title,
            )
            if not matches:
                continue
            if len(matches) == 2 and (
                matches[0]["recurring_anchor_id"] is not None
                and matches[0]["recurring_anchor_id"] == matches[1]["recurring_anchor_id"]
            ):
                distinct_anchors = await conn.fetchval(
                    rf"""
                    SELECT COUNT(DISTINCT COALESCE(recurring_anchor_id::text, id::text))
                    FROM tasks_state_machine
                    WHERE user_id=$1 AND timer_seconds IS NULL
                      AND {status_cond}
                      AND lower(regexp_replace(btrim(title), '\s+', ' ', 'g')) = lower($2)
                    """,
                    user_id,
                    title,
                )
                if distinct_anchors == 1:
                    return matches[0], None
            break
        if len(matches) != 1:
            candidates = (
                matches
                if matches
                else await conn.fetch(
                    """
                    SELECT id::text AS task_id, title FROM tasks_state_machine
                    WHERE user_id=$1 AND timer_seconds IS NULL
                      AND status IN ('pending', 'in_progress', 'snoozed', 'delegated')
                    ORDER BY scheduled_at ASC, id ASC LIMIT 10
                    """,
                    user_id,
                )
            )
            return None, {
                "error": "ambiguous_task" if matches else "task_not_found",
                "candidates": [
                    {"task_id": c["task_id_text"] if "task_id_text" in c else c["task_id"], "title": c["title"]}
                    for c in candidates
                ],
            }
        return matches[0], None

    async def complete_task_record(self, user_id: UUID, args: CompleteTaskArgs) -> dict[str, Any]:
        """Marks an owned non-timer task completed and records actual duration & episodic outcome."""
        async with self.pool.acquire() as conn, conn.transaction():
            row, err = await self._resolve_non_timer_task(conn, user_id, args.task_id, args.title)
            if err:
                return err
            assert row is not None
            if row["status"] == "completed":
                return {
                    "status": "completed",
                    "task_id": row["task_id_text"],
                    "title": row["title"],
                    "completed_at_iso": row["completed_at"].isoformat() if row["completed_at"] else None,
                    "actual_duration_min": row["actual_duration_min"],
                    "recurrence_rule": row["recurrence_rule"],
                    "already_terminal": True,
                }
            if row["status"] == "cancelled":
                return {"error": "task_already_closed", "message": f"Задача уже закрыта ({row['status']})."}
            actual_min = args.actual_duration_min
            updated = await conn.fetchrow(
                """
                UPDATE tasks_state_machine
                SET status = 'completed'::task_status,
                    completed_at = NOW(),
                    actual_duration_min = COALESCE($3, actual_duration_min),
                    completion_note = COALESCE($4, completion_note),
                    updated_at = NOW()
                WHERE id = $1 AND user_id = $2
                RETURNING completed_at, actual_duration_min, recurrence_rule
                """,
                row["id"],
                user_id,
                actual_min,
                args.completion_note,
            )
            next_occ_id: str | None = None
            next_occ_iso: str | None = None
            rule = updated["recurrence_rule"]
            if rule:
                raw_tz = await conn.fetchval(
                    "SELECT persona_payload#>>'{identity_summary,timezone}' FROM user_persona_state WHERE user_id = $1",
                    user_id,
                )
                tz = resolve_timezone(raw_tz)
                canonical_rule = normalize_recurrence_rule(rule)
                is_anchored = row["recurring_anchor_id"] is not None
                if canonical_rule and not is_anchored:
                    is_anchored = bool(
                        await conn.fetchval(
                            """
                            SELECT EXISTS(
                                SELECT 1
                                FROM recurring_schedules
                                WHERE user_id = $1
                                  AND title = $2
                                  AND recurrence_rule = $3
                                  AND is_active = TRUE
                            )
                            """,
                            user_id,
                            row["title"],
                            canonical_rule,
                        )
                    )
                if canonical_rule and not is_anchored:
                    next_local = next_occurrence_after(row["scheduled_at"].astimezone(tz), canonical_rule)
                    inserted_next = await conn.fetchval(
                        """
                        INSERT INTO tasks_state_machine (
                            user_id, title, category, status, scheduled_at,
                            duration_min, escalation_level, delegatable_to_ai, fallback_action, recurrence_rule
                        )
                        SELECT $1::uuid, $2::varchar(255), $3::task_category, 'pending'::task_status, $4::timestamptz,
                               $5::int, $6::escalation_level, $7::boolean, $8::text, $9::varchar(64)
                        WHERE NOT EXISTS (
                            SELECT 1 FROM tasks_state_machine
                            WHERE user_id = $1::uuid AND title = $2::varchar(255) AND scheduled_at = $4::timestamptz
                        )
                        RETURNING id::text
                        """,
                        user_id,
                        row["title"],
                        row["category"],
                        next_local,
                        row["duration_min"],
                        row["escalation_level"],
                        bool(row["delegatable_to_ai"]),
                        row["fallback_action"],
                        canonical_rule,
                    )
                    if inserted_next:
                        next_occ_id = inserted_next
                        next_occ_iso = next_local.isoformat(timespec="minutes")

            await conn.execute(
                """
                INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken)
                VALUES ($1, $2, 'task_completed', $3, $4::jsonb)
                """,
                user_id,
                row["id"],
                args.completion_note or f"Выполнено: {row['title']}",
                json.dumps(
                    {
                        "tool": "complete_task",
                        "title": row["title"],
                        "category": row["category"],
                        "estimated_duration_min": row["duration_min"],
                        "actual_duration_min": updated["actual_duration_min"],
                        "snooze_count": row["snooze_count"],
                        "next_occurrence_id": next_occ_id,
                    },
                    ensure_ascii=False,
                ),
            )
            return {
                "status": "completed",
                "task_id": row["task_id_text"],
                "title": row["title"],
                "completed_at_iso": updated["completed_at"].isoformat(),
                "actual_duration_min": updated["actual_duration_min"],
                "recurrence_rule": updated["recurrence_rule"],
                "already_terminal": False,
                "next_occurrence_id": next_occ_id,
                "next_scheduled_at_iso": next_occ_iso,
            }

    async def find_recent_pending_task_candidates(
        self,
        user_id: UUID,
        *,
        window_seconds: int = 45,
        owner_timezone: ZoneInfo,
    ) -> list[dict[str, Any]]:
        """Fetches recently created active non-timer tasks for split-utterance dedupe/merge."""
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                """
                SELECT
                    id::text AS task_id,
                    title,
                    category::text AS category,
                    scheduled_at,
                    duration_min,
                    escalation_level::text AS escalation_level,
                    delegatable_to_ai,
                    fallback_action,
                    recurrence_rule,
                    EXTRACT(EPOCH FROM (NOW() - created_at))::float AS age_seconds
                FROM tasks_state_machine
                WHERE user_id = $1
                  AND timer_seconds IS NULL
                  AND status IN ('pending', 'delegated')
                  AND created_at >= NOW() - make_interval(secs => $2)
                ORDER BY created_at DESC
                LIMIT 5
                """,
                user_id,
                float(max(1, int(window_seconds))),
            )
        return [
            {
                "task_id": row["task_id"],
                "title": row["title"],
                "category": row["category"],
                "scheduled_dt": row["scheduled_at"].astimezone(owner_timezone),
                "duration_min": int(row["duration_min"]),
                "escalation_level": row["escalation_level"],
                "delegatable_to_ai": bool(row["delegatable_to_ai"]),
                "fallback_action": row["fallback_action"],
                "recurrence_rule": row["recurrence_rule"],
                "age_seconds": max(0.0, float(row["age_seconds"] or 0.0)),
            }
            for row in rows
        ]

    async def update_task_record(
        self,
        user_id: UUID,
        args: UpdateTaskArgs | None,
        owner_timezone: ZoneInfo,
        *,
        task_id_override: str | None = None,
        user_notes: str | None = None,
        clear_user_notes: bool = False,
        clear_deadline: bool = False,
        clear_fallback_action: bool = False,
    ) -> dict[str, Any]:
        """Updates mutable attributes of an active non-timer task without excuse penalties."""
        target_id = args.task_id if args is not None else task_id_override
        match_title = args.match_title if args is not None else None
        allow_missed = bool(args is not None and args.scheduled_at_iso is not None)
        async with self.pool.acquire() as conn, conn.transaction():
            row, err = await self._resolve_non_timer_task(
                conn,
                user_id,
                target_id,
                match_title,
                allow_recent_missed=allow_missed,
            )
            if err:
                return err
            assert row is not None
            if row["status"] in {"completed", "cancelled"}:
                return {"error": "task_already_closed", "message": "Нельзя редактировать уже завершённую или отменённую задачу."}
            if row["status"] == "failed_abandoned" and not allow_missed:
                return {"error": "task_already_closed", "message": "Чтобы вернуть пропущенную задачу в план, укажите новое время."}

            new_scheduled_iso = (
                normalize_task_time(args.scheduled_at_iso, owner_timezone)
                if args is not None and args.scheduled_at_iso is not None
                else None
            )
            new_deadline_iso = (
                normalize_task_time(args.deadline_iso, owner_timezone)
                if args is not None and args.deadline_iso is not None and not clear_deadline
                else None
            )
            new_scheduled_dt = datetime.fromisoformat(new_scheduled_iso) if new_scheduled_iso else None
            new_deadline_dt = datetime.fromisoformat(new_deadline_iso) if new_deadline_iso else None
            new_title = args.title if args is not None and args.title is not None else row["title"]
            new_category = args.category.value if args is not None and args.category is not None else row["category"]
            new_duration = args.duration_min if args is not None and args.duration_min is not None else row["duration_min"]
            new_esc = (
                args.escalation_level.value
                if args is not None and args.escalation_level is not None
                else row["escalation_level"]
            )
            new_fallback = (
                None
                if clear_fallback_action
                else (args.fallback_action if args is not None and args.fallback_action is not None else row["fallback_action"])
            )
            new_recurrence = (
                args.recurrence_rule
                if args is not None and args.recurrence_rule is not None
                else row["recurrence_rule"]
            )
            new_description = (
                None
                if clear_user_notes
                else (user_notes.strip() if user_notes is not None and user_notes.strip() else row["description"])
            )
            new_agent_notes = (
                args.notes
                if args is not None and args.notes is not None
                else row["agent_notes"]
            )
            new_location = (
                args.location
                if args is not None and args.location is not None
                else row["location"]
            )

            updated = await conn.fetchrow(
                """
                UPDATE tasks_state_machine
                SET title = $3,
                    category = $4::task_category,
                    scheduled_at = COALESCE($5, scheduled_at),
                    status = CASE
                        WHEN $5::timestamptz IS NOT NULL AND status IN ('in_progress'::task_status, 'failed_abandoned'::task_status)
                        THEN 'pending'::task_status
                        ELSE status
                    END,
                    check_in_at = CASE WHEN $5::timestamptz IS NOT NULL THEN NULL ELSE check_in_at END,
                    deadline = CASE WHEN $11 THEN NULL ELSE COALESCE($6, deadline) END,
                    duration_min = $7,
                    escalation_level = $8::escalation_level,
                    fallback_action = $9,
                    recurrence_rule = $10,
                    description = $12,
                    agent_notes = $13,
                    location = $14,
                    updated_at = NOW()
                WHERE id = $1 AND user_id = $2
                RETURNING title, category::text AS category, status::text AS status, scheduled_at,
                    deadline, escalation_level::text AS escalation_level, delegatable_to_ai, recurrence_rule,
                    recurring_anchor_id
                """,
                row["id"],
                user_id,
                new_title,
                new_category,
                new_scheduled_dt,
                new_deadline_dt,
                new_duration,
                new_esc,
                new_fallback,
                new_recurrence,
                clear_deadline,
                new_description,
                new_agent_notes,
                new_location,
            )
            if args is not None and args.recurrence_rule is not None and updated["recurrence_rule"]:
                updated_local = updated["scheduled_at"].astimezone(owner_timezone)
                anchor_d = updated_local.date()
                canonical_rule = normalize_recurrence_rule(updated["recurrence_rule"]) or updated["recurrence_rule"]
                anchor_id = await self._upsert_recurring_anchor(
                    conn,
                    user_id=user_id,
                    title=updated["title"],
                    category=updated["category"],
                    local_start_time=updated_local.timetz(),
                    duration_min=int(new_duration),
                    recurrence_rule=canonical_rule,
                    escalation_level=updated["escalation_level"],
                    anchor_date=anchor_d,
                    anchor_id=updated["recurring_anchor_id"],
                )
                await conn.execute(
                    """
                    UPDATE tasks_state_machine t
                    SET recurring_anchor_id = $3,
                        occurrence_date = $4
                    WHERE t.id = $1
                      AND t.user_id = $2
                      AND NOT EXISTS (
                          SELECT 1 FROM tasks_state_machine existing
                          WHERE existing.user_id = $2
                            AND existing.recurring_anchor_id = $3
                            AND existing.occurrence_date = $4
                            AND existing.id <> $1
                      )
                    """,
                    row["id"],
                    user_id,
                    anchor_id,
                    anchor_d,
                )
                await self.ensure_recurring_tasks(
                    user_id,
                    conn=conn,
                    horizon_hours=7 * 24,
                    now_utc=updated["scheduled_at"].astimezone(timezone.utc),
                )
            changed = (
                args.model_dump(exclude_none=True, exclude={"task_id", "match_title", "allow_sleep_window"})
                if args is not None
                else {}
            )
            if clear_user_notes or user_notes is not None:
                changed["notes"] = new_description
            if clear_deadline:
                changed["deadline_iso"] = None
            if clear_fallback_action:
                changed["fallback_action"] = None
            await conn.execute(
                """
                INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken)
                VALUES ($1, $2, 'task_updated', $3, $4::jsonb)
                """,
                user_id,
                row["id"],
                f"Обновлена задача: {updated['title']}",
                json.dumps({"tool": "update_task", "changed": changed}, ensure_ascii=False),
            )
            return {
                "status": updated["status"],
                "task_id": row["task_id_text"],
                "title": updated["title"],
                "category": updated["category"],
                "scheduled_at_iso": updated["scheduled_at"].astimezone(owner_timezone).isoformat(),
                "duration_min": int(new_duration),
                "has_deadline": updated["deadline"] is not None,
                "escalation_level": updated["escalation_level"],
                "delegatable_to_ai": bool(updated["delegatable_to_ai"]),
                "recurrence_rule": updated["recurrence_rule"],
                "changed_fields": sorted(changed.keys()),
                "schedule_changed": (
                    new_scheduled_dt is not None
                    or (args is not None and args.escalation_level is not None)
                ),
            }

    @staticmethod
    def compute_checkin_at(
        now_utc: datetime,
        duration_min: int,
        deadline: datetime | None,
        requested_min: int | None = None,
        *,
        scheduled_at: datetime | None = None,
        is_fixed_schedule: bool = False,
    ) -> tuple[datetime, int]:
        """Calculates the check-in timestamp: full duration/class end on Start, or requested interval."""
        full_min = max(5, int(duration_min))
        if requested_min is not None:
            interval_min = max(1, int(requested_min))
            candidate = now_utc + timedelta(minutes=interval_min)
        elif is_fixed_schedule and scheduled_at is not None:
            scheduled_end = scheduled_at.astimezone(timezone.utc) + timedelta(minutes=full_min)
            if scheduled_end >= now_utc + timedelta(minutes=5):
                candidate = scheduled_end
            else:
                candidate = now_utc + timedelta(minutes=full_min)
        else:
            candidate = now_utc + timedelta(minutes=full_min)
        fallback_min = max(1, int(requested_min)) if requested_min is not None else full_min

        if deadline is not None:
            deadline_utc = deadline.astimezone(timezone.utc)
            if deadline_utc > now_utc:
                margin_min = max(5, min(15, max(1, duration_min) // 4))
                latest_safe = deadline_utc - timedelta(minutes=margin_min)
                if latest_safe <= now_utc + timedelta(minutes=2):
                    if deadline_utc > now_utc + timedelta(minutes=2):
                        target = min(deadline_utc, now_utc + timedelta(minutes=5))
                    else:
                        target = now_utc + timedelta(minutes=2)
                else:
                    target = min(candidate, latest_safe)
            else:
                target = now_utc + timedelta(minutes=min(fallback_min, 15))
        else:
            target = candidate
        effective_min = max(1, int(round((target - now_utc).total_seconds() / 60)))
        return target, effective_min

    async def _resolve_lifecycle_target(
        self, conn: asyncpg.Connection, user_id: UUID, task_id: str
    ) -> tuple[asyncpg.Record | None, dict[str, Any] | None]:
        """Resolves an owned task or ring-finished timer by UUID for start/snooze actions."""
        try:
            parsed_id = UUID(task_id)
        except ValueError:
            return None, {"error": "task_not_found", "message": "Укажите корректный task_id."}
        row = await conn.fetchrow(
            """
            SELECT id, id::text AS task_id_text, title, category::text AS category, status::text AS status,
                duration_min, snooze_count, scheduled_at, check_in_at, deadline,
                escalation_level::text AS escalation_level, delegatable_to_ai, fallback_action,
                recurrence_rule, recurring_anchor_id, occurrence_date, timer_seconds
            FROM tasks_state_machine
            WHERE id = $1 AND user_id = $2
            FOR UPDATE
            """,
            parsed_id,
            user_id,
        )
        if row is None:
            return None, {"error": "task_not_found", "message": "Задача или будильник не найден."}
        return row, None

    async def start_task_record(
        self,
        user_id: UUID,
        task_id: str,
        *,
        check_in_after_min: int | None = None,
    ) -> dict[str, Any]:
        """Transitions an active task (or promotes a ringing timer) into `in_progress` and arms a check-in."""
        async with self.pool.acquire() as conn, conn.transaction():
            row, err = await self._resolve_lifecycle_target(conn, user_id, task_id)
            if err:
                return err
            assert row is not None
            is_timer = row["timer_seconds"] is not None
            if (is_timer and row["status"] in {"cancelled", "failed_abandoned"}) or (
                not is_timer and row["status"] in {"completed", "cancelled", "failed_abandoned"}
            ):
                return {"error": "task_already_closed", "message": f"Задача уже закрыта ({row['status']})."}

            now_utc = datetime.now(timezone.utc)
            duration_min = 15 if is_timer else int(row["duration_min"])
            is_fixed_schedule = (not is_timer) and (
                row["recurring_anchor_id"] is not None or row["recurrence_rule"] is not None
            )
            check_in_utc, effective_min = self.compute_checkin_at(
                now_utc,
                duration_min,
                row["deadline"],
                check_in_after_min,
                scheduled_at=row["scheduled_at"],
                is_fixed_schedule=is_fixed_schedule,
            )
            raw_tz = await conn.fetchval(
                "SELECT persona_payload#>>'{identity_summary,timezone}' FROM user_persona_state WHERE user_id = $1",
                user_id,
            )
            tz = resolve_timezone(raw_tz)
            already_started = (not is_timer) and row["status"] == "in_progress"
            if is_timer:
                await conn.execute(
                    """
                    UPDATE tasks_state_machine
                    SET status = 'completed'::task_status,
                        completed_at = COALESCE(completed_at, NOW()),
                        updated_at = NOW()
                    WHERE id = $1 AND user_id = $2
                    """,
                    row["id"],
                    user_id,
                )
                updated = await conn.fetchrow(
                    """
                    INSERT INTO tasks_state_machine (
                        user_id, title, category, status, scheduled_at, check_in_at, deadline,
                        duration_min, escalation_level, delegatable_to_ai, fallback_action
                    )
                    VALUES ($1, $2, $3::task_category, 'in_progress'::task_status, $4, $5, $6, $7, $8::escalation_level, FALSE, $9)
                    RETURNING id::text AS task_id_text, title, category::text AS category,
                        status::text AS status, scheduled_at, check_in_at, deadline, duration_min,
                        escalation_level::text AS escalation_level, delegatable_to_ai, recurrence_rule
                    """,
                    user_id,
                    row["title"],
                    row["category"],
                    now_utc,
                    check_in_utc,
                    row["deadline"],
                    duration_min,
                    row["escalation_level"],
                    row["fallback_action"],
                )
            else:
                updated = await conn.fetchrow(
                    """
                    UPDATE tasks_state_machine
                    SET status = 'in_progress'::task_status,
                        check_in_at = $3,
                        updated_at = NOW()
                    WHERE id = $1 AND user_id = $2
                    RETURNING id::text AS task_id_text, title, category::text AS category,
                        status::text AS status, scheduled_at, check_in_at, deadline, duration_min,
                        escalation_level::text AS escalation_level, delegatable_to_ai, recurrence_rule
                    """,
                    row["id"],
                    user_id,
                    check_in_utc,
                )
            event_type = "task_checkin_scheduled" if already_started else "task_started"
            raw_transcript = (
                f"Повторная проверка задачи через {effective_min} мин: {updated['title']}"
                if already_started
                else f"Начата задача «{updated['title']}», проверка через {effective_min} мин"
            )
            await conn.execute(
                """
                INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken)
                VALUES ($1, $2::uuid, $3, $4, $5::jsonb)
                """,
                user_id,
                updated["task_id_text"],
                event_type,
                raw_transcript,
                json.dumps(
                    {
                        "tool": "api_start_task",
                        "promoted_from_timer": str(row["id"]) if is_timer else None,
                        "check_in_after_min": effective_min,
                        "check_in_at": check_in_utc.isoformat(),
                    },
                    ensure_ascii=False,
                ),
            )
            directive = AndroidAlarmDirective(
                task_id=updated["task_id_text"],
                trigger_at_epoch_ms=int(check_in_utc.timestamp() * 1000),
                escalation_level=EscalationLevelEnum(updated["escalation_level"]),
                tts_kick_script=f"Проверка выполнения: удалось закончить «{updated['title']}»?",
                auto_open_live_mic=True,
                timer_seconds=None,
                category=updated["category"],
                duration_min=int(updated["duration_min"]),
                has_deadline=updated["deadline"] is not None,
                task_status="in_progress",
            )
            return {
                "task_id": updated["task_id_text"],
                "title": updated["title"],
                "status": updated["status"],
                "scheduled_at_iso": updated["scheduled_at"].astimezone(tz).isoformat(),
                "check_in_at_iso": check_in_utc.astimezone(tz).isoformat(),
                "escalation_level": updated["escalation_level"],
                "delegatable_to_ai": bool(updated["delegatable_to_ai"]),
                "recurrence_rule": updated["recurrence_rule"],
                "already_terminal": False,
                "alarm_directive": directive.model_dump(),
            }

    async def snooze_task_record(
        self,
        user_id: UUID,
        task_id: str,
        *,
        minutes: int = 15,
        reason: str | None = None,
    ) -> dict[str, Any]:
        """Quickly shifts an active task (or promotes a timer) forward and returns a re-armed alarm directive."""
        async with self.pool.acquire() as conn, conn.transaction():
            row, err = await self._resolve_lifecycle_target(conn, user_id, task_id)
            if err:
                return err
            assert row is not None
            is_timer = row["timer_seconds"] is not None
            if (is_timer and row["status"] in {"cancelled", "failed_abandoned"}) or (
                not is_timer and row["status"] in {"completed", "cancelled", "failed_abandoned"}
            ):
                return {"error": "task_already_closed", "message": f"Задача уже закрыта ({row['status']})."}

            now_utc = datetime.now(timezone.utc)
            target_utc = now_utc + timedelta(minutes=minutes)
            if row["deadline"] is not None:
                deadline_utc = row["deadline"].astimezone(timezone.utc)
                if deadline_utc > now_utc + timedelta(minutes=2) and target_utc >= deadline_utc:
                    target_utc = max(now_utc + timedelta(minutes=2), deadline_utc - timedelta(minutes=2))

            raw_tz = await conn.fetchval(
                "SELECT persona_payload#>>'{identity_summary,timezone}' FROM user_persona_state WHERE user_id = $1",
                user_id,
            )
            tz = resolve_timezone(raw_tz)
            if is_timer:
                await conn.execute(
                    """
                    UPDATE tasks_state_machine
                    SET status = 'completed'::task_status,
                        completed_at = COALESCE(completed_at, NOW()),
                        updated_at = NOW()
                    WHERE id = $1 AND user_id = $2
                    """,
                    row["id"],
                    user_id,
                )
                updated = await conn.fetchrow(
                    """
                    INSERT INTO tasks_state_machine (
                        user_id, title, category, status, scheduled_at, deadline,
                        duration_min, escalation_level, delegatable_to_ai, fallback_action, snooze_count
                    )
                    VALUES ($1, $2, $3::task_category, 'snoozed'::task_status, $4, $5, $6, $7::escalation_level, FALSE, $8, 1)
                    RETURNING id::text AS task_id_text, title, category::text AS category,
                        status::text AS status, scheduled_at, deadline, duration_min,
                        escalation_level::text AS escalation_level, delegatable_to_ai, recurrence_rule
                    """,
                    user_id,
                    row["title"],
                    row["category"],
                    target_utc,
                    row["deadline"],
                    15,
                    row["escalation_level"],
                    row["fallback_action"],
                )
            else:
                updated = await conn.fetchrow(
                    """
                    UPDATE tasks_state_machine
                    SET scheduled_at = $3,
                        check_in_at = NULL,
                        status = CASE
                            WHEN status = 'delegated'::task_status THEN 'delegated'::task_status
                            ELSE 'snoozed'::task_status
                        END,
                        snooze_count = snooze_count + 1,
                        updated_at = NOW()
                    WHERE id = $1 AND user_id = $2
                    RETURNING id::text AS task_id_text, title, category::text AS category,
                        status::text AS status, scheduled_at, deadline, duration_min,
                        escalation_level::text AS escalation_level, delegatable_to_ai, recurrence_rule
                    """,
                    row["id"],
                    user_id,
                    target_utc,
                )
            await conn.execute(
                """
                INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken)
                VALUES ($1, $2::uuid, 'task_snoozed_quick', $3, $4::jsonb)
                """,
                user_id,
                updated["task_id_text"],
                reason or f"Быстрый перенос на {minutes} мин: {updated['title']}",
                json.dumps(
                    {
                        "tool": "api_snooze_task",
                        "promoted_from_timer": str(row["id"]) if is_timer else None,
                        "minutes": minutes,
                        "new_scheduled_at": target_utc.isoformat(),
                    },
                    ensure_ascii=False,
                ),
            )
            directive = AndroidAlarmDirective(
                task_id=updated["task_id_text"],
                trigger_at_epoch_ms=int(target_utc.timestamp() * 1000),
                escalation_level=EscalationLevelEnum(updated["escalation_level"]),
                tts_kick_script="Пора: " + updated["title"],
                auto_open_live_mic=True,
                timer_seconds=None,
                category=updated["category"],
                duration_min=int(updated["duration_min"]),
                has_deadline=updated["deadline"] is not None,
                task_status=updated["status"],
            )
            return {
                "task_id": updated["task_id_text"],
                "title": updated["title"],
                "status": updated["status"],
                "scheduled_at_iso": updated["scheduled_at"].astimezone(tz).isoformat(),
                "escalation_level": updated["escalation_level"],
                "delegatable_to_ai": bool(updated["delegatable_to_ai"]),
                "recurrence_rule": updated["recurrence_rule"],
                "already_terminal": False,
                "alarm_directive": directive.model_dump(),
            }

    async def cancel_task_record(self, user_id: UUID, args: CancelTaskArgs) -> dict[str, Any]:
        """Cancels an owned non-timer task (or an entire recurring series when cancel_series=True)."""
        async with self.pool.acquire() as conn, conn.transaction():
            row, err = await self._resolve_non_timer_task(conn, user_id, args.task_id, args.title)
            if err:
                return err
            assert row is not None
            if row["status"] == "cancelled":
                return {
                    "status": "cancelled",
                    "task_id": row["task_id_text"],
                    "title": row["title"],
                    "cancelled_at_iso": row["cancelled_at"].isoformat() if row["cancelled_at"] else None,
                    "recurrence_rule": row["recurrence_rule"],
                    "already_terminal": True,
                    "series_cancelled": False,
                    "cancelled_count": 0,
                }
            if row["status"] in {"completed", "failed_abandoned"}:
                return {"error": "task_already_closed", "message": f"Задача уже закрыта ({row['status']})."}
            updated = await conn.fetchrow(
                """
                UPDATE tasks_state_machine
                SET status = 'cancelled'::task_status,
                    cancelled_at = NOW(),
                    cancellation_reason = COALESCE($3, cancellation_reason),
                    updated_at = NOW()
                WHERE id = $1 AND user_id = $2
                RETURNING cancelled_at, recurrence_rule
                """,
                row["id"],
                user_id,
                args.reason,
            )
            cancelled_count = 1
            series_cancelled = False
            if args.cancel_series:
                anchor_id = row["recurring_anchor_id"]
                if anchor_id is None and row["recurrence_rule"]:
                    anchor_id = await conn.fetchval(
                        """
                        SELECT id
                        FROM recurring_schedules
                        WHERE user_id = $1
                          AND title = $2
                          AND recurrence_rule = $3
                          AND is_active = TRUE
                        ORDER BY id ASC
                        LIMIT 1
                        """,
                        user_id,
                        row["title"],
                        row["recurrence_rule"],
                    )
                if anchor_id is not None:
                    await conn.execute(
                        """
                        UPDATE recurring_schedules
                        SET is_active = FALSE, updated_at = NOW()
                        WHERE id = $1 AND user_id = $2
                        """,
                        anchor_id,
                        user_id,
                    )
                    extra_rows = await conn.fetch(
                        """
                        UPDATE tasks_state_machine
                        SET status = 'cancelled'::task_status,
                            cancelled_at = NOW(),
                            cancellation_reason = COALESCE($3, cancellation_reason),
                            updated_at = NOW()
                        WHERE user_id = $1
                          AND recurring_anchor_id = $2
                          AND id <> $4
                          AND status IN ('pending', 'in_progress', 'snoozed', 'delegated')
                        RETURNING id
                        """,
                        user_id,
                        anchor_id,
                        args.reason,
                        row["id"],
                    )
                    cancelled_count += len(extra_rows)
                    series_cancelled = True

            await conn.execute(
                """
                INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken)
                VALUES ($1, $2, 'task_cancelled', $3, $4::jsonb)
                """,
                user_id,
                row["id"],
                args.reason or f"Отменено: {row['title']}",
                json.dumps(
                    {
                        "tool": "cancel_task",
                        "title": row["title"],
                        "category": row["category"],
                        "reason": args.reason,
                        "series_cancelled": series_cancelled,
                        "cancelled_count": cancelled_count,
                    },
                    ensure_ascii=False,
                ),
            )
            return {
                "status": "cancelled",
                "task_id": row["task_id_text"],
                "title": row["title"],
                "cancelled_at_iso": updated["cancelled_at"].isoformat(),
                "recurrence_rule": updated["recurrence_rule"],
                "already_terminal": False,
                "series_cancelled": series_cancelled,
                "cancelled_count": cancelled_count,
            }

    async def _project_recurring_schedules(
        self,
        conn: asyncpg.Connection,
        user_id: UUID,
        window_start: datetime,
        window_end: datetime,
        *,
        owner_timezone: ZoneInfo | None = None,
    ) -> list[dict[str, Any]]:
        anchors = await conn.fetch(
            """
            SELECT id::text AS id, title, category::text AS category, local_start_time,
                   duration_min, recurrence_rule, escalation_level::text AS escalation_level,
                   anchor_date, location
            FROM recurring_schedules
            WHERE user_id = $1 AND is_active = TRUE
            ORDER BY local_start_time ASC, id ASC
            """,
            user_id,
        )
        if not anchors:
            return []
        if owner_timezone is None:
            raw_tz = await conn.fetchval(
                "SELECT persona_payload#>>'{identity_summary,timezone}' FROM user_persona_state WHERE user_id = $1",
                user_id,
            )
            tz = resolve_timezone(raw_tz)
        else:
            tz = owner_timezone
        return _project_recurring_schedules_from_anchors(
            anchors,
            window_start=window_start,
            window_end=window_end,
            tz=tz,
        )

    async def ensure_recurring_tasks(
        self,
        user_id: UUID,
        *,
        conn: asyncpg.Connection | None = None,
        horizon_hours: int = 36,
        now_utc: datetime | None = None,
    ) -> int:
        """Materialize active recurring anchors into tasks_state_machine for upcoming horizon without duplicates."""
        anchor_utc = now_utc or datetime.now(timezone.utc)
        window_start = anchor_utc - timedelta(hours=2)
        window_end = anchor_utc + timedelta(hours=horizon_hours)
        async with nullcontext(conn) if conn is not None else self.pool.acquire() as active_conn:
            projected = await self._project_recurring_schedules(active_conn, user_id, window_start, window_end)
            if not projected:
                return 0
            created = 0
            for item in projected:
                inserted = await active_conn.fetchval(
                    """
                    INSERT INTO tasks_state_machine (
                        user_id, title, category, status, scheduled_at,
                        duration_min, escalation_level, delegatable_to_ai, recurrence_rule,
                        recurring_anchor_id, occurrence_date
                    )
                    SELECT $1::uuid, $2::varchar(255), $3::task_category, 'pending'::task_status, $4::timestamptz,
                           $5::int, $6::escalation_level, FALSE, $7::varchar(64),
                           $8::uuid, $9::date
                    WHERE NOT EXISTS (
                        SELECT 1 FROM tasks_state_machine
                        WHERE user_id = $1::uuid
                          AND (
                              (recurring_anchor_id = $8::uuid AND occurrence_date = $9::date)
                              OR (title = $2::varchar(255) AND scheduled_at = $4::timestamptz)
                          )
                    )
                    ON CONFLICT (user_id, recurring_anchor_id, occurrence_date)
                    WHERE recurring_anchor_id IS NOT NULL AND occurrence_date IS NOT NULL
                    DO NOTHING
                    RETURNING id::text
                    """,
                    user_id,
                    item["title"],
                    item["category"],
                    item["scheduled_at"],
                    item["duration_min"],
                    item["escalation_level"],
                    item["recurrence_rule"],
                    UUID(item["anchor_id"]),
                    item["scheduled_at"].date(),
                )
                if inserted:
                    created += 1
            return created

    async def list_recurring_anchors(self, user_id: UUID) -> list[dict[str, Any]]:
        """List weekly/recurring anchor templates owned by `user_id`."""
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                """
                SELECT id::text AS id, title, category::text AS category,
                       to_char(local_start_time, 'HH24:MI') AS local_start_hhmm,
                       duration_min, recurrence_rule, escalation_level::text AS escalation_level,
                       criticality, location, notes,
                       CASE WHEN anchor_date IS NOT NULL THEN to_char(anchor_date, 'YYYY-MM-DD') ELSE NULL END AS anchor_date,
                       is_active
                FROM recurring_schedules
                WHERE user_id = $1
                ORDER BY local_start_time ASC, title ASC
                """,
                user_id,
            )
        return [dict(r) for r in rows]

    async def seed_default_weekly_anchors(
        self,
        user_id: UUID,
        *,
        horizon_hours: int = 36,
    ) -> dict[str, Any]:
        """Idempotently seed demo owner's Mon-Thu university + Mon/Wed/Fri gym weekly anchors for `user_id`."""
        async with self.pool.acquire() as conn, conn.transaction():
            await conn.execute(
                "INSERT INTO user_persona_state (user_id) VALUES ($1) ON CONFLICT (user_id) DO NOTHING",
                user_id,
            )
            seeded = 0
            for anchor in DEFAULT_OWNER_WEEKLY_ANCHORS:
                row_id = await conn.fetchval(
                    """
                    INSERT INTO recurring_schedules (
                        user_id, title, category, local_start_time, duration_min,
                        recurrence_rule, escalation_level, criticality, location, notes
                    )
                    VALUES ($1, $2, $3::task_category, $4, $5, $6, $7::escalation_level, $8, $9, $10)
                    ON CONFLICT (user_id, title, local_start_time, recurrence_rule) DO NOTHING
                    RETURNING id::text
                    """,
                    user_id,
                    anchor["title"],
                    anchor["category"],
                    anchor["local_start_time"],
                    anchor["duration_min"],
                    anchor["recurrence_rule"],
                    anchor["escalation_level"],
                    anchor["criticality"],
                    anchor["location"],
                    anchor["notes"],
                )
                if row_id:
                    seeded += 1
            materialized = await self.ensure_recurring_tasks(user_id, conn=conn, horizon_hours=horizon_hours)
        anchors = await self.list_recurring_anchors(user_id)
        return {"seeded_count": seeded, "materialized_count": materialized, "anchors": anchors}

    async def get_briefing_snapshot(
        self,
        user_id: UUID,
        *,
        now_utc: datetime | None = None,
    ) -> dict[str, Any]:
        """Materialize upcoming recurring anchors and return active + delegatable tasks for proactive briefing."""
        anchor_utc = now_utc or datetime.now(timezone.utc)
        window_start = anchor_utc - timedelta(hours=2)
        window_end = anchor_utc + timedelta(hours=36)
        async with self.pool.acquire() as conn:
            await self.expire_missed_tasks(user_id, conn=conn, now_utc=anchor_utc)
            await self.ensure_recurring_tasks(user_id, conn=conn, horizon_hours=36, now_utc=anchor_utc)
            active_rows = await conn.fetch(
                """
                SELECT id::text AS id, title, category::text AS category, status::text AS status,
                       scheduled_at, deadline, duration_min, escalation_level::text AS escalation_level,
                       recurrence_rule, delegatable_to_ai,
                       (ai_worker_artifact_url IS NOT NULL) AS homework_ready
                FROM tasks_state_machine
                WHERE user_id = $1
                  AND timer_seconds IS NULL
                  AND status IN ('pending', 'in_progress', 'snoozed', 'delegated')
                  AND (
                    scheduled_at BETWEEN $2 AND $3
                    OR (deadline IS NOT NULL AND deadline > $4 AND deadline <= $3)
                  )
                ORDER BY scheduled_at ASC, id ASC
                """,
                user_id,
                window_start,
                window_end,
                anchor_utc,
            )
            delegation_rows = await conn.fetch(
                """
                SELECT id::text AS task_id, title, COALESCE(deadline, scheduled_at) AS due_at
                FROM tasks_state_machine
                WHERE user_id = $1
                  AND timer_seconds IS NULL
                  AND category = 'study_routine'
                  AND delegatable_to_ai = FALSE
                  AND ai_worker_artifact_url IS NULL
                  AND status IN ('pending', 'in_progress', 'snoozed')
                  AND COALESCE(deadline, scheduled_at) <= $2
                ORDER BY COALESCE(deadline, scheduled_at) ASC
                LIMIT 3
                """,
                user_id,
                anchor_utc + timedelta(hours=48),
            )
        return {
            "active_tasks": [dict(r) for r in active_rows],
            "delegation_candidates": [
                {"task_id": r["task_id"], "title": r["title"], "due_at": r["due_at"]}
                for r in delegation_rows
            ],
        }

    async def get_schedule_planning_snapshot(
        self,
        user_id: UUID,
        *,
        anchor_utc: datetime,
        horizon_hours: int = 72,
    ) -> dict[str, Any]:
        """Return active tasks + projected anchors near anchor, completed actual durations, and urgent delegatable items."""
        window_start = anchor_utc - timedelta(hours=6)
        window_end = anchor_utc + timedelta(hours=horizon_hours)
        async with self.pool.acquire() as conn:
            active_rows = await conn.fetch(
                """
                SELECT t.id::text AS id, t.title, t.category::text AS category, t.scheduled_at, t.duration_min,
                       COALESCE(t.location, rs.location) AS location
                FROM tasks_state_machine t
                LEFT JOIN recurring_schedules rs ON rs.id = t.recurring_anchor_id
                WHERE t.user_id = $1
                  AND t.timer_seconds IS NULL
                  AND t.status IN ('pending', 'in_progress', 'snoozed', 'delegated')
                  AND t.scheduled_at BETWEEN $2 AND $3
                ORDER BY t.scheduled_at ASC, t.id ASC
                """,
                user_id,
                window_start,
                window_end,
            )
            existing_rows = await conn.fetch(
                """
                SELECT title, scheduled_at
                FROM tasks_state_machine
                WHERE user_id = $1
                  AND timer_seconds IS NULL
                  AND scheduled_at BETWEEN $2 AND $3
                """,
                user_id,
                window_start,
                window_end,
            )
            projected = await self._project_recurring_schedules(conn, user_id, window_start, window_end)
            history_rows = await conn.fetch(
                """
                SELECT title, category::text AS category, actual_duration_min
                FROM tasks_state_machine
                WHERE user_id = $1
                  AND status = 'completed'
                  AND actual_duration_min IS NOT NULL
                ORDER BY completed_at DESC NULLS LAST
                LIMIT 50
                """,
                user_id,
            )
            delegation_rows = await conn.fetch(
                """
                SELECT id::text AS task_id, title, COALESCE(deadline, scheduled_at) AS due_at
                FROM tasks_state_machine
                WHERE user_id = $1
                  AND timer_seconds IS NULL
                  AND category = 'study_routine'
                  AND delegatable_to_ai = FALSE
                  AND ai_worker_artifact_url IS NULL
                  AND status IN ('pending', 'in_progress', 'snoozed')
                  AND COALESCE(deadline, scheduled_at) <= (NOW() + INTERVAL '48 hours')
                ORDER BY COALESCE(deadline, scheduled_at) ASC
                LIMIT 3
                """,
                user_id,
            )
        existing_keys = {
            (r["title"], r["scheduled_at"].astimezone(timezone.utc).replace(second=0, microsecond=0))
            for r in existing_rows
        }
        active_tasks = [dict(r) for r in active_rows]
        for proj in projected:
            key = (proj["title"], proj["scheduled_at"].astimezone(timezone.utc).replace(second=0, microsecond=0))
            if key not in existing_keys:
                active_tasks.append(proj)
        return {
            "active_tasks": active_tasks,
            "completed_history": [dict(r) for r in history_rows],
            "delegation_candidates": [
                {"task_id": r["task_id"], "title": r["title"], "due_at": r["due_at"]}
                for r in delegation_rows
            ],
        }

    async def upsert_study_material(
        self,
        user_id: UUID,
        *,
        subject_tag: str,
        title: str,
        content: str,
    ) -> dict[str, Any]:
        """Normalizes and upserts canonical study material for 95% Implicit Prefix Caching."""
        normalized_tag = normalize_material_header(subject_tag, field_name="subject_tag", max_len=100)
        normalized_title = normalize_material_header(title, field_name="title", max_len=255)
        canonical_content = canonicalize_study_material_content(content)
        token_estimate = max(1, (len(canonical_content) + 3) // 4)
        async with self.pool.acquire() as conn, conn.transaction():
            await conn.execute(
                "INSERT INTO user_persona_state (user_id) VALUES ($1) ON CONFLICT (user_id) DO NOTHING",
                user_id,
            )
            row = await conn.fetchrow(
                """
                INSERT INTO study_materials_registry (
                    user_id, subject_tag, title, canonical_prefix_content, token_estimate
                )
                VALUES ($1, $2, $3, $4, $5)
                ON CONFLICT (user_id, LOWER(BTRIM(subject_tag)), LOWER(BTRIM(title)))
                DO UPDATE SET
                    subject_tag = EXCLUDED.subject_tag,
                    title = EXCLUDED.title,
                    canonical_prefix_content = EXCLUDED.canonical_prefix_content,
                    token_estimate = EXCLUDED.token_estimate,
                    created_at = NOW()
                RETURNING
                    id::text AS id,
                    subject_tag,
                    title,
                    char_length(canonical_prefix_content) AS char_count,
                    token_estimate,
                    created_at
                """,
                user_id,
                normalized_tag,
                normalized_title,
                canonical_content,
                token_estimate,
            )
        return {
            "id": row["id"],
            "subject_tag": row["subject_tag"],
            "title": row["title"],
            "char_count": int(row["char_count"]),
            "token_estimate": int(row["token_estimate"]),
            "cache_eligible": int(row["token_estimate"]) >= IMPLICIT_CACHE_MIN_TOKENS,
            "created_at_iso": row["created_at"].isoformat(),
        }

    async def list_study_materials(self, user_id: UUID) -> list[dict[str, Any]]:
        """Lists stored study materials metadata for the authenticated user without full text payloads."""
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                """
                SELECT
                    id::text AS id,
                    subject_tag,
                    title,
                    char_length(canonical_prefix_content) AS char_count,
                    token_estimate,
                    created_at
                FROM study_materials_registry
                WHERE user_id = $1
                ORDER BY created_at DESC, id DESC
                """,
                user_id,
            )
        return [
            {
                "id": row["id"],
                "subject_tag": row["subject_tag"],
                "title": row["title"],
                "char_count": int(row["char_count"]),
                "token_estimate": int(row["token_estimate"]),
                "cache_eligible": int(row["token_estimate"]) >= IMPLICIT_CACHE_MIN_TOKENS,
                "created_at_iso": row["created_at"].isoformat(),
            }
            for row in rows
        ]

    async def fetch_study_material_prefix(
        self, user_id: UUID, topic: str, *, connection: asyncpg.Connection | None = None
    ) -> str:
        """Fetches canonical lecture/ticket text for 95% Implicit Caching on gemini-4-argon."""
        normalized_topic = " ".join(topic.split())
        async with (self.pool.acquire() if connection is None else nullcontext(connection)) as conn:
            content = await conn.fetchval(
                """
                SELECT canonical_prefix_content
                FROM study_materials_registry
                WHERE user_id = $1
                  AND BTRIM($2) <> ''
                  AND BTRIM(subject_tag) <> ''
                  AND (
                      LOWER(BTRIM(subject_tag)) = LOWER(BTRIM($2))
                      OR position(LOWER(BTRIM(subject_tag)) in LOWER(BTRIM($2))) > 0
                      OR position(LOWER(BTRIM($2)) in LOWER(BTRIM(subject_tag))) > 0
                  )
                ORDER BY
                  (LOWER(BTRIM(subject_tag)) = LOWER(BTRIM($2))) DESC,
                  char_length(BTRIM(subject_tag)) DESC,
                  created_at DESC
                LIMIT 1
                """,
                user_id,
                normalized_topic,
            )
            if content:
                return content
            return (
                f"Предмет: {topic}. Базовый конспект не загружен в реестр. "
                "Проводи тестирование по стандартной университетской программе (ключевые протоколы, архитектура, траблшутинг)."
            )

    async def search_episodic_memory(
        self,
        user_id: UUID,
        embedding: List[float],
        top_k: int,
        category_filter: Optional[str] = None,
    ) -> List[Dict[str, Any]]:
        """Filter semantic matches before the final limit, without a schema migration."""
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                """
                SELECT * FROM search_episodic_memory($1, $2::vector, $5::integer, 0.60)
                WHERE ($4::text IS NULL OR event_type = $4)
                ORDER BY similarity DESC
                LIMIT $3
                """,
                user_id,
                embedding,
                top_k,
                category_filter,
                # NULL removes the function's inner LIMIT so filtering cannot lose valid matches.
                top_k if category_filter is None else None,
            )
        return [dict(row) for row in rows]

    async def list_schedule_range(
        self,
        user_id: UUID,
        *,
        start_date: date,
        end_date: date,
        owner_timezone: ZoneInfo,
        include_routines: bool = True,
        include_completed: bool = False,
        category: str | None = None,
        limit: int = 60,
    ) -> list[dict[str, Any]]:
        """Lists tasks (and optionally projected recurring routines) across any date range up to 31 days."""
        day_names_ru = (
            "понедельник",
            "вторник",
            "среда",
            "четверг",
            "пятница",
            "суббота",
            "воскресенье",
        )
        clamped_end = min(end_date, start_date + timedelta(days=30))
        if clamped_end < start_date:
            raise ValueError("end_date must not precede start_date")
        clamped_limit = max(1, min(100, int(limit)))
        window_start = datetime.combine(start_date, time(0, 0), tzinfo=owner_timezone).astimezone(timezone.utc)
        window_end = datetime.combine(clamped_end + timedelta(days=1), time(0, 0), tzinfo=owner_timezone).astimezone(
            timezone.utc
        )
        statuses = (
            ("pending", "in_progress", "snoozed", "delegated", "completed")
            if include_completed
            else ("pending", "in_progress", "snoozed", "delegated")
        )
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT
                    COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'id', t.id::text,
                                'title', t.title,
                                'category', t.category::text,
                                'status', t.status::text,
                                'scheduled_at', t.scheduled_at,
                                'deadline', t.deadline,
                                'duration_min', t.duration_min,
                                'recurrence_rule', t.recurrence_rule,
                                'recurring_anchor_id', t.recurring_anchor_id,
                                'location', COALESCE(t.location, rs.location)
                            )
                            ORDER BY t.scheduled_at ASC, t.id ASC
                        )
                        FROM tasks_state_machine t
                        LEFT JOIN recurring_schedules rs ON rs.id = t.recurring_anchor_id
                        WHERE t.user_id = $1
                          AND t.timer_seconds IS NULL
                          AND t.scheduled_at >= $2
                          AND t.scheduled_at < $3
                          AND t.status::text = ANY($4::text[])
                          AND ($6::boolean OR (t.recurrence_rule IS NULL AND t.recurring_anchor_id IS NULL))
                          AND ($5::text IS NULL OR t.category::text = $5::text)
                    ), '[]'::jsonb) AS tasks,
                    CASE WHEN $6::boolean THEN COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'title', t.title,
                                'scheduled_at', t.scheduled_at
                            )
                        )
                        FROM tasks_state_machine t
                        WHERE t.user_id = $1
                          AND t.timer_seconds IS NULL
                          AND t.scheduled_at >= $2
                          AND t.scheduled_at < $3
                    ), '[]'::jsonb) ELSE '[]'::jsonb END AS existing_all,
                    CASE WHEN $6::boolean THEN COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'id', rs.id::text,
                                'title', rs.title,
                                'category', rs.category::text,
                                'local_start_time', rs.local_start_time,
                                'duration_min', rs.duration_min,
                                'recurrence_rule', rs.recurrence_rule,
                                'escalation_level', rs.escalation_level::text,
                                'anchor_date', rs.anchor_date,
                                'location', rs.location
                            )
                            ORDER BY rs.local_start_time ASC, rs.id ASC
                        )
                        FROM recurring_schedules rs
                        WHERE rs.user_id = $1 AND rs.is_active = TRUE
                    ), '[]'::jsonb) ELSE '[]'::jsonb END AS anchors
                """,
                user_id,
                window_start,
                window_end,
                list(statuses),
                category,
                bool(include_routines),
            )
        rows = self._decode_json_list(row["tasks"]) if row is not None else []
        if include_routines and row is not None:
            existing_all = self._decode_json_list(row["existing_all"])
            anchors = self._decode_json_list(row["anchors"])
            combined = _merge_projected_anchors(
                rows,
                existing_all,
                anchors,
                window_start=window_start,
                window_end=window_end,
                tz=owner_timezone,
                category=category,
            )
        else:
            combined = rows

        formatted: list[dict[str, Any]] = []
        for item in combined:
            sched_dt = _parse_dt(item["scheduled_at"])
            local_start = sched_dt.astimezone(owner_timezone)
            if not (start_date <= local_start.date() <= clamped_end):
                continue
            dur = int(item.get("duration_min") or 45)
            local_end = local_start + timedelta(minutes=dur)
            raw_dl = item.get("deadline")
            dl_iso = (
                _parse_dt(raw_dl).astimezone(owner_timezone).isoformat(timespec="minutes")
                if raw_dl is not None
                else None
            )
            loc = item.get("location")
            clean_loc = str(loc).strip() if isinstance(loc, str) and str(loc).strip() else None
            formatted.append(
                {
                    "task_id": str(item["id"]),
                    "title": str(item["title"]),
                    "category": str(item["category"]),
                    "status": str(item["status"]),
                    "date": local_start.date().isoformat(),
                    "day_of_week_ru": day_names_ru[local_start.weekday()],
                    "start_hhmm": local_start.strftime("%H:%M"),
                    "end_hhmm": local_end.strftime("%H:%M"),
                    "duration_min": dur,
                    "deadline_local_iso": dl_iso,
                    "location": clean_loc,
                    "is_routine": bool(item.get("recurrence_rule") or item.get("recurring_anchor_id")),
                    "recurrence_rule": item.get("recurrence_rule"),
                    "_sort_ts": local_start.timestamp(),
                }
            )
        formatted.sort(key=lambda entry: (entry["_sort_ts"], entry["task_id"]))
        for entry in formatted:
            entry.pop("_sort_ts", None)
        return formatted[:clamped_limit]

    async def append_episodic_log(
        self,
        user_id: UUID,
        event_type: str,
        raw_transcript: str,
        system_action: Dict[str, Any],
        embedding: Optional[List[float]] = None,
        task_id: Optional[str] = None,
    ) -> None:
        resolved_task_id: UUID | None = None
        if task_id:
            try:
                resolved_task_id = task_id if isinstance(task_id, UUID) else UUID(str(task_id))
            except ValueError:
                resolved_task_id = None
        async with self.pool.acquire() as conn:
            await conn.execute(
                """
                INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken, embedding)
                VALUES ($1, $2::uuid, $3, $4, $5::jsonb, $6::vector)
                """,
                user_id,
                resolved_task_id,
                event_type,
                raw_transcript,
                json.dumps(system_action, ensure_ascii=False),
                embedding,
            )

    @staticmethod
    def _serialize_idea_row(row: asyncpg.Record | dict[str, Any]) -> dict[str, Any]:
        return {
            "id": str(row["id"]),
            "title": row["title"],
            "body": row["body"] or "",
            "tag": row["tag"],
            "pinned": bool(row["pinned"]),
            "archived": bool(row["archived"]),
            "created_at_iso": row["created_at"].isoformat(),
            "updated_at_iso": row["updated_at"].isoformat(),
        }

    async def create_idea_record(
        self,
        user_id: UUID,
        *,
        title: str,
        body: str = "",
        tag: str | None = None,
        pinned: bool = False,
    ) -> dict[str, Any]:
        """Creates an idea entry scoped to the authenticated user."""
        clean_title = " ".join(title.split())
        if not clean_title:
            raise ValueError("title must not be empty")
        if len(clean_title) > 200:
            raise ValueError("title exceeds maximum length of 200 characters")
        clean_body = body.strip()
        if len(clean_body) > 8000:
            raise ValueError("body exceeds maximum length of 8000 characters")
        clean_tag: str | None = None
        if tag is not None:
            normalized_tag = " ".join(tag.split())
            if len(normalized_tag) > 64:
                raise ValueError("tag exceeds maximum length of 64 characters")
            clean_tag = normalized_tag or None

        async with self.pool.acquire() as conn, conn.transaction():
            await conn.execute(
                "INSERT INTO user_persona_state (user_id) VALUES ($1) ON CONFLICT (user_id) DO NOTHING",
                user_id,
            )
            row = await conn.fetchrow(
                """
                INSERT INTO ideas_inbox (user_id, title, body, tag, pinned)
                VALUES ($1, $2, $3, $4, $5)
                RETURNING id, title, body, tag, pinned, archived, created_at, updated_at
                """,
                user_id,
                clean_title,
                clean_body,
                clean_tag,
                bool(pinned),
            )
        return self._serialize_idea_row(row)

    async def list_ideas(
        self,
        user_id: UUID,
        *,
        include_archived: bool = True,
        query: str | None = None,
        tag: str | None = None,
        limit: int = 100,
    ) -> list[dict[str, Any]]:
        """Lists ideas belonging to the authenticated user, pinned first then newest."""
        filters = ["user_id = $1"]
        params: list[Any] = [user_id]
        if not include_archived:
            filters.append("archived = FALSE")
        if isinstance(tag, str) and tag.strip():
            params.append(" ".join(tag.split()))
            filters.append(f"LOWER(COALESCE(tag, '')) = LOWER(${len(params)})")
        if isinstance(query, str) and query.strip():
            escaped = query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            params.append(f"%{escaped}%")
            filters.append(f"(title ILIKE ${len(params)} ESCAPE '\\' OR body ILIKE ${len(params)} ESCAPE '\\')")
        params.append(max(1, min(200, int(limit))))
        where_clause = " AND ".join(filters)
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                f"""
                SELECT id, title, body, tag, pinned, archived, created_at, updated_at
                FROM ideas_inbox
                WHERE {where_clause}
                ORDER BY archived ASC, pinned DESC, updated_at DESC, id DESC
                LIMIT ${len(params)}
                """,
                *params,
            )
        return [self._serialize_idea_row(row) for row in rows]

    async def update_idea_record(
        self,
        user_id: UUID,
        idea_id: UUID,
        *,
        title: str | None = None,
        body: str | None = None,
        tag: str | None = None,
        clear_tag: bool = False,
        pinned: bool | None = None,
        archived: bool | None = None,
    ) -> dict[str, Any] | None:
        """Partially updates one owner-scoped idea; returns None if not found."""
        assignments: list[str] = []
        params: list[Any] = [idea_id, user_id]

        def add_param(column: str, value: Any) -> None:
            params.append(value)
            assignments.append(f"{column} = ${len(params)}")

        if title is not None:
            clean_title = " ".join(title.split())
            if not clean_title:
                raise ValueError("title must not be empty")
            if len(clean_title) > 200:
                raise ValueError("title exceeds maximum length of 200 characters")
            add_param("title", clean_title)
        if body is not None:
            clean_body = body.strip()
            if len(clean_body) > 8000:
                raise ValueError("body exceeds maximum length of 8000 characters")
            add_param("body", clean_body)
        if clear_tag:
            assignments.append("tag = NULL")
        elif tag is not None:
            clean_tag = " ".join(tag.split())
            if len(clean_tag) > 64:
                raise ValueError("tag exceeds maximum length of 64 characters")
            if clean_tag:
                add_param("tag", clean_tag)
            else:
                assignments.append("tag = NULL")
        if pinned is not None:
            add_param("pinned", bool(pinned))
        if archived is not None:
            add_param("archived", bool(archived))

        if not assignments:
            raise ValueError("At least one field to update is required")
        assignments.append("updated_at = NOW()")
        set_clause = ", ".join(assignments)

        async with self.pool.acquire() as conn, conn.transaction():
            row = await conn.fetchrow(
                f"""
                UPDATE ideas_inbox
                SET {set_clause}
                WHERE id = $1 AND user_id = $2
                RETURNING id, title, body, tag, pinned, archived, created_at, updated_at
                """,
                *params,
            )
        return self._serialize_idea_row(row) if row is not None else None

    async def delete_idea_record(self, user_id: UUID, idea_id: UUID) -> bool:
        """Deletes one owner-scoped idea; returns False if missing or owned by another user."""
        async with self.pool.acquire() as conn, conn.transaction():
            deleted_id = await conn.fetchval(
                "DELETE FROM ideas_inbox WHERE id = $1 AND user_id = $2 RETURNING id",
                idea_id,
                user_id,
            )
        return deleted_id is not None

    @staticmethod
    def _serialize_saved_place_row(row: asyncpg.Record | dict[str, Any]) -> dict[str, Any]:
        return {
            "id": str(row["id"]),
            "alias": row["alias"],
            "label": row["label"],
            "query_ja": row["query_ja"],
            "latitude": float(row["latitude"]),
            "longitude": float(row["longitude"]),
            "nearest_station": row["nearest_station"],
            "walk_to_station_min": int(row["walk_to_station_min"]) if row["walk_to_station_min"] is not None else None,
            "is_default_origin": bool(row["is_default_origin"]),
            "created_at_iso": row["created_at"].isoformat(),
            "updated_at_iso": row["updated_at"].isoformat(),
        }

    async def list_saved_places(self, user_id: UUID) -> list[dict[str, Any]]:
        """Lists frequent saved places for `user_id` (0 prompt tokens at rest)."""
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                """
                SELECT id, alias, label, query_ja, latitude, longitude,
                       nearest_station, walk_to_station_min, is_default_origin, created_at, updated_at
                FROM saved_places
                WHERE user_id = $1
                ORDER BY is_default_origin DESC, alias ASC
                """,
                user_id,
            )
        return [self._serialize_saved_place_row(row) for row in rows]

    async def upsert_saved_place(
        self,
        user_id: UUID,
        *,
        alias: str,
        label: str,
        latitude: float,
        longitude: float,
        query_ja: str | None = None,
        nearest_station: str | None = None,
        walk_to_station_min: int | None = None,
        is_default_origin: bool | None = None,
    ) -> dict[str, Any]:
        """Creates or updates an owner-scoped saved place; enforces single default origin."""
        clean_alias = " ".join(alias.strip().casefold().split())
        if not clean_alias:
            raise ValueError("alias must not be empty")
        if len(clean_alias) > 64:
            raise ValueError("alias exceeds 64 characters")
        clean_label = " ".join(label.strip().split())
        if not clean_label:
            raise ValueError("label must not be empty")
        clean_query_ja = " ".join(query_ja.strip().split())[:200] if isinstance(query_ja, str) and query_ja.strip() else None
        clean_station = nearest_station.strip().lower()[:32] if isinstance(nearest_station, str) and nearest_station.strip() else None
        default_flag = bool(is_default_origin) if is_default_origin is not None else clean_alias in {"дом", "home"}

        async with self.pool.acquire() as conn, conn.transaction():
            await conn.execute(
                "INSERT INTO user_persona_state (user_id) VALUES ($1) ON CONFLICT (user_id) DO NOTHING",
                user_id,
            )
            if default_flag:
                await conn.execute(
                    """
                    UPDATE saved_places
                    SET is_default_origin = FALSE
                    WHERE user_id = $1 AND alias <> $2 AND is_default_origin = TRUE
                    """,
                    user_id,
                    clean_alias,
                )
            row = await conn.fetchrow(
                """
                INSERT INTO saved_places (
                    user_id, alias, label, query_ja, latitude, longitude,
                    nearest_station, walk_to_station_min, is_default_origin
                )
                VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
                ON CONFLICT (user_id, alias) DO UPDATE SET
                    label = EXCLUDED.label,
                    query_ja = COALESCE(EXCLUDED.query_ja, saved_places.query_ja),
                    latitude = EXCLUDED.latitude,
                    longitude = EXCLUDED.longitude,
                    nearest_station = EXCLUDED.nearest_station,
                    walk_to_station_min = COALESCE(EXCLUDED.walk_to_station_min, saved_places.walk_to_station_min),
                    is_default_origin = EXCLUDED.is_default_origin,
                    updated_at = NOW()
                RETURNING id, alias, label, query_ja, latitude, longitude,
                          nearest_station, walk_to_station_min, is_default_origin, created_at, updated_at
                """,
                user_id,
                clean_alias,
                clean_label[:160],
                clean_query_ja,
                float(latitude),
                float(longitude),
                clean_station,
                int(walk_to_station_min) if walk_to_station_min is not None else None,
                default_flag,
            )
        return self._serialize_saved_place_row(row)

    async def delete_saved_place(
        self,
        user_id: UUID,
        *,
        place_id: UUID | None = None,
        alias: str | None = None,
    ) -> bool:
        """Deletes one owner-scoped saved place by UUID or alias."""
        if place_id is None and (not alias or not alias.strip()):
            raise ValueError("Provide place_id or alias")
        async with self.pool.acquire() as conn, conn.transaction():
            if place_id is not None:
                deleted_id = await conn.fetchval(
                    "DELETE FROM saved_places WHERE id = $1 AND user_id = $2 RETURNING id",
                    place_id,
                    user_id,
                )
            else:
                clean_alias = " ".join(alias.strip().casefold().split())
                deleted_id = await conn.fetchval(
                    "DELETE FROM saved_places WHERE user_id = $1 AND alias = $2 RETURNING id",
                    user_id,
                    clean_alias,
                )
        return deleted_id is not None

    async def get_cached_timetable(
        self,
        corridor_key: str,
        calendar_type: str,
        *,
        max_age_hours: int = 24,
    ) -> dict[str, Any] | None:
        """Returns cached departure list if present and younger than `max_age_hours`."""
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT departures_json, ride_minutes, source, fetched_at
                FROM transit_timetable_cache
                WHERE corridor_key = $1
                  AND calendar_type = $2
                  AND fetched_at >= NOW() - make_interval(hours => $3::int)
                """,
                corridor_key,
                calendar_type,
                max(1, int(max_age_hours)),
            )
        if not row:
            return None
        deps_raw = row["departures_json"]
        deps = json.loads(deps_raw) if isinstance(deps_raw, str) else list(deps_raw or [])
        return {
            "departures": [str(item) for item in deps],
            "ride_minutes": int(row["ride_minutes"]),
            "source": row["source"],
            "fetched_at": row["fetched_at"].isoformat(),
        }

    async def upsert_cached_timetable(
        self,
        corridor_key: str,
        calendar_type: str,
        *,
        departures: list[str],
        ride_minutes: int,
        source: str,
    ) -> None:
        """Upserts corridor timetable snapshot in PostgreSQL cache."""
        async with self.pool.acquire() as conn:
            await conn.execute(
                """
                INSERT INTO transit_timetable_cache (corridor_key, calendar_type, departures_json, ride_minutes, source, fetched_at)
                VALUES ($1, $2, $3::jsonb, $4, $5, NOW())
                ON CONFLICT (corridor_key, calendar_type) DO UPDATE SET
                    departures_json = EXCLUDED.departures_json,
                    ride_minutes = EXCLUDED.ride_minutes,
                    source = EXCLUDED.source,
                    fetched_at = NOW()
                """,
                corridor_key,
                calendar_type,
                json.dumps(list(departures), ensure_ascii=False),
                int(ride_minutes),
                source[:80],
            )

    @staticmethod
    def _serialize_usage_row(row: Any) -> dict[str, Any]:
        return {
            "id": str(row["id"]),
            "created_at": row["created_at"],
            "purpose": str(row["purpose"]),
            "endpoint": str(row["endpoint"]),
            "configured_model": str(row["configured_model"]),
            "reported_model": row["reported_model"],
            "modality": str(row["modality"]),
            "outcome": str(row["outcome"]),
            "latency_ms": int(row["latency_ms"]) if row["latency_ms"] is not None else None,
            "tools_invoked": list(row["tools_invoked"] or ()),
            "request_id": row["request_id"],
            "session_id": row["session_id"],
            "round_index": int(row["round_index"]),
            "input_tokens": int(row["input_tokens"]) if row["input_tokens"] is not None else None,
            "cached_tokens": int(row["cached_tokens"]) if row["cached_tokens"] is not None else None,
            "output_tokens": int(row["output_tokens"]) if row["output_tokens"] is not None else None,
            "estimated_cost_usd": float(row["estimated_cost_usd"]) if row["estimated_cost_usd"] is not None else None,
            "pricing_status": str(row["pricing_status"]),
            "price_version": str(row["price_version"]),
            "input_preview": row.get("input_preview"),
            "output_preview": row.get("output_preview"),
            "tool_details": row.get("tool_details") if isinstance(row.get("tool_details"), list) else json.loads(row.get("tool_details") or "[]") if isinstance(row.get("tool_details"), str) else [],
        }

    @staticmethod
    def _build_usage_where(
        user_id: UUID,
        start_utc: datetime,
        end_utc: datetime,
        *,
        model: str | None = None,
        purpose: str | None = None,
        outcome: str | None = None,
    ) -> tuple[str, list[Any]]:
        clauses = ["user_id = $1", "created_at >= $2", "created_at <= $3"]
        params: list[Any] = [user_id, start_utc, end_utc]
        if model and model.strip():
            params.append(model.strip())
            clauses.append(f"configured_model = ${len(params)}")
        if purpose and purpose.strip():
            params.append(purpose.strip())
            clauses.append(f"purpose = ${len(params)}")
        if outcome and outcome.strip():
            params.append(outcome.strip())
            clauses.append(f"outcome = ${len(params)}")
        return " AND ".join(clauses), params

    async def list_usage_events_in_range(
        self,
        user_id: UUID,
        *,
        start_utc: datetime,
        end_utc: datetime,
        model: str | None = None,
        purpose: str | None = None,
        outcome: str | None = None,
        max_rows: int = 5000,
    ) -> list[dict[str, Any]]:
        """Returns owner-scoped usage events within `[start_utc, end_utc]` for GCP-style analytics."""
        where_sql, params = self._build_usage_where(
            user_id, start_utc, end_utc, model=model, purpose=purpose, outcome=outcome
        )
        params.append(max(1, min(10000, int(max_rows))))
        limit_param = f"${len(params)}"
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                f"""
                SELECT id, created_at, purpose, endpoint, configured_model, reported_model,
                       modality, outcome, latency_ms, tools_invoked, request_id, session_id, round_index,
                       input_tokens, cached_tokens, output_tokens, estimated_cost_usd,
                       pricing_status, price_version, input_preview, output_preview, tool_details
                FROM llm_usage_events
                WHERE {where_sql}
                ORDER BY created_at DESC, id DESC
                LIMIT {limit_param}
                """,
                *params,
            )
        return [self._serialize_usage_row(row) for row in rows]

    async def list_usage_events_page(
        self,
        user_id: UUID,
        *,
        start_utc: datetime,
        end_utc: datetime,
        model: str | None = None,
        purpose: str | None = None,
        outcome: str | None = None,
        limit: int = 30,
        offset: int = 0,
    ) -> tuple[list[dict[str, Any]], int]:
        """Returns one paginated page of owner-scoped usage events and total match count."""
        where_sql, params = self._build_usage_where(
            user_id, start_utc, end_utc, model=model, purpose=purpose, outcome=outcome
        )
        safe_limit = max(1, min(100, int(limit)))
        safe_offset = max(0, int(offset))
        async with self.pool.acquire() as conn:
            total_count = int(
                await conn.fetchval(f"SELECT COUNT(*) FROM llm_usage_events WHERE {where_sql}", *params) or 0
            )
            page_params = [*params, safe_limit, safe_offset]
            rows = await conn.fetch(
                f"""
                SELECT id, created_at, purpose, endpoint, configured_model, reported_model,
                       modality, outcome, latency_ms, tools_invoked, request_id, session_id, round_index,
                       input_tokens, cached_tokens, output_tokens, estimated_cost_usd,
                       pricing_status, price_version, input_preview, output_preview, tool_details
                FROM llm_usage_events
                WHERE {where_sql}
                ORDER BY created_at DESC, id DESC
                LIMIT ${len(page_params) - 1} OFFSET ${len(page_params)}
                """,
                *page_params,
            )
        return [self._serialize_usage_row(row) for row in rows], total_count

    async def upsert_app_usage_buckets(
        self,
        user_id: UUID,
        buckets: list[dict[str, Any]],
    ) -> int:
        """Idempotently upsert hourly foreground/launch counters for the authenticated owner."""
        if not buckets:
            return 0
        from app.services.app_usage import truncate_utc_hour

        dedup: dict[tuple[datetime, str], tuple[str, str, int, int]] = {}
        for item in buckets:
            hour_utc = (
                item["bucket_start_utc"]
                if isinstance(item["bucket_start_utc"], datetime)
                else truncate_utc_hour(str(item["bucket_start_utc"]))
            )
            pkg = str(item["package_name"]).strip()[:160]
            label = str(item["app_label"]).strip()[:160] or pkg
            cat = str(item.get("category") or "other").strip()[:32] or "other"
            fg_ms = max(0, min(3_600_000, int(item.get("foreground_ms") or 0)))
            launches = max(0, min(5_000, int(item.get("launch_count") or 0)))
            if not pkg:
                continue
            key = (hour_utc, pkg)
            prev = dedup.get(key)
            if prev is None:
                dedup[key] = (label, cat, fg_ms, launches)
            else:
                dedup[key] = (label, cat, max(prev[2], fg_ms), max(prev[3], launches))

        records = [
            (user_id, hour_utc, pkg, val[0], val[1], val[2], val[3])
            for (hour_utc, pkg), val in dedup.items()
        ]
        if not records:
            return 0
        async with self.pool.acquire() as conn, conn.transaction():
            await conn.executemany(
                """
                INSERT INTO app_usage_hourly (
                    user_id, bucket_start_utc, package_name, app_label, category,
                    foreground_ms, launch_count, updated_at
                )
                VALUES ($1, $2, $3, $4, $5, $6, $7, NOW())
                ON CONFLICT (user_id, bucket_start_utc, package_name) DO UPDATE SET
                    app_label = EXCLUDED.app_label,
                    category = EXCLUDED.category,
                    foreground_ms = GREATEST(app_usage_hourly.foreground_ms, EXCLUDED.foreground_ms),
                    launch_count = GREATEST(app_usage_hourly.launch_count, EXCLUDED.launch_count),
                    updated_at = NOW()
                """,
                records,
            )
        return len(records)

    @staticmethod
    def _build_app_usage_where(
        user_id: UUID,
        start_utc: datetime,
        end_utc: datetime,
        *,
        package_name: str | None = None,
        category: str | None = None,
    ) -> tuple[str, list[Any]]:
        clauses = ["user_id = $1", "bucket_start_utc >= $2", "bucket_start_utc <= $3"]
        params: list[Any] = [user_id, start_utc, end_utc]
        if package_name and package_name.strip():
            params.append(package_name.strip())
            clauses.append(f"package_name = ${len(params)}")
        if category and category.strip():
            params.append(category.strip())
            clauses.append(f"category = ${len(params)}")
        return " AND ".join(clauses), params

    async def list_app_usage_in_range(
        self,
        user_id: UUID,
        *,
        start_utc: datetime,
        end_utc: datetime,
        package_name: str | None = None,
        category: str | None = None,
        max_rows: int = 10000,
    ) -> list[dict[str, Any]]:
        """Return hourly app-usage buckets scoped strictly to one user and time window."""
        where_sql, params = self._build_app_usage_where(
            user_id, start_utc, end_utc, package_name=package_name, category=category
        )
        params.append(max(1, min(20000, int(max_rows))))
        limit_param = f"${len(params)}"
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                f"""
                SELECT bucket_start_utc, package_name, app_label, category, foreground_ms, launch_count
                FROM app_usage_hourly
                WHERE {where_sql}
                ORDER BY bucket_start_utc ASC, package_name ASC
                LIMIT {limit_param}
                """,
                *params,
            )
        return [
            {
                "bucket_start_utc": row["bucket_start_utc"],
                "package_name": str(row["package_name"]),
                "app_label": str(row["app_label"]),
                "category": str(row["category"]),
                "foreground_ms": int(row["foreground_ms"]),
                "launch_count": int(row["launch_count"]),
            }
            for row in rows
        ]

    async def delete_all_app_usage(self, user_id: UUID) -> int:
        """Delete every stored app-usage row for this user when consent is revoked or data wiped."""
        async with self.pool.acquire() as conn:
            res = await conn.execute("DELETE FROM app_usage_hourly WHERE user_id = $1", user_id)
        try:
            return max(0, int(str(res).split()[-1]))
        except (ValueError, IndexError):
            return 0

    async def insert_client_diagnostic_event(
        self,
        user_id: UUID,
        *,
        source: str,
        level: str,
        code: str,
        message: str,
        details: str | None = None,
        device_info: str | None = None,
    ) -> int:
        """Persist a redacted Android client error/crash or diagnostic event in Postgres."""
        clean_source = (source or "android").strip()[:64] or "android"
        clean_level = level.lower().strip()
        if clean_level not in {"info", "warning", "error"}:
            clean_level = "error"
        clean_code = (code or "unknown").strip()[:64] or "unknown"
        clean_message = (redact_secrets(message.strip()) or "Ошибка клиента")[:1000]
        clean_details = (redact_secrets(details.strip()) or None) if details and details.strip() else None
        if clean_details is not None:
            clean_details = clean_details[:4000]
        clean_device = device_info.strip()[:256] if device_info and device_info.strip() else None

        async with self.pool.acquire() as conn:
            row_id = await conn.fetchval(
                """
                INSERT INTO client_diagnostic_events (
                    user_id, source, level, code, message, details, device_info
                )
                VALUES ($1, $2, $3, $4, $5, $6, $7)
                RETURNING id
                """,
                user_id,
                clean_source,
                clean_level,
                clean_code,
                clean_message,
                clean_details,
                clean_device,
            )
        return int(row_id or 0)

    async def list_client_diagnostic_events(
        self,
        user_id: UUID | None = None,
        *,
        level: str | None = None,
        since_utc: datetime | None = None,
        limit: int = 100,
    ) -> list[dict[str, Any]]:
        """List persisted client diagnostic/crash events ordered newest-first."""
        clauses: list[str] = []
        params: list[Any] = []
        if user_id is not None:
            params.append(user_id)
            clauses.append(f"user_id = ${len(params)}")
        if level is not None and level.lower() in {"info", "warning", "error"}:
            params.append(level.lower())
            clauses.append(f"level = ${len(params)}")
        if since_utc is not None:
            params.append(since_utc)
            clauses.append(f"created_at >= ${len(params)}")
        where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
        params.append(max(1, min(500, int(limit))))
        limit_param = f"${len(params)}"
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                f"""
                SELECT id, user_id::text AS user_id, source, level, code, message, details, device_info, created_at
                FROM client_diagnostic_events
                {where_sql}
                ORDER BY created_at DESC, id DESC
                LIMIT {limit_param}
                """,
                *params,
            )
        return [
            {
                "id": int(row["id"]),
                "user_id": str(row["user_id"]),
                "source": str(row["source"]),
                "level": str(row["level"]),
                "code": str(row["code"]),
                "message": str(row["message"]),
                "details": str(row["details"]) if row["details"] is not None else None,
                "device_info": str(row["device_info"]) if row["device_info"] is not None else None,
                "created_at_iso": (
                    row["created_at"].astimezone(timezone.utc).isoformat()
                    if hasattr(row["created_at"], "astimezone")
                    else str(row["created_at"])
                ),
            }
            for row in rows
        ]

    async def count_client_diagnostic_events_by_level(
        self,
        user_id: UUID,
        *,
        since_utc: datetime | None = None,
    ) -> dict[str, int]:
        """Count stored client diagnostic events grouped by severity level for one user."""
        clauses = ["user_id = $1"]
        params: list[Any] = [user_id]
        if since_utc is not None:
            params.append(since_utc)
            clauses.append(f"created_at >= ${len(params)}")
        where_sql = " AND ".join(clauses)
        counts = {"error": 0, "warning": 0, "info": 0}
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                f"""
                SELECT level, COUNT(*) AS cnt
                FROM client_diagnostic_events
                WHERE {where_sql}
                GROUP BY level
                """,
                *params,
            )
        for row in rows:
            lvl = str(row["level"]).lower()
            if lvl in counts:
                counts[lvl] = int(row["cnt"])
        return counts

    @staticmethod
    def _serialize_finance_settings_row(row: asyncpg.Record | dict[str, Any] | None, user_id: UUID) -> dict[str, Any]:
        if row is None:
            return {
                "user_id": str(user_id),
                "base_currency": "JPY",
                "monthly_spending_limit": None,
                "nightly_advice_enabled": False,
            }
        raw_limit = row["monthly_spending_limit"]
        return {
            "user_id": str(row["user_id"]),
            "base_currency": str(row["base_currency"]),
            "monthly_spending_limit": float(raw_limit) if raw_limit is not None else None,
            "nightly_advice_enabled": bool(row["nightly_advice_enabled"]),
        }

    @staticmethod
    def _serialize_finance_tx_row(row: asyncpg.Record | dict[str, Any]) -> dict[str, Any]:
        return {
            "id": str(row["id"]),
            "user_id": str(row["user_id"]),
            "kind": str(row["kind"]),
            "category": str(row["category"]),
            "title": str(row["title"]),
            "amount": float(row["amount"]),
            "currency": str(row["currency"]),
            "base_amount": float(row["base_amount"]),
            "base_currency": str(row["base_currency"]),
            "fx_rate": float(row["fx_rate"]),
            "fx_source": str(row["fx_source"]),
            "note": str(row["note"] or ""),
            "source": str(row["source"]),
            "occurred_at": row["occurred_at"],
            "created_at": row["created_at"],
            "updated_at": row["updated_at"],
        }

    async def get_finance_settings(self, user_id: UUID) -> dict[str, Any]:
        """Returns persisted wallet preferences or safe defaults without modifying DB."""
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT user_id, base_currency, monthly_spending_limit, nightly_advice_enabled
                FROM finance_settings
                WHERE user_id = $1
                """,
                user_id,
            )
        return self._serialize_finance_settings_row(row, user_id)

    async def upsert_finance_settings(
        self,
        user_id: UUID,
        *,
        base_currency: str | None = None,
        monthly_spending_limit: float | None = None,
        clear_monthly_limit: bool = False,
        nightly_advice_enabled: bool | None = None,
    ) -> dict[str, Any]:
        """Creates or updates wallet settings scoped to `user_id`."""
        async with self.pool.acquire() as conn, conn.transaction():
            await conn.execute(
                "INSERT INTO user_persona_state (user_id) VALUES ($1) ON CONFLICT (user_id) DO NOTHING",
                user_id,
            )
            current = await conn.fetchrow(
                """
                SELECT user_id, base_currency, monthly_spending_limit, nightly_advice_enabled
                FROM finance_settings
                WHERE user_id = $1
                FOR UPDATE
                """,
                user_id,
            )
            next_currency = (
                base_currency.strip().upper()
                if isinstance(base_currency, str) and base_currency.strip()
                else (str(current["base_currency"]) if current is not None else "JPY")
            )
            if clear_monthly_limit:
                next_limit = None
            elif monthly_spending_limit is not None:
                if monthly_spending_limit <= 0:
                    raise ValueError("monthly_spending_limit must be > 0")
                next_limit = round(float(monthly_spending_limit), 2)
            else:
                next_limit = (
                    float(current["monthly_spending_limit"])
                    if current is not None and current["monthly_spending_limit"] is not None
                    else None
                )
            next_advice = (
                bool(nightly_advice_enabled)
                if nightly_advice_enabled is not None
                else (bool(current["nightly_advice_enabled"]) if current is not None else False)
            )
            row = await conn.fetchrow(
                """
                INSERT INTO finance_settings (user_id, base_currency, monthly_spending_limit, nightly_advice_enabled)
                VALUES ($1, $2, $3, $4)
                ON CONFLICT (user_id) DO UPDATE SET
                    base_currency = EXCLUDED.base_currency,
                    monthly_spending_limit = EXCLUDED.monthly_spending_limit,
                    nightly_advice_enabled = EXCLUDED.nightly_advice_enabled,
                    updated_at = NOW()
                RETURNING user_id, base_currency, monthly_spending_limit, nightly_advice_enabled
                """,
                user_id,
                next_currency,
                next_limit,
                next_advice,
            )
        return self._serialize_finance_settings_row(row, user_id)

    async def get_fx_rates(self, base_currency: str) -> dict[str, Any] | None:
        """Reads cached daily FX map for `base_currency` if stored."""
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT base_currency, rates_json, provider, fetched_at
                FROM finance_fx_rates
                WHERE base_currency = $1
                """,
                base_currency.strip().upper(),
            )
        if row is None:
            return None
        rates_raw = row["rates_json"]
        rates = json.loads(rates_raw) if isinstance(rates_raw, str) else rates_raw
        return {
            "base_currency": str(row["base_currency"]),
            "rates_json": rates if isinstance(rates, dict) else {},
            "provider": str(row["provider"]),
            "fetched_at": row["fetched_at"],
        }

    async def upsert_fx_rates(self, base_currency: str, rates: dict[str, float], provider: str) -> None:
        """Persists fetched FX rates for 24h DB reuse."""
        async with self.pool.acquire() as conn, conn.transaction():
            await conn.execute(
                """
                INSERT INTO finance_fx_rates (base_currency, rates_json, provider, fetched_at)
                VALUES ($1, $2::jsonb, $3, NOW())
                ON CONFLICT (base_currency) DO UPDATE SET
                    rates_json = EXCLUDED.rates_json,
                    provider = EXCLUDED.provider,
                    fetched_at = NOW()
                """,
                base_currency.strip().upper(),
                json.dumps(rates, ensure_ascii=False),
                provider[:64],
            )

    async def create_finance_transaction(
        self,
        user_id: UUID,
        *,
        kind: str,
        category: str,
        title: str,
        amount: float,
        currency: str,
        base_amount: float,
        base_currency: str,
        fx_rate: float,
        fx_source: str,
        note: str = "",
        source: str = "assistant",
        occurred_at: datetime | None = None,
    ) -> dict[str, Any]:
        """Inserts a finance transaction strictly scoped to `user_id`."""
        clean_title = " ".join(title.split())[:160]
        if not clean_title:
            raise ValueError("title must not be empty")
        if amount <= 0 or base_amount <= 0 or fx_rate <= 0:
            raise ValueError("amounts and fx_rate must be positive")
        when = occurred_at or datetime.now(timezone.utc)
        async with self.pool.acquire() as conn, conn.transaction():
            await conn.execute(
                "INSERT INTO user_persona_state (user_id) VALUES ($1) ON CONFLICT (user_id) DO NOTHING",
                user_id,
            )
            row = await conn.fetchrow(
                """
                INSERT INTO finance_transactions (
                    user_id, kind, category, title, amount, currency,
                    base_amount, base_currency, fx_rate, fx_source, note, source, occurred_at
                )
                VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13)
                RETURNING id, user_id, kind, category, title, amount, currency,
                          base_amount, base_currency, fx_rate, fx_source, note, source,
                          occurred_at, created_at, updated_at
                """,
                user_id,
                kind,
                category,
                clean_title,
                round(float(amount), 2),
                currency.strip().upper()[:8],
                round(float(base_amount), 2),
                base_currency.strip().upper()[:8],
                float(fx_rate),
                fx_source[:64],
                note.strip()[:1000],
                source,
                when,
            )
        return self._serialize_finance_tx_row(row)

    async def list_finance_transactions(
        self,
        user_id: UUID,
        *,
        start_utc: datetime,
        end_utc: datetime,
        limit: int = 200,
    ) -> list[dict[str, Any]]:
        """Lists owner finance transactions inside `[start_utc, end_utc)` ordered newest first."""
        capped = max(1, min(500, int(limit)))
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                """
                SELECT id, user_id, kind, category, title, amount, currency,
                       base_amount, base_currency, fx_rate, fx_source, note, source,
                       occurred_at, created_at, updated_at
                FROM finance_transactions
                WHERE user_id = $1 AND occurred_at >= $2 AND occurred_at < $3
                ORDER BY occurred_at DESC, id DESC
                LIMIT $4
                """,
                user_id,
                start_utc,
                end_utc,
                capped,
            )
        return [self._serialize_finance_tx_row(row) for row in rows]

    async def get_latest_finance_transaction(
        self,
        user_id: UUID,
        *,
        within_hours: int = 48,
    ) -> dict[str, Any] | None:
        """Returns the most recent transaction created by `user_id` within `within_hours`."""
        since = datetime.now(timezone.utc) - timedelta(hours=max(1, within_hours))
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT id, user_id, kind, category, title, amount, currency,
                       base_amount, base_currency, fx_rate, fx_source, note, source,
                       occurred_at, created_at, updated_at
                FROM finance_transactions
                WHERE user_id = $1 AND created_at >= $2
                ORDER BY created_at DESC, id DESC
                LIMIT 1
                """,
                user_id,
                since,
            )
        return self._serialize_finance_tx_row(row) if row is not None else None

    async def get_finance_transaction(self, user_id: UUID, tx_id: UUID) -> dict[str, Any] | None:
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT id, user_id, kind, category, title, amount, currency,
                       base_amount, base_currency, fx_rate, fx_source, note, source,
                       occurred_at, created_at, updated_at
                FROM finance_transactions
                WHERE id = $1 AND user_id = $2
                """,
                tx_id,
                user_id,
            )
        return self._serialize_finance_tx_row(row) if row is not None else None

    async def update_finance_transaction(
        self,
        user_id: UUID,
        tx_id: UUID,
        *,
        kind: str | None = None,
        category: str | None = None,
        title: str | None = None,
        amount: float | None = None,
        currency: str | None = None,
        base_amount: float | None = None,
        base_currency: str | None = None,
        fx_rate: float | None = None,
        fx_source: str | None = None,
        note: str | None = None,
        occurred_at: datetime | None = None,
    ) -> dict[str, Any] | None:
        """Updates mutable fields on an owner-scoped transaction."""
        assignments: list[str] = []
        params: list[Any] = [tx_id, user_id]

        def add_param(col: str, val: Any) -> None:
            params.append(val)
            assignments.append(f"{col} = ${len(params)}")

        if kind is not None:
            add_param("kind", kind)
        if category is not None:
            add_param("category", category)
        if title is not None:
            clean_title = " ".join(title.split())[:160]
            if not clean_title:
                raise ValueError("title must not be empty")
            add_param("title", clean_title)
        if amount is not None:
            if amount <= 0:
                raise ValueError("amount must be > 0")
            add_param("amount", round(float(amount), 2))
        if currency is not None:
            add_param("currency", currency.strip().upper()[:8])
        if base_amount is not None:
            if base_amount <= 0:
                raise ValueError("base_amount must be > 0")
            add_param("base_amount", round(float(base_amount), 2))
        if base_currency is not None:
            add_param("base_currency", base_currency.strip().upper()[:8])
        if fx_rate is not None:
            if fx_rate <= 0:
                raise ValueError("fx_rate must be > 0")
            add_param("fx_rate", float(fx_rate))
        if fx_source is not None:
            add_param("fx_source", fx_source[:64])
        if note is not None:
            add_param("note", note.strip()[:1000])
        if occurred_at is not None:
            add_param("occurred_at", occurred_at)

        if not assignments:
            raise ValueError("At least one field to update is required")
        assignments.append("updated_at = NOW()")
        set_sql = ", ".join(assignments)
        async with self.pool.acquire() as conn, conn.transaction():
            row = await conn.fetchrow(
                f"""
                UPDATE finance_transactions
                SET {set_sql}
                WHERE id = $1 AND user_id = $2
                RETURNING id, user_id, kind, category, title, amount, currency,
                          base_amount, base_currency, fx_rate, fx_source, note, source,
                          occurred_at, created_at, updated_at
                """,
                *params,
            )
        return self._serialize_finance_tx_row(row) if row is not None else None

    async def delete_finance_transaction(self, user_id: UUID, tx_id: UUID) -> dict[str, Any] | None:
        """Deletes an owner-scoped transaction and returns the deleted payload if present."""
        async with self.pool.acquire() as conn, conn.transaction():
            row = await conn.fetchrow(
                """
                DELETE FROM finance_transactions
                WHERE id = $1 AND user_id = $2
                RETURNING id, user_id, kind, category, title, amount, currency,
                          base_amount, base_currency, fx_rate, fx_source, note, source,
                          occurred_at, created_at, updated_at
                """,
                tx_id,
                user_id,
            )
        return self._serialize_finance_tx_row(row) if row is not None else None

    async def reconvert_user_transactions_to_base(
        self,
        user_id: UUID,
        *,
        new_base_currency: str,
        convert_fn: Callable[[float, str, str], Awaitable[tuple[float, float, str]]],
    ) -> int:
        """Re-computes `base_amount` for stored transactions after switching the wallet base currency."""
        target = new_base_currency.strip().upper()[:8]
        async with self.pool.acquire() as conn:
            rows = await conn.fetch(
                """
                SELECT id, amount, currency
                FROM finance_transactions
                WHERE user_id = $1 AND base_currency <> $2
                """,
                user_id,
                target,
            )
        updates: list[tuple[UUID, float, float, str]] = []
        for row in rows:
            base_amt, rate, src = await convert_fn(float(row["amount"]), str(row["currency"]), target)
            updates.append((row["id"], round(float(base_amt), 2), float(rate), src[:64]))
        if not updates:
            return 0
        async with self.pool.acquire() as conn, conn.transaction():
            await conn.executemany(
                """
                UPDATE finance_transactions
                SET base_amount = $3,
                    base_currency = $4,
                    fx_rate = $5,
                    fx_source = $6,
                    updated_at = NOW()
                WHERE id = $1 AND user_id = $2
                """,
                [(tx_id, user_id, base_amt, target, rate, src) for tx_id, base_amt, rate, src in updates],
            )
        return len(updates)



