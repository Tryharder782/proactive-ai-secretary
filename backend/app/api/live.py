"""Bidirectional Live bridge with server-confirmed tool results."""

import asyncio
import json
import logging
from datetime import datetime, timezone
from typing import Any
from uuid import UUID

from fastapi import APIRouter, Depends, WebSocket, WebSocketDisconnect
from fastapi.encoders import jsonable_encoder
from google.genai import types

from app.api.auth import get_ws_user_id

from app.db.repository import MemoryRepository
from app.prompts import build_orchestrator_system_prompt, build_orchestrator_turn_input
from app.runtime import AppState, get_runtime
from app.schemas.tools import ORCHESTRATOR_TOOL_DECLARATIONS
from app.services.llm import connect_live
from app.services.tools import BackgroundJob, ToolContext, ToolOutcome, dispatch

logger = logging.getLogger("proactive_ai_backend")
router = APIRouter()


def live_config(system_prompt: str) -> types.LiveConnectConfig:
    """Convert Interactions declarations to the separate Live API tool format."""
    return types.LiveConnectConfig(
        response_modalities=["AUDIO"],
        system_instruction=types.Content(parts=[types.Part.from_text(text=system_prompt)]),
        tools=[
            types.Tool(
                function_declarations=[
                    types.FunctionDeclaration(
                        name=tool["name"],
                        description=tool["description"],
                        parameters_json_schema=tool["parameters"],
                    )
                    for tool in ORCHESTRATOR_TOOL_DECLARATIONS
                ]
            )
        ],
        input_audio_transcription={},
        output_audio_transcription={},
    )


def device_tool_result(name: str, call_id: str | None, outcome: ToolOutcome) -> dict[str, Any]:
    result = dict(outcome.payload)
    if not outcome.is_error:
        if outcome.alarm_directive is not None:
            result["alarm_directive"] = outcome.alarm_directive.model_dump(mode="json")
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


@router.websocket("/ws/v1/live-voice")
async def live_voice_negotiation_ws(
    websocket: WebSocket, user_id: UUID = Depends(get_ws_user_id), state: AppState = Depends(get_runtime)
) -> None:
    """Stream PCM 16kHz up / 24kHz down and execute commands before confirming them to Android."""
    await websocket.accept()
    jobs: list[asyncio.Task[None]] = []
    reason, close_code = "server_closed", 1000
    try:
        repo = MemoryRepository(state.db_pool)
        persona, active_slice_json = await repo.get_persona_and_active_slice(user_id)
        ctx = ToolContext(user_id, persona, repo, state)
        config = live_config(build_orchestrator_system_prompt(persona.to_compact_prompt_block()))
        dynamic_input = build_orchestrator_turn_input(
            current_time_iso=datetime.now(timezone.utc).isoformat(),
            active_tasks_slice_json=active_slice_json,
            user_voice_transcript="",
            trigger_source="power_button",
        )
        async with connect_live(state.genai_client, model=state.settings.model_voice_live, config=config) as session:
            # Dynamic state is user input, never part of the cached system instruction.
            await session.send_client_content(
                turns=types.Content(role="user", parts=[types.Part.from_text(text=dynamic_input)]), turn_complete=False
            )

            async def client_to_gemini() -> str:
                while True:
                    message = await websocket.receive()
                    if message["type"] == "websocket.disconnect":
                        return "client_disconnected"
                    audio = message.get("bytes")
                    if audio is not None:
                        if audio:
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
                    elif control.get("type") == "session_end":
                        return "client_finished"
                    else:
                        raise ValueError("Unsupported Live control frame")

            async def gemini_to_client() -> str:
                completed_calls: dict[str, ToolOutcome] = {}
                rounds = 0
                while True:
                    received = False
                    # SDK receive() stops at each completed model turn; keep listening for later turns.
                    async for response in session.receive():
                        received = True
                        content = response.server_content
                        if content is not None:
                            if content.model_turn:
                                for part in content.model_turn.parts or []:
                                    if part.inline_data and part.inline_data.data:
                                        await websocket.send_bytes(part.inline_data.data)
                                    if part.text:
                                        await websocket.send_json(
                                            {"type": "transcript", "source": "assistant", "text": part.text}
                                        )
                            for source, transcription in (
                                ("user", content.input_transcription),
                                ("assistant", content.output_transcription),
                            ):
                                if transcription and transcription.text:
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
                            if content.turn_complete:
                                rounds = 0
                        calls = response.tool_call.function_calls if response.tool_call else []
                        if calls:
                            new_calls = any(not call.id or call.id not in completed_calls for call in calls)
                            capped = new_calls and rounds >= state.settings.max_tool_rounds
                            if new_calls and not capped:
                                rounds += 1
                            outcomes = []
                            for call in calls:
                                if call.id and call.id in completed_calls:
                                    outcome = completed_calls[call.id]
                                elif capped:
                                    outcome = ToolOutcome(
                                        {"error": "tool_round_limit", "message": "Лимит команд исчерпан."},
                                        is_error=True,
                                    )
                                else:
                                    outcome = await dispatch(call.name, call.args or {}, ctx)
                                    for job in outcome.background_jobs:
                                        jobs.append(asyncio.create_task(_run_background_job(job)))
                                    if call.id:
                                        completed_calls[call.id] = outcome
                                outcomes.append((call, outcome))
                            await session.send_tool_response(
                                function_responses=[
                                    types.FunctionResponse(
                                        id=call.id, name=call.name, response=jsonable_encoder(outcome.payload)
                                    )
                                    for call, outcome in outcomes
                                ]
                            )
                            for call, outcome in outcomes:
                                await websocket.send_json(device_tool_result(call.name, call.id, outcome))
                            if capped:
                                await websocket.send_json(
                                    {
                                        "type": "error",
                                        "code": "tool_round_limit",
                                        "message": "Достигнут лимит команд. Начните новый голосовой запрос.",
                                    }
                                )
                                return "tool_round_limit"
                        if response.go_away is not None:
                            return "server_closing"
                    if not received:
                        return "server_closed"

            pumps = [asyncio.create_task(client_to_gemini()), asyncio.create_task(gemini_to_client())]
            try:
                done, _ = await asyncio.wait(pumps, return_when=asyncio.FIRST_COMPLETED)
                # Read every completed result so simultaneous failures cannot go unobserved.
                results = [task.result() for task in done]
                reason = results[0]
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
