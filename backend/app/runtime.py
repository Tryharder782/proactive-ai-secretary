"""Application-scoped resources shared through FastAPI dependencies."""

import asyncpg
from typing import Any
from uuid import UUID
from fastapi import Depends
from google import genai
from starlette.requests import HTTPConnection

from app.config import Settings
from app.services.artifacts import ArtifactStore
from app.services.diagnostics import GLOBAL_DIAGNOSTICS_STORE, DiagnosticsStore


class AppState:
    settings: Settings
    db_pool: asyncpg.Pool
    genai_client: genai.Client
    artifact_store: ArtifactStore
    diagnostics_store: DiagnosticsStore
    live_sessions: dict[str, tuple[UUID, Any]]

    def __init__(self) -> None:
        self.diagnostics_store = GLOBAL_DIAGNOSTICS_STORE
        self.live_sessions = {}


def get_runtime(connection: HTTPConnection) -> AppState:
    return connection.app.state.runtime


async def get_db(state: AppState = Depends(get_runtime)) -> asyncpg.Pool:
    return state.db_pool
