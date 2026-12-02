import logging
from typing import Optional
from uuid import UUID

from app.runtime import AppState
from app.services.llm import create_interaction

logger = logging.getLogger("proactive_ai_backend")


# =============================================================================
# 4. SPEECH & EMBEDDING HELPERS (`gemini-3.8-flash-tts` & Embeddings)
# =============================================================================


async def synthesize_tts_kick(
    text: str,
    style_hint: str = "Дружеский, поддерживающий, ясный",
    *,
    state: AppState,
    user_id: UUID | None = None,
    request_id: str | None = None,
    endpoint: str = "service:tts",
) -> Optional[str]:
    """
    Uses `gemini-3.8-flash-tts` via the Interactions API to generate Base64 WAV audio for Android playback.
    """
    try:
        interaction = await create_interaction(
            state.genai_client,
            usage_context=(
                {
                    "state": state,
                    "user_id": user_id,
                    "purpose": "tts",
                    "endpoint": endpoint,
                    "modality": "audio_tts",
                    "request_id": request_id,
                    "input_preview": text,
                    "output_preview_override": "Аудиоответ WAV",
                }
                if user_id is not None
                else None
            ),
            model=state.settings.model_voice_tts,
            input=f"[STYLE: {style_hint}] {text}",
            response_modalities=["audio"],
            response_format={"type": "audio", "mime_type": "audio/wav"},
            generation_config={"speech_config": {"voice": "Fenrir"}},
        )
        # Extract base64 audio payload from interaction output
        return interaction.output_audio.data if interaction.output_audio else None
    except Exception as exc:
        logger.warning(f"TTS synthesis skipped or failed: {exc}")
        return None
