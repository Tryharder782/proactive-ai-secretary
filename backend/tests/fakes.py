"""Scripted Interactions client with SDK validation and no network access."""

from copy import deepcopy
from types import SimpleNamespace
from typing import Any

from google.genai._gaos.types import interactions as sdk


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
