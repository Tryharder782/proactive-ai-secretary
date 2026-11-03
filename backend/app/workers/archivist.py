import json
from typing import Any, Dict
from uuid import UUID

from app.prompts import (
    NIGHTLY_ARCHIVIST_SYSTEM_PROMPT,
)
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.services.llm import create_interaction

# =============================================================================
# 5. BACKGROUND WORKERS ("ХАЛТУРА" HOMEWORK DRAFTER & NIGHTLY ARCHIVIST)
# =============================================================================


async def run_nightly_archivist_consolidation(user_id: UUID, *, state: AppState) -> Dict[str, Any]:
    """
    Nightly 03:00 AM cron job powered by `gemini-3.6-flash-lite` ($0.25/1M tokens).
    Reads unconsolidated `episodic_logs` + `tasks_state_machine` stats from the last 24h,
    updates Layer 1 `user_persona_state`, and marks logs as consolidated.
    """
    async with state.db_pool.acquire() as conn:
        persona_row = await conn.fetchval("SELECT persona_payload FROM user_persona_state WHERE user_id = $1", user_id)
        logs_rows = await conn.fetch(
            """
            SELECT id, event_type, raw_transcript, system_action_taken, created_at
            FROM episodic_logs
            WHERE user_id = $1 AND consolidated_by_archivist = FALSE
            ORDER BY created_at ASC
            LIMIT 100
            """,
            user_id,
        )
        task_stats = await conn.fetch(
            """
            SELECT title, category, status, snooze_count, excuse_history
            FROM tasks_state_machine
            WHERE user_id = $1 AND updated_at >= (NOW() - INTERVAL '24 hours')
            """,
            user_id,
        )

        if not logs_rows and not task_stats:
            return {"status": "skipped_no_activity"}

        daily_digest = {
            "current_persona": json.loads(persona_row) if isinstance(persona_row, str) else persona_row,
            "tasks_last_24h": [dict(r) for r in task_stats],
            "episodic_events": [
                {
                    "type": r["event_type"],
                    "transcript": r["raw_transcript"],
                    "action": r["system_action_taken"],
                    "at": r["created_at"].isoformat(),
                }
                for r in logs_rows
            ],
        }

        # Invoke `gemini-3.6-flash-lite` via Interactions API with structured JSON output
        interaction = await create_interaction(
            state.genai_client,
            model=state.settings.model_archivist_lite,
            system_instruction=NIGHTLY_ARCHIVIST_SYSTEM_PROMPT,
            input=json.dumps(daily_digest, ensure_ascii=False, default=str),
            generation_config={"temperature": 0.2},
            response_format={
                "type": "text",
                "mime_type": "application/json",
                "schema": UserPersonaState.model_json_schema(),
            },
        )

        updated_persona = UserPersonaState.model_validate_json(interaction.output_text)

        async with conn.transaction():
            await conn.execute(
                """
                UPDATE user_persona_state
                SET persona_payload = $1::jsonb
                WHERE user_id = $2
                """,
                updated_persona.model_dump_json(),
                user_id,
            )
            log_ids = [r["id"] for r in logs_rows]
            if log_ids:
                await conn.execute(
                    "UPDATE episodic_logs SET consolidated_by_archivist = TRUE WHERE id = ANY($1::uuid[])",
                    log_ids,
                )

        return {
            "status": "consolidated",
            "logs_processed": len(logs_rows),
            "new_resistance_level": updated_persona.current_resistance_level,
        }
