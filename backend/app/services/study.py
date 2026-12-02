import asyncio
from datetime import datetime, timedelta, timezone
import json
from uuid import UUID

from app.api.contracts import (
    ActiveSubagentSession,
)
from app.db.repository import MemoryRepository
from app.prompts import (
    build_subagent_tutor_cached_system_prompt,
)
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.schemas.tools import (
    SpawnStudySubagentArgs,
)
from app.services.llm import Interaction, create_interaction


class InvalidTutorResponse(RuntimeError):
    """A tutor reply cannot authorize a session transition."""


def validated_tutor_text(interaction: Interaction) -> str:
    if (
        interaction.status != "completed"
        or not isinstance(interaction.id, str)
        or not interaction.id.strip()
        or len(interaction.id) > 128
        or not isinstance(interaction.output_text, str)
        or not interaction.output_text.strip()
    ):
        raise InvalidTutorResponse("Tutor did not return a complete text response")
    return interaction.output_text


# =============================================================================
# 6. ISOLATED SUBAGENT TUTOR ENGINE (`gemini-4-argon` + 95% Implicit Caching)
# =============================================================================


async def spawn_isolated_study_subagent(
    user_id: UUID,
    persona: UserPersonaState,
    args: SpawnStudySubagentArgs,
    repo: MemoryRepository,
    *,
    state: AppState,
    request_id: str | None = None,
) -> ActiveSubagentSession:
    """
    Creates a BRAND NEW, zero-history Interactions API session on `gemini-4-argon`.
    CRITICAL: `previous_interaction_id` is omitted (None) so the Orchestrator's context never leaks.
    """
    async with (
        asyncio.timeout(state.settings.study_timeout_seconds),
        state.db_pool.acquire() as conn,
        conn.transaction(),
    ):
        task_id = UUID(args.task_id)
        locked = await conn.fetchval(
            "SELECT pg_try_advisory_xact_lock(hashtextextended('study-turn:' || $1::text, 0))", str(task_id)
        )
        if not locked:
            raise ValueError("A study operation is already running for this task")
        version = await conn.fetchval(
            """
            SELECT xmin::text FROM tasks_state_machine
            WHERE id=$1 AND user_id=$2 AND category='study_exam' AND status IN ('pending','snoozed')
        """,
            task_id,
            user_id,
        )
        if version is None:
            raise ValueError("An owned pending or snoozed exam task is required")
        study_material_prefix = await repo.fetch_study_material_prefix(user_id, args.topic, connection=conn)
        session = await _start_tutor(persona, args, study_material_prefix, state=state, user_id=user_id, request_id=request_id)
        deadline_epoch_ms = int(
            (datetime.now(timezone.utc) + timedelta(minutes=args.time_limit_min)).timestamp() * 1000
        )
        session_state = json.dumps(
            {
                "model": session.model,
                "opening_question": session.opening_question,
                "last_answer": "",
                "time_limit_min": args.time_limit_min,
                "deadline_epoch_ms": deadline_epoch_ms,
            },
            ensure_ascii=False,
        )
        updated = await conn.execute(
            """
            UPDATE tasks_state_machine
            SET status='in_progress', active_interaction_id=$1, study_session_state=$5::jsonb
            WHERE id=$2 AND user_id=$3 AND category='study_exam' AND status IN ('pending','snoozed') AND xmin::text=$4
        """,
            session.subagent_interaction_id,
            task_id,
            user_id,
            version,
            session_state,
        )
        if updated != "UPDATE 1":
            raise ValueError("Task changed before the study session could be published")
    # Return only after the task transition has committed successfully.
    return session


async def _start_tutor(
    persona: UserPersonaState,
    args: SpawnStudySubagentArgs,
    study_material_prefix: str,
    *,
    state: AppState,
    user_id: UUID | None = None,
    request_id: str | None = None,
) -> ActiveSubagentSession:
    user_tutor_slice = persona.extract_subagent_tutor_slice()

    cached_system_prompt = build_subagent_tutor_cached_system_prompt(
        canonical_study_material_prefix=study_material_prefix,
        user_tutor_slice=user_tutor_slice,
        mode=args.mode,
        time_limit_min=args.time_limit_min,
    )

    subtopics_str = ", ".join(args.focus_subtopics) if args.focus_subtopics else "ключевые темы по правилу Парето 20/80"

    # Zero-history call on `model_subagent_tutor`
    subagent_interaction = await create_interaction(
        state.genai_client,
        usage_context=(
            {
                "state": state,
                "user_id": user_id,
                "purpose": "study_start",
                "endpoint": "tool:spawn_study_subagent",
                "modality": "text",
                "request_id": request_id or str(args.task_id),
                "input_preview": f"Спринт: {args.topic}",
            }
            if user_id is not None
            else None
        ),
        model=state.settings.model_subagent_tutor,
        system_instruction=cached_system_prompt,
        input=(
            f"Начинаем {args.time_limit_min}-минутный спринт по теме: '{args.topic}'. "
            f"Фокус: {subtopics_str}. Задай первый жесткий проверочный вопрос без прелюдий."
        ),
        previous_interaction_id=None,
        generation_config={"thinking_level": "medium", "temperature": 0.3},
    )

    return ActiveSubagentSession(
        subagent_interaction_id=subagent_interaction.id,
        task_id=args.task_id,
        model=state.settings.model_subagent_tutor,
        opening_question=validated_tutor_text(subagent_interaction),
        time_limit_min=args.time_limit_min,
    )
