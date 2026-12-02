import asyncio
from collections.abc import Mapping
from datetime import datetime, timezone
import json
from typing import Any
from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException
from pydantic import ValidationError

from app.api.auth import get_user_id
from app.api.contracts import (
    ActiveSubagentSession,
    StudySessionRecoveryResponse,
    SubagentTurnRequest,
    SubagentTurnResponse,
)
from app.runtime import AppState, get_db, get_runtime
from app.schemas.study import StudyMasteryReport
from app.services.llm import create_interaction
from app.services.study import InvalidTutorResponse, validated_tutor_text

router = APIRouter()


# =============================================================================
# 8. SUBAGENT TUTOR STEP & RECOVERY ENDPOINTS (`/api/v1/subagent/...`)
# =============================================================================


@router.get("/api/v1/subagent/study-session", response_model=StudySessionRecoveryResponse)
async def handle_get_active_study_session(
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
    user_id: UUID = Depends(get_user_id),
) -> StudySessionRecoveryResponse:
    async with pool.acquire() as conn:
        row = await conn.fetchrow(
            """
            SELECT id::text AS task_id,
                   title,
                   category::text AS category,
                   status::text AS status,
                   duration_min,
                   active_interaction_id,
                   study_session_state,
                   subagent_result_summary,
                   updated_at
            FROM tasks_state_machine
            WHERE user_id = $1 AND category = 'study_exam' AND status = 'in_progress'
            ORDER BY updated_at DESC, id DESC
            LIMIT 1
            """,
            user_id,
        )
    if row is None:
        raise HTTPException(404, "Активная учебная сессия не найдена.")
    return _build_recovery_response(row, state)


@router.get("/api/v1/subagent/study-session/{task_id}", response_model=StudySessionRecoveryResponse)
async def handle_get_study_session(
    task_id: UUID,
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
    user_id: UUID = Depends(get_user_id),
) -> StudySessionRecoveryResponse:
    async with pool.acquire() as conn:
        row = await conn.fetchrow(
            """
            SELECT id::text AS task_id,
                   title,
                   category::text AS category,
                   status::text AS status,
                   duration_min,
                   active_interaction_id,
                   study_session_state,
                   subagent_result_summary,
                   updated_at
            FROM tasks_state_machine
            WHERE id = $1 AND user_id = $2
            """,
            task_id,
            user_id,
        )
    if row is None or row["category"] != "study_exam":
        raise HTTPException(404, "Учебная задача не найдена.")
    return _build_recovery_response(row, state)


def _build_recovery_response(row: Mapping[str, Any], state: AppState) -> StudySessionRecoveryResponse:
    task_id = str(row["task_id"])
    status = row["status"]
    if status == "in_progress":
        interaction_id = row["active_interaction_id"]
        if not isinstance(interaction_id, str) or not interaction_id.strip() or len(interaction_id) > 128:
            raise HTTPException(409, "Активная учебная сессия повреждена или недоступна.")
        raw_state = row["study_session_state"]
        if isinstance(raw_state, str):
            try:
                raw_state = json.loads(raw_state)
            except ValueError:
                raw_state = {}
        session_state = raw_state if isinstance(raw_state, dict) else {}
        model = session_state.get("model")
        if not isinstance(model, str) or not model.strip():
            model = state.settings.model_subagent_tutor
        opening_question = session_state.get("opening_question")
        if not isinstance(opening_question, str) or not opening_question.strip():
            opening_question = str(row["title"] or "").strip()
        if not opening_question:
            raise HTTPException(409, "Активная учебная сессия повреждена или недоступна.")
        last_answer = session_state.get("last_answer")
        if not isinstance(last_answer, str):
            last_answer = ""
        time_limit_min = session_state.get("time_limit_min")
        if not isinstance(time_limit_min, int) or isinstance(time_limit_min, bool) or time_limit_min <= 0:
            time_limit_min = max(1, int(row["duration_min"] or 45))
        deadline_epoch_ms = session_state.get("deadline_epoch_ms")
        if not isinstance(deadline_epoch_ms, int) or isinstance(deadline_epoch_ms, bool) or deadline_epoch_ms <= 0:
            updated_at = row["updated_at"]
            base_ms = (
                int(updated_at.timestamp() * 1000)
                if isinstance(updated_at, datetime)
                else int(datetime.now(timezone.utc).timestamp() * 1000)
            )
            deadline_epoch_ms = base_ms + time_limit_min * 60 * 1000
        now_ms = int(datetime.now(timezone.utc).timestamp() * 1000)
        remaining_seconds = max(0, (deadline_epoch_ms - now_ms) // 1000)
        return StudySessionRecoveryResponse(
            task_id=task_id,
            status="in_progress",
            subagent_session=ActiveSubagentSession(
                subagent_interaction_id=interaction_id,
                task_id=task_id,
                model=model,
                opening_question=opening_question,
                time_limit_min=time_limit_min,
            ),
            last_answer=last_answer,
            deadline_epoch_ms=deadline_epoch_ms,
            remaining_seconds=remaining_seconds,
            is_completed=False,
            final_report=None,
        )

    if status == "completed":
        raw_report = row["subagent_result_summary"]
        if raw_report is None:
            raise HTTPException(409, "Подтверждённый отчёт спринта недоступен.")
        try:
            report = (
                StudyMasteryReport.model_validate_json(raw_report)
                if isinstance(raw_report, str)
                else StudyMasteryReport.model_validate(raw_report)
            )
        except ValidationError:
            raise HTTPException(409, "Подтверждённый отчёт спринта недоступен.") from None
        return StudySessionRecoveryResponse(
            task_id=task_id,
            status="completed",
            subagent_session=None,
            last_answer="",
            deadline_epoch_ms=None,
            remaining_seconds=None,
            is_completed=True,
            final_report=report.model_dump(),
        )

    raise HTTPException(409, "Активная учебная сессия для этой задачи не запущена.")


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
        usage_context={
            "state": state,
            "user_id": user_id,
            "purpose": "study_turn",
            "endpoint": "/api/v1/subagent/study-turn",
            "modality": "text",
            "request_id": str(req.task_id),
            "session_id": req.subagent_interaction_id,
            "input_preview": user_input,
        },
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
                active_interaction_id = NULL,
                study_session_state = NULL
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
        """
        UPDATE tasks_state_machine
        SET active_interaction_id = $1,
            study_session_state = COALESCE(study_session_state, '{}'::jsonb) || jsonb_build_object(
                'opening_question', $5::text,
                'last_answer', $6::text
            )
        WHERE id = $2 AND user_id = $3 AND active_interaction_id = $4 AND status = 'in_progress' AND category='study_exam'
        """,
        interaction.id,
        req.task_id,
        user_id,
        req.subagent_interaction_id,
        output_text,
        req.user_answer,
    )
    if updated != "UPDATE 1":
        raise HTTPException(409, "Задача изменилась во время ответа. Обновите её состояние.")
    return SubagentTurnResponse(
        subagent_interaction_id=interaction.id,
        tutor_reply=output_text,
        is_completed=False,
    )
