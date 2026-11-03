import asyncio
import logging
from uuid import UUID

from fastapi import APIRouter, Depends, WebSocket, WebSocketDisconnect
from google.genai import types

from app.db.repository import MemoryRepository
from app.prompts import (
    build_orchestrator_system_prompt,
)
from app.runtime import AppState, get_runtime
from app.schemas.tools import (
    ORCHESTRATOR_TOOL_DECLARATIONS,
)

logger = logging.getLogger("proactive_ai_backend")

router = APIRouter()


# =============================================================================
# 9. REAL-TIME BIDIRECTIONAL AUDIO STREAM (`gemini-3.8-live` WebSocket)
# =============================================================================

@router.websocket("/ws/v1/live-voice/{user_id}")
async def live_voice_negotiation_ws(websocket: WebSocket, user_id: UUID, state: AppState = Depends(get_runtime)):
    """
    Full-duplex WebSocket bridge between the Android 17 client (Power Button Overlay or
    FullScreenIntent Lock Screen) and `gemini-3.8-live`.
    Streams raw PCM 16kHz audio chunks in and receives low-latency audio + tool call triggers out.
    """
    await websocket.accept()
    repo = MemoryRepository(state.db_pool)
    persona, active_slice_json = await repo.get_persona_and_active_slice(user_id)

    system_prompt = (
        f"{build_orchestrator_system_prompt(persona.to_compact_prompt_block())}\n"
        f"<ACTIVE_TASKS_36H>{active_slice_json}</ACTIVE_TASKS_36H>"
    )

    live_config = types.LiveConnectConfig(
        response_modalities=["AUDIO"],
        system_instruction=types.Content(parts=[types.Part.from_text(text=system_prompt)]),
        tools=ORCHESTRATOR_TOOL_DECLARATIONS,
    )

    try:
        async with state.genai_client.aio.live.connect(
            model=state.settings.model_voice_live,
            config=live_config,
        ) as live_session:

            async def _client_to_gemini():
                try:
                    while True:
                        msg = await websocket.receive_bytes()
                        await live_session.send(
                            input=types.LiveClientRealtimeInput(
                                media_chunks=[types.Blob(data=msg, mime_type="audio/pcm;rate=16000")]
                            )
                        )
                except WebSocketDisconnect:
                    pass

            async def _gemini_to_client():
                async for response in live_session.receive():
                    server_content = getattr(response, "server_content", None)
                    if server_content and server_content.model_turn:
                        for part in server_content.model_turn.parts:
                            if part.inline_data and part.inline_data.data:
                                await websocket.send_bytes(part.inline_data.data)
                            elif part.text:
                                await websocket.send_json({"type": "transcript", "text": part.text})

                    # Handle live function calls (e.g., voice snooze negotiation during alarm)
                    tool_call = getattr(response, "tool_call", None)
                    if tool_call and tool_call.function_calls:
                        for fc in tool_call.function_calls:
                            await websocket.send_json({"type": "tool_call_executed", "name": fc.name, "args": fc.args})

            await asyncio.gather(_client_to_gemini(), _gemini_to_client())

    except WebSocketDisconnect:
        logger.info(f"Live voice WebSocket closed by Android client (user={user_id})")
    except Exception as exc:
        logger.error(f"Live voice WebSocket error: {exc}")
        await websocket.close(code=1011)
