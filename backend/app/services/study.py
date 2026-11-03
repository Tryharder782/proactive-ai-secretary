from uuid import UUID

from google.genai import types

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
) -> ActiveSubagentSession:
    """
    Creates a BRAND NEW, zero-history Interactions API session on `gemini-4-argon`.
    CRITICAL: `previous_interaction_id` is omitted (None) so the Orchestrator's context never leaks.
    """
    study_material_prefix = await repo.fetch_study_material_prefix(user_id, args.topic)
    user_tutor_slice = persona.extract_subagent_tutor_slice()

    cached_system_prompt = build_subagent_tutor_cached_system_prompt(
        canonical_study_material_prefix=study_material_prefix,
        user_tutor_slice=user_tutor_slice,
        mode=args.mode,
        time_limit_min=args.time_limit_min,
    )

    subtopics_str = ", ".join(args.focus_subtopics) if args.focus_subtopics else "ключевые темы по правилу Парето 20/80"

    # Zero-history call to `gemini-4-argon`
    subagent_interaction = await state.genai_client.aio.interactions.create(
        model=state.settings.model_subagent_tutor,
        system_instruction=cached_system_prompt,
        input=(
            f"Начинаем {args.time_limit_min}-минутный спринт по теме: '{args.topic}'. "
            f"Фокус: {subtopics_str}. Задай первый жесткий проверочный вопрос без прелюдий."
        ),
        config=types.InteractionConfig(
            thinking_config=types.ThinkingConfig(thinking_level="medium"),
            temperature=0.3,
        ),
    )

    async with state.db_pool.acquire() as conn:
        await conn.execute(
            """
            UPDATE tasks_state_machine
            SET status = 'in_progress',
                active_interaction_id = $1
            WHERE id = $2::uuid AND user_id = $3
            """,
            subagent_interaction.id,
            args.task_id,
            user_id,
        )

    return ActiveSubagentSession(
        subagent_interaction_id=subagent_interaction.id,
        task_id=args.task_id,
        model=state.settings.model_subagent_tutor,
        opening_question=subagent_interaction.output_text,
        time_limit_min=args.time_limit_min,
    )
