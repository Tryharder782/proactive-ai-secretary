"""Injectable Gemini Interactions, GenerateContent, and Live session entry points."""

import asyncio
import base64
import json
from collections.abc import Sequence
from contextlib import AbstractAsyncContextManager
from dataclasses import dataclass
from functools import lru_cache
from time import monotonic
from types import SimpleNamespace
from typing import Any, Protocol
from uuid import uuid4

from google import genai
from google.genai import types

from app.schemas.attachments import ValidatedAttachment

from app.services.usage import UsageMeter
from app.services.usage_ledger import (
    build_tool_detail,
    extract_generate_content_usage,
    extract_interactions_usage,
    record_usage_event,
)

_THINKING_LEVEL_MAP: dict[str, types.ThinkingLevel] = {
    "minimal": types.ThinkingLevel.MINIMAL,
    "low": types.ThinkingLevel.LOW,
    "medium": types.ThinkingLevel.MEDIUM,
    "high": types.ThinkingLevel.HIGH,
}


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


@dataclass
class GenerateContentInteraction:
    """Adapter exposing GenerateContent responses with the same fields as Interaction."""

    id: str
    status: str
    steps: list[Any] | None
    output_text: str | None
    output_audio: Any = None
    model: str | None = None
    usage: Any = None
    raw_model_content: types.Content | None = None


@lru_cache(maxsize=16)
def _convert_tools_cached(tools_json: str) -> tuple[types.Tool, ...]:
    raw_tools = json.loads(tools_json)
    declarations = [
        types.FunctionDeclaration(
            name=tool["name"],
            description=tool.get("description", ""),
            parameters_json_schema=tool["parameters"],
        )
        for tool in raw_tools
    ]
    return (types.Tool(function_declarations=declarations),)


def _build_genai_tools(tools: list[dict[str, Any]] | None) -> list[types.Tool] | None:
    if not tools:
        return None
    tools_json = json.dumps(tools, sort_keys=True, ensure_ascii=False, default=str)
    return list(_convert_tools_cached(tools_json))


def _build_thinking_config(level: str | None) -> types.ThinkingConfig | None:
    if not level:
        return None
    mapped = _THINKING_LEVEL_MAP.get(level.strip().lower())
    if mapped is None:
        raise ValueError(f"Unsupported thinking_level: {level!r}")
    return types.ThinkingConfig(thinking_level=mapped)


def build_genai_user_content(
    text: str,
    image: tuple[str, str] | None = None,
    *,
    attachments: Sequence[ValidatedAttachment] | None = None,
) -> types.Content:
    """Build a standard user Content item with optional inline images, PDFs, and UTF-8 text files."""
    resolved: list[ValidatedAttachment] = []
    if attachments:
        resolved.extend(attachments)
    elif image is not None:
        image_b64, mime_type = image
        resolved.append(
            ValidatedAttachment(
                data_base64=image_b64,
                mime_type=mime_type,
                byte_count=0,
                filename=None,
            )
        )

    binary_manifest = [
        f"{idx}. {att.filename} ({att.mime_type})"
        for idx, att in enumerate(resolved, start=1)
        if not att.is_text and att.filename
    ]
    text_body = (
        f"{text}\n<ATTACHED_FILES>{'; '.join(binary_manifest)}</ATTACHED_FILES>"
        if binary_manifest
        else text
    )
    parts: list[types.Part] = [types.Part.from_text(text=text_body)]
    for att in resolved:
        raw = base64.b64decode(att.data_base64)
        if att.is_text:
            decoded = raw.decode("utf-8").lstrip("\ufeff")
            safe_name = (att.filename or "file.txt").replace('"', "'")
            parts.append(
                types.Part.from_text(
                    text=f'<ATTACHED_FILE name="{safe_name}" mime="{att.mime_type}">\n{decoded}\n</ATTACHED_FILE>'
                )
            )
        else:
            parts.append(types.Part.from_bytes(data=raw, mime_type=att.mime_type))
    return types.Content(role="user", parts=parts)


def build_genai_history_contents(history: list[dict[str, str]] | None) -> list[types.Content]:
    """Convert up to 4 compact `{u, a}` pairs into alternating user/model Content turns."""
    if not history:
        return []
    contents: list[types.Content] = []
    for item in history[-4:]:
        if not isinstance(item, dict):
            continue
        u_text = str(item.get("u") or "").strip()
        a_text = str(item.get("a") or "").strip()
        if not u_text or not a_text:
            continue
        contents.append(types.Content(role="user", parts=[types.Part.from_text(text=u_text)]))
        contents.append(types.Content(role="model", parts=[types.Part.from_text(text=a_text)]))
    return contents


def build_genai_function_response_content(results: list[tuple[Any, Any, bool]]) -> types.Content:
    """Serialize executed tool outcomes into a user Content carrying FunctionResponse parts."""
    parts: list[types.Part] = []
    for call, payload, is_error in results:
        raw_dict = payload if isinstance(payload, dict) else {"result": payload}
        safe_dict = json.loads(json.dumps(raw_dict, ensure_ascii=False, default=str))
        if not isinstance(safe_dict, dict):
            safe_dict = {"result": safe_dict}
        if is_error and "is_error" not in safe_dict:
            safe_dict["is_error"] = True
        provider_id = getattr(call, "provider_call_id", None)
        fn_resp = (
            types.FunctionResponse(id=provider_id, name=call.name, response=safe_dict)
            if provider_id is not None
            else types.FunctionResponse(name=call.name, response=safe_dict)
        )
        parts.append(types.Part(function_response=fn_resp))
    return types.Content(role="user", parts=parts)


async def _record_error_usage_event(
    *,
    exc: BaseException,
    started: float,
    model: str,
    session_id: str | None,
    usage_meter: UsageMeter | None,
    usage_context: dict[str, Any] | None,
) -> None:
    if usage_meter is not None:
        usage_meter.record(None)
    if usage_context is None:
        return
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
        configured_model=str(model or "unknown"),
        modality=str(usage_context.get("modality") or "text"),
        outcome=outcome,
        latency_ms=latency_ms,
        tools_invoked=tuple(usage_context.get("tools_override") or ()),
        request_id=usage_context.get("request_id"),
        session_id=usage_context.get("session_id") or session_id,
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


async def _record_completed_usage_event(
    *,
    interaction: Interaction,
    usage_for_meter: Any,
    inp: int | None,
    cached: int | None,
    out: int | None,
    started: float,
    configured_model: str,
    reported_model: str | None,
    usage_meter: UsageMeter | None,
    usage_context: dict[str, Any] | None,
) -> None:
    if usage_meter is not None:
        usage_meter.record(usage_for_meter)
    if usage_context is None:
        return
    latency_ms = round((monotonic() - started) * 1000)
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
        configured_model=str(configured_model or "unknown"),
        reported_model=reported_model,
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
        await _record_error_usage_event(
            exc=exc,
            started=started,
            model=str(kwargs.get("model") or "unknown"),
            session_id=kwargs.get("previous_interaction_id"),
            usage_meter=usage_meter,
            usage_context=usage_context,
        )
        raise
    usage = getattr(interaction, "usage", None)
    inp, cached, out = extract_interactions_usage(usage)
    await _record_completed_usage_event(
        interaction=interaction,
        usage_for_meter=usage,
        inp=inp,
        cached=cached,
        out=out,
        started=started,
        configured_model=str(kwargs.get("model") or "unknown"),
        reported_model=getattr(interaction, "model", None),
        usage_meter=usage_meter,
        usage_context=usage_context,
    )
    return interaction


async def create_generate_content_interaction(
    client: genai.Client,
    *,
    model: str,
    contents: list[types.Content] | str,
    system_instruction: str | None = None,
    tools: list[dict[str, Any]] | None = None,
    thinking_level: str | None = None,
    temperature: float | None = 0.3,
    max_output_tokens: int | None = None,
    usage_meter: UsageMeter | None = None,
    usage_context: dict[str, Any] | None = None,
) -> GenerateContentInteraction:
    """Execute `models.generate_content` with implicit caching and normalize into an Interaction view."""
    config = types.GenerateContentConfig(
        system_instruction=system_instruction,
        tools=_build_genai_tools(tools),
        temperature=temperature,
        max_output_tokens=max_output_tokens,
        thinking_config=_build_thinking_config(thinking_level),
    )
    started = monotonic()
    try:
        response = await client.aio.models.generate_content(model=model, contents=contents, config=config)
    except BaseException as exc:
        await _record_error_usage_event(
            exc=exc,
            started=started,
            model=model,
            session_id=None,
            usage_meter=usage_meter,
            usage_context=usage_context,
        )
        raise

    candidates = getattr(response, "candidates", None) or []
    candidate = candidates[0] if candidates else None
    raw_model_content = getattr(candidate, "content", None)
    parts = list(getattr(raw_model_content, "parts", None) or ())

    function_calls: list[SimpleNamespace] = []
    text_parts: list[str] = []
    for idx, part in enumerate(parts):
        fc = getattr(part, "function_call", None)
        if fc is not None and getattr(fc, "name", None):
            provider_id = getattr(fc, "id", None)
            call_id = provider_id or f"fc-{idx}-{uuid4().hex[:8]}"
            function_calls.append(
                SimpleNamespace(
                    type="function_call",
                    id=call_id,
                    provider_call_id=provider_id,
                    name=fc.name,
                    arguments=dict(fc.args or {}),
                )
            )
            continue
        text_chunk = getattr(part, "text", None)
        if text_chunk and not getattr(part, "thought", False):
            text_parts.append(text_chunk)

    output_text = "".join(text_parts) or None
    status = "requires_action" if function_calls else "completed"
    interaction_id = getattr(response, "_fake_response_id", None) or f"gc:{uuid4().hex}"

    um = getattr(response, "usage_metadata", None)
    inp, cached, out = extract_generate_content_usage(um)
    raw_thoughts = getattr(um, "thoughts_token_count", None) if um is not None else None
    thoughts = raw_thoughts if isinstance(raw_thoughts, int) and not isinstance(raw_thoughts, bool) and raw_thoughts >= 0 else None
    usage_obj = (
        SimpleNamespace(
            total_input_tokens=inp,
            total_cached_tokens=cached,
            total_output_tokens=out,
            total_thought_tokens=thoughts,
        )
        if um is not None
        else None
    )

    interaction = GenerateContentInteraction(
        id=interaction_id,
        status=status,
        steps=function_calls,
        output_text=output_text,
        model=getattr(response, "model_version", None),
        usage=usage_obj,
        raw_model_content=raw_model_content,
    )
    await _record_completed_usage_event(
        interaction=interaction,
        usage_for_meter=usage_obj,
        inp=inp,
        cached=cached,
        out=out,
        started=started,
        configured_model=model,
        reported_model=getattr(response, "model_version", None),
        usage_meter=usage_meter,
        usage_context=usage_context,
    )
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
