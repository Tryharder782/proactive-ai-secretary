import json
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional

import asyncpg
from fastapi import APIRouter, BackgroundTasks, Depends
from google.genai import types

from app.api.contracts import (
    ActiveSubagentSession,
    AndroidAlarmDirective,
    VoiceTurnRequest,
    VoiceTurnResponse,
)
from app.db.repository import MemoryRepository
from app.prompts import (
    build_orchestrator_system_prompt,
    build_orchestrator_turn_input,
)
from app.runtime import AppState, get_db, get_runtime
from app.schemas.tools import (
    ORCHESTRATOR_TOOL_DECLARATIONS,
    CreateTaskArgs,
    DelegateHomeworkWorkerArgs,
    RescheduleTaskArgs,
    SearchMemoryArgs,
    SpawnStudySubagentArgs,
    SyncAndroidAlarmStateArgs,
)
from app.services.embeddings import compute_embedding
from app.services.study import spawn_isolated_study_subagent
from app.services.tts import synthesize_tts_kick
from app.workers.homework import run_background_homework_worker

router = APIRouter()


# =============================================================================
# 7. MAIN ORCHESTRATOR ENDPOINT (`/api/v1/orchestrator/voice-turn`)
# =============================================================================

@router.post("/api/v1/orchestrator/voice-turn", response_model=VoiceTurnResponse)
async def handle_orchestrator_voice_turn(
    req: VoiceTurnRequest,
    background_tasks: BackgroundTasks,
    pool: asyncpg.Pool = Depends(get_db),
    state: AppState = Depends(get_runtime),
) -> VoiceTurnResponse:
    """
    Core entry point for Power Button voice commands and FullScreenIntent alarm negotiations.
    Consumes only ~300-600 input tokens per call by combining:
      1. Implicitly cached `ORCHESTRATOR_STATIC_SYSTEM_HEADER` + Layer 1 `UserPersonaState`.
      2. Layer 2 compact 36-hour task slice (`get_active_tasks_slice`).
      3. Server-side `previous_interaction_id` when continuing a short voice negotiation.
    """
    repo = MemoryRepository(pool)
    persona, active_slice_json = await repo.get_persona_and_active_slice(req.user_id)

    now_iso = datetime.now(timezone.utc).isoformat()
    system_prompt = build_orchestrator_system_prompt(persona.to_compact_prompt_block())
    turn_input = build_orchestrator_turn_input(
        current_time_iso=now_iso,
        active_tasks_slice_json=active_slice_json,
        user_voice_transcript=req.voice_transcript,
        trigger_source=req.trigger_source,
    )

    # Dynamic thinking_level selection: "low" for fast command routing, "high" for complex schedule conflicts
    thinking_level = "high" if req.force_deep_planning else "low"

    interaction = await state.genai_client.aio.interactions.create(
        model=state.settings.model_orchestrator,
        system_instruction=system_prompt,
        input=turn_input,
        previous_interaction_id=req.previous_interaction_id,
        tools=ORCHESTRATOR_TOOL_DECLARATIONS,
        config=types.InteractionConfig(
            thinking_config=types.ThinkingConfig(thinking_level=thinking_level),
            temperature=0.3,
        ),
    )

    executed_actions: List[Dict[str, Any]] = []
    alarm_directive: Optional[AndroidAlarmDirective] = None
    subagent_session: Optional[ActiveSubagentSession] = None
    tool_outputs_for_model: List[Dict[str, Any]] = []

    # Process function calls emitted by `gemini-3.8-flash`
    while getattr(interaction, "tool_calls", None):
        tool_outputs_for_model.clear()

        for call in interaction.tool_calls:
            fn_name = call.name
            fn_args = call.arguments if isinstance(call.arguments, dict) else json.loads(call.arguments)
            result_payload: Dict[str, Any] = {}

            if fn_name == "create_task":
                parsed = CreateTaskArgs.model_validate(fn_args)
                new_task_id = await repo.create_task_record(req.user_id, parsed)
                result_payload = {"status": "created", "task_id": new_task_id, "delegated": parsed.delegatable_to_ai}
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "delegate_homework_worker":
                parsed = DelegateHomeworkWorkerArgs.model_validate(fn_args)
                background_tasks.add_task(run_background_homework_worker, req.user_id, parsed, state=state)
                result_payload = {
                    "status": "worker_queued",
                    "task_id": parsed.task_id,
                    "ready_by": parsed.target_ready_by_iso,
                }
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "reschedule_task":
                parsed = RescheduleTaskArgs.model_validate(fn_args)
                updated_info = await repo.reschedule_task_record(req.user_id, parsed)
                result_payload = {
                    "status": "rescheduled",
                    "task_id": parsed.task_id,
                    "new_scheduled_at": parsed.new_scheduled_at_iso,
                    "snooze_count": updated_info["snooze_count"],
                    "next_escalation_level": parsed.next_escalation_level.value,
                    "fallback_action": parsed.fallback_action,
                }
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "sync_android_alarm_state":
                parsed = SyncAndroidAlarmStateArgs.model_validate(fn_args)
                tts_b64 = await synthesize_tts_kick(
                    text=parsed.tts_kick_script,
                    state=state,
                    style_hint=persona.identity_summary.communication_style,
                )
                alarm_directive = AndroidAlarmDirective(
                    task_id=parsed.task_id,
                    trigger_at_epoch_ms=parsed.trigger_at_epoch_ms,
                    escalation_level=parsed.escalation_level,
                    tts_kick_script=parsed.tts_kick_script,
                    tts_audio_base64=tts_b64,
                    auto_open_live_mic=parsed.auto_open_live_mic,
                )
                result_payload = {"status": "alarm_synced_to_device", "trigger_at_epoch_ms": parsed.trigger_at_epoch_ms}
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "spawn_study_subagent":
                parsed = SpawnStudySubagentArgs.model_validate(fn_args)
                subagent_session = await spawn_isolated_study_subagent(req.user_id, persona, parsed, repo, state=state)
                result_payload = {
                    "status": "subagent_spawned",
                    "subagent_interaction_id": subagent_session.subagent_interaction_id,
                    "opening_question": subagent_session.opening_question,
                }
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "search_memory":
                parsed = SearchMemoryArgs.model_validate(fn_args)
                q_emb = await compute_embedding(parsed.query, state=state)
                memories: List[Dict[str, Any]] = []
                if q_emb:
                    vec_str = f"[{','.join(map(str, q_emb))}]"
                    async with pool.acquire() as conn:
                        rows = await conn.fetch(
                            "SELECT * FROM search_episodic_memory($1, $2::vector, $3, 0.60)",
                            req.user_id,
                            vec_str,
                            parsed.top_k,
                        )
                        memories = [dict(r) for r in rows]
                result_payload = {"matches": memories}
                executed_actions.append({"tool": fn_name, "matches_count": len(memories)})

            tool_outputs_for_model.append(
                {
                    "type": "tool_result",
                    "call_id": call.id,
                    "name": fn_name,
                    "output": json.dumps(result_payload, ensure_ascii=False, default=str),
                }
            )

        # Return tool outputs to the SAME server-side interaction via `previous_interaction_id`
        interaction = await state.genai_client.aio.interactions.create(
            model=state.settings.model_orchestrator,
            previous_interaction_id=interaction.id,
            input=tool_outputs_for_model,
            tools=ORCHESTRATOR_TOOL_DECLARATIONS,
            config=types.InteractionConfig(
                thinking_config=types.ThinkingConfig(thinking_level="low"),
                temperature=0.3,
            ),
        )

    spoken_reply = interaction.output_text or "Принято."
    reply_tts_b64 = await synthesize_tts_kick(
        text=spoken_reply,
        state=state,
        style_hint=persona.identity_summary.communication_style,
    )

    # Asynchronously log episodic event + vector embedding to Layer 3 Cold Archive
    async def _log_to_cold_archive():
        emb = await compute_embedding(f"{req.voice_transcript} -> {spoken_reply}", state=state)
        await repo.append_episodic_log(
            user_id=req.user_id,
            event_type="task_snoozed"
            if any(a["tool"] == "reschedule_task" for a in executed_actions)
            else "voice_command",
            raw_transcript=req.voice_transcript,
            system_action={"spoken_reply": spoken_reply, "actions": executed_actions},
            embedding=emb,
        )

    background_tasks.add_task(_log_to_cold_archive)

    return VoiceTurnResponse(
        interaction_id=interaction.id,
        spoken_reply=spoken_reply,
        tts_audio_base64=reply_tts_b64,
        executed_actions=executed_actions,
        alarm_directive=alarm_directive,
        subagent_session=subagent_session,
    )
