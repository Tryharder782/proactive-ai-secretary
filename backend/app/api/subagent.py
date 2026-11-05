import asyncio
from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException
from pydantic import ValidationError

from app.api.auth import get_user_id

from app.api.contracts import (
    SubagentTurnRequest,
    SubagentTurnResponse,
)
from app.runtime import AppState, get_db, get_runtime
from app.schemas.study import StudyMasteryReport
from app.services.llm import create_interaction
from app.services.study import InvalidTutorResponse, validated_tutor_text

router = APIRouter()


# =============================================================================
# 8. SUBAGENT TUTOR STEP ENDPOINT (`/api/v1/subagent/study-turn`)
# =============================================================================


@router.post("/api/v1/subagent/study-turn", response_model=SubagentTurnResponse)
async def handle_subagent_study_turn(
    req: SubagentTurnRequest,
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
    user_id: UUID = Depends(get_user_id),
) -> SubagentTurnResponse:
    """
    Continues the isolated `gemini-4-argon` study sprint using `previous_interaction_id`.
    When `finish_sprint=True`, forces `gemini-4-argon` to emit the compact JSON mastery report,
    writes ONLY that report back to `tasks_state_machine.subagent_result_summary`, and destroys the session.
    """
    try:
        async with asyncio.timeout(state.settings.study_timeout_seconds), pool.acquire() as conn, conn.transaction():
            return await _run_study_turn(req, conn, state, user_id)
    except TimeoutError:
        raise HTTPException(504, "Учебный ответ не получен вовремя. Повторите запрос.") from None
    except (InvalidTutorResponse, ValidationError):
        raise HTTPException(502, "Тьютор вернул некорректный ответ. Повторите запрос.") from None


async def _run_study_turn(
    req: SubagentTurnRequest,
    conn: asyncpg.Connection,
    state: AppState,
    user_id: UUID,
) -> SubagentTurnResponse:
    async def is_current() -> bool:
        return await conn.fetchval(
            "SELECT EXISTS(SELECT 1 FROM tasks_state_machine WHERE id=$1 AND user_id=$2 AND active_interaction_id=$3 AND status='in_progress' AND category='study_exam')",
            req.task_id,
            user_id,
            req.subagent_interaction_id,
        )

    if not await is_current():
        raise HTTPException(403, "Учебная сессия недоступна или уже завершена.")
    locked = await conn.fetchval(
        "SELECT pg_try_advisory_xact_lock(hashtextextended('study-turn:' || $1::text, 0))",
        str(req.task_id),
    )
    if not locked:
        raise HTTPException(409, "Для этой задачи уже обрабатывается учебный ответ.")
    # A competing turn can commit between the initial read and acquiring the advisory lock.
    if not await is_current():
        raise HTTPException(409, "Учебная сессия изменилась. Обновите её состояние.")
    user_input = "[FINISH_SPRINT] Подведи итог и верни JSON-отчет." if req.finish_sprint else req.user_answer

    interaction = await create_interaction(
        state.genai_client,
        model=state.settings.model_subagent_tutor,
        previous_interaction_id=req.subagent_interaction_id,
        input=user_input,
        generation_config={"thinking_level": "medium", "temperature": 0.3},
        response_format=(
            {"type": "text", "mime_type": "application/json", "schema": StudyMasteryReport.model_json_schema()}
            if req.finish_sprint
            else {"type": "text", "mime_type": "text/plain"}
        ),
    )

    output_text = validated_tutor_text(interaction)

    if req.finish_sprint:
        report = StudyMasteryReport.model_validate_json(output_text)
        report_json = report.model_dump()

        updated = await conn.execute(
            """
            UPDATE tasks_state_machine
            SET status = 'completed',
                subagent_result_summary = $1::jsonb,
                active_interaction_id = NULL
            WHERE id = $2 AND user_id = $3 AND active_interaction_id = $4 AND status = 'in_progress' AND category='study_exam'
            """,
            report.model_dump_json(),
            req.task_id,
            user_id,
            req.subagent_interaction_id,
        )
        if updated != "UPDATE 1":
            raise HTTPException(409, "Задача изменилась во время ответа. Обновите её состояние.")

        return SubagentTurnResponse(
            subagent_interaction_id=interaction.id,
            tutor_reply=report.summary_for_orchestrator,
            is_completed=True,
            final_report=report_json,
        )

    updated = await conn.execute(
        "UPDATE tasks_state_machine SET active_interaction_id=$1 WHERE id=$2 AND user_id=$3 AND active_interaction_id=$4 AND status='in_progress' AND category='study_exam'",
        interaction.id,
        req.task_id,
        user_id,
        req.subagent_interaction_id,
    )
    if updated != "UPDATE 1":
        raise HTTPException(409, "Задача изменилась во время ответа. Обновите её состояние.")
    return SubagentTurnResponse(
        subagent_interaction_id=interaction.id,
        tutor_reply=output_text,
        is_completed=False,
    )
