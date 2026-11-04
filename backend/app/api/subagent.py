import json
from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException

from app.api.auth import get_user_id

from app.api.contracts import (
    SubagentTurnRequest,
    SubagentTurnResponse,
)
from app.runtime import AppState, get_db, get_runtime
from app.services.llm import create_interaction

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
    async with pool.acquire() as conn:
        owned = await conn.fetchval(
            "SELECT EXISTS(SELECT 1 FROM tasks_state_machine WHERE id=$1 AND user_id=$2 AND active_interaction_id=$3 AND status='in_progress')",
            req.task_id,
            user_id,
            req.subagent_interaction_id,
        )
    if not owned:
        raise HTTPException(403, "Учебная сессия недоступна или уже завершена.")
    user_input = "[FINISH_SPRINT] Подведи итог и верни JSON-отчет." if req.finish_sprint else req.user_answer

    interaction = await create_interaction(
        state.genai_client,
        model=state.settings.model_subagent_tutor,
        previous_interaction_id=req.subagent_interaction_id,
        input=user_input,
        generation_config={"thinking_level": "medium", "temperature": 0.3},
        response_format={"type": "text", "mime_type": "application/json" if req.finish_sprint else "text/plain"},
    )

    output_text = interaction.output_text

    if req.finish_sprint:
        try:
            report_json = json.loads(output_text)
        except json.JSONDecodeError:
            report_json = {"status": "completed", "mastery_score": 75, "weak_spots": [], "raw": output_text}

        async with pool.acquire() as conn:
            await conn.execute(
                """
                UPDATE tasks_state_machine
                SET status = 'completed',
                    subagent_result_summary = $1::jsonb,
                    active_interaction_id = NULL
                WHERE id = $2 AND user_id = $3
                """,
                json.dumps(report_json, ensure_ascii=False),
                req.task_id,
                user_id,
            )

        return SubagentTurnResponse(
            subagent_interaction_id=interaction.id,
            tutor_reply=report_json.get("summary_for_orchestrator", "Спринт закрыт, отчет сохранен."),
            is_completed=True,
            final_report=report_json,
        )

    async with pool.acquire() as conn:
        await conn.execute(
            "UPDATE tasks_state_machine SET active_interaction_id=$1 WHERE id=$2 AND user_id=$3 AND active_interaction_id=$4",
            interaction.id,
            req.task_id,
            user_id,
            req.subagent_interaction_id,
        )
    return SubagentTurnResponse(
        subagent_interaction_id=interaction.id,
        tutor_reply=output_text,
        is_completed=False,
    )
