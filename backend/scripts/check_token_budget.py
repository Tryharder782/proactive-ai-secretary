"""Reproducible synthetic budget report; --probe makes three paid API calls, never executes tools."""

import argparse
import asyncio
import json
import math
from typing import Any

from google import genai

from app.config import Settings
from app.prompts import build_orchestrator_system_prompt, build_orchestrator_turn_input
from app.schemas.persona import UserPersonaState
from app.schemas.tools import ORCHESTRATOR_TOOL_DECLARATIONS
from app.services.llm import create_interaction


def fixture_request() -> dict[str, Any]:
    persona = UserPersonaState(identity_summary={}, priority_matrix={}, energy_and_procrastination_patterns={})
    tasks = [
        {
            "id": f"00000000-0000-0000-0000-{index:012d}",
            "title": "Подготовить конспект",
            "cat": "study_exam",
            "st": "pending",
            "at": "2026-11-05T18:00:00Z",
            "dur_m": 45,
            "esc": "voice_nag",
            "snoozes": 0,
            "last_excuse": None,
            "fallback": None,
            "ai_ready": False,
        }
        for index in range(10)
    ]
    return {
        "system_instruction": build_orchestrator_system_prompt(persona.to_compact_prompt_block()),
        "input": build_orchestrator_turn_input(
            "2026-11-05T00:00:00Z",
            json.dumps(tasks, ensure_ascii=False, separators=(",", ":")),
            "Диагностика бюджета. Ответь одним словом; команды не выполняй.",
        ),
        "previous_interaction_id": None,
        "tools": ORCHESTRATOR_TOOL_DECLARATIONS,
        "generation_config": {"thinking_level": "medium", "max_output_tokens": 256, "tool_choice": "none"},
    }


def estimate(request: dict[str, Any]) -> dict[str, int | bool]:
    prompt_chars = len(request["system_instruction"]) + len(request["input"])
    tool_chars = len(json.dumps(request["tools"], ensure_ascii=False, separators=(",", ":")))
    # This is only a size heuristic. The real probe demonstrates why it cannot certify a token ceiling.
    return {
        "prompt_characters": prompt_chars,
        "tool_characters": tool_chars,
        "prompt_char_div_4": math.ceil(prompt_chars / 4),
        "full_char_div_4": math.ceil((prompt_chars + tool_chars) / 4),
        "prompt_estimate_within_600": math.ceil(prompt_chars / 4) <= 600,
    }


async def probe(client: Any, model: str) -> list[dict[str, Any]]:
    request = fixture_request()
    reports = []
    for name, tools in [("prompt_only", []), ("full_cold", request["tools"]), ("full_repeat", request["tools"])]:
        result = await create_interaction(client, model=model, **{**request, "tools": tools})
        usage = getattr(result, "usage", None)
        reports.append(
            {
                "probe": name,
                "status": result.status,
                **{
                    field: getattr(usage, field, None)
                    for field in ("total_input_tokens", "total_cached_tokens", "total_output_tokens")
                },
            }
        )
    return reports


async def main(real_probe: bool) -> int:
    print(json.dumps(estimate(fixture_request())))
    if not real_probe:
        return 0
    client = None
    try:
        settings = Settings()
        client = genai.Client(api_key=settings.gemini_api_key.get_secret_value())
        for report in await probe(client, settings.model_orchestrator):
            print(json.dumps(report))
        return 0
    except Exception as exc:
        print(f"Budget probe failed: {type(exc).__name__}")
        return 1
    finally:
        if client is not None:
            await client.aio.aclose()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--probe", action="store_true")
    raise SystemExit(asyncio.run(main(parser.parse_args().probe)))
