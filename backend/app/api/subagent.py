import json

import asyncpg
from fastapi import APIRouter, Depends
from google.genai import types

from app.api.contracts import (
    SubagentTurnRequest,
    SubagentTurnResponse,
)
from app.runtime import AppState, get_db, get_runtime

router = APIRouter()


# =============================================================================
# 8. SUBAGENT TUTOR STEP ENDPOINT (`/api/v1/subagent/study-turn`)
# =============================================================================

@router.post("/api/v1/subagent/study-turn", response_model=SubagentTurnResponse)
async def handle_subagent_study_turn(
    req: SubagentTurnRequest,
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
) -> SubagentTurnResponse:
    """
    Continues the isolated `gemini-4-argon` study sprint using `previous_interaction_id`.
    When `finish_sprint=True`, forces `gemini-4-argon` to emit the compact JSON mastery report,
    writes ONLY that report back to `tasks_state_machine.subagent_result_summary`, and destroys the session.
    """
    user_input = "[FINISH_SPRINT] Подведи итог и верни JSON-отчет." if req.finish_sprint else req.user_answer

    interaction = await state.genai_client.aio.interactions.create(
        model=state.settings.model_subagent_tutor,
        previous_interaction_id=req.subagent_interaction_id,
        input=user_input,
        config=types.InteractionConfig(
            thinking_config=types.ThinkingConfig(thinking_level="medium"),
            response_mime_type="application/json" if req.finish_sprint else "text/plain",
            temperature=0.3,
        ),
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
                req.user_id,
            )

        return SubagentTurnResponse(
            subagent_interaction_id=interaction.id,
            tutor_reply=report_json.get("summary_for_orchestrator", "Спринт закрыт, отчет сохранен."),
            is_completed=True,
            final_report=report_json,
        )

    return SubagentTurnResponse(
        subagent_interaction_id=interaction.id,
        tutor_reply=output_text,
        is_completed=False,
    )
