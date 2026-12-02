"""Application-scoped resources shared through FastAPI dependencies."""

import asyncpg
from time import monotonic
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
    recent_fast_turns: dict[tuple[UUID, str], tuple[float, str]]

    def __init__(self) -> None:
        self.diagnostics_store = GLOBAL_DIAGNOSTICS_STORE
        self.live_sessions = {}
        self.recent_fast_turns = {}

    def record_fast_turn(self, user_id: UUID, interaction_id: str, summary: str, *, ttl_seconds: float = 600.0) -> None:
        now = monotonic()
        expired = [key for key, (ts, _) in self.recent_fast_turns.items() if now - ts > ttl_seconds]
        for key in expired:
            self.recent_fast_turns.pop(key, None)
        self.recent_fast_turns[(user_id, interaction_id)] = (now, summary)
        while len(self.recent_fast_turns) > 200:
            oldest_key = min(self.recent_fast_turns, key=lambda k: self.recent_fast_turns[k][0])
            self.recent_fast_turns.pop(oldest_key, None)

    def get_fast_turn_summary(self, user_id: UUID, interaction_id: str, *, ttl_seconds: float = 600.0) -> str | None:
        entry = self.recent_fast_turns.get((user_id, interaction_id))
        if entry is None:
            return None
        ts, summary = entry
        if monotonic() - ts > ttl_seconds:
            self.recent_fast_turns.pop((user_id, interaction_id), None)
            return None
        return summary

    def has_fast_turn(self, user_id: UUID, interaction_id: str, *, ttl_seconds: float = 600.0) -> bool:
        return self.get_fast_turn_summary(user_id, interaction_id, ttl_seconds=ttl_seconds) is not None


def get_runtime(connection: HTTPConnection) -> AppState:
    return connection.app.state.runtime


async def get_db(state: AppState = Depends(get_runtime)) -> asyncpg.Pool:
    return state.db_pool
