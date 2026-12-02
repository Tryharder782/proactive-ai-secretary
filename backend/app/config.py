"""Typed backend settings, loaded at startup from the environment and repository .env."""

import re
from pathlib import Path
from typing import Literal
from uuid import UUID
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import Field, SecretStr, field_validator, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

ENV_FILE = Path(__file__).resolve().parents[2] / ".env"

# Model defaults verified against the Gemini catalog and real Interactions API probes (P-51, 2026-11-27).
MODEL_ORCHESTRATOR = "gemini-4-hydrogen"
MODEL_SUBAGENT_TUTOR = "gemini-4-hydrogen"
MODEL_ARCHIVIST_LITE = "gemini-4-hydrogen"
MODEL_VOICE_LIVE = "gemini-3.8-live"
MODEL_VOICE_TTS = "gemini-3.8-flash-tts"
MODEL_EMBEDDING = "gemini-embedding-001"


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=ENV_FILE,
        env_file_encoding="utf-8",
        extra="ignore",
        hide_input_in_errors=True,
    )

    database_url: str = "postgresql://postgres:postgres@127.0.0.1:55432/life_manager"
    gemini_api_key: SecretStr
    model_orchestrator: str = MODEL_ORCHESTRATOR
    model_subagent_tutor: str = MODEL_SUBAGENT_TUTOR
    model_archivist_lite: str = MODEL_ARCHIVIST_LITE
    model_voice_live: str = MODEL_VOICE_LIVE
    model_voice_tts: str = MODEL_VOICE_TTS
    model_embedding: str = MODEL_EMBEDDING
    server_node_id: str = Field(default="gcp", min_length=1, max_length=32)
    orchestrator_thinking_level: Literal["low", "medium", "high"] = "low"
    question_thinking_level: Literal["low", "medium", "high"] = "low"
    orchestrator_fast_confirm_enabled: bool = True
    db_pool_min_size: int = Field(default=2, ge=1, le=20)
    db_pool_max_size: int = Field(default=10, ge=1, le=20)
    max_tool_rounds: int = Field(default=8, ge=1)
    enable_reply_tts: bool = True
    device_tokens: dict[UUID, list[SecretStr]] = Field(default_factory=dict)
    internal_api_token: SecretStr = SecretStr("")
    voice_diagnostic_users: set[UUID] = Field(default_factory=set)
    voice_transcription_languages: list[str] = Field(default_factory=lambda: ["ru-RU"], max_length=4)
    voice_transcription_vocabulary: dict[UUID, list[str]] = Field(default_factory=dict)
    archivist_enabled: bool = True
    archivist_timezone: str = "Asia/Tokyo"
    archivist_timeout_seconds: float = Field(default=120, gt=0)
    artifact_directory: Path = ENV_FILE.parent / "backend" / "artifacts"
    homework_max_attempts: int = Field(default=3, ge=1, le=5)
    homework_timeout_seconds: float = Field(default=120, gt=0)
    homework_retry_delay_seconds: float = Field(default=1, ge=0, le=60)
    study_timeout_seconds: float = Field(default=120, gt=0)
    homework_lease_seconds: float = Field(default=60, gt=0, le=3600)
    homework_recovery_enabled: bool = True
    homework_recovery_poll_seconds: float = Field(default=5, gt=0, le=60)
    homework_recovery_concurrency: int = Field(default=2, ge=1, le=16)
    artifact_cleanup_enabled: bool = True
    artifact_cleanup_grace_seconds: float = Field(default=86400, ge=60)
    artifact_cleanup_poll_seconds: float = Field(default=3600, ge=1)
    odpt_api_key: SecretStr = SecretStr("")
    odpt_api_base_url: str = "https://api.odpt.org/api/v4"
    transit_http_timeout_seconds: float = Field(default=6.0, gt=0.5, le=20.0)

    @field_validator("artifact_directory")
    @classmethod
    def resolve_artifact_directory(cls, value: Path) -> Path:
        return value if value.is_absolute() else ENV_FILE.parent / "backend" / value

    @field_validator("archivist_timezone")
    @classmethod
    def require_known_timezone(cls, value: str) -> str:
        try:
            ZoneInfo(value)
        except (ZoneInfoNotFoundError, ValueError) as exc:
            raise ValueError("ARCHIVIST_TIMEZONE must be a valid IANA timezone") from exc
        return value

    @field_validator("voice_transcription_languages")
    @classmethod
    def validate_voice_languages(cls, values: list[str]) -> list[str]:
        import re

        if any(not re.fullmatch(r"[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})*", value) for value in values):
            raise ValueError("Voice transcription languages must be BCP-47 codes")
        return values

    @field_validator("voice_transcription_vocabulary")
    @classmethod
    def validate_voice_vocabulary(cls, values: dict[UUID, list[str]]) -> dict[UUID, list[str]]:
        for phrases in values.values():
            if len(phrases) > 32 or any(not phrase.strip() or len(phrase) > 80 for phrase in phrases):
                raise ValueError("Voice vocabulary allows up to 32 nonblank phrases of at most 80 characters per user")
        return {user: list(dict.fromkeys(phrase.strip() for phrase in phrases)) for user, phrases in values.items()}

    @field_validator("server_node_id")
    @classmethod
    def validate_server_node_id(cls, value: str) -> str:
        cleaned = value.strip().lower()
        if not re.fullmatch(r"[a-z0-9_-]{1,32}", cleaned):
            raise ValueError("SERVER_NODE_ID must match ^[a-z0-9_-]{1,32}$")
        return cleaned

    @model_validator(mode="after")
    def validate_db_pool_bounds(self) -> "Settings":
        if self.db_pool_min_size > self.db_pool_max_size:
            raise ValueError("DB_POOL_MIN_SIZE must be less than or equal to DB_POOL_MAX_SIZE")
        return self

    @model_validator(mode="after")
    def validate_auth_credentials(self) -> "Settings":
        seen: set[str] = set()
        for tokens in self.device_tokens.values():
            for token in tokens:
                value = token.get_secret_value()
                if not value.strip() or value in seen:
                    raise ValueError("Device tokens must be nonempty and unique")
                seen.add(value)
        internal = self.internal_api_token.get_secret_value()
        if internal and (not internal.strip() or internal in seen):
            raise ValueError("Internal token must be separate from device credentials")
        return self

    @field_validator("gemini_api_key")
    @classmethod
    def require_nonempty_api_key(cls, value: SecretStr) -> SecretStr:
        if not value.get_secret_value().strip():
            raise ValueError("GEMINI_API_KEY не должен быть пустым")
        return value
