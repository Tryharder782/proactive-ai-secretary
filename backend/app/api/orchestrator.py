import asyncio
import json
import logging
from datetime import datetime
from time import monotonic
from typing import Any, Dict, List, Optional
from uuid import UUID, uuid4

import asyncpg
from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException
from google.genai import types

from app.api.auth import get_user_id

from app.api.contracts import (
    ActiveSubagentSession,
    AndroidAlarmDirective,
    VoiceTurnRequest,
    VoiceTurnResponse,
    TimerCancellation,
)
from app.db.repository import MemoryRepository
_RealMemoryRepository = MemoryRepository
from app.prompts import (
    build_orchestrator_system_prompt,
    build_orchestrator_turn_input,
)
from app.runtime import AppState, get_db, get_runtime, normalize_session_history
from app.schemas.attachments import format_attachment_input_preview
from app.schemas.tools import (
    ORCHESTRATOR_TOOL_DECLARATIONS,
)
from app.services.embeddings import compute_embedding
from app.services.fast_confirm import (
    FAST_INTERACTION_PREFIX,
    build_fast_confirmation_reply,
    is_fast_interaction_id,
)
from app.services.llm import (
    build_genai_function_response_content,
    build_genai_history_contents,
    build_genai_user_content,
    create_generate_content_interaction,
    extract_function_calls,
)
from app.services.tools import ToolContext, dispatch
from app.services.tts import synthesize_tts_kick
from app.services.usage import UsageMeter
from app.services.usage_ledger import build_tool_detail, update_usage_event_details

router = APIRouter()
logger = logging.getLogger("proactive_ai_backend")


# =============================================================================
# 7. MAIN ORCHESTRATOR ENDPOINT (`/api/v1/orchestrator/voice-turn`)
# =============================================================================


@router.post("/api/v1/orchestrator/voice-turn", response_model=VoiceTurnResponse)
async def handle_orchestrator_voice_turn(
    req: VoiceTurnRequest,
    background_tasks: BackgroundTasks,
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
    user_id: UUID = Depends(get_user_id),
) -> VoiceTurnResponse:
    """
    Core entry point for Power Button voice commands and FullScreenIntent alarm negotiations.
    Consumes only ~300-600 input tokens per call by combining:
      1. Implicitly cached `ORCHESTRATOR_STATIC_SYSTEM_HEADER` + Layer 1 `UserPersonaState`.
      2. Layer 2 compact 36-hour task slice (`get_active_tasks_slice`).
      3. Server-side `previous_interaction_id` when continuing a short voice negotiation.
    """
    repo = MemoryRepository(pool)
    prior_history: list[dict[str, str]] = []
    has_cached_fast_prev = (
        is_fast_interaction_id(req.previous_interaction_id)
        and req.previous_interaction_id is not None
        and state.has_fast_turn(user_id, req.previous_interaction_id)
    )
    if req.previous_interaction_id:
        cached_history = state.get_orchestrator_session_history(user_id, req.previous_interaction_id)
        if cached_history is not None:
            prior_history = cached_history
        elif not has_cached_fast_prev:
            if isinstance(repo, _RealMemoryRepository):
                owned, prior_history = await repo.get_interaction_history(user_id, req.previous_interaction_id)
                if not owned:
                    raise HTTPException(403, "Сессия недоступна или истекла. Начните новый запрос.")
            elif not await repo.owns_interaction(user_id, req.previous_interaction_id):
                raise HTTPException(403, "Сессия недоступна или истекла. Начните новый запрос.")

    upcoming_week_compact: str | None = None
    if isinstance(repo, _RealMemoryRepository):
        persona, active_slice_json, upcoming_week_compact = await repo.get_orchestrator_turn_context(user_id)
    else:
        persona, active_slice_json = await repo.get_persona_and_active_slice(user_id)

    now_iso = datetime.now(persona.timezone_info).isoformat()
    system_prompt = build_orchestrator_system_prompt(persona.to_compact_prompt_block())
    turn_input = build_orchestrator_turn_input(
        current_time_iso=now_iso,
        active_tasks_slice_json=active_slice_json,
        user_voice_transcript=req.voice_transcript,
        trigger_source=req.trigger_source,
        upcoming_week_compact=upcoming_week_compact,
    )

    if is_fast_interaction_id(req.previous_interaction_id) and req.previous_interaction_id is not None and not prior_history:
        fast_summary = state.get_fast_turn_summary(user_id, req.previous_interaction_id)
        if fast_summary:
            turn_input = f"{turn_input}\n<PREVIOUS_TURN>{fast_summary}</PREVIOUS_TURN>"

    thinking_level = "medium" if req.force_deep_planning else state.settings.orchestrator_thinking_level
    attachments = req.validated_attachments()
    image = req.validated_image()
    modality = "multimodal" if attachments else "text"
    request_id = str(uuid4())
    started = monotonic()
    input_preview = format_attachment_input_preview(req.voice_transcript, attachments, image=image)
    current_round_ctx: Dict[str, Any] = {
        "state": state,
        "user_id": user_id,
        "purpose": "orchestrator",
        "endpoint": "/api/v1/orchestrator/voice-turn",
        "modality": modality,
        "request_id": request_id,
        "round_index": 1,
        "input_preview": input_preview,
        "background_tasks": background_tasks,
    }
    contents: list[types.Content] = [
        *build_genai_history_contents(prior_history),
        build_genai_user_content(turn_input, image=image, attachments=attachments or None),
    ]

    with UsageMeter(user_id=user_id, request_id=request_id, endpoint="/api/v1/orchestrator/voice-turn") as usage_meter:
        interaction = await create_generate_content_interaction(
            state.genai_client,
            usage_meter=usage_meter,
            usage_context=current_round_ctx,
            model=state.settings.model_orchestrator,
            contents=contents,
            system_instruction=system_prompt,
            tools=ORCHESTRATOR_TOOL_DECLARATIONS,
            thinking_level=thinking_level,
            temperature=0.3,
        )

        executed_actions: List[Dict[str, Any]] = []
        alarm_directive: Optional[AndroidAlarmDirective] = None
        alarm_directives: dict[str, AndroidAlarmDirective] = {}
        timer_cancellations: dict[str, TimerCancellation] = {}
        subagent_session: Optional[ActiveSubagentSession] = None
        handled_call_ids: set[str] = set()

        ctx = ToolContext(
            user_id,
            persona,
            repo,
            state,
            recognized_text=req.voice_transcript if len(req.voice_transcript) <= 2048 else "",
            usage_meter=usage_meter,
            attached_image=image,
            attached_files=attachments,
            request_id=request_id,
        )
        rounds = 0
        limit_reached = False
        fast_confirmed_reply: Optional[str] = None
        public_interaction_id: Optional[str] = None

        # Process function calls emitted by `gemini-4-hydrogen`
        while calls := [call for call in extract_function_calls(interaction) if call.id not in handled_call_ids]:
            if rounds >= state.settings.max_tool_rounds:
                limit_reached = True
                limit_reply = (
                    "Достигнут лимит команд за один запрос. Уже выполненные действия сохранены; "
                    "остальные не выполнены. Уточните следующую команду."
                )
                if getattr(interaction, "raw_model_content", None) is not None:
                    contents.append(interaction.raw_model_content)
                contents.append(
                    build_genai_function_response_content(
                        [
                            (call, {"error": "tool_round_limit", "message": "Лимит команд исчерпан."}, True)
                            for call in calls
                        ]
                    )
                )
                # Reject pending commands and close this tool exchange without executing more actions.
                interaction = await create_generate_content_interaction(
                    state.genai_client,
                    usage_meter=usage_meter,
                    usage_context={
                        "state": state,
                        "user_id": user_id,
                        "purpose": "orchestrator",
                        "endpoint": "/api/v1/orchestrator/voice-turn",
                        "modality": modality,
                        "request_id": request_id,
                        "round_index": rounds + 2,
                        "output_preview_override": limit_reply,
                    },
                    model=state.settings.model_orchestrator,
                    contents=contents,
                    system_instruction=system_prompt,
                    tools=[],
                    thinking_level=thinking_level,
                    temperature=0.3,
                )
                break
            rounds += 1
            batch = []
            for call in calls:
                if call.id in handled_call_ids:
                    continue
                handled_call_ids.add(call.id)
                batch.append(call)

            async def _execute_call(call_obj: Any) -> tuple[Any, Any, int]:
                tool_started = monotonic()
                res = await dispatch(call_obj.name, call_obj.arguments, ctx)
                return call_obj, res, round((monotonic() - tool_started) * 1000)

            if len(batch) == 1:
                batch_results = [await _execute_call(batch[0])]
            else:
                batch_results = list(await asyncio.gather(*(_execute_call(c) for c in batch)))

            round_tool_details: List[Dict[str, Any]] = []
            tool_response_tuples: list[tuple[Any, Any, bool]] = []

            for call, outcome, duration_ms in batch_results:
                round_tool_details.append(
                    build_tool_detail(
                        call.name,
                        call.arguments,
                        payload=outcome.payload,
                        is_error=outcome.is_error,
                        duration_ms=duration_ms,
                    )
                )
                tool_response_tuples.append((call, outcome.payload, outcome.is_error))
                if outcome.is_error:
                    continue
                if outcome.action is not None:
                    executed_actions.append(outcome.action)
                if outcome.alarm_directive is not None:
                    alarm_directive = outcome.alarm_directive
                    alarm_directives[alarm_directive.task_id] = alarm_directive
                if outcome.timer_cancellation is not None:
                    stopped_id = str(outcome.timer_cancellation.task_id)
                    timer_cancellations[stopped_id] = outcome.timer_cancellation
                    alarm_directives.pop(stopped_id, None)
                    if alarm_directive and alarm_directive.task_id == stopped_id:
                        alarm_directive = None
                if outcome.subagent_session is not None:
                    subagent_session = outcome.subagent_session
                for job in outcome.background_jobs:
                    background_tasks.add_task(job.function, *job.args, **job.kwargs)

            if state.settings.orchestrator_fast_confirm_enabled and rounds == 1:
                fast_reply = build_fast_confirmation_reply(
                    [(call.name, outcome) for call, outcome, _ in batch_results],
                    persona=persona,
                )
                if fast_reply is not None:
                    fast_confirmed_reply = fast_reply
                    public_interaction_id = f"{FAST_INTERACTION_PREFIX}{interaction.id}"
                    background_tasks.add_task(
                        update_usage_event_details,
                        state,
                        user_id=user_id,
                        event_id=current_round_ctx.get("event_id"),
                        tool_details=round_tool_details,
                        output_preview=fast_reply,
                    )
                    break

            background_tasks.add_task(
                update_usage_event_details,
                state,
                user_id=user_id,
                event_id=current_round_ctx.get("event_id"),
                tool_details=round_tool_details,
            )

            next_round_ctx: Dict[str, Any] = {
                "state": state,
                "user_id": user_id,
                "purpose": "orchestrator",
                "endpoint": "/api/v1/orchestrator/voice-turn",
                "modality": modality,
                "request_id": request_id,
                "round_index": rounds + 1,
                "background_tasks": background_tasks,
            }
            if getattr(interaction, "raw_model_content", None) is not None:
                contents.append(interaction.raw_model_content)
            contents.append(build_genai_function_response_content(tool_response_tuples))
            interaction = await create_generate_content_interaction(
                state.genai_client,
                usage_meter=usage_meter,
                usage_context=next_round_ctx,
                model=state.settings.model_orchestrator,
                contents=contents,
                system_instruction=system_prompt,
                tools=ORCHESTRATOR_TOOL_DECLARATIONS,
                thinking_level=thinking_level,
                temperature=0.3,
            )
            current_round_ctx = next_round_ctx

        spoken_reply = (
            "Достигнут лимит команд за один запрос. Уже выполненные действия сохранены; остальные не выполнены. Уточните следующую команду."
            if limit_reached
            else fast_confirmed_reply
            if fast_confirmed_reply is not None
            else interaction.output_text or "Принято."
        )
        effective_interaction_id = public_interaction_id or interaction.id
        updated_history = normalize_session_history(
            [*prior_history, {"u": req.voice_transcript[:240], "a": spoken_reply[:360]}]
        )
        state.record_orchestrator_session(user_id, effective_interaction_id, updated_history)
        if fast_confirmed_reply is not None:
            state.record_fast_turn(
                user_id,
                effective_interaction_id,
                f"Запрос: {req.voice_transcript[:160]} -> Ответ: {spoken_reply[:240]}",
            )
        if isinstance(repo, _RealMemoryRepository):
            background_tasks.add_task(
                repo.record_interaction_with_history, user_id, effective_interaction_id, updated_history
            )
        else:
            background_tasks.add_task(repo.record_interaction, user_id, effective_interaction_id)

        # Asynchronously log episodic event + vector embedding to Layer 3 Cold Archive
        async def _log_to_cold_archive() -> None:
            try:
                emb = await compute_embedding(
                    f"{req.voice_transcript} -> {spoken_reply}",
                    state=state,
                    user_id=user_id,
                    request_id=request_id,
                    endpoint="/api/v1/orchestrator/voice-turn",
                )
                await repo.append_episodic_log(
                    user_id=user_id,
                    event_type="task_snoozed"
                    if any(a["tool"] == "reschedule_task" for a in executed_actions)
                    else "voice_command",
                    raw_transcript=req.voice_transcript,
                    system_action={"spoken_reply": spoken_reply, "actions": executed_actions},
                    embedding=emb,
                )
            except Exception:
                logger.warning("Cold archive logging failed for voice turn")

        reply_tts_b64: Optional[str] = None
        should_tts = (
            state.settings.enable_reply_tts
            if req.synthesize_reply_audio is None
            else (req.synthesize_reply_audio and state.settings.enable_reply_tts)
        )
        if should_tts:
            archive_task = asyncio.create_task(_log_to_cold_archive())
            try:
                reply_tts_b64 = await synthesize_tts_kick(
                    text=spoken_reply,
                    state=state,
                    style_hint=persona.identity_summary.communication_style,
                    user_id=user_id,
                    request_id=request_id,
                    endpoint="/api/v1/orchestrator/voice-turn",
                )
            except BaseException:
                archive_task.cancel()
                await asyncio.gather(archive_task, return_exceptions=True)
                raise

            async def _finish_archive_logging() -> None:
                await archive_task

            # Slow logging may continue after the reply, but its task remains owned and awaited.
            background_tasks.add_task(_finish_archive_logging)
        else:
            background_tasks.add_task(_log_to_cold_archive)

        logger.info(
            "orchestrator_turn_completed %s",
            json.dumps(
                {
                    "trigger_source": req.trigger_source,
                    "has_image": image is not None,
                    "image_bytes": req.image_byte_count(),
                    "attachment_count": len(attachments),
                    "attachment_bytes": req.attachment_byte_count(),
                    "attachment_mimes": [att.mime_type for att in attachments],
                    "action_count": len(executed_actions),
                    "alarm_count": len(alarm_directives),
                    "timer_cancellations": len(timer_cancellations),
                    "subagent_started": subagent_session is not None,
                    "has_tts": reply_tts_b64 is not None,
                    "latency_ms": round((monotonic() - started) * 1000),
                }
            ),
        )
        return VoiceTurnResponse(
            interaction_id=effective_interaction_id,
            spoken_reply=spoken_reply,
            tts_audio_base64=reply_tts_b64,
            executed_actions=executed_actions,
            alarm_directive=alarm_directive,
            alarm_directives=list(alarm_directives.values()),
            timer_cancellations=list(timer_cancellations.values()),
            subagent_session=subagent_session,
        )
