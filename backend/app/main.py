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

import asyncio
import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

import asyncpg
from fastapi import FastAPI
from google import genai
from pydantic import ValidationError

from app.api import (
    analytics,
    artifacts,
    diagnostics,
    finance,
    health,
    ideas,
    internal,
    live,
    materials,
    orchestrator,
    persona,
    places,
    subagent,
    system,
    tasks,
    timers,
)
from app.api import questions
from app.build_info import API_VERSION
from app.config import Settings
from app.db.pool import init_connection
from app.runtime import AppState
from app.services.artifacts import LocalArtifactStore
from app.services.diagnostics import ensure_diagnostics_log_handler
from app.workers.artifact_cleanup import run_artifact_cleanup
from app.workers.scheduler import run_archivist_scheduler
from app.workers.homework_recovery import run_homework_recovery

logger = logging.getLogger("proactive_ai_backend")
logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s")
ensure_diagnostics_log_handler()


# =============================================================================
# 1. CONFIGURATION & LIFESPAN (Database Pool + GenAI Client)
# =============================================================================


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncIterator[None]:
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
    state.db_pool = await asyncpg.create_pool(
        dsn=state.settings.database_url,
        min_size=state.settings.db_pool_min_size,
        max_size=state.settings.db_pool_max_size,
        init=init_connection,
    )
    scheduler = None
    homework_recovery = None
    artifact_cleanup = None
    try:
        state.genai_client = genai.Client(api_key=state.settings.gemini_api_key.get_secret_value())
        state.artifact_store = LocalArtifactStore(state.settings.artifact_directory)
        if state.settings.archivist_enabled:
            scheduler = asyncio.create_task(run_archivist_scheduler(state), name="nightly-archivist")
        if state.settings.homework_recovery_enabled:
            homework_recovery = asyncio.create_task(run_homework_recovery(state), name="homework-recovery")
        if state.settings.artifact_cleanup_enabled:
            artifact_cleanup = asyncio.create_task(run_artifact_cleanup(state), name="artifact-cleanup")
        yield
    finally:
        tasks = [task for task in (scheduler, homework_recovery, artifact_cleanup) if task is not None]
        for task in tasks:
            task.cancel()
        if tasks:
            await asyncio.gather(*tasks, return_exceptions=True)
        await state.db_pool.close()


def create_app() -> FastAPI:
    app = FastAPI(
        title="Proactive AI Life-Manager & Escalation Engine",
        version=API_VERSION,
        lifespan=lifespan,
    )
    for router in (
        orchestrator.router,
        questions.router,
        persona.router,
        subagent.router,
        live.router,
        internal.router,
        artifacts.router,
        materials.router,
        ideas.router,
        finance.router,
        places.router,
        tasks.router,
        timers.router,
        diagnostics.router,
        analytics.router,
        system.router,
        health.router,
    ):
        app.include_router(router)
    return app


app = create_app()
