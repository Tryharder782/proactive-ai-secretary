"""P-12a uses SDK-shaped fakes and injected HTTP; never a real provider/weather call."""

import asyncio
import json
from datetime import datetime, timezone
from unittest.mock import AsyncMock, Mock
from urllib.parse import parse_qs, urlparse
from zoneinfo import ZoneInfo

import httpx
import pytest
from google.genai import types

from app.api import questions as api
from app.main import create_app
from app.services import questions, weather
from app.services.usage import UsageMeter
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed
from tests.test_interactions import state as state

TOKYO = ZoneInfo("Asia/Tokyo")
NOW = datetime(2026, 11, 13, 18, tzinfo=timezone.utc)
PLACE = {"id": 1, "name": "Токио", "country": "Япония", "latitude": 35.6, "longitude": 139.7, "feature_code": "PPLC"}


def forecast(date="2026-11-15"):
    return {
        "daily_units": {"temperature_2m_min": "°C", "temperature_2m_max": "°C", "precipitation_probability_max": "%"},
        "daily": {
            "time": [date],
            "temperature_2m_min": [10.0],
            "temperature_2m_max": [18.0],
            "precipitation_probability_max": [40],
            "weather_code": [3],
        },
    }


def call(name="lookup_weather", args=None, identifier="call-1", interaction="i-1"):
    return {
        "id": interaction,
        "status": "requires_action",
        "steps": [
            {
                "type": "function_call",
                "id": identifier,
                "name": name,
                "arguments": args if args is not None else {"city": "Токио", "country_code": "JP"},
            }
        ],
    }


@pytest.mark.parametrize("day,date", [("today", "2026-11-14"), ("tomorrow", "2026-11-15")])
async def test_weather_uses_owner_date_not_utc_and_explicit_city(monkeypatch, day, date):
    fetch = AsyncMock(side_effect=[{"results": [PLACE, {**PLACE, "id": 2, "feature_code": "MT"}]}, forecast(date)])
    monkeypatch.setattr(weather, "read_json", fetch)
    result = await weather.lookup_weather(
        weather.WeatherQuery(city="Токио", country_code="JP", day=day), TOKYO, now=NOW
    )
    assert result["status"] == "ok" and result["date"] == date
    assert result["user_local_today"] == "2026-11-14"
    assert result["source"] == "Open-Meteo" and datetime.fromisoformat(result["retrieved_at"]).tzinfo == timezone.utc
    params = parse_qs(urlparse(fetch.call_args_list[1].args[0]).query)
    assert params["timezone"] == [TOKYO.key] and params["start_date"] == [result["date"]]


@pytest.mark.parametrize("city", [None, "", "  "])
async def test_missing_city_never_uses_timezone_or_network(city, monkeypatch):
    fetch = AsyncMock()
    monkeypatch.setattr(weather, "read_json", fetch)
    assert (await weather.lookup_weather(weather.WeatherQuery(city=city), TOKYO))["status"] == "location_required"
    fetch.assert_not_called()


@pytest.mark.parametrize(
    "locations,status", [([], "location_not_found"), ([PLACE, {**PLACE, "id": 2}], "location_ambiguous")]
)
async def test_missing_or_ambiguous_location_does_not_fetch_forecast(locations, status, monkeypatch):
    fetch = AsyncMock(return_value={"results": locations})
    monkeypatch.setattr(weather, "read_json", fetch)
    assert (await weather.lookup_weather(weather.WeatherQuery(city="Токио"), TOKYO))["status"] == status
    assert fetch.await_count == (2 if status == "location_not_found" else 1)


async def test_kofu_cyrillic_fallback_merges_only_actual_administrative_duplicate(monkeypatch):
    capital = {
        **PLACE,
        "name": "Kofu",
        "country": "Japan",
        "admin1": "Yamanashi",
        "latitude": 35.66667,
        "longitude": 138.56667,
        "feature_code": "PPLA",
    }
    municipality = {**capital, "id": 2, "latitude": 35.69763, "longitude": 138.5882, "feature_code": "PPLA2"}
    fuzzy = {**capital, "id": 3, "name": "Kobune", "feature_code": "PPL"}
    fetch = AsyncMock(side_effect=[{"results": []}, {"results": [capital, municipality, fuzzy]}, forecast()])
    monkeypatch.setattr(weather, "read_json", fetch)
    result = await weather.lookup_weather(weather.WeatherQuery(city="Кофу", country_code="JP"), TOKYO, now=NOW)
    assert result["status"] == "ok" and result["city"] == "Kofu" and result["region"] == "Yamanashi"
    assert fetch.await_count == 3
    fallback_query = parse_qs(urlparse(fetch.call_args_list[1].args[0]).query)
    assert fallback_query["name"] == ["kofu"] and fallback_query["countryCode"] == ["JP"]
    assert fallback_query["language"] == ["en"]


@pytest.mark.parametrize(
    "changed", [{"country": "Elsewhere"}, {"admin1": "Other region"}, {"latitude": 36.0}, {"feature_code": "PPLA"}]
)
def test_different_cities_are_never_collapsed_as_administrative_duplicates(changed):
    first = {**PLACE, "name": "Kofu", "country": "Japan", "admin1": "Yamanashi", "feature_code": "PPLA"}
    second = {**first, "id": 2, "feature_code": "PPLA2", **changed}
    assert len(weather.city_candidates([first, second], "Кофу")) == 2


@pytest.mark.parametrize(
    "bad",
    [
        None,
        {},
        forecast("2000-01-01"),
        {**forecast(), "daily_units": {}},
        {**forecast(), "daily": {**forecast()["daily"], "temperature_2m_min": [float("nan")]}},
    ],
)
async def test_bad_forecast_is_unavailable_instead_of_guessed(bad, monkeypatch):
    monkeypatch.setattr(weather, "read_json", AsyncMock(side_effect=[{"results": [PLACE]}, bad]))
    assert (await weather.lookup_weather(weather.WeatherQuery(city="Токио"), TOKYO))["status"] == "unavailable"


@pytest.mark.parametrize("error", [OSError("private network details"), TimeoutError()])
async def test_network_failure_is_visible_and_sanitized(error, monkeypatch):
    monkeypatch.setattr(weather, "read_json", AsyncMock(side_effect=error))
    result = await weather.lookup_weather(weather.WeatherQuery(city="Токио"), TOKYO)
    assert result["status"] == "unavailable" and "private" not in json.dumps(result)


async def test_open_meteo_timeout_falls_back_to_met_norway(monkeypatch):
    met_payload = {
        "properties": {
            "meta": {"units": {"air_temperature": "celsius", "precipitation_amount": "mm"}},
            "timeseries": [
                {
                    "time": "2026-11-14T00:00:00Z",
                    "data": {
                        "instant": {"details": {"air_temperature": 9.5}},
                        "next_1_hours": {"summary": {"symbol_code": "fair_day"}, "details": {"precipitation_amount": 0.2}},
                    },
                },
                {
                    "time": "2026-11-14T05:00:00Z",
                    "data": {
                        "instant": {"details": {"air_temperature": 17.0}},
                        "next_1_hours": {"summary": {"symbol_code": "clearsky_day"}, "details": {"precipitation_amount": 0.0}},
                    },
                },
                {
                    "time": "2026-11-15T03:00:00Z",
                    "data": {
                        "instant": {"details": {"air_temperature": 25.0}},
                        "next_1_hours": {"summary": {"symbol_code": "rain"}, "details": {"precipitation_amount": 5.0}},
                    },
                },
            ],
        }
    }

    async def fake_read_json(url: str) -> dict:
        if "geocoding-api.open-meteo.com" in url:
            return {"results": [PLACE]}
        if "api.open-meteo.com/v1/forecast" in url:
            raise TimeoutError("Open-Meteo handshake timed out")
        assert "api.met.no/weatherapi/locationforecast/2.0/compact" in url
        return met_payload

    monkeypatch.setattr(weather, "read_json", fake_read_json)
    result = await weather.lookup_weather(weather.WeatherQuery(city="Кофу", day="today"), TOKYO, now=NOW)
    assert result["status"] == "ok"
    assert result["date"] == "2026-11-14"
    assert result["source"] == "MET Norway (api.met.no)"
    assert result["temperature_min_c"] == 9.5
    assert result["temperature_max_c"] == 17.0
    assert result["precipitation_mm"] == 0.2
    assert result["weather_symbol"] == "clearsky_day"
    assert result["precipitation_probability_percent"] is None


async def test_ordinary_answer_is_one_flash_request_without_tasks_or_history(state):
    response = completed("i-1", "Четыре.")
    response["usage"] = {"total_input_tokens": 120, "total_cached_tokens": 0, "total_output_tokens": 4}
    state.genai_client = FakeLLMClient([response])
    result = await questions.answer_question("Сколько будет два плюс два?", state, TOKYO)
    assert result["answer"] == "Четыре." and result["usage"]["requests"] == 1
    assert result["usage"]["total_input_tokens"] == 120
    request = state.genai_client.requests[0]
    assert request["transport"] == "generate_content"
    assert request["model"] == state.settings.model_orchestrator
    assert request["config"].thinking_config.thinking_level.value.lower() == state.settings.question_thinking_level
    assert set(json.loads(request["contents"][0].parts[0].text)) == {"now", "timezone", "question"}
    assert {fd.name for fd in request["config"].tools[0].function_declarations} == {"lookup_weather", "route_request"}


async def test_nested_question_usage_is_included_in_the_outer_turn(state):
    response = completed("i-1", "Токио.")
    response["usage"] = {"total_input_tokens": 120, "total_cached_tokens": 0, "total_output_tokens": 4}
    state.genai_client = FakeLLMClient([response])
    parent = UsageMeter()
    await questions.answer_question("Столица Японии?", state, TOKYO, parent_meter=parent)
    assert parent.snapshot() == {
        "requests": 1,
        "total_input_tokens": 120,
        "total_cached_tokens": 0,
        "total_output_tokens": 4,
    }


async def test_weather_round_uses_verified_function_result_and_chaining(state, monkeypatch):
    payload = {"status": "ok", "source": "Open-Meteo", "retrieved_at": NOW.isoformat()}
    lookup = AsyncMock(return_value=payload)
    monkeypatch.setattr(questions, "lookup_weather", lookup)
    state.genai_client = FakeLLMClient([call(), completed("i-2", "Прогноз Open-Meteo.")])
    result = await questions.answer_question("Какая завтра погода в Токио?", state, TOKYO)
    second = state.genai_client.requests[1]
    assert second["transport"] == "generate_content"
    assert len(second["contents"]) == 3
    fn_resp = second["contents"][-1].parts[0].function_response
    assert fn_resp.name == "lookup_weather" and fn_resp.id == "call-1"
    assert fn_resp.response == payload
    assert result["weather"] == [payload] and result["usage"]["total_input_tokens"] is None
    assert (
        lookup.call_args.kwargs["now"].isoformat()
        == json.loads(state.genai_client.requests[0]["contents"][0].parts[0].text)["now"]
    )


@pytest.mark.parametrize("kind", ["action", "study_exam", "study_routine"])
async def test_commands_and_study_are_routed_without_executing_tasks_or_tutoring(state, kind):
    state.genai_client = FakeLLMClient([call("route_request", {"kind": kind})])
    result = await questions.answer_question("Запрос", state, TOKYO)
    assert result["route"] == "orchestrator_required" and result["kind"] == kind
    assert len(state.genai_client.requests) == 1


async def test_repeated_tool_calls_cannot_grow_cost_indefinitely(state, monkeypatch):
    lookup = AsyncMock(return_value={"status": "ok"})
    monkeypatch.setattr(questions, "lookup_weather", lookup)
    state.genai_client = FakeLLMClient([call(identifier=f"c-{i}", interaction=f"i-{i}") for i in range(3)])
    result = await questions.answer_question("Погода?", state, TOKYO)
    assert len(state.genai_client.requests) == 3 and lookup.await_count == 2
    assert "число шагов" in result["answer"]


async def test_missing_weather_ends_without_another_paid_round_or_invented_data(state, monkeypatch):
    monkeypatch.setattr(
        questions,
        "lookup_weather",
        AsyncMock(return_value={"status": "unavailable", "message": "Свежий прогноз недоступен."}),
    )
    state.genai_client = FakeLLMClient([call()])
    result = await questions.answer_question("Погода?", state, TOKYO)
    assert result["answer"] == "Свежий прогноз недоступен."
    assert len(state.genai_client.requests) == 1


@pytest.mark.parametrize(
    "token,body,status",
    [
        (None, {"question": "2+2"}, 401),
        ("wrong", {"question": "2+2"}, 401),
        ("test-device-token", {"question": " "}, 422),
        ("test-device-token", {"question": "x" * 2001}, 422),
        ("test-device-token", {"question": "2+2", "messages": []}, 422),
        ("test-device-token", {"question": "2+2"}, 200),
    ],
)
async def test_question_route_auth_input_bounds_and_model_identity(state, monkeypatch, token, body, status):
    repo = Mock(get_question_timezone=AsyncMock(return_value=TOKYO))
    monkeypatch.setattr(api, "MemoryRepository", Mock(return_value=repo))
    state.genai_client = FakeLLMClient([completed("i-1", "4")])
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        response = await client.post(
            "/api/v1/assistant/question", json=body, headers={"Authorization": f"Bearer {token}"} if token else {}
        )
    assert response.status_code == status
    if status == 200:
        assert response.json()["answer"] == "4" and response.json()["model"] == state.settings.model_orchestrator
    else:
        repo.get_question_timezone.assert_not_called()
        assert not state.genai_client.requests


async def test_provider_failure_is_sanitized_and_not_a_successful_answer(state, monkeypatch):
    monkeypatch.setattr(
        api, "MemoryRepository", Mock(return_value=Mock(get_question_timezone=AsyncMock(return_value=TOKYO)))
    )
    monkeypatch.setattr(api, "answer_question", AsyncMock(side_effect=RuntimeError("private provider detail")))
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        response = await client.post(
            "/api/v1/assistant/question",
            json={"question": "2+2"},
            headers={"Authorization": "Bearer test-device-token"},
        )
    assert response.status_code == 502 and "private" not in response.text


@pytest.mark.integration
async def test_question_timezone_is_owner_scoped_and_missing_profile_uses_default(database_repo):
    from uuid import uuid4

    repo, conn = database_repo
    first, second = uuid4(), uuid4()
    for user, zone in [(first, "America/New_York"), (second, "Europe/Paris")]:
        await repo.get_persona_and_active_slice(user)
        await conn.execute(
            "UPDATE user_persona_state SET persona_payload=jsonb_set(persona_payload, "
            "'{identity_summary,timezone}', to_jsonb($2::text)) WHERE user_id=$1",
            user,
            zone,
        )
    assert (await repo.get_question_timezone(first)).key == "America/New_York"
    assert (await repo.get_question_timezone(second)).key == "Europe/Paris"
    assert (await repo.get_question_timezone(uuid4())).key == "Asia/Tokyo"


class BlockingLLMClient(FakeLLMClient):
    def __init__(self, responses: list[dict], *, block_on_call: int | None = None) -> None:
        super().__init__(responses)
        self.block_on_call = block_on_call
        self.started = asyncio.Event()
        self.cancelled = asyncio.Event()

    async def _maybe_block(self) -> None:
        if self.block_on_call == len(self.requests):
            self.started.set()
            try:
                await asyncio.Event().wait()
            except asyncio.CancelledError:
                self.cancelled.set()
                raise

    async def create(self, **kwargs):
        result = await super().create(**kwargs)
        await self._maybe_block()
        return result

    async def generate_content(self, **kwargs) -> types.GenerateContentResponse:
        result = await super().generate_content(**kwargs)
        await self._maybe_block()
        return result


@pytest.mark.parametrize("stage", ["first_llm", "weather", "second_llm"])
async def test_cancelled_question_accounts_issued_and_unknown_usage_honestly(
    state, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture, stage: str
) -> None:
    round1_usage = {"total_input_tokens": 120, "total_cached_tokens": 80, "total_output_tokens": 20}
    weather_started, weather_cancelled = asyncio.Event(), asyncio.Event()

    if stage == "first_llm":
        client = BlockingLLMClient([completed("i-1", "Поздний ответ")], block_on_call=1)
        started_event = client.started
    else:
        first_round = {**call(identifier="c-1", interaction="i-1"), "usage": round1_usage}
        client = BlockingLLMClient(
            [first_round, completed("i-2", "Поздний ответ")],
            block_on_call=2 if stage == "second_llm" else None,
        )

        async def fake_weather(*args, **kwargs):
            if stage == "weather":
                weather_started.set()
                try:
                    await asyncio.Event().wait()
                except asyncio.CancelledError:
                    weather_cancelled.set()
                    raise
            return {"status": "ok", "source": "Open-Meteo"}

        monkeypatch.setattr(questions, "lookup_weather", fake_weather)
        started_event = weather_started if stage == "weather" else client.started

    state.genai_client = client
    parent = UsageMeter(scope="live")
    caplog.set_level("INFO", logger="proactive_ai_backend")

    task = asyncio.create_task(questions.answer_question("Погода в Токио?", state, TOKYO, parent_meter=parent))
    await asyncio.wait_for(started_event.wait(), 1)
    task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await asyncio.wait_for(task, 1)

    logs = [
        json.loads(record.message.removeprefix("assistant_usage "))
        for record in caplog.records
        if record.message.startswith("assistant_usage ")
    ]
    assert len(logs) == 1
    report = logs[0]
    assert report["outcome"] == "cancelled"
    snapshot = parent.snapshot()

    if stage == "first_llm":
        assert client.cancelled.is_set()
        assert snapshot == {
            "requests": 1,
            "total_input_tokens": None,
            "total_cached_tokens": None,
            "total_output_tokens": None,
        }
    elif stage == "weather":
        assert weather_cancelled.is_set()
        assert len(client.requests) == 1
        assert snapshot == {"requests": 1, **round1_usage}
    else:
        assert client.cancelled.is_set()
        assert len(client.requests) == 2
        assert snapshot == {
            "requests": 2,
            "total_input_tokens": None,
            "total_cached_tokens": None,
            "total_output_tokens": None,
        }
    assert {key: report[key] for key in snapshot} == snapshot
