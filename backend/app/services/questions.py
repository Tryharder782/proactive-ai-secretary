"""One current question, neutral Flash answers, read-only weather and bounded tool rounds."""

import json
from datetime import datetime
from typing import Any
from zoneinfo import ZoneInfo

from pydantic import ValidationError

from app.runtime import AppState
from app.prompts import QUESTION_SYSTEM_PROMPT
from app.schemas.attachments import build_multimodal_input
from app.schemas.tools import QUESTION_TOOL_DECLARATIONS as QUESTION_TOOLS, RouteRequest
from app.services.llm import create_interaction, extract_function_calls, function_result
from app.services.usage import UsageMeter
from app.services.weather import WeatherQuery, lookup_weather


async def answer_question(question: str, state: AppState, user_timezone: ZoneInfo,
                          *, image: tuple[str, str] | None = None,
                          parent_meter: UsageMeter | None = None) -> dict[str, Any]:
    now = datetime.now(user_timezone)
    weather: list[dict[str, Any]] = []
    seen: set[str] = set()
    result: dict[str, Any] = {"route": "answer", "answer": "Не удалось получить ответ. Попробуйте ещё раз."}
    with UsageMeter(scope="assistant", parent=parent_meter) as meter:
        interaction = await create_interaction(
            state.genai_client,
            usage_meter=meter,
            model=state.settings.model_orchestrator,
            system_instruction=QUESTION_SYSTEM_PROMPT,
            input=build_multimodal_input(
                json.dumps(
                    {"now": now.isoformat(), "timezone": user_timezone.key, "question": question},
                    ensure_ascii=False,
                ),
                image,
            ),
            previous_interaction_id=None,
            tools=QUESTION_TOOLS,
            generation_config={"thinking_level": "medium", "temperature": 0.3, "max_output_tokens": 512},
        )
        # At most two read-only tool calls and three provider requests, no task dispatcher recursion.
        for _ in range(3):
            calls = extract_function_calls(interaction)
            if not calls:
                if interaction.status == "completed" and interaction.output_text:
                    result["answer"] = interaction.output_text.strip()[:4096] or result["answer"]
                break
            results = []
            for call in calls:
                if call.id in seen or len(seen) >= 2:
                    result["answer"] = "Не удалось завершить запрос за допустимое число шагов. Уточните вопрос."
                    return {
                        **result,
                        "model": state.settings.model_orchestrator,
                        "weather": weather,
                        "usage": meter.snapshot(),
                    }
                seen.add(call.id)
                try:
                    args = json.loads(call.arguments) if isinstance(call.arguments, str) else call.arguments
                    if call.name == "route_request":
                        kind = RouteRequest.model_validate(args).kind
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
                results.append(function_result(call, payload, is_error=payload.get("status") != "ok"))
            interaction = await create_interaction(
                state.genai_client,
                usage_meter=meter,
                model=state.settings.model_orchestrator,
                system_instruction=QUESTION_SYSTEM_PROMPT,
                previous_interaction_id=interaction.id,
                input=results,
                tools=QUESTION_TOOLS,
                generation_config={"thinking_level": "medium", "temperature": 0.3, "max_output_tokens": 512},
            )
    return {**result, "model": state.settings.model_orchestrator, "weather": weather, "usage": meter.snapshot()}
