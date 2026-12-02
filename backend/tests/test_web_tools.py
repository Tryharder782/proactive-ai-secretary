"""P-61 tests for Google Maps/Search grounding, SSRF-safe webpage reader, multi-day schedule, ideas read/write, commute weather, and episodic log fix."""

from __future__ import annotations

import json
from datetime import date, datetime
from unittest.mock import AsyncMock, Mock
from uuid import uuid4
from zoneinfo import ZoneInfo

import pytest
from pydantic import ValidationError

from app.api.contracts import CommutePlanRequest
from app.db.repository import MemoryRepository
from app.prompts import ORCHESTRATOR_STATIC_SYSTEM_HEADER
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.schemas.tools import ListScheduleArgs, ManageIdeasArgs, PlanCommuteArgs
from app.services import transit, weather, web_tools
from app.services.tools import ToolContext, dispatch
from app.services.usage import UsageMeter
from tests.fakes import FakeLLMClient
from tests.test_interactions import USER_ID, completed, persona, state  # noqa: F401

TOKYO_TZ = ZoneInfo("Asia/Tokyo")


async def test_lookup_place_info_uses_google_maps_and_extracts_places(
    state: AppState,  # noqa: F811
) -> None:
    resp = completed("i-maps", "Мэрия Кофу: пн–пт 8:30–17:15, сб–вс закрыта.")
    resp["steps"] = [
        {
            "type": "google_maps_call",
            "id": "gm-1",
            "arguments": {"queries": ["甲府市役所"]},
        },
        {
            "type": "google_maps_result",
            "call_id": "gm-1",
            "result": [
                {
                    "places": [
                        {
                            "name": "Kofu City Hall",
                            "place_id": "places/ChIJ123",
                            "url": "https://maps.google.com/?cid=123",
                        }
                    ]
                }
            ],
        },
        *resp["steps"],
    ]
    resp["usage"] = {"total_input_tokens": 110, "total_cached_tokens": 0, "total_output_tokens": 24}
    state.genai_client = FakeLLMClient([resp])
    meter = UsageMeter(scope="orchestrator")

    res = await web_tools.lookup_place_info(
        "Мэрия Кофу",
        state,
        latitude=35.664,
        longitude=138.575,
        now_local=datetime.fromisoformat("2026-11-29T10:00:00+09:00"),
        parent_meter=meter,
    )
    assert res["status"] == "ok"
    assert res["source"] == "google_maps"
    assert "8:30" in res["summary"]
    assert res["places"] == [{"name": "Kofu City Hall", "url": "https://maps.google.com/?cid=123", "place_id": "places/ChIJ123"}]
    req = state.genai_client.requests[0]
    assert req["tools"] == [{"type": "google_maps", "latitude": 35.664, "longitude": 138.575}]
    assert meter.snapshot()["requests"] == 1 and meter.snapshot()["total_input_tokens"] == 110


async def test_search_web_uses_web_search_and_rejects_raw_leaked_directive(
    state: AppState,  # noqa: F811
) -> None:
    good = completed("i-search", "Воскресное окно мэрии Кофу работает с 8:45 до 16:30.")
    good["steps"] = [
        {
            "type": "google_search_result",
            "call_id": "gs-1",
            "result": [{"url": "https://www.city.kofu.yamanashi.jp/", "title": "甲府市公式"}],
        },
        *good["steps"],
    ]
    leaked = completed("i-leak", "google:search{queries:[甲府市役所]}")
    state.genai_client = FakeLLMClient([good, leaked])

    ok_res = await web_tools.search_web("甲府市役所 日曜窓口", state, TOKYO_TZ)
    assert ok_res["status"] == "ok"
    assert ok_res["source"] == "google_search"
    assert "16:30" in ok_res["summary"]
    assert ok_res["sources"] == [{"url": "https://www.city.kofu.yamanashi.jp/", "title": "甲府市公式"}]
    req = state.genai_client.requests[0]
    assert req["tools"] == [{"type": "google_search", "search_types": ["web_search"]}]
    assert req["generation_config"]["max_output_tokens"] == 1024

    leak_res = await web_tools.search_web("что-то", state, TOKYO_TZ)
    assert leak_res["status"] == "unavailable"


@pytest.mark.parametrize(
    "bad_url,ips",
    [
        ("file:///etc/passwd", []),
        ("ftp://example.com/a", ["93.184.216.34"]),
        ("http://localhost/admin", ["127.0.0.1"]),
        ("http://metadata.google.internal/computeMetadata/v1/", ["169.254.169.254"]),
        ("http://169.254.169.254/latest/meta-data/", ["169.254.169.254"]),
        ("http://10.0.0.1/secret", ["10.0.0.1"]),
        ("https://evil.example/", ["127.0.0.1"]),
    ],
)
def test_validate_public_http_url_blocks_ssrf(bad_url: str, ips: list[str]) -> None:
    with pytest.raises(ValueError):
        web_tools.validate_public_http_url(bad_url, resolver=lambda _h, _p: ips)


def test_safe_redirect_handler_blocks_redirect_to_metadata() -> None:
    from urllib.request import Request

    handler = web_tools._SafeRedirectHandler(resolver=lambda h, _p: ["169.254.169.254"] if "internal" in h else ["93.184.216.34"])
    req = Request("https://example.org/start")
    with pytest.raises(ValueError):
        handler.redirect_request(req, None, 302, "Found", {}, "http://169.254.169.254/latest/meta-data/")


async def test_read_webpage_extracts_clean_text_focus_and_caps_size(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(web_tools, "validate_public_http_url", lambda url, **_kw: url)
    html = (
        "<html><head><title>Kofu Hours</title><style>.x{color:red}</style>"
        "<script>secretJs();</script></head><body>"
        "<p>Обычная информация о городе.</p>"
        "<p>Воскресное окно открыто 08:45–16:30 только по предварительным справкам.</p>"
        f"<p>{'длинное примечание ' * 300}</p>"
        "</body></html>"
    ).encode("utf-8")
    monkeypatch.setattr(
        web_tools,
        "fetch_url_content",
        AsyncMock(return_value=("https://example.org/hours", "text/html; charset=utf-8", html)),
    )

    res = await web_tools.read_webpage("https://example.org/hours", focus="окно 16:30")
    assert res["status"] == "ok"
    assert res["title"] == "Kofu Hours"
    assert "secretJs" not in res["content_excerpt"]
    assert res["content_excerpt"].startswith("Воскресное окно открыто 08:45–16:30")
    assert res["truncated"] is True
    assert len(res["content_excerpt"]) <= web_tools._MAX_EXCERPT_CHARS


async def test_list_schedule_and_manage_ideas_tools(
    state: AppState,  # noqa: F811
    persona: UserPersonaState,  # noqa: F811
) -> None:
    sample_idea = {
        "id": str(uuid4()),
        "title": "Аналитика GCP",
        "body": "Графики и затраты по токенам",
        "tag": "Проект",
        "pinned": True,
        "archived": False,
        "created_at_iso": "2026-11-28T05:00:00+00:00",
        "updated_at_iso": "2026-11-28T05:00:00+00:00",
    }
    sched_item = {
        "task_id": str(uuid4()),
        "title": "Пара в университете",
        "category": "study_routine",
        "status": "pending",
        "date": "2026-11-30",
        "day_of_week_ru": "понедельник",
        "start_hhmm": "09:00",
        "end_hhmm": "10:15",
        "duration_min": 75,
        "deadline_local_iso": None,
        "location": "Room A-201",
        "is_routine": True,
        "recurrence_rule": "mon,wed",
    }
    repo = Mock(
        list_schedule_range=AsyncMock(return_value=[sched_item]),
        create_idea_record=AsyncMock(return_value=sample_idea),
        list_ideas=AsyncMock(return_value=[sample_idea]),
    )
    ctx = ToolContext(USER_ID, persona, repo, state)

    sched = await dispatch("list_schedule", {"start_date_iso": "2026-11-30", "end_date_iso": "2026-12-06"}, ctx)
    assert not sched.is_error
    assert sched.payload["count"] == 1
    assert sched.payload["items"][0]["day_of_week_ru"] == "понедельник"

    bad_range = await dispatch("list_schedule", {"start_date_iso": "2026-12-05", "end_date_iso": "2026-11-30"}, ctx)
    assert bad_range.is_error and bad_range.payload["error"] == "invalid_arguments"

    saved = await dispatch("manage_ideas", {"action": "save", "title": "Аналитика GCP", "tag": "Проект"}, ctx)
    assert not saved.is_error and saved.payload["status"] == "idea_saved"

    listed = await dispatch("manage_ideas", {"action": "list", "query": "GCP", "tag": "Проект"}, ctx)
    assert not listed.is_error
    assert listed.payload == {"status": "ok", "count": 1, "ideas": [sample_idea]}
    repo.list_ideas.assert_awaited_once_with(USER_ID, include_archived=False, query="GCP", tag="Проект", limit=25)

    with pytest.raises(ValidationError):
        ManageIdeasArgs(action="save", title="   ")


async def test_commute_weather_and_day_of_week_and_open_meteo_timeout_safe(
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    rainy_payload = {
        "daily_units": {"temperature_2m_min": "°C", "temperature_2m_max": "°C", "precipitation_probability_max": "%"},
        "daily": {"time": ["2026-11-29"], "temperature_2m_min": [4.0], "temperature_2m_max": [11.0], "precipitation_probability_max": [80], "weather_code": [63]},
    }
    monkeypatch.setattr(weather, "read_json", AsyncMock(return_value=rainy_payload))
    monkeypatch.setattr(transit, "read_json", AsyncMock(return_value={"code": "Ok", "routes": [{"duration": 840.0}]}))

    res = await transit.plan_commute_trip(
        persona,
        {"active_tasks": []},
        destination="Мэрия Кофу",
        origin="campus",
        date_iso="2026-11-29",
        now_local=datetime.fromisoformat("2026-11-28T14:00:00+09:00"),
    )
    assert res["day_of_week_ru"] == "воскресенье"
    assert res["is_weekend_or_holiday"] is True
    assert res["weather"]["rain_warning"] is True
    assert res["weather"]["precipitation_probability_percent"] == 80

    monkeypatch.setattr(weather, "read_json", AsyncMock(side_effect=TimeoutError("weather down")))
    res_no_weather = await transit.plan_commute_trip(
        persona,
        {"active_tasks": []},
        destination="Мэрия Кофу",
        origin="campus",
        date_iso="2026-11-30",
        now_local=datetime.fromisoformat("2026-11-28T14:00:00+09:00"),
    )
    assert res_no_weather["status"] == "ok"
    assert res_no_weather["day_of_week_ru"] == "понедельник"
    assert res_no_weather["is_weekend_or_holiday"] is False
    assert res_no_weather["weather"] is None


async def test_commute_weather_falls_back_to_met_norway_on_open_meteo_timeout(
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    met_payload = {
        "properties": {
            "meta": {"units": {"air_temperature": "celsius", "precipitation_amount": "mm"}},
            "timeseries": [
                {
                    "time": "2026-11-29T00:00:00Z",  # 09:00 Asia/Tokyo
                    "data": {
                        "instant": {"details": {"air_temperature": 5.5}},
                        "next_1_hours": {
                            "summary": {"symbol_code": "cloudy"},
                            "details": {"precipitation_amount": 0.0},
                        },
                    },
                },
                {
                    "time": "2026-11-29T05:00:00Z",  # 14:00 Asia/Tokyo
                    "data": {
                        "instant": {"details": {"air_temperature": 11.2}},
                        "next_1_hours": {
                            "summary": {"symbol_code": "lightrain"},
                            "details": {"precipitation_amount": 1.8},
                        },
                    },
                },
            ],
        }
    }

    async def _fake_read(url: str) -> dict:
        if "open-meteo.com" in url:
            raise TimeoutError("Open-Meteo handshake timed out")
        if "api.met.no" in url:
            return met_payload
        raise AssertionError(f"Unexpected weather URL: {url}")

    monkeypatch.setattr(weather, "read_json", AsyncMock(side_effect=_fake_read))
    monkeypatch.setattr(transit, "read_json", AsyncMock(return_value={"code": "Ok", "routes": [{"duration": 840.0}]}))

    res = await transit.plan_commute_trip(
        persona,
        {"active_tasks": []},
        destination="Мэрия Кофу",
        origin="campus",
        date_iso="2026-11-29",
        now_local=datetime.fromisoformat("2026-11-28T14:00:00+09:00"),
    )
    assert res["status"] == "ok"
    assert res["weather"] is not None
    assert res["weather"]["source"] == "MET Norway (api.met.no)"
    assert res["weather"]["temperature_min_c"] == 5.5
    assert res["weather"]["temperature_max_c"] == 11.2
    assert res["weather"]["precipitation_mm"] == 1.8
    assert res["weather"]["weather_symbol"] == "lightrain"
    assert res["weather"]["rain_warning"] is True


async def test_append_episodic_log_passes_all_six_sql_arguments() -> None:
    conn = Mock(execute=AsyncMock())
    acquire_cm = Mock(__aenter__=AsyncMock(return_value=conn), __aexit__=AsyncMock(return_value=False))
    pool = Mock(acquire=Mock(return_value=acquire_cm))
    repo = MemoryRepository(pool)
    task_uuid = str(uuid4())

    await repo.append_episodic_log(
        USER_ID,
        "voice_command",
        "проверка мэрии",
        {"tool": "manage_saved_place"},
        embedding=[0.1, 0.2],
        task_id=task_uuid,
    )
    conn.execute.assert_awaited_once()
    call_args = conn.execute.await_args.args
    assert len(call_args) == 7  # sql + $1..$6
    assert call_args[1] == USER_ID
    assert str(call_args[2]) == task_uuid
    assert call_args[3] == "voice_command"
    assert call_args[4] == "проверка мэрии"
    assert json.loads(call_args[5]) == {"tool": "manage_saved_place"}
    assert call_args[6] == [0.1, 0.2]


def test_list_schedule_date_sanity_constants() -> None:
    assert date(2026, 11, 29).weekday() == 6
    assert transit.DAY_OF_WEEK_RU[6] == "воскресенье"
    assert "без просьбы пользователя" in ORCHESTRATOR_STATIC_SYSTEM_HEADER


def test_date_only_fields_accept_and_normalize_iso_timestamps() -> None:
    sched = ListScheduleArgs(
        start_date_iso="2026-11-29T00:00:00+09:00",
        end_date_iso="2026-12-04T23:59:59Z",
    )
    assert sched.start_date_iso == "2026-11-29"
    assert sched.end_date_iso == "2026-12-04"

    commute = PlanCommuteArgs(destination="Мэрия Кофу", date_iso="2026-11-29T12:30:00+09:00")
    assert commute.date_iso == "2026-11-29"

    rest = CommutePlanRequest(destination="Мэрия Кофу", date_iso="2026-11-30T08:00:00Z")
    assert rest.date_iso == "2026-11-30"

    for bad in ("tomorrow", "not-a-date"):
        with pytest.raises(ValidationError):
            ListScheduleArgs(start_date_iso=bad)
        with pytest.raises(ValidationError):
            PlanCommuteArgs(destination="Мэрия Кофу", date_iso=bad)
        with pytest.raises(ValidationError):
            CommutePlanRequest(destination="Мэрия Кофу", date_iso=bad)


async def test_commute_hours_check_hint_only_for_non_home_campus_places(
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(weather, "read_json", AsyncMock(side_effect=TimeoutError("weather skipped")))
    monkeypatch.setattr(transit, "read_json", AsyncMock(return_value={"code": "Ok", "routes": [{"duration": 600.0}]}))

    home_place = {
        "id": str(uuid4()),
        "alias": "дом",
        "label": "Дом",
        "query_ja": None,
        "latitude": 35.6596,
        "longitude": 138.5992,
        "nearest_station": "sakaori",
        "walk_to_station_min": 5,
        "is_default_origin": True,
    }
    campus_place = {
        "id": str(uuid4()),
        "alias": "кампус",
        "label": "University Campus",
        "query_ja": None,
        "latitude": 35.6572,
        "longitude": 138.6001,
        "nearest_station": "sakaori",
        "walk_to_station_min": 3,
        "is_default_origin": False,
    }

    public_res = await transit.plan_commute_trip(
        persona,
        {"active_tasks": []},
        destination="Мэрия Кофу",
        origin="дом",
        date_iso="2026-11-29",
        saved_places=[home_place],
        now_local=datetime.fromisoformat("2026-11-28T15:00:00+09:00"),
    )
    assert isinstance(public_res["hours_check_hint"], str)
    assert "lookup_place_info" in public_res["hours_check_hint"]

    home_res = await transit.plan_commute_trip(
        persona,
        {"active_tasks": []},
        destination="дом",
        origin="кампус",
        date_iso="2026-11-29",
        saved_places=[home_place, campus_place],
        now_local=datetime.fromisoformat("2026-11-28T15:00:00+09:00"),
    )
    assert home_res["hours_check_hint"] is None
