import asyncio
import logging
from uuid import UUID

from app.db.repository import MemoryRepository
from app.prompts import (
    HOMEWORK_WORKER_SYSTEM_PROMPT,
)
from app.runtime import AppState
from app.schemas.tools import (
    DelegateHomeworkWorkerArgs,
)
from app.services.llm import create_interaction

logger = logging.getLogger("proactive_ai_backend")


# =============================================================================
# 5. BACKGROUND WORKERS ("ХАЛТУРА" HOMEWORK DRAFTER & NIGHTLY ARCHIVIST)
# =============================================================================


async def run_background_homework_worker(
    user_id: UUID,
    args: DelegateHomeworkWorkerArgs,
    *,
    state: AppState,
    generation: UUID,
) -> None:
    """
    Executes routine homework ('study_routine') in the background using a clean
    `client.aio.interactions.create` call on `gemini-3.8-flash` (thinking_level='medium').
    Saves the generated markdown artifact and updates `tasks_state_machine.ai_worker_artifact_url`.
    """
    logger.info("[HomeworkWorker] Starting task %s", args.task_id)
    repo = MemoryRepository(state.db_pool)
    task_id = UUID(args.task_id)

    async def mark_failed(code: str) -> None:
        try:
            async with asyncio.timeout(state.settings.homework_timeout_seconds):
                await repo.fail_homework(user_id, task_id, generation, code)
        except Exception as exc:
            logger.error("[HomeworkWorker] Failure persistence task=%s error=%s", task_id, type(exc).__name__)

    draft_text, interaction_id, artifact_key = None, "", None
    phase = "persistence"
    try:
        async with asyncio.timeout(state.settings.homework_timeout_seconds):
            if not await repo.claim_homework(user_id, task_id, generation):
                return
        for attempt in range(1, state.settings.homework_max_attempts + 1):
            try:
                async with asyncio.timeout(state.settings.homework_timeout_seconds):
                    phase = "persistence"
                    if not await repo.record_homework_attempt(user_id, task_id, generation, attempt):
                        return
                    if draft_text is None:
                        phase = "generation"
                        interaction = await create_interaction(
                            state.genai_client,
                            model=state.settings.model_orchestrator,
                            system_instruction=HOMEWORK_WORKER_SYSTEM_PROMPT,
                            input=(
                                f"Предмет: {args.subject}\nФормат: {args.output_format}\nЗадание: {args.assignment_prompt}"
                            ),
                            previous_interaction_id=None,
                            generation_config={"thinking_level": "medium", "temperature": 0.4},
                        )
                        if interaction.status != "completed" or not (interaction.output_text or "").strip():
                            raise ValueError("The model did not return a complete draft")
                        draft_text, interaction_id = interaction.output_text, interaction.id
                    if artifact_key is None:
                        phase = "storage"
                        artifact_key = await state.artifact_store.put(user_id, task_id, generation, draft_text)
                    phase = "persistence"
                    if not await repo.complete_homework(user_id, task_id, generation, artifact_key, interaction_id):
                        return
                    logger.info("[HomeworkWorker] Draft published task=%s", task_id)
                    return
            except Exception as exc:
                logger.warning(
                    "[HomeworkWorker] Attempt failed task=%s attempt=%s phase=%s error=%s",
                    task_id,
                    attempt,
                    phase,
                    type(exc).__name__,
                )
                if attempt < state.settings.homework_max_attempts:
                    await asyncio.sleep(state.settings.homework_retry_delay_seconds * 2 ** (attempt - 1))
        await mark_failed(f"{phase}_failed")
    except asyncio.CancelledError:
        await mark_failed("cancelled")
        raise
    except Exception as exc:
        logger.error("[HomeworkWorker] Failed task=%s error=%s", task_id, type(exc).__name__)
        await mark_failed("persistence_failed")
