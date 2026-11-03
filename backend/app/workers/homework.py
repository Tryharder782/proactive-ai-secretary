import logging
from uuid import UUID

from google.genai import types

from app.db.repository import MemoryRepository
from app.prompts import (
    HOMEWORK_WORKER_SYSTEM_PROMPT,
)
from app.runtime import AppState
from app.schemas.tools import (
    DelegateHomeworkWorkerArgs,
)

logger = logging.getLogger("proactive_ai_backend")


# =============================================================================
# 5. BACKGROUND WORKERS ("ХАЛТУРА" HOMEWORK DRAFTER & NIGHTLY ARCHIVIST)
# =============================================================================

async def run_background_homework_worker(
    user_id: UUID,
    args: DelegateHomeworkWorkerArgs,
    *,
    state: AppState,
) -> None:
    """
    Executes routine homework ('study_routine') in the background using a clean
    `client.aio.interactions.create` call on `gemini-3.8-flash` (thinking_level='medium').
    Saves the generated markdown artifact and updates `tasks_state_machine.ai_worker_artifact_url`.
    """
    logger.info(f"[HomeworkWorker] Starting background draft for task {args.task_id} ({args.subject})")
    repo = MemoryRepository(state.db_pool)

    interaction = await state.genai_client.aio.interactions.create(
        model=state.settings.model_orchestrator,
        system_instruction=HOMEWORK_WORKER_SYSTEM_PROMPT,
        input=(f"Предмет: {args.subject}\nФормат: {args.output_format}\nЗадание: {args.assignment_prompt}"),
        config=types.InteractionConfig(
            thinking_config=types.ThinkingConfig(thinking_level="medium"),
            temperature=0.4,
        ),
    )

    draft_text = interaction.output_text
    artifact_uri = f"local://artifacts/homework_{args.task_id}.md"

    async with state.db_pool.acquire() as conn:
        await conn.execute(
            """
            UPDATE tasks_state_machine
            SET status = 'delegated',
                ai_worker_artifact_url = $1,
                description = $2
            WHERE id = $3::uuid AND user_id = $4
            """,
            artifact_uri,
            draft_text[:4000],
            args.task_id,
            user_id,
        )

    await repo.append_episodic_log(
        user_id=user_id,
        task_id=args.task_id,
        event_type="homework_drafted",
        raw_transcript=f"Background worker completed draft for {args.subject}",
        system_action={"artifact_uri": artifact_uri, "interaction_id": interaction.id},
    )
    logger.info(f"[HomeworkWorker] Draft ready for task {args.task_id} -> {artifact_uri}")
