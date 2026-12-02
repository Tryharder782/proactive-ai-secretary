"""Injectable Gemini Interactions and Live session entry points."""

import asyncio
import json
from contextlib import AbstractAsyncContextManager
from time import monotonic
from typing import Any, Protocol

from google import genai
from google.genai import types

from app.services.usage import UsageMeter
from app.services.usage_ledger import build_tool_detail, extract_interactions_usage, record_usage_event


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


async def create_interaction(
    client: genai.Client,
    *,
    usage_meter: UsageMeter | None = None,
    usage_context: dict[str, Any] | None = None,
    **kwargs: Any,
) -> Interaction:
    """Forward verified Interactions arguments without constructing SDK config objects."""
    started = monotonic()
    try:
        interaction = await client.aio.interactions.create(**kwargs)
    except BaseException as exc:
        if usage_meter is not None:
            usage_meter.record(None)
        if usage_context is not None:
            latency_ms = round((monotonic() - started) * 1000)
            outcome = (
                "cancelled"
                if isinstance(exc, asyncio.CancelledError)
                else "timeout"
                if isinstance(exc, TimeoutError)
                else "error"
            )
            persist_coro = record_usage_event(
                usage_context.get("state") or usage_context.get("pool"),
                user_id=usage_context.get("user_id"),
                purpose=str(usage_context.get("purpose") or "unknown"),
                endpoint=str(usage_context.get("endpoint") or "unknown"),
                configured_model=str(kwargs.get("model") or "unknown"),
                modality=str(usage_context.get("modality") or "text"),
                outcome=outcome,
                latency_ms=latency_ms,
                tools_invoked=tuple(usage_context.get("tools_override") or ()),
                request_id=usage_context.get("request_id"),
                session_id=usage_context.get("session_id") or kwargs.get("previous_interaction_id"),
                round_index=int(usage_context.get("round_index") or 1),
                input_preview=usage_context.get("input_preview"),
                output_preview=f"Ошибка: {type(exc).__name__}",
            )
            if isinstance(exc, asyncio.CancelledError):
                try:
                    await asyncio.shield(persist_coro)
                except BaseException:
                    pass
            else:
                await persist_coro
        raise
    usage = getattr(interaction, "usage", None)
    if usage_meter is not None:
        usage_meter.record(usage)
    if usage_context is not None:
        latency_ms = round((monotonic() - started) * 1000)
        inp, cached, out = extract_interactions_usage(usage)
        calls_for_usage = extract_function_calls(interaction)
        call_tools = [c.name for c in calls_for_usage if getattr(c, "name", None)]
        tools_invoked = [*list(usage_context.get("tools_override") or ()), *call_tools]
        output_preview = (
            usage_context.get("output_preview_override")
            if "output_preview_override" in usage_context
            else ((getattr(interaction, "output_text", None) or "").strip() or None)
        )
        if "tool_details" in usage_context:
            initial_tool_details = list(usage_context.get("tool_details") or ())
        else:
            initial_tool_details = [
                build_tool_detail(c.name, getattr(c, "arguments", None), status="requested")
                for c in calls_for_usage
                if getattr(c, "name", None)
            ]
        recorded = await record_usage_event(
            usage_context.get("state") or usage_context.get("pool"),
            user_id=usage_context.get("user_id"),
            purpose=str(usage_context.get("purpose") or "unknown"),
            endpoint=str(usage_context.get("endpoint") or "unknown"),
            configured_model=str(kwargs.get("model") or "unknown"),
            reported_model=getattr(interaction, "model", None),
            modality=str(usage_context.get("modality") or "text"),
            outcome="completed",
            latency_ms=latency_ms,
            tools_invoked=tools_invoked,
            request_id=usage_context.get("request_id"),
            session_id=getattr(interaction, "id", None) or usage_context.get("session_id"),
            round_index=int(usage_context.get("round_index") or 1),
            input_tokens=inp,
            cached_tokens=cached,
            output_tokens=out,
            input_preview=usage_context.get("input_preview"),
            output_preview=output_preview,
            tool_details=initial_tool_details,
            background_tasks=usage_context.get("background_tasks"),
        )
        if recorded is not None and isinstance(usage_context, dict):
            usage_context["event_id"] = recorded.id
    return interaction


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
