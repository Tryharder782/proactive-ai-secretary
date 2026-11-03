import logging
from typing import Optional

from app.runtime import AppState
from app.services.llm import create_interaction

logger = logging.getLogger("proactive_ai_backend")


# =============================================================================
# 4. SPEECH & EMBEDDING HELPERS (`gemini-3.8-flash-tts` & Embeddings)
# =============================================================================


async def synthesize_tts_kick(
    text: str, style_hint: str = "Sarcastic, energetic, brisk", *, state: AppState
) -> Optional[str]:
    """
    Uses `gemini-3.8-flash-tts` via the Interactions API to generate low-latency voice audio (Base64 PCM/MP3).
    """
    try:
        interaction = await create_interaction(
            state.genai_client,
            model=state.settings.model_voice_tts,
            input=f"[STYLE: {style_hint}] {text}",
            response_modalities=["audio"],
            response_format={"type": "audio", "mime_type": "audio/l16"},
            generation_config={"speech_config": {"voice": "Fenrir"}},
        )
        # Extract base64 audio payload from interaction output
        return interaction.output_audio.data if interaction.output_audio else None
    except Exception as exc:
        logger.warning(f"TTS synthesis skipped or failed: {exc}")
        return None
