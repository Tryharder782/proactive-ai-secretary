"""Bidirectional Live bridge with server-confirmed tool results."""

import asyncio
import json
import logging
from time import monotonic
from datetime import datetime
from typing import Any
from uuid import UUID, uuid4

from fastapi import APIRouter, Depends, HTTPException, WebSocket, WebSocketDisconnect
from fastapi.encoders import jsonable_encoder
from google.genai import types
from pydantic import BaseModel, ConfigDict, Field, PrivateAttr, ValidationError, model_validator

from app.api.auth import get_user_id, get_ws_user_id

from app.db.repository import MemoryRepository
from app.prompts import build_orchestrator_system_prompt, build_orchestrator_turn_input
from app.runtime import AppState, get_runtime
from app.schemas.attachments import MAX_IMAGE_BASE64_CHARS, validate_image_attachment
from app.schemas.tools import ORCHESTRATOR_TOOL_DECLARATIONS
from app.services.llm import connect_live
from app.services.device_feedback import DeviceReceipt
from app.services.tools import BackgroundJob, ToolContext, ToolOutcome, _optional_repo_method, dispatch
from app.services.usage import UsageMeter
from app.services.usage_ledger import build_tool_detail, extract_live_usage, record_usage_event
from app.build_info import get_build_info
from app.services.timer_labels import CurrentRecognition, has_intelligible_words

logger = logging.getLogger("proactive_ai_backend")
router = APIRouter()
DEVICE_RECEIPT_TIMEOUT_SECONDS = 3.0
CANCELLABLE_READONLY_TOOLS = frozenset(
    {"answer_question", "plan_commute", "lookup_place_info", "search_web", "read_webpage", "list_schedule"}
)


class LiveSessionImageRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    image_base64: str = Field(..., min_length=1, max_length=MAX_IMAGE_BASE64_CHARS)
    image_mime_type: str = Field(..., min_length=1, max_length=64)
    _image_bytes: int = PrivateAttr(default=0)

    @model_validator(mode="after")
    def _validate_image(self) -> "LiveSessionImageRequest":
        validated = validate_image_attachment(self.image_base64, self.image_mime_type)
        if validated is None:
            raise ValueError("image_base64 and image_mime_type are required")
        self.image_base64, self.image_mime_type, self._image_bytes = validated
        return self

    @property
    def image_tuple(self) -> tuple[str, str]:
        return (self.image_base64, self.image_mime_type)

    @property
    def image_bytes(self) -> int:
        return self._image_bytes


def _require_live_context(state: AppState, session_id: str, user_id: UUID) -> ToolContext:
    entry = state.live_sessions.get(session_id)
    if entry is None:
        raise HTTPException(status_code=404, detail="Live session not found")
    owner_id, ctx = entry
    if owner_id != user_id:
        raise HTTPException(status_code=404, detail="Live session not found")
    return ctx


@router.post("/api/v1/live-voice/{session_id}/image")
async def attach_live_session_image(
    session_id: str,
    req: LiveSessionImageRequest,
    user_id: UUID = Depends(get_user_id),
    state: AppState = Depends(get_runtime),
) -> dict[str, Any]:
    """Attach or replace the current screenshot/photo for an active Live Voice session."""
    ctx = _require_live_context(state, session_id, user_id)
    ctx.attached_image = req.image_tuple
    logger.info("live_image_attached session_id=%s bytes=%s", session_id, req.image_bytes)
    return {"status": "attached", "has_image": True, "image_bytes": req.image_bytes}


@router.delete("/api/v1/live-voice/{session_id}/image")
async def clear_live_session_image(
    session_id: str,
    user_id: UUID = Depends(get_user_id),
    state: AppState = Depends(get_runtime),
) -> dict[str, Any]:
    """Clear any attached screenshot/photo from an active Live Voice session."""
    ctx = _require_live_context(state, session_id, user_id)
    ctx.attached_image = None
    logger.info("live_image_cleared session_id=%s", session_id)
    return {"status": "cleared", "has_image": False}


def live_config(
    system_prompt: str, *, transcription_languages: list[str] | None = None,
    transcription_vocabulary: list[str] | None = None,
) -> types.LiveConnectConfig:
    """Convert Interactions declarations to the separate Live API tool format."""
    return types.LiveConnectConfig(
        response_modalities=["AUDIO"],
        system_instruction=types.Content(parts=[types.Part.from_text(text=system_prompt)]),
        thinking_config=types.ThinkingConfig(include_thoughts=False),
        realtime_input_config=types.RealtimeInputConfig(
            automatic_activity_detection=types.AutomaticActivityDetection(
                start_of_speech_sensitivity=types.StartSensitivity.START_SENSITIVITY_HIGH,
                end_of_speech_sensitivity=types.EndSensitivity.END_SENSITIVITY_LOW,
                prefix_padding_ms=100,
                silence_duration_ms=950,
            )
        ),
        tools=[
            types.Tool(
                function_declarations=[
                    types.FunctionDeclaration(
                        name=tool["name"],
                        description=tool["description"],
                        behavior=types.Behavior.BLOCKING,
                        parameters_json_schema=tool["parameters"],
                    )
                    for tool in ORCHESTRATOR_TOOL_DECLARATIONS
                ]
            )
        ],
        input_audio_transcription=types.AudioTranscriptionConfig(
            language_codes=transcription_languages,
            custom_vocabulary=transcription_vocabulary,
        ),
        output_audio_transcription={},
    )


def device_tool_result(name: str, call_id: str | None, outcome: ToolOutcome) -> dict[str, Any]:
    result = dict(outcome.payload)
    if not outcome.is_error:
        if outcome.alarm_directive is not None:
            result["alarm_directive"] = outcome.alarm_directive.model_dump(mode="json")
        if outcome.timer_cancellation is not None:
            result["timer_cancellation"] = outcome.timer_cancellation.model_dump(mode="json")
        if outcome.subagent_session is not None:
            result["subagent_session"] = outcome.subagent_session.model_dump(mode="json")
    return jsonable_encoder(
        {"type": "tool_result", "call_id": call_id, "name": name, "ok": not outcome.is_error, "result": result}
    )


async def _run_background_job(job: BackgroundJob) -> None:
    try:
        await job.function(*job.args, **job.kwargs)
    except Exception:
        logger.warning("Live background job failed")


async def _log_live_tool_turn(
    ctx: ToolContext,
    recognized_text: str,
    actions: list[dict[str, Any]],
    task_id: str | None,
) -> None:
    append_log = _optional_repo_method(ctx.repo, "append_episodic_log")
    if append_log is None or not actions:
        return
    valid_task_id: str | None = None
    if task_id:
        try:
            valid_task_id = str(UUID(str(task_id)))
        except ValueError:
            valid_task_id = None
    event_type = (
        "task_snoozed"
        if any(a.get("tool") == "reschedule_task" for a in actions)
        else "voice_command"
    )
    transcript = recognized_text.strip() or ", ".join(str(a.get("tool")) for a in actions)
    try:
        await append_log(
            user_id=ctx.user_id,
            event_type=event_type,
            raw_transcript=transcript,
            system_action={"actions": actions, "source": "live_voice"},
            task_id=valid_task_id,
        )
    except Exception:
        logger.warning("Live episodic log write failed")


class LiveToolQueue:
    """Keep receiving cancellation while serialized dispatcher calls are in flight."""

    def __init__(self, session: Any, websocket: WebSocket, ctx: ToolContext, jobs: list[asyncio.Task[None]]) -> None:
        self.session, self.websocket, self.ctx, self.jobs = session, websocket, ctx, jobs
        self.queue: asyncio.Queue[tuple[list[types.FunctionCall], bool, str, bool]] = asyncio.Queue()
        self.completed: dict[str, ToolOutcome] = {}
        self.seen: set[str] = set()
        self.call_names: dict[str, str] = {}
        self.cancelled: set[str] = set()
        self.running: set[str] = set()
        self.rounds = 0
        self.pending_receipts: dict[str, asyncio.Future[DeviceReceipt]] = {}
        self.receipts_supported = False
        self.cancellable_tasks: dict[str, asyncio.Task[ToolOutcome]] = {}

    def receive_receipt(self, control: dict[str, Any]) -> None:
        try:
            receipt = DeviceReceipt.model_validate(control)
        except ValidationError:
            return
        pending = self.pending_receipts.get(receipt.call_id)
        if pending is not None and not pending.done():
            pending.set_result(receipt)

    async def notify_device(self, call: types.FunctionCall, outcome: ToolOutcome) -> dict[str, str] | None:
        frame = device_tool_result(call.name, call.id, outcome)
        if call.id and call.id in self.cancelled:
            frame["cancel_requested"] = True
        needs_receipt = not outcome.is_error and (
            outcome.alarm_directive is not None
            or outcome.timer_cancellation is not None
            or call.name == "reschedule_task"
            or (call.name == "create_task" and not outcome.payload.get("delegated", False))
        )
        future = asyncio.get_running_loop().create_future() if needs_receipt and call.id and self.receipts_supported else None
        if future is not None:
            self.pending_receipts[call.id] = future
        try:
            await self.websocket.send_json(frame)
            if not needs_receipt:
                return None
            if future is not None:
                try:
                    async with asyncio.timeout(DEVICE_RECEIPT_TIMEOUT_SECONDS):
                        receipt = await future
                        if outcome.timer_cancellation is not None and receipt.reminder_status not in {"cancelled", "failed"}:
                            return {"status": "unconfirmed", "reminder_status": "unknown", "clock_status": "unknown"}
                        return receipt.result()
                except TimeoutError:
                    pass
            return {"status": "unconfirmed", "reminder_status": "unknown", "clock_status": "unknown"}
        finally:
            if future is not None:
                self.pending_receipts.pop(call.id, None)
                if not future.done():
                    future.cancel()

    def enqueue(self, calls: list[types.FunctionCall], recognized_text: str = "", recognition_complete: bool = False) -> None:
        new_calls = any(not call.id or call.id not in self.seen | self.cancelled for call in calls)
        capped = new_calls and self.rounds >= self.ctx.state.settings.max_tool_rounds
        if new_calls and not capped:
            self.rounds += 1
        for call in calls:
            if call.id and call.name:
                self.call_names[call.id] = call.name
        self.seen.update(call.id for call in calls if call.id)
        self.queue.put_nowait((calls, capped, recognized_text, recognition_complete))

    async def cancel(self, ids: list[str]) -> None:
        self.cancelled.update(ids)
        cancelled_calls = []
        readonly_aborted_ids = []
        for call_id in ids:
            execution_state = (
                "finished"
                if call_id in self.completed
                else "running"
                if call_id in self.running
                else "not_started"
            )
            tool_name = self.call_names.get(call_id)
            if tool_name in CANCELLABLE_READONLY_TOOLS and execution_state != "finished":
                readonly_aborted_ids.append(call_id)
            cancelled_calls.append({"call_id": call_id, "execution_state": execution_state})
        for call_id in ids:
            task = self.cancellable_tasks.get(call_id)
            if task is not None and not task.done():
                task.cancel()
        payload: dict[str, Any] = {"type": "tool_cancelled", "calls": cancelled_calls}
        if readonly_aborted_ids:
            payload["readonly_aborted_ids"] = readonly_aborted_ids
        await self.websocket.send_json(payload)

    async def _execute_call(self, call: types.FunctionCall) -> ToolOutcome | None:
        """Execute a tool call, allowing only idempotent read-only calls to abort on cancel."""
        if call.name not in CANCELLABLE_READONLY_TOOLS:
            if call.id:
                self.running.add(call.id)
            try:
                # Never abort a running dispatch on a provider cancellation: it may have committed.
                return await dispatch(call.name, call.args or {}, self.ctx)
            finally:
                if call.id:
                    self.running.discard(call.id)
        task = asyncio.create_task(dispatch(call.name, call.args or {}, self.ctx))
        if call.id:
            self.running.add(call.id)
            self.cancellable_tasks[call.id] = task
        try:
            outcome = await task
        except asyncio.CancelledError:
            current = asyncio.current_task()
            # Re-raise if this queue task itself is being shut down; absorb per-call cancel.
            if current is not None and current.cancelling() > 0:
                if not task.done():
                    task.cancel()
                await asyncio.gather(task, return_exceptions=True)
                raise
            logger.info("live_tool_cancelled_readonly tool=%s call_id=%s", call.name, call.id)
            return None
        finally:
            if call.id:
                self.running.discard(call.id)
                self.cancellable_tasks.pop(call.id, None)
        if call.id and call.id in self.cancelled:
            logger.info("live_tool_cancelled_readonly tool=%s call_id=%s", call.name, call.id)
            return None
        return outcome

    async def run(self) -> str:
        while True:
            calls, capped, recognized_text, recognition_complete = await self.queue.get()
            self.ctx.recognized_text = recognized_text
            self.ctx.recognition_complete = recognition_complete
            try:
                outcomes = []
                for call in calls:
                    if call.id and call.id in self.cancelled:
                        continue
                    if call.id and call.id in self.completed:
                        outcome = self.completed[call.id]
                    elif capped:
                        outcome = ToolOutcome(
                            {"error": "tool_round_limit", "message": "Лимит команд исчерпан."}, is_error=True
                        )
                    else:
                        started = monotonic()
                        outcome = await self._execute_call(call)
                        if outcome is None:
                            continue
                        latency_ms = round((monotonic() - started) * 1000)
                        if call.name == "answer_question":
                            weather_items = [
                                item for item in (outcome.payload.get("weather") or []) if isinstance(item, dict)
                            ]
                            weather_statuses = [
                                item.get("status") for item in weather_items if item.get("status") is not None
                            ]
                            logger.info(
                                "live_tool_completed tool=%s call_id=%s is_error=%s latency_ms=%s route=%s has_image=%s weather_calls=%s weather_statuses=%s",
                                call.name,
                                call.id,
                                outcome.is_error,
                                latency_ms,
                                outcome.payload.get("route"),
                                bool(outcome.payload.get("has_image")),
                                len(weather_items),
                                json.dumps(weather_statuses),
                            )
                        else:
                            logger.info(
                                "live_tool_completed tool=%s call_id=%s is_error=%s latency_ms=%s",
                                call.name,
                                call.id,
                                outcome.is_error,
                                latency_ms,
                            )
                        for job in outcome.background_jobs:
                            self.jobs.append(asyncio.create_task(_run_background_job(job)))
                        if call.id:
                            self.completed[call.id] = outcome
                    outcomes.append((call, outcome))
                responses = []
                for call, outcome in outcomes:
                    feedback = await self.notify_device(call, outcome)
                    payload = dict(outcome.payload)
                    if feedback is not None:
                        payload["device_execution"] = feedback
                    if not call.id or call.id not in self.cancelled:
                        responses.append(types.FunctionResponse(id=call.id, name=call.name, response=jsonable_encoder(payload)))
                if responses:
                    await self.session.send_tool_response(function_responses=responses)
                actions = [outcome.action for _, outcome in outcomes if outcome.action is not None]
                if actions:
                    first_task_id = next(
                        (
                            str(outcome.payload["task_id"])
                            for _, outcome in outcomes
                            if isinstance(outcome.payload, dict) and outcome.payload.get("task_id")
                        ),
                        None,
                    )
                    self.jobs.append(
                        asyncio.create_task(
                            _log_live_tool_turn(self.ctx, recognized_text, actions, first_task_id)
                        )
                    )
                if capped and outcomes:
                    await self.websocket.send_json(
                        {
                            "type": "error",
                            "code": "tool_round_limit",
                            "message": "Достигнут лимит команд. Начните новый голосовой запрос.",
                        }
                    )
                    return "tool_round_limit"
            finally:
                self.queue.task_done()


@router.websocket("/ws/v1/live-voice")
async def live_voice_negotiation_ws(
    websocket: WebSocket,
    user_id: UUID = Depends(get_ws_user_id),
    state: AppState = Depends(get_runtime),
    locked_task_id: str | None = None,
) -> None:
    """Stream PCM 16kHz up / 24kHz down and execute commands before confirming them to Android."""
    await websocket.accept()
    setup_started = monotonic()
    jobs: list[asyncio.Task[None]] = []
    reason, close_code = "server_closed", 1000
    live_session_id = str(uuid4())
    valid_locked_task_id: str | None = None
    if locked_task_id:
        try:
            valid_locked_task_id = str(UUID(locked_task_id.strip()))
        except ValueError:
            valid_locked_task_id = None
    live_turn_started = monotonic()
    live_turn_tools: list[str] = []
    live_turn_tool_details: list[dict[str, Any]] = []
    live_turn_prev_phrases: list[str] = []
    live_turn_input_text = ""
    live_turn_output_parts: list[str] = []
    live_turn_model_text_parts: list[str] = []
    live_turn_usage_meta: Any | None = None
    live_turn_seq = 1

    async def flush_live_turn_usage(turn_outcome: str) -> None:
        nonlocal live_turn_started, live_turn_usage_meta, live_turn_seq, live_turn_input_text
        if live_turn_usage_meta is None and not live_turn_tools:
            return
        inp, cached, out = extract_live_usage(live_turn_usage_meta)
        tools_snapshot = list(live_turn_tools)
        tool_details_snapshot = list(live_turn_tool_details)
        inp_preview = live_turn_input_text.strip() or None
        out_preview = "".join(live_turn_output_parts).strip() or "".join(live_turn_model_text_parts).strip() or None
        live_turn_usage_meta = None
        live_turn_tools.clear()
        live_turn_tool_details.clear()
        live_turn_prev_phrases.clear()
        live_turn_input_text = ""
        live_turn_output_parts.clear()
        live_turn_model_text_parts.clear()
        seq = live_turn_seq
        live_turn_seq += 1
        started_t = live_turn_started
        live_turn_started = monotonic()
        turn_request_id = f"{live_session_id}:t{seq}"
        await record_usage_event(
            state,
            user_id=user_id,
            purpose="live_voice",
            endpoint="/ws/v1/live-voice",
            configured_model=state.settings.model_voice_live,
            modality="live_audio",
            outcome=turn_outcome,
            latency_ms=round((monotonic() - started_t) * 1000),
            tools_invoked=tools_snapshot,
            request_id=turn_request_id,
            session_id=live_session_id,
            round_index=seq,
            input_tokens=inp,
            cached_tokens=cached,
            output_tokens=out,
            input_preview=inp_preview,
            output_preview=out_preview,
            tool_details=tool_details_snapshot,
        )

    try:
        repo = MemoryRepository(state.db_pool)
        persona, active_slice_json = await repo.get_persona_and_active_slice(user_id)
        initial_turn_req_id = f"{live_session_id}:t{live_turn_seq}"
        ctx = ToolContext(
            user_id,
            persona,
            repo,
            state,
            usage_meter=UsageMeter(
                scope="live", user_id=user_id, request_id=initial_turn_req_id, endpoint="/ws/v1/live-voice"
            ),
            request_id=initial_turn_req_id,
            locked_task_id=valid_locked_task_id,
        )
        config = live_config(
            build_orchestrator_system_prompt(persona.to_compact_prompt_block()),
            transcription_languages=state.settings.voice_transcription_languages,
            transcription_vocabulary=state.settings.voice_transcription_vocabulary.get(user_id, []),
        )
        dynamic_input = build_orchestrator_turn_input(
            current_time_iso=datetime.now(persona.timezone_info).isoformat(),
            active_tasks_slice_json=active_slice_json,
            user_voice_transcript="",
            trigger_source="lock_screen_negotiation" if valid_locked_task_id else "power_button",
            locked_task_id=valid_locked_task_id,
        )
        async with connect_live(state.genai_client, model=state.settings.model_voice_live, config=config) as session:
            if session.setup_complete is None:
                raise RuntimeError("Provider setup was not confirmed")
            # Dynamic state is user input, never part of the cached system instruction.
            await session.send_client_content(
                turns=types.Content(role="user", parts=[types.Part.from_text(text=dynamic_input)]), turn_complete=False
            )
            state.live_sessions[live_session_id] = (user_id, ctx)
            await websocket.send_json({
                "type": "session_ready",
                "protocol": 1,
                "live_session_id": live_session_id,
                "setup_ms": round((monotonic() - setup_started) * 1000),
            })

            executor = LiveToolQueue(session, websocket, ctx, jobs)
            turn_audio_received = False

            async def client_to_gemini() -> str:
                nonlocal turn_audio_received
                while True:
                    message = await websocket.receive()
                    if message["type"] == "websocket.disconnect":
                        return "client_disconnected"
                    audio = message.get("bytes")
                    if audio is not None:
                        if audio:
                            turn_audio_received = True
                            await session.send_realtime_input(
                                audio=types.Blob(data=audio, mime_type="audio/pcm;rate=16000")
                            )
                        continue
                    try:
                        control = json.loads(message.get("text") or "")
                    except (ValueError, TypeError) as exc:
                        raise ValueError("Invalid Live control frame") from exc
                    if not isinstance(control, dict):
                        raise ValueError("Invalid Live control frame")
                    if control.get("type") == "audio_stream_end":
                        await session.send_realtime_input(audio_stream_end=True)
                        await websocket.send_json({"type": "turn_state", "state": "input_ended", "source": "manual"})
                    elif control.get("type") == "device_result":
                        executor.receive_receipt(control)
                    elif control.get("type") == "client_capabilities":
                        version = control.get("device_receipts")
                        executor.receipts_supported = type(version) is int and version == 1
                    elif control.get("type") == "session_end":
                        return "client_finished"
                    else:
                        raise ValueError("Unsupported Live control frame")

            async def gemini_to_client() -> str:
                nonlocal turn_audio_received, live_turn_started, live_turn_usage_meta, live_turn_input_text
                recognition = CurrentRecognition()
                diagnostic_connection = str(uuid4())
                diagnostic_revision = get_build_info().revision
                diagnostic_sequence, diagnostic_turn = 0, 1
                pending_input_ended = False
                turn_saw_transcript = False

                def turn_speech_allowed() -> bool:
                    requires_words = turn_audio_received or turn_saw_transcript
                    return (not requires_words) or has_intelligible_words(recognition.text)

                async def flush_pending_input_ended() -> None:
                    nonlocal pending_input_ended
                    if pending_input_ended:
                        pending_input_ended = False
                        await websocket.send_json({"type": "turn_state", "state": "input_ended", "source": "provider"})

                while True:
                    received = False
                    # SDK receive() stops at each completed model turn; keep listening for later turns.
                    async for response in session.receive():
                        received = True
                        if getattr(response, "usage_metadata", None) is not None:
                            live_turn_usage_meta = response.usage_metadata
                        activity = response.voice_activity
                        if activity and activity.voice_activity_type in {
                            types.VoiceActivityType.ACTIVITY_START, types.VoiceActivityType.ACTIVITY_END,
                        }:
                            if activity.voice_activity_type == types.VoiceActivityType.ACTIVITY_START:
                                if live_turn_usage_meta is None and not live_turn_tools:
                                    live_turn_started = monotonic()
                                await websocket.send_json({
                                    "type": "turn_state",
                                    "state": "speech_start",
                                    "source": "provider",
                                })
                            elif turn_speech_allowed():
                                pending_input_ended = False
                                await websocket.send_json({
                                    "type": "turn_state",
                                    "state": "input_ended",
                                    "source": "provider",
                                })
                            else:
                                # Hold THINKING state until actual intelligible words are recognized.
                                pending_input_ended = True
                        content = response.server_content
                        if content is not None:
                            if content.input_transcription is not None:
                                turn_saw_transcript = True
                                if (
                                    content.input_transcription.text
                                    and recognition.finished
                                    and recognition.text.strip()
                                ):
                                    live_turn_prev_phrases.append(recognition.text.strip())
                                recognition.append(content.input_transcription.text, content.input_transcription.finished)
                                combined_input = " ".join(
                                    part for part in [*live_turn_prev_phrases, recognition.text.strip()] if part
                                ).strip()
                                if combined_input:
                                    live_turn_input_text = combined_input
                                if pending_input_ended and has_intelligible_words(recognition.text):
                                    await flush_pending_input_ended()
                                if user_id in state.settings.voice_diagnostic_users and (
                                    content.input_transcription.text or content.input_transcription.finished
                                ):
                                    diagnostic_sequence += 1
                                    state.diagnostics_store.record_voice_recognition(
                                        user_id=user_id, connection_id=diagnostic_connection,
                                        provider_turn=diagnostic_turn, sequence=diagnostic_sequence,
                                        fragment=content.input_transcription.text, recognized_text=recognition.text,
                                        finished=content.input_transcription.finished, truncated=recognition.overflow,
                                        model=state.settings.model_voice_live, api_revision=diagnostic_revision,
                                    )
                            speech_allowed = turn_speech_allowed()
                            if speech_allowed:
                                if pending_input_ended:
                                    await flush_pending_input_ended()
                                if content.model_turn:
                                    for part in content.model_turn.parts or []:
                                        if part.inline_data and part.inline_data.data:
                                            await websocket.send_bytes(part.inline_data.data)
                                        if part.text and not getattr(part, "thought", False):
                                            live_turn_model_text_parts.append(part.text)
                                            await websocket.send_json(
                                                {"type": "transcript", "source": "assistant", "text": part.text}
                                            )
                                for source, transcription in (
                                    ("user", content.input_transcription),
                                    ("assistant", content.output_transcription),
                                ):
                                    if transcription and transcription.text:
                                        if source == "assistant":
                                            live_turn_output_parts.append(transcription.text)
                                        await websocket.send_json(
                                            {
                                                "type": "transcript",
                                                "source": source,
                                                "text": transcription.text,
                                                "finished": bool(transcription.finished),
                                            }
                                        )
                                if content.interrupted:
                                    await websocket.send_json(
                                        {"type": "transcript", "source": "assistant", "text": "", "interrupted": True}
                                    )
                            elif content.input_transcription and content.input_transcription.text and has_intelligible_words(
                                content.input_transcription.text
                            ):
                                await websocket.send_json(
                                    {
                                        "type": "transcript",
                                        "source": "user",
                                        "text": content.input_transcription.text,
                                        "finished": bool(content.input_transcription.finished),
                                    }
                                )
                            if content.turn_complete:
                                executor.rounds = 0
                                if turn_speech_allowed():
                                    await websocket.send_json(
                                        {"type": "turn_state", "state": "complete", "source": "provider"}
                                    )
                                else:
                                    await websocket.send_json(
                                        {"type": "turn_state", "state": "ignored_noise", "source": "provider"}
                                    )
                        if response.tool_call_cancellation is not None:
                            await executor.cancel(response.tool_call_cancellation.ids or [])
                        calls = response.tool_call.function_calls if response.tool_call else []
                        if calls:
                            if turn_speech_allowed():
                                turn_req_id = f"{live_session_id}:t{live_turn_seq}"
                                ctx.request_id = turn_req_id
                                if ctx.usage_meter is not None:
                                    ctx.usage_meter.request_id = turn_req_id
                                live_turn_tools.extend(c.name for c in calls if getattr(c, "name", None))
                                live_turn_tool_details.extend(
                                    build_tool_detail(c.name, getattr(c, "args", None), status="called")
                                    for c in calls
                                    if getattr(c, "name", None)
                                )
                                await flush_pending_input_ended()
                                await websocket.send_json({"type": "turn_state", "state": "tool_running", "source": "provider"})
                                executor.enqueue(calls, recognition.snapshot(), recognition.complete_phrase())
                            else:
                                responses = [
                                    types.FunctionResponse(
                                        id=call.id,
                                        name=call.name,
                                        response={
                                            "error": "unrecognized_speech",
                                            "message": "No intelligible words recognized; do not act or speak.",
                                        },
                                    )
                                    for call in calls
                                    if call.id
                                ]
                                if responses:
                                    await session.send_tool_response(function_responses=responses)
                        if content is not None and content.turn_complete:
                            await flush_live_turn_usage("completed")
                            recognition.complete_turn()
                            next_req_id = f"{live_session_id}:t{live_turn_seq}"
                            ctx.request_id = next_req_id
                            if ctx.usage_meter is not None:
                                ctx.usage_meter.request_id = next_req_id
                            pending_input_ended = False
                            turn_saw_transcript = False
                            turn_audio_received = False
                            diagnostic_turn += 1
                        if response.go_away is not None:
                            await executor.queue.join()
                            return "server_closing"
                    if not received:
                        await executor.queue.join()
                        return "server_closed"

            pumps = [
                asyncio.create_task(client_to_gemini()),
                asyncio.create_task(gemini_to_client()),
                asyncio.create_task(executor.run()),
            ]
            try:
                done, _ = await asyncio.wait(pumps, return_when=asyncio.FIRST_COMPLETED)
                # Read every completed result so simultaneous failures cannot go unobserved.
                results = [task.result() for task in done]
                reason = "tool_round_limit" if "tool_round_limit" in results else results[0]
            finally:
                for task in pumps:
                    if not task.done():
                        task.cancel()
                await asyncio.gather(*pumps, return_exceptions=True)
    except asyncio.CancelledError:
        for job in jobs:
            job.cancel()
        raise
    except WebSocketDisconnect:
        reason = "client_disconnected"
    except Exception as exc:
        reason, close_code = "error", 1011
        logger.warning("Live voice session failed: %s", type(exc).__name__)
        state.diagnostics_store.record_server_log(
            level="warning",
            logger_name="proactive_ai_backend.live",
            message="Live voice session failed",
            exception_type=type(exc).__name__,
            exception_detail=str(exc),
        )
        try:
            await websocket.send_json(
                {
                    "type": "error",
                    "code": "live_session_error",
                    "message": "Голосовая связь прервана. Повторите подключение.",
                }
            )
        except (RuntimeError, WebSocketDisconnect):
            pass
    finally:
        if live_turn_usage_meta is not None or live_turn_tools:
            try:
                await flush_live_turn_usage("error" if reason == "error" else "cancelled")
            except BaseException:
                pass
        state.live_sessions.pop(live_session_id, None)
        try:
            await websocket.send_json({"type": "session_end", "reason": reason})
            await websocket.close(code=close_code)
        except (RuntimeError, WebSocketDisconnect):
            pass
        try:
            if jobs:
                await asyncio.gather(*jobs)
        except asyncio.CancelledError:
            for job in jobs:
                job.cancel()
            await asyncio.gather(*jobs, return_exceptions=True)
            raise
