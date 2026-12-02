import asyncio
import logging
import json
from typing import Any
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


class HomeworkLeaseLost(Exception):
    """The current process no longer owns the generation; it must stop writing."""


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
    await run_homework_generation(user_id, UUID(args.task_id), generation, state=state)


async def _write_failure(
    repo: MemoryRepository,
    state: AppState,
    user_id: UUID,
    task_id: UUID,
    generation: UUID,
    lease_token: UUID,
    code: str,
    *,
    requeue: bool = False,
) -> None:
    try:
        async with asyncio.timeout(min(5, state.settings.homework_timeout_seconds)):
            if requeue:
                await repo.release_homework(user_id, task_id, generation, lease_token=lease_token)
            else:
                await repo.fail_homework(user_id, task_id, generation, code, lease_token=lease_token)
    except Exception as exc:
        logger.error("[HomeworkWorker] State persistence task=%s error=%s", task_id, type(exc).__name__)


async def _heartbeat(
    repo: MemoryRepository, state: AppState, user_id: UUID, task_id: UUID, generation: UUID, token: UUID
) -> None:
    seconds = state.settings.homework_lease_seconds
    while True:
        await asyncio.sleep(seconds / 3)
        async with asyncio.timeout(seconds / 6):
            if not await repo.renew_homework(user_id, task_id, generation, token, seconds):
                raise HomeworkLeaseLost()


async def run_homework_generation(
    user_id: UUID,
    task_id: UUID,
    generation: UUID,
    *,
    state: AppState,
    requeue_on_cancel: bool = False,
) -> None:
    repo = MemoryRepository(state.db_pool)
    claim = None
    tasks: list[asyncio.Task] = []

    async def stop() -> None:
        for task in tasks:
            if not task.done():
                task.cancel()
        if tasks:
            await asyncio.gather(*tasks, return_exceptions=True)

    try:
        async with asyncio.timeout(state.settings.homework_timeout_seconds):
            claim = await repo.claim_homework(
                user_id, task_id, generation, lease_seconds=state.settings.homework_lease_seconds
            )
        if not claim:
            return
        worker = asyncio.create_task(_execute_claim(repo, user_id, task_id, generation, claim, state))
        heartbeat = asyncio.create_task(_heartbeat(repo, state, user_id, task_id, generation, claim["lease_token"]))
        tasks.extend([worker, heartbeat])
        done, _ = await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
        # A failed heartbeat invalidates ownership even if work is completing at the same time.
        if heartbeat in done:
            await heartbeat
        await worker
    except asyncio.CancelledError:
        await stop()
        if claim:
            await _write_failure(
                repo, state, user_id, task_id, generation, claim["lease_token"], "cancelled", requeue=requeue_on_cancel
            )
        raise
    except Exception as exc:
        await stop()
        # Ownership is uncertain after a claim/heartbeat failure. Leave it for lease-based recovery.
        logger.warning("[HomeworkWorker] Ownership/execution stopped task=%s error=%s", task_id, type(exc).__name__)
    finally:
        await stop()


async def _execute_claim(
    repo: MemoryRepository,
    user_id: UUID,
    task_id: UUID,
    generation: UUID,
    claim: dict[str, Any],
    state: AppState,
) -> None:
    token = claim["lease_token"]

    async def fail(code: str) -> None:
        await _write_failure(repo, state, user_id, task_id, generation, token, code)

    try:
        raw = claim["request_payload"]
        args = DelegateHomeworkWorkerArgs.model_validate(json.loads(raw) if isinstance(raw, str) else raw)
        if UUID(args.task_id) != task_id:
            raise ValueError("Persisted request targets a different task")
    except (ValueError, TypeError):
        await fail("invalid_request")
        return
    if claim["category"] != "study_routine" or claim["task_status"] not in {"pending", "snoozed", "delegated"}:
        await fail("task_inactive")
        return
    draft_text = None
    artifact_key, interaction_id = claim["artifact_key"], claim["model_interaction_id"]
    if bool(artifact_key) != bool(interaction_id):
        if not await repo.checkpoint_homework(user_id, task_id, generation, None, None, lease_token=token):
            raise HomeworkLeaseLost()
        artifact_key, interaction_id = None, None
    resume = bool(artifact_key and interaction_id)
    remaining = max(0, claim["attempt_limit"] - claim["attempts"])
    phase = "persistence"
    for index in range(remaining + int(resume)):
        attempt = claim["attempts"]
        try:
            async with asyncio.timeout(state.settings.homework_timeout_seconds):
                phase = "persistence"
                if not (resume and index == 0):
                    attempt = await repo.record_homework_attempt(user_id, task_id, generation, lease_token=token)
                    if attempt is None:
                        await fail("not_runnable")
                        return
                if resume and index == 0:
                    phase = "storage"
                    if not (await state.artifact_store.read(artifact_key)).strip():
                        raise ValueError("Saved draft is empty")
                if not artifact_key:
                    if draft_text is None:
                        phase = "generation"
                        study_lang = str(claim.get("study_language") or "en")
                        summary_lang = str(claim.get("summary_language") or "ru")
                        interaction = await create_interaction(
                            state.genai_client,
                            usage_context={
                                "state": state,
                                "user_id": user_id,
                                "purpose": "homework_worker",
                                "endpoint": "worker:homework",
                                "modality": "text",
                                "request_id": str(task_id),
                                "round_index": max(1, int(attempt)),
                                "input_preview": f"{args.subject}: {args.assignment_prompt}",
                            },
                            model=state.settings.model_orchestrator,
                            system_instruction=HOMEWORK_WORKER_SYSTEM_PROMPT,
                            input=(
                                f"Предмет: {args.subject}\nФормат: {args.output_format}\n"
                                f"Язык черновика: {study_lang}\nЯзык выжимки: {summary_lang}\n"
                                f"Задание: {args.assignment_prompt}"
                            ),
                            previous_interaction_id=None,
                            generation_config={"thinking_level": "medium", "temperature": 0.4},
                        )
                        if interaction.status != "completed" or not (interaction.output_text or "").strip():
                            raise ValueError("The model did not return a complete draft")
                        draft_text, interaction_id = interaction.output_text, interaction.id
                    phase = "storage"
                    # Each lease writes its own file; a late thread from a fenced worker cannot overwrite a new claim.
                    artifact_key = await state.artifact_store.put(user_id, task_id, token, draft_text)
                phase = "persistence"
                if not await repo.checkpoint_homework(
                    user_id, task_id, generation, artifact_key, interaction_id, lease_token=token
                ):
                    raise HomeworkLeaseLost() from None
                if not await repo.complete_homework(
                    user_id, task_id, generation, artifact_key, interaction_id, lease_token=token
                ):
                    raise HomeworkLeaseLost()
                logger.info("[HomeworkWorker] Draft published task=%s", task_id)
                return
        except HomeworkLeaseLost:
            raise
        except Exception as exc:
            logger.warning(
                "[HomeworkWorker] Attempt failed task=%s attempt=%s phase=%s error=%s",
                task_id,
                attempt,
                phase,
                type(exc).__name__,
            )
            if resume and index == 0 and phase == "storage":
                artifact_key, interaction_id = None, None
                if not await repo.checkpoint_homework(user_id, task_id, generation, None, None, lease_token=token):
                    raise HomeworkLeaseLost() from None
            if index + 1 < remaining + int(resume):
                await asyncio.sleep(state.settings.homework_retry_delay_seconds * 2 ** max(0, (attempt or 1) - 1))
    await fail(f"{phase}_failed" if remaining or resume else "attempts_exhausted")
