import logging
from typing import List, Optional

from app.runtime import AppState

logger = logging.getLogger("proactive_ai_backend")


# =============================================================================
# 4. SPEECH & EMBEDDING HELPERS (`gemini-3.8-flash-tts` & Embeddings)
# =============================================================================

async def compute_embedding(text: str, *, state: AppState) -> Optional[List[float]]:
    try:
        res = await state.genai_client.aio.models.embed_content(
            model=state.settings.model_embedding,
            contents=text,
            config={"output_dimensionality": 768},
        )
        return res.embeddings[0].values
    except Exception as exc:
        logger.warning(f"Embedding generation failed: {exc}")
        return None
