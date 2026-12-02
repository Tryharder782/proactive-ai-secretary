"""Scripted Interactions & GenerateContent client with SDK validation and no network access."""

import base64
import io
import wave
from copy import deepcopy
from types import SimpleNamespace
from typing import Any

from google.genai import types
from google.genai._gaos.types import interactions as sdk
from pydantic import PrivateAttr


def wav_audio() -> dict[str, str]:
    """A small, valid mono WAV payload for audio contract tests."""
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as output:
        output.setnchannels(1)
        output.setsampwidth(2)
        output.setframerate(24000)
        output.writeframes(b"\x00\x00" * 24)
    return {"data": base64.b64encode(buffer.getvalue()).decode("ascii"), "mime_type": "audio/wav"}


class FakeGenerateContentResponse(types.GenerateContentResponse):
    _fake_response_id: str | None = PrivateAttr(default=None)


class FakeLLMClient:
    def __init__(self, responses: list[dict[str, Any]]) -> None:
        self.responses = [sdk.Interaction.model_validate(response) for response in responses]
        self.requests: list[dict[str, Any]] = []
        self.aio = SimpleNamespace(
            interactions=self,
            models=SimpleNamespace(generate_content=self.generate_content),
        )

    async def create(self, **kwargs: Any) -> sdk.Interaction:
        unknown = set(kwargs) - sdk.CreateModelInteraction.model_fields.keys()
        assert not unknown, f"Unsupported SDK arguments: {unknown}"
        sdk.CreateModelInteraction.model_validate(kwargs)
        self.requests.append(deepcopy(kwargs))
        assert self.responses, "Unexpected extra Interactions call"
        return self.responses.pop(0)

    async def generate_content(
        self,
        *,
        model: str,
        contents: Any,
        config: Any = None,
    ) -> types.GenerateContentResponse:
        if config is not None:
            types.GenerateContentConfig.model_validate(config)
        if isinstance(contents, list):
            for item in contents:
                types.Content.model_validate(item)
        self.requests.append(
            {
                "transport": "generate_content",
                "model": model,
                "contents": deepcopy(contents),
                "config": deepcopy(config),
            }
        )
        assert self.responses, "Unexpected extra GenerateContent call"
        scripted = self.responses.pop(0)

        parts: list[types.Part] = []
        for step in scripted.steps or []:
            step_type = getattr(step, "type", None)
            if step_type == "thought":
                parts.append(types.Part(text="internal thought", thought=True))
            elif step_type == "function_call":
                parts.append(
                    types.Part(
                        function_call=types.FunctionCall(
                            id=step.id,
                            name=step.name,
                            args=dict(step.arguments or {}),
                        )
                    )
                )
            elif step_type == "model_output":
                for item in getattr(step, "content", None) or []:
                    if getattr(item, "text", None):
                        parts.append(types.Part.from_text(text=item.text))

        usage_meta = None
        if scripted.usage is not None:
            usage_meta = types.GenerateContentResponseUsageMetadata(
                prompt_token_count=scripted.usage.total_input_tokens,
                cached_content_token_count=scripted.usage.total_cached_tokens,
                candidates_token_count=scripted.usage.total_output_tokens,
                thoughts_token_count=getattr(scripted.usage, "total_thought_tokens", None),
            )

        resp = FakeGenerateContentResponse(
            candidates=[
                types.Candidate(
                    content=types.Content(role="model", parts=parts),
                )
            ],
            usage_metadata=usage_meta,
            model_version=model,
        )
        resp._fake_response_id = scripted.id
        return resp
