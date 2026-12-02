import asyncio
import json
from datetime import date, datetime, time, timedelta, timezone
from typing import Any, Dict
from uuid import UUID
from zoneinfo import ZoneInfo

from app.prompts import (
    NIGHTLY_ARCHIVIST_SYSTEM_PROMPT,
)
from app.runtime import AppState
from app.schemas.persona import UserPersonaState, resolve_timezone
from app.services.llm import create_interaction

# =============================================================================
# 5. BACKGROUND WORKERS ("ХАЛТУРА" HOMEWORK DRAFTER & NIGHTLY ARCHIVIST)
# =============================================================================


def latest_run_date(now: datetime, zone: ZoneInfo) -> date:
    local = now.astimezone(zone)
    return local.date() if local.hour >= 3 else local.date() - timedelta(days=1)


def daily_window(run_date: date, zone: ZoneInfo) -> tuple[datetime, datetime]:
    """Use local calendar boundaries so DST days can contain 23 or 25 hours."""
    return (
        datetime.combine(run_date - timedelta(days=1), time(3), zone).astimezone(timezone.utc),
        datetime.combine(run_date, time(3), zone).astimezone(timezone.utc),
    )


async def run_nightly_archivist_consolidation(
    user_id: UUID,
    *,
    state: AppState,
    run_date: date | None = None,
) -> Dict[str, Any]:
    """
    Nightly 03:00 AM cron job powered by the configured lightweight model.
    Reads unconsolidated `episodic_logs` + task stats for the preceding local 03:00-to-03:00 window,
    updates Layer 1 `user_persona_state`, and marks logs as consolidated.
    """
    now = datetime.now(timezone.utc)
    fallback_zone = resolve_timezone(state.settings.archivist_timezone)
    async with asyncio.timeout(state.settings.archivist_timeout_seconds):
        return await _consolidate_day(
            user_id,
            state=state,
            run_date=run_date,
            now=now,
            fallback_zone=fallback_zone,
        )


async def _consolidate_day(
    user_id: UUID,
    *,
    state: AppState,
    run_date: date | None,
    now: datetime,
    fallback_zone: ZoneInfo,
) -> Dict[str, Any]:
    initial_day = run_date or latest_run_date(now, fallback_zone)
    async with state.db_pool.acquire() as conn, conn.transaction():
        locked = await conn.fetchval(
            "SELECT pg_try_advisory_xact_lock(hashtextextended('nightly-archivist:' || $1::text, 0))",
            str(user_id),
        )
        if not locked:
            return {"status": "skipped_running"}
        if await conn.fetchval(
            "SELECT EXISTS(SELECT 1 FROM archivist_runs WHERE user_id=$1 AND run_date=$2)", user_id, initial_day
        ):
            return {"status": "skipped_already_processed"}
        persona_row = await conn.fetchval("SELECT persona_payload FROM user_persona_state WHERE user_id = $1", user_id)
        if persona_row is None:
            return {"status": "skipped_missing_user"}
        current_persona = json.loads(persona_row) if isinstance(persona_row, str) else persona_row
        persona_tz = (
            current_persona.get("identity_summary", {}).get("timezone")
            if isinstance(current_persona, dict) and isinstance(current_persona.get("identity_summary"), dict)
            else None
        )
        zone = resolve_timezone(persona_tz, fallback_zone.key)
        effective_day = run_date or latest_run_date(now, zone)
        if effective_day != initial_day and await conn.fetchval(
            "SELECT EXISTS(SELECT 1 FROM archivist_runs WHERE user_id=$1 AND run_date=$2)", user_id, effective_day
        ):
            return {"status": "skipped_already_processed"}
        start, cutoff = daily_window(effective_day, zone)
        logs_rows = await conn.fetch(
            """
            SELECT id, event_type, raw_transcript, system_action_taken, created_at
            FROM episodic_logs
            WHERE user_id = $1 AND consolidated_by_archivist = FALSE AND created_at < $2
            ORDER BY created_at ASC, id ASC
            LIMIT 100
            """,
            user_id,
            cutoff,
        )
        task_stats = await conn.fetch(
            """
            SELECT title, category, status, duration_min, actual_duration_min, recurrence_rule, snooze_count, excuse_history
            FROM tasks_state_machine
            WHERE user_id = $1 AND updated_at >= $2 AND updated_at < $3
            """,
            user_id,
            start,
            cutoff,
        )

        if not logs_rows and not task_stats:
            result = {"status": "skipped_no_activity"}
            await conn.execute(
                "INSERT INTO archivist_runs(user_id,run_date,result) VALUES($1,$2,$3::jsonb)",
                user_id,
                effective_day,
                json.dumps(result),
            )
            return result

        daily_digest = {
            "current_persona": current_persona,
            "tasks_last_24h": [dict(r) for r in task_stats],
            "episodic_events": [
                {
                    "type": r["event_type"],
                    "transcript": r["raw_transcript"],
                    "action": r["system_action_taken"],
                    "at": r["created_at"].astimezone(zone).isoformat(),
                }
                for r in logs_rows
            ],
        }

        # Invoke the configured lightweight model via Interactions API with structured JSON output
        interaction = await create_interaction(
            state.genai_client,
            usage_context={
                "state": state,
                "user_id": user_id,
                "purpose": "archivist",
                "endpoint": "worker:archivist",
                "modality": "text",
                "request_id": effective_day.isoformat(),
                "input_preview": f"Ночной разбор {effective_day.isoformat()} ({len(logs_rows)} событий, {len(task_stats)} задач)",
                "output_preview_override": "Профиль обновлён",
            },
            model=state.settings.model_archivist_lite,
            system_instruction=NIGHTLY_ARCHIVIST_SYSTEM_PROMPT,
            input=json.dumps(daily_digest, ensure_ascii=False, default=str),
            generation_config={"thinking_level": "medium", "temperature": 0.2},
            response_format={
                "type": "text",
                "mime_type": "application/json",
                "schema": UserPersonaState.model_json_schema(),
            },
        )

        updated_persona = UserPersonaState.model_validate_json(interaction.output_text)

        updated = await conn.execute(
            """
                UPDATE user_persona_state
                SET persona_payload = $1::jsonb
                WHERE user_id = $2 AND persona_payload = $3::jsonb
                """,
            updated_persona.model_dump_json(),
            user_id,
            json.dumps(daily_digest["current_persona"], ensure_ascii=False),
        )
        if updated != "UPDATE 1":
            return {"status": "skipped_persona_changed"}
        log_ids = [r["id"] for r in logs_rows]
        if log_ids:
            await conn.execute(
                "UPDATE episodic_logs SET consolidated_by_archivist = TRUE WHERE id = ANY($1::uuid[])",
                log_ids,
            )

        result = {
            "status": "consolidated",
            "logs_processed": len(logs_rows),
            "new_resistance_level": updated_persona.current_resistance_level,
        }
        await conn.execute(
            "INSERT INTO archivist_runs(user_id,run_date,result) VALUES($1,$2,$3::jsonb)",
            user_id,
            effective_day,
            json.dumps(result),
        )
        return result
