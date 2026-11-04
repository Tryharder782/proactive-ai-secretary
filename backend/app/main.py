"""
Stage 2 (Part 2): FastAPI Backend Core & Multi-Agent Orchestrator
Stack: November 2026 | Python 3.12+ | FastAPI | asyncpg | google-genai SDK (Interactions API)
Strictly NO legacy `generate_content` calls — uses `client.aio.interactions.create` exclusively.

Key Features Implemented:
1. Orchestrator Engine (`gemini-3.8-flash`) with dynamic `thinking_level` ("low" vs "high")
   and server-side state chaining via `previous_interaction_id`.
2. Isolated Subagent Tutor (`gemini-4-argon`) with zero prior history (`previous_interaction_id=None`)
   and 95% Implicit Prefix Caching on study materials.
3. Background Homework Worker ("Халтура" auto-drafter) via FastAPI BackgroundTasks / Celery-ready worker.
4. Nightly Archivist (03:00 AM consolidation) on the configured lightweight model updating Layer 1 `user_persona_state`.
5. Bidirectional Low-Latency Voice WebSocket proxy for `gemini-3.8-live` + TTS generation via `gemini-3.8-flash-tts`.
"""

import logging
from contextlib import asynccontextmanager

import asyncpg
from fastapi import FastAPI
from google import genai
from pydantic import ValidationError

from app.api import internal, live, orchestrator, subagent
from app.config import Settings
from app.db.pool import init_connection
from app.runtime import AppState

logger = logging.getLogger("proactive_ai_backend")
logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s")


# =============================================================================
# 1. CONFIGURATION & LIFESPAN (Database Pool + GenAI Client)
# =============================================================================

@asynccontextmanager
async def lifespan(app: FastAPI):
    state = AppState()
    app.state.runtime = state
    try:
        state.settings = Settings()
    except ValidationError as exc:
        fields = ", ".join(".".join(map(str, error["loc"])).upper() for error in exc.errors())
        raise RuntimeError(
            f"Ошибка настроек: {fields}. Проверьте переменные окружения или .env; "
            "GEMINI_API_KEY обязателен и не должен быть пустым."
        ) from None
    logger.info("Initializing PostgreSQL pool and Google GenAI Client (Interactions API)...")
    state.db_pool = await asyncpg.create_pool(dsn=state.settings.database_url, min_size=5, max_size=20, init=init_connection)
    state.genai_client = genai.Client(api_key=state.settings.gemini_api_key.get_secret_value())
    yield
    await state.db_pool.close()


def create_app() -> FastAPI:
    app = FastAPI(
        title="Proactive AI Life-Manager & Escalation Engine",
        version="2026.11.1",
        lifespan=lifespan,
    )
    for router in (orchestrator.router, subagent.router, live.router, internal.router):
        app.include_router(router)
    return app


app = create_app()
