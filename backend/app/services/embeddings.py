import logging
from time import monotonic
from typing import List, Optional
from uuid import UUID

from app.runtime import AppState
from app.services.usage_ledger import extract_embedding_usage, record_usage_event

logger = logging.getLogger("proactive_ai_backend")


# =============================================================================
# 4. SPEECH & EMBEDDING HELPERS (`gemini-3.8-flash-tts` & Embeddings)
# =============================================================================


async def compute_embedding(
    text: str,
    *,
    state: AppState,
    user_id: UUID | None = None,
    request_id: str | None = None,
    endpoint: str = "service:embeddings",
) -> Optional[List[float]]:
    started = monotonic()
    try:
        res = await state.genai_client.aio.models.embed_content(
            model=state.settings.model_embedding,
            contents=text,
            config={"output_dimensionality": 768},
        )
    except Exception as exc:
        logger.warning(f"Embedding generation failed: {exc}")
        if user_id is not None:
            await record_usage_event(
                state,
                user_id=user_id,
                purpose="embedding",
                endpoint=endpoint,
                configured_model=state.settings.model_embedding,
                modality="embedding",
                outcome="error",
                latency_ms=round((monotonic() - started) * 1000),
                request_id=request_id,
                input_preview=text,
            )
        return None
    if user_id is not None:
        inp, cached, out = extract_embedding_usage(res)
        await record_usage_event(
            state,
            user_id=user_id,
            purpose="embedding",
            endpoint=endpoint,
            configured_model=state.settings.model_embedding,
            modality="embedding",
            outcome="completed",
            latency_ms=round((monotonic() - started) * 1000),
            request_id=request_id,
            input_tokens=inp,
            cached_tokens=cached,
            output_tokens=out,
            input_preview=text,
            output_preview="768-d вектор",
        )
    try:
        return res.embeddings[0].values
    except Exception as exc:
        logger.warning(f"Embedding extraction failed: {exc}")
        return None
