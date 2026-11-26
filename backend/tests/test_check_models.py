"""Model checker tests use a scripted client; never call the real API."""

from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock

import pytest

from app.config import Settings
from scripts.check_models import ROLES, check_catalog, format_table, run_checks
from tests.fakes import FakeLLMClient, wav_audio


@pytest.fixture
def settings() -> Settings:
    return Settings(_env_file=None, gemini_api_key="test-secret")


def test_catalog_checks_every_setting_and_reports_missing_or_wrong_capability(settings: Settings) -> None:
    catalog = {getattr(settings, field): {capability} for _, field, capability in ROLES}
    checks = check_catalog(settings, catalog)
    assert len(checks) == 6
    assert all(c.status == "available" for c in checks)
    catalog.pop(settings.model_voice_live)
    catalog[settings.model_embedding] = {"generateContent"}
    checks = check_catalog(settings, catalog)
    assert next(c for c in checks if c.role == "live").status == "missing"
    assert next(c for c in checks if c.role == "embeddings").status == "unsupported"
    table = format_table(checks)
    assert settings.gemini_api_key.get_secret_value() not in table
    assert "ROLE" in table and "unsupported" in table


def scripted_client(settings: Settings) -> FakeLLMClient:
    audio = wav_audio()
    responses = [
        {
            "id": f"text-{i}",
            "status": "completed",
            "steps": [
                {
                    "type": "model_output",
                    "content": [{"type": "text", "text": "OK"}],
                }
            ],
        }
        for i in range(3)
    ]
    responses.append(
        {
            "id": "tts",
            "status": "completed",
            "steps": [
                {
                    "type": "model_output",
                    "content": [{"type": "audio", **audio}],
                }
            ],
        }
    )
    client = FakeLLMClient(responses)

    class Pager:
        def __aiter__(self) -> AsyncIterator[SimpleNamespace]:
            return self.rows()

        async def rows(self) -> AsyncIterator[SimpleNamespace]:
            for _, field, capability in ROLES:
                yield SimpleNamespace(name="models/" + getattr(settings, field), supported_actions=[capability])

    @asynccontextmanager
    async def connect(**kwargs: Any) -> AsyncIterator[object]:
        assert kwargs["model"] == settings.model_voice_live
        yield object()

    client.aio.models = SimpleNamespace(
        list=AsyncMock(return_value=Pager()),
        embed_content=AsyncMock(return_value=SimpleNamespace(embeddings=[SimpleNamespace(values=[0.0] * 768)])),
    )
    client.aio.live = SimpleNamespace(connect=connect)
    return client


async def test_catalog_only_does_not_generate_or_connect(settings: Settings) -> None:
    client = scripted_client(settings)
    checks = await run_checks(client, settings)
    assert all(check.probe == "not run" for check in checks)
    assert client.requests == []
    client.aio.models.embed_content.assert_not_called()


async def test_probes_validate_interactions_wav_live_and_768_embeddings(settings: Settings) -> None:
    client = scripted_client(settings)
    checks = await run_checks(client, settings, probe=True)
    assert all(check.probe.startswith("ok:") for check in checks)
    assert len(client.requests) == 4
    assert client.requests[0]["generation_config"] == {"max_output_tokens": 256, "thinking_level": "medium"}
    assert all(req["generation_config"] == {"max_output_tokens": 256, "thinking_level": "medium"} for req in client.requests[:3])
    client.aio.models.embed_content.assert_awaited_once_with(
        model=settings.model_embedding,
        contents="Проверка",
        config={"output_dimensionality": 768},
    )
    assert client.requests[-1]["response_format"]["mime_type"] == "audio/wav"


async def test_failed_probe_does_not_expose_exception_messages(settings: Settings) -> None:
    client = scripted_client(settings)

    class BillingError(Exception):
        response = SimpleNamespace(status_code=402)

    client.create = AsyncMock(side_effect=BillingError("credential=test-secret"))
    # The Interactions object is the fake client itself.
    client.aio.interactions = client
    checks = await run_checks(client, settings, probe=True)
    assert checks[0].probe == "failed: billing credits required (402)"
    assert "test-secret" not in format_table(checks)
    assert checks[-1].probe == "ok: 768 dimensions"


async def test_wrong_embedding_dimension_fails_probe(settings: Settings) -> None:
    client = scripted_client(settings)
    client.aio.models.embed_content.return_value.embeddings[0].values = [0.0] * 3072
    checks = await run_checks(client, settings, probe=True)
    assert checks[-1].probe == "failed: dimensions"
