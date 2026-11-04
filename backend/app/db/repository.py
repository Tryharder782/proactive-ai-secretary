import json
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional
from uuid import UUID

import asyncpg

from app.schemas.persona import UserPersonaState
from app.schemas.tools import (
    CreateTaskArgs,
    RescheduleTaskArgs,
)

# =============================================================================
# 3. DATABASE REPOSITORY LAYER (3-Layer Memory Operations)
# =============================================================================


class MemoryRepository:
    def __init__(self, pool: asyncpg.Pool):
        self.pool = pool

    async def owns_interaction(self, user_id: UUID, interaction_id: str) -> bool:
        async with self.pool.acquire() as conn:
            return await conn.fetchval(
                "SELECT EXISTS(SELECT 1 FROM orchestrator_sessions WHERE user_id=$1 AND interaction_id=$2 AND expires_at > NOW())",
                user_id,
                interaction_id,
            )

    async def record_interaction(self, user_id: UUID, interaction_id: str) -> None:
        async with self.pool.acquire() as conn:
            await conn.execute(
                "INSERT INTO orchestrator_sessions(interaction_id,user_id) VALUES($1,$2) ON CONFLICT (interaction_id) DO NOTHING",
                interaction_id,
                user_id,
            )

    async def get_persona_and_active_slice(self, user_id: UUID) -> tuple[UserPersonaState, str]:
        """Fetches Layer 1 (Persona) and Layer 2 (36-hour compact task slice) in a single round-trip."""
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT
                    p.persona_payload,
                    get_active_tasks_slice(p.user_id, NOW()) AS active_slice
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

            persona_dict = (
                json.loads(row["persona_payload"])
                if isinstance(row["persona_payload"], str)
                else row["persona_payload"]
            )
            active_slice_str = (
                row["active_slice"]
                if isinstance(row["active_slice"], str)
                else json.dumps(row["active_slice"], ensure_ascii=False)
            )
            return UserPersonaState.model_validate(persona_dict), active_slice_str

    async def create_task_record(self, user_id: UUID, args: CreateTaskArgs) -> str:
        async with self.pool.acquire() as conn:
            scheduled_dt = datetime.fromisoformat(args.scheduled_at_iso)
            deadline_dt = datetime.fromisoformat(args.deadline_iso) if args.deadline_iso else None
            task_id = await conn.fetchval(
                """
                INSERT INTO tasks_state_machine (
                    user_id, title, category, status, scheduled_at, deadline,
                    duration_min, escalation_level, delegatable_to_ai, fallback_action
                )
                VALUES ($1, $2, $3::task_category, $4::task_status, $5, $6, $7, $8::escalation_level, $9, $10)
                RETURNING id::text
                """,
                user_id,
                args.title,
                args.category.value,
                "delegated" if args.delegatable_to_ai else "pending",
                scheduled_dt,
                deadline_dt,
                args.duration_min,
                args.escalation_level.value,
                args.delegatable_to_ai,
                args.fallback_action,
            )
            return task_id

    async def reschedule_task_record(self, user_id: UUID, args: RescheduleTaskArgs) -> Dict[str, Any]:
        async with self.pool.acquire() as conn:
            async with conn.transaction():
                new_dt = datetime.fromisoformat(args.new_scheduled_at_iso)
                excuse_entry = json.dumps(
                    {
                        "timestamp": datetime.now(timezone.utc).isoformat(),
                        "excuse": args.reason,
                        "new_scheduled_at": args.new_scheduled_at_iso,
                    },
                    ensure_ascii=False,
                )

                row = await conn.fetchrow(
                    """
                    UPDATE tasks_state_machine
                    SET scheduled_at = $1,
                        status = 'snoozed',
                        snooze_count = snooze_count + 1,
                        escalation_level = $2::escalation_level,
                        fallback_action = $3,
                        excuse_history = excuse_history || $4::jsonb
                    WHERE id = $5::uuid AND user_id = $6
                    RETURNING id::text, title, snooze_count, scheduled_at
                    """,
                    new_dt,
                    args.next_escalation_level.value,
                    args.fallback_action,
                    f"[{excuse_entry}]",
                    args.task_id,
                    user_id,
                )
                if not row:
                    raise ValueError(f"Task {args.task_id} not found for user {user_id}")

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

                return dict(row)

    async def fetch_study_material_prefix(self, user_id: UUID, topic: str) -> str:
        """Fetches canonical lecture/ticket text for 95% Implicit Caching on gemini-4-argon."""
        async with self.pool.acquire() as conn:
            content = await conn.fetchval(
                """
                SELECT canonical_prefix_content
                FROM study_materials_registry
                WHERE user_id = $1 AND ($2 ILIKE '%' || subject_tag || '%' OR subject_tag ILIKE '%' || $2 || '%')
                ORDER BY created_at DESC
                LIMIT 1
                """,
                user_id,
                topic,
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

    async def append_episodic_log(
        self,
        user_id: UUID,
        event_type: str,
        raw_transcript: str,
        system_action: Dict[str, Any],
        embedding: Optional[List[float]] = None,
        task_id: Optional[str] = None,
    ) -> None:
        async with self.pool.acquire() as conn:
            await conn.execute(
                """
                INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken, embedding)
                VALUES ($1, $2::uuid, $3, $4, $5::jsonb, $6::vector)
                """,
                user_id,
                task_id,
                event_type,
                raw_transcript,
                json.dumps(system_action, ensure_ascii=False),
                embedding,
            )
