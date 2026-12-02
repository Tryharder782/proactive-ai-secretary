"""Settings and startup checks without PostgreSQL or real LLM calls."""

from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock

import pytest
from pydantic import SecretStr, ValidationError

from app import main
from app.config import ENV_FILE, Settings


@pytest.mark.parametrize("kwargs", [
    {"voice_transcription_languages": ["Russian"]},
    {"voice_transcription_languages": ["ru-RU"] * 5},
    {"voice_transcription_vocabulary": {"00000000-0000-0000-0000-000000000001": [" "]}},
    {"voice_transcription_vocabulary": {"00000000-0000-0000-0000-000000000001": ["x" * 81]}},
    {"voice_transcription_vocabulary": {"00000000-0000-0000-0000-000000000001": ["city"] * 33}},
])
def test_invalid_input_asr_hints_fail_configuration(kwargs):
    with pytest.raises(ValidationError):
        Settings(_env_file=None, gemini_api_key="test-only", **kwargs)


def test_voice_input_defaults_and_vocabulary_normalization():
    settings = Settings(_env_file=None, gemini_api_key="test-only",
                        voice_transcription_vocabulary={"00000000-0000-0000-0000-000000000001": [" Кофу ", "Kofu", "Кофу"]})
    assert settings.voice_transcription_languages == ["ru-RU"]
    assert list(settings.voice_transcription_vocabulary.values()) == [["Кофу", "Kofu"]]
from app.services.embeddings import compute_embedding


@pytest.fixture(autouse=True)
def isolated_settings(monkeypatch: pytest.MonkeyPatch) -> None:
    for name in Settings.model_fields:
        monkeypatch.delenv(name.upper(), raising=False)
        monkeypatch.delenv(name, raising=False)
    monkeypatch.setitem(Settings.model_config, "env_file", None)
    monkeypatch.setenv("ARCHIVIST_ENABLED", "false")
    monkeypatch.setenv("HOMEWORK_RECOVERY_ENABLED", "false")
    monkeypatch.setenv("ARTIFACT_CLEANUP_ENABLED", "false")


@pytest.mark.parametrize("key", [None, "", "   "])
async def test_startup_rejects_missing_or_blank_key_before_network(
    monkeypatch: pytest.MonkeyPatch,
    key: str | None,
) -> None:
    if key is not None:
        monkeypatch.setenv("GEMINI_API_KEY", key)
    pool_factory = AsyncMock()
    client_factory = Mock()
    monkeypatch.setattr(main.asyncpg, "create_pool", pool_factory)
    monkeypatch.setattr(main.genai, "Client", client_factory)

    with pytest.raises(RuntimeError, match="GEMINI_API_KEY"):
        async with main.lifespan(main.app):
            pytest.fail("Startup must fail without a usable key")

    pool_factory.assert_not_called()
    client_factory.assert_not_called()


def test_dotenv_loading_is_independent_of_working_directory(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    assert ENV_FILE.is_absolute()
    assert ENV_FILE == Path(__file__).resolve().parents[2] / ".env"
    dotenv = tmp_path / ".env"
    dotenv.write_text(
        "GEMINI_API_KEY=test-only-secret\nDATABASE_URL=postgresql://dotenv/db\n"
        "MODEL_VOICE_TTS=custom-tts\nMAX_TOOL_ROUNDS=3\nENABLE_REPLY_TTS=false\n"
        "UNRELATED_SETTING=ignored\n",
        encoding="utf-8",
    )
    monkeypatch.setitem(Settings.model_config, "env_file", dotenv)
    other_dir = tmp_path / "backend"
    other_dir.mkdir()
    monkeypatch.chdir(other_dir)

    settings = Settings()
    assert settings.database_url == "postgresql://dotenv/db"
    assert settings.model_voice_tts == "custom-tts"
    assert settings.max_tool_rounds == 3
    assert settings.enable_reply_tts is False
    assert isinstance(settings.gemini_api_key, SecretStr)
    assert "test-only-secret" not in repr(settings)
    assert "test-only-secret" not in settings.model_dump_json()

    monkeypatch.setenv("DATABASE_URL", "postgresql://environment/db")
    assert Settings().database_url == "postgresql://environment/db"


@pytest.mark.parametrize("rounds", ["0", "-1", "invalid"])
def test_invalid_tool_round_limit_is_rejected(
    rounds: str,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("GEMINI_API_KEY", "test-only-secret")
    monkeypatch.setenv("MAX_TOOL_ROUNDS", rounds)
    with pytest.raises(ValidationError, match="max_tool_rounds") as exc_info:
        Settings()
    assert "test-only-secret" not in str(exc_info.value)


async def test_startup_passes_loaded_settings_to_resources(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("GEMINI_API_KEY", "test-only-secret")
    monkeypatch.setenv("DATABASE_URL", "postgresql://configured/db")
    monkeypatch.setenv("MODEL_EMBEDDING", "custom-embedding")
    pool = SimpleNamespace(close=AsyncMock())
    pool_factory = AsyncMock(return_value=pool)
    client = SimpleNamespace(
        aio=SimpleNamespace(
            models=SimpleNamespace(
                embed_content=AsyncMock(
                    return_value=SimpleNamespace(
                        embeddings=[SimpleNamespace(values=[0.5])],
                    )
                ),
            )
        )
    )
    client_factory = Mock(return_value=client)
    monkeypatch.setattr(main.asyncpg, "create_pool", pool_factory)
    monkeypatch.setattr(main.genai, "Client", client_factory)

    async with main.lifespan(main.app):
        pool_factory.assert_awaited_once_with(
            dsn="postgresql://configured/db", min_size=2, max_size=10, init=main.init_connection
        )
        client_factory.assert_called_once_with(api_key="test-only-secret")
        assert await compute_embedding("example", state=main.app.state.runtime) == [0.5]
        client.aio.models.embed_content.assert_awaited_once_with(
            model="custom-embedding", contents="example", config={"output_dimensionality": 768}
        )

    pool.close.assert_awaited_once()


def test_example_documents_all_settings() -> None:
    example = (ENV_FILE.parent / ".env.example").read_text(encoding="utf-8")
    names = {line.split("=", 1)[0] for line in example.splitlines() if line and not line.startswith("#")}
    assert names == {name.upper() for name in Settings.model_fields}


def test_production_cold_start_readiness_configuration() -> None:
    root = ENV_FILE.parent
    dockerfile = (root / "backend" / "Dockerfile").read_text(encoding="utf-8")
    compose = (root / "docker-compose.prod.yml").read_text(encoding="utf-8")
    entrypoint = (root / "backend" / "docker-entrypoint.sh").read_text(encoding="utf-8")

    assert "start-period=60s" in dockerfile
    assert "retries=6" in dockerfile
    assert "start_period: 60s" in compose
    assert "retries: 6" in compose
    assert "entrypoint_start" in entrypoint
    assert "entrypoint_migrations_done" in entrypoint
