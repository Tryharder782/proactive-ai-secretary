"""One current question, neutral Flash answers, read-only weather and bounded tool rounds."""

import json
from collections.abc import Sequence
from datetime import datetime
from time import monotonic
from typing import Any
from uuid import UUID
from zoneinfo import ZoneInfo

from google.genai import types
from pydantic import ValidationError

from app.runtime import AppState
from app.prompts import QUESTION_SYSTEM_PROMPT
from app.schemas.attachments import ValidatedAttachment, format_attachment_input_preview
from app.schemas.tools import QUESTION_TOOL_DECLARATIONS as QUESTION_TOOLS, RouteRequest
from app.services.llm import (
    build_genai_function_response_content,
    build_genai_user_content,
    create_generate_content_interaction,
    extract_function_calls,
)
from app.services.usage import UsageMeter
from app.services.usage_ledger import build_tool_detail, update_usage_event_details
from app.services.weather import WeatherQuery, lookup_weather


async def answer_question(
    question: str,
    state: AppState,
    user_timezone: ZoneInfo,
    *,
    image: tuple[str, str] | None = None,
    attachments: Sequence[ValidatedAttachment] | None = None,
    parent_meter: UsageMeter | None = None,
    user_id: UUID | None = None,
    endpoint: str = "/api/v1/assistant/question",
    request_id: str | None = None,
) -> dict[str, Any]:
    now = datetime.now(user_timezone)
    weather: list[dict[str, Any]] = []
    seen: set[str] = set()
    has_attachments = bool(attachments) or image is not None
    modality = "multimodal" if has_attachments else "text"
    effective_user_id = user_id if user_id is not None else getattr(parent_meter, "user_id", None)
    effective_request_id = request_id if request_id is not None else getattr(parent_meter, "request_id", None)
    effective_endpoint = "tool:answer_question" if (parent_meter is not None and endpoint == "/api/v1/assistant/question") else endpoint
    base_ctx = (
        {
            "state": state,
            "user_id": effective_user_id,
            "purpose": "assistant_question",
            "endpoint": effective_endpoint,
            "modality": modality,
            "request_id": effective_request_id,
        }
        if effective_user_id is not None
        else None
    )
    result: dict[str, Any] = {"route": "answer", "answer": "Не удалось получить ответ. Попробуйте ещё раз."}
    input_preview = format_attachment_input_preview(question, attachments, image=image)
    current_round_ctx = {**base_ctx, "round_index": 1, "input_preview": input_preview} if base_ctx is not None else None
    question_payload = json.dumps(
        {"now": now.isoformat(), "timezone": user_timezone.key, "question": question},
        ensure_ascii=False,
    )
    contents: list[types.Content] = [
        build_genai_user_content(question_payload, image=image, attachments=attachments)
    ]
    with UsageMeter(scope="assistant", parent=parent_meter) as meter:
        interaction = await create_generate_content_interaction(
            state.genai_client,
            usage_meter=meter,
            usage_context=current_round_ctx,
            model=state.settings.model_orchestrator,
            contents=contents,
            system_instruction=QUESTION_SYSTEM_PROMPT,
            tools=QUESTION_TOOLS,
            thinking_level=state.settings.question_thinking_level,
            temperature=0.3,
            max_output_tokens=512,
        )
        # At most two read-only tool calls and three provider requests, no task dispatcher recursion.
        for round_idx in range(3):
            calls = extract_function_calls(interaction)
            if not calls:
                if interaction.status == "completed" and interaction.output_text:
                    result["answer"] = interaction.output_text.strip()[:4096] or result["answer"]
                break
            tool_response_tuples: list[tuple[Any, Any, bool]] = []
            round_tool_details: list[dict[str, Any]] = []
            for call in calls:
                if call.id in seen or len(seen) >= 2:
                    if round_tool_details and current_round_ctx is not None:
                        await update_usage_event_details(
                            state,
                            user_id=effective_user_id,
                            event_id=current_round_ctx.get("event_id"),
                            tool_details=round_tool_details,
                        )
                    result["answer"] = "Не удалось завершить запрос за допустимое число шагов. Уточните вопрос."
                    return {
                        **result,
                        "model": state.settings.model_orchestrator,
                        "weather": weather,
                        "usage": meter.snapshot(),
                    }
                seen.add(call.id)
                tool_started = monotonic()
                args: Any = None
                try:
                    args = json.loads(call.arguments) if isinstance(call.arguments, str) else call.arguments
                    if call.name == "route_request":
                        kind = RouteRequest.model_validate(args).kind
                        round_tool_details.append(
                            build_tool_detail(
                                call.name,
                                args,
                                payload={"status": "routed", "kind": kind},
                                duration_ms=round((monotonic() - tool_started) * 1000),
                            )
                        )
                        if current_round_ctx is not None:
                            await update_usage_event_details(
                                state,
                                user_id=effective_user_id,
                                event_id=current_round_ctx.get("event_id"),
                                tool_details=round_tool_details,
                            )
                        return {
                            "route": "orchestrator_required",
                            "kind": kind,
                            "answer": "Этот запрос нужно передать диспетчеру задач или учебному помощнику.",
                            "model": state.settings.model_orchestrator,
                            "weather": weather,
                            "usage": meter.snapshot(),
                        }
                    if call.name != "lookup_weather":
                        payload = {"status": "unsupported_tool"}
                    else:
                        payload = await lookup_weather(WeatherQuery.model_validate(args), user_timezone, now=now)
                        weather.append(payload)
                        if payload.get("status") != "ok":
                            # Do not spend another model round or let it invent a forecast after a failed lookup.
                            round_tool_details.append(
                                build_tool_detail(
                                    call.name,
                                    args,
                                    payload=payload,
                                    is_error=True,
                                    duration_ms=round((monotonic() - tool_started) * 1000),
                                )
                            )
                            if current_round_ctx is not None:
                                await update_usage_event_details(
                                    state,
                                    user_id=effective_user_id,
                                    event_id=current_round_ctx.get("event_id"),
                                    tool_details=round_tool_details,
                                )
                            choices = payload.get("candidates", [])
                            suffix = "; ".join(
                                ", ".join(filter(None, (item.get("name"), item.get("region"), item.get("country"))))
                                for item in choices
                            )
                            answer = payload["message"] + (" Варианты: " + suffix if suffix else "")
                            return {
                                "route": "answer",
                                "answer": answer,
                                "model": state.settings.model_orchestrator,
                                "weather": weather,
                                "usage": meter.snapshot(),
                            }
                except (ValidationError, ValueError, TypeError):
                    payload = {"status": "invalid_arguments", "message": "Уточните город и день прогноза."}
                round_tool_details.append(
                    build_tool_detail(
                        call.name,
                        args,
                        payload=payload,
                        is_error=payload.get("status") != "ok",
                        duration_ms=round((monotonic() - tool_started) * 1000),
                    )
                )
                tool_response_tuples.append((call, payload, payload.get("status") != "ok"))
            if round_tool_details and current_round_ctx is not None:
                await update_usage_event_details(
                    state,
                    user_id=effective_user_id,
                    event_id=current_round_ctx.get("event_id"),
                    tool_details=round_tool_details,
                )
            current_round_ctx = {**base_ctx, "round_index": round_idx + 2} if base_ctx is not None else None
            if getattr(interaction, "raw_model_content", None) is not None:
                contents.append(interaction.raw_model_content)
            contents.append(build_genai_function_response_content(tool_response_tuples))
            interaction = await create_generate_content_interaction(
                state.genai_client,
                usage_meter=meter,
                usage_context=current_round_ctx,
                model=state.settings.model_orchestrator,
                contents=contents,
                system_instruction=QUESTION_SYSTEM_PROMPT,
                tools=QUESTION_TOOLS,
                thinking_level=state.settings.question_thinking_level,
                temperature=0.3,
                max_output_tokens=512,
            )
    return {**result, "model": state.settings.model_orchestrator, "weather": weather, "usage": meter.snapshot()}
