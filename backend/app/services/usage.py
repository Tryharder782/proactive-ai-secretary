"""Numeric-only per-turn Interactions accounting; unavailable counters stay unknown."""

import asyncio
import json
import logging
from types import TracebackType
from typing import Any
from uuid import UUID

logger = logging.getLogger("proactive_ai_backend")
COUNTERS = ("total_input_tokens", "total_cached_tokens", "total_output_tokens")


class UsageMeter:
    def __init__(
        self,
        scope: str = "orchestrator",
        parent: "UsageMeter | None" = None,
        *,
        user_id: UUID | None = None,
        request_id: str | None = None,
        endpoint: str | None = None,
    ) -> None:
        self.scope = scope
        self.parent = parent
        self.user_id = user_id if user_id is not None else getattr(parent, "user_id", None)
        self.request_id = request_id if request_id is not None else getattr(parent, "request_id", None)
        self.endpoint = endpoint if endpoint is not None else getattr(parent, "endpoint", None)
        self.requests = 0
        self.totals = dict.fromkeys(COUNTERS, 0)
        self.unknown: set[str] = set()

    def record(self, usage: Any) -> None:
        self.requests += 1
        for name in COUNTERS:
            value = getattr(usage, name, None)
            if isinstance(value, int) and not isinstance(value, bool) and value >= 0:
                self.totals[name] += value
            else:
                self.unknown.add(name)

    def snapshot(self) -> dict[str, int | None]:
        return {
            "requests": self.requests,
            **{key: None if key in self.unknown else value for key, value in self.totals.items()},
        }

    def __enter__(self) -> "UsageMeter":
        return self

    def __exit__(
        self, exc_type: type[BaseException] | None, exc: BaseException | None, tb: TracebackType | None
    ) -> None:
        if self.parent is not None:
            self.parent.requests += self.requests
            self.parent.unknown.update(self.unknown)
            for key in COUNTERS:
                self.parent.totals[key] += self.totals[key]
        outcome = (
            "cancelled"
            if exc_type is not None and issubclass(exc_type, asyncio.CancelledError)
            else "error"
            if exc_type
            else "completed"
        )
        logger.info(
            "%s_usage %s",
            self.scope,
            json.dumps({**self.snapshot(), "outcome": outcome}, separators=(",", ":")),
        )
