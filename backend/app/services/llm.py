"""Injectable Gemini Interactions and Live session entry points."""

import json
from contextlib import AbstractAsyncContextManager
from typing import Any, Protocol

from google import genai
from google.genai import types


def connect_live(
    client: genai.Client, *, model: str, config: types.LiveConnectConfig
) -> AbstractAsyncContextManager[Any]:
    """Keep Live session creation injectable alongside Interactions calls."""
    return client.aio.live.connect(model=model, config=config)


class FunctionCall(Protocol):
    id: str
    name: str
    arguments: dict[str, Any]
    type: str


class Interaction(Protocol):
    id: str
    status: str
    steps: list[Any] | None
    output_text: str | None
    output_audio: Any


async def create_interaction(client: genai.Client, **kwargs: Any) -> Interaction:
    """Forward verified Interactions arguments without constructing SDK config objects."""
    return await client.aio.interactions.create(**kwargs)


def extract_function_calls(interaction: Interaction) -> list[FunctionCall]:
    """Only pending function-call steps need tool execution."""
    if interaction.status != "requires_action":
        return []
    return [step for step in (interaction.steps or []) if getattr(step, "type", None) == "function_call"]


def function_result(call: FunctionCall, result: Any, *, is_error: bool = False) -> dict[str, Any]:
    """Serialize a tool result with the call identity required by Interactions."""
    return {
        "type": "function_result",
        "call_id": call.id,
        "name": call.name,
        "result": json.dumps(result, ensure_ascii=False, default=str),
        "is_error": is_error,
    }
