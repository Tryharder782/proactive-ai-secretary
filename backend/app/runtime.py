"""Application-scoped resources shared through FastAPI dependencies."""

import asyncpg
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

    def __init__(self) -> None:
        self.diagnostics_store = GLOBAL_DIAGNOSTICS_STORE


def get_runtime(connection: HTTPConnection) -> AppState:
    return connection.app.state.runtime


async def get_db(state: AppState = Depends(get_runtime)) -> asyncpg.Pool:
    return state.db_pool
