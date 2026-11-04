"""Scripted Interactions client with SDK validation and no network access."""

import base64
import io
import wave
from copy import deepcopy
from types import SimpleNamespace
from typing import Any

from google.genai._gaos.types import interactions as sdk


def wav_audio() -> dict[str, str]:
    """A small, valid mono WAV payload for audio contract tests."""
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as output:
        output.setnchannels(1)
        output.setsampwidth(2)
        output.setframerate(24000)
        output.writeframes(b"\x00\x00" * 24)
    return {"data": base64.b64encode(buffer.getvalue()).decode("ascii"), "mime_type": "audio/wav"}


class FakeLLMClient:
    def __init__(self, responses: list[dict[str, Any]]) -> None:
        self.responses = [sdk.Interaction.model_validate(response) for response in responses]
        self.requests: list[dict[str, Any]] = []
        self.aio = SimpleNamespace(interactions=self)

    async def create(self, **kwargs: Any) -> sdk.Interaction:
        unknown = set(kwargs) - sdk.CreateModelInteraction.model_fields.keys()
        assert not unknown, f"Unsupported SDK arguments: {unknown}"
        sdk.CreateModelInteraction.model_validate(kwargs)
        self.requests.append(deepcopy(kwargs))
        assert self.responses, "Unexpected extra Interactions call"
        return self.responses.pop(0)
