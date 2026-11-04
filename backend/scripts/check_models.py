"""Run from backend: python -m scripts.check_models [--probe]. Never print credentials."""

import argparse
import asyncio
from dataclasses import dataclass
from typing import Any

from google import genai
from pydantic import ValidationError

from app.config import Settings
from app.services.llm import create_interaction

ROLES = (
    ("orchestrator", "model_orchestrator", "generateContent"),
    ("tutor", "model_subagent_tutor", "generateContent"),
    ("archivist", "model_archivist_lite", "generateContent"),
    ("tts", "model_voice_tts", "generateContent"),
    ("live", "model_voice_live", "bidiGenerateContent"),
    ("embeddings", "model_embedding", "embedContent"),
)


@dataclass
class ModelCheck:
    role: str
    model: str
    status: str
    probe: str = "not run"


async def list_catalog(client: Any) -> dict[str, set[str]]:
    pager = await client.aio.models.list()
    return {model.name.removeprefix("models/"): set(model.supported_actions or []) async for model in pager}


def check_catalog(settings: Settings, catalog: dict[str, set[str]]) -> list[ModelCheck]:
    results = []
    for role, field, capability in ROLES:
        model = getattr(settings, field)
        name = model.removeprefix("models/")
        status = "missing" if name not in catalog else "available" if capability in catalog[name] else "unsupported"
        results.append(ModelCheck(role, model, status))
    return results


async def probe_model(client: Any, check: ModelCheck) -> str:
    if check.role == "embeddings":
        result = await client.aio.models.embed_content(
            model=check.model,
            contents="Проверка",
            config={"output_dimensionality": 768},
        )
        return (
            "ok: 768 dimensions"
            if result.embeddings and len(result.embeddings[0].values or []) == 768
            else "failed: dimensions"
        )
    if check.role == "live":
        async with client.aio.live.connect(model=check.model, config={"response_modalities": ["AUDIO"]}):
            return "ok: setup handshake"
    kwargs: dict[str, Any] = {"model": check.model, "input": "Ответь: ОК", "previous_interaction_id": None}
    if check.role == "tts":
        kwargs.update(
            input="Тест",
            response_modalities=["audio"],
            response_format={"type": "audio", "mime_type": "audio/wav"},
            generation_config={"speech_config": {"voice": "Fenrir"}},
        )
    else:
        kwargs["generation_config"] = {"max_output_tokens": 256}
        if check.role == "orchestrator":
            kwargs["generation_config"]["thinking_level"] = "low"
    result = await create_interaction(client, **kwargs)
    if result.status != "completed":
        return f"failed: status {result.status}"
    if check.role == "tts":
        audio = result.output_audio
        return (
            "ok: WAV audio" if audio and audio.data and audio.mime_type == "audio/wav" else "failed: WAV audio missing"
        )
    return "ok: Interactions" if result.output_text else "failed: text missing"


async def run_checks(client: Any, settings: Settings, *, probe: bool = False) -> list[ModelCheck]:
    results = check_catalog(settings, await list_catalog(client))
    if probe:
        for check in results:
            if check.status != "available":
                check.probe = "skipped"
                continue
            try:
                check.probe = await asyncio.wait_for(probe_model(client, check), timeout=30)
            except Exception as exc:
                # Exception messages/URLs can contain credentials. Print only safe diagnostic fields.
                code = getattr(exc, "code", None)
                if not isinstance(code, int):
                    code = getattr(getattr(exc, "response", None), "status_code", None)
                check.probe = (
                    "failed: billing credits required (402)"
                    if code == 402
                    else f"failed: {type(exc).__name__}" + (f" ({code})" if isinstance(code, int) else "")
                )
    return results


def format_table(checks: list[ModelCheck]) -> str:
    rows = [["ROLE", "MODEL", "CATALOG", "PROBE"], *[[c.role, c.model, c.status, c.probe] for c in checks]]
    widths = [max(len(row[index]) for row in rows) for index in range(4)]
    return "\n".join(" | ".join(value.ljust(width) for value, width in zip(row, widths, strict=True)) for row in rows)


async def main(probe: bool = False) -> int:
    try:
        settings = Settings()
    except ValidationError:
        print("Invalid settings: configure GEMINI_API_KEY and check .env.")
        return 2
    client = genai.Client(api_key=settings.gemini_api_key.get_secret_value())
    try:
        checks = await run_checks(client, settings, probe=probe)
        print(format_table(checks))
        return int(any(c.status != "available" or c.probe.startswith("failed:") for c in checks))
    except Exception as exc:
        print(f"Model catalog unavailable: {type(exc).__name__}")
        return 2
    finally:
        await client.aio.aclose()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--probe",
        action="store_true",
        help="Run small real API requests, including TTS and Live setup (may incur charges).",
    )
    raise SystemExit(asyncio.run(main(parser.parse_args().probe)))
