import logging
from typing import Optional

from google.genai import types

from app.runtime import AppState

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
        interaction = await state.genai_client.aio.interactions.create(
            model=state.settings.model_voice_tts,
            input=f"[STYLE: {style_hint}] {text}",
            config=types.InteractionConfig(
                response_modalities=["AUDIO"],
                speech_config=types.SpeechConfig(
                    voice_config=types.VoiceConfig(prebuilt_voice_config=types.PrebuiltVoiceConfig(voice_name="Fenrir"))
                ),
            ),
        )
        # Extract base64 audio payload from interaction output
        for part in getattr(interaction, "outputs", []):
            if hasattr(part, "inline_data") and part.inline_data:
                return part.inline_data.data
        return None
    except Exception as exc:
        logger.warning(f"TTS synthesis skipped or failed: {exc}")
        return None
