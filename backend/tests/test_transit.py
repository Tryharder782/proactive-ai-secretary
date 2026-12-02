"""P-60 unit and PostgreSQL integration tests for Japan transit commute planner, saved_places, and OSM/ODPT routing."""

from __future__ import annotations

from datetime import date, datetime, timedelta
from unittest.mock import AsyncMock, Mock
from uuid import uuid4
from zoneinfo import ZoneInfo

import asyncpg
import httpx
import pytest
from pydantic import ValidationError

from app.api import places as places_api
from app.api.contracts import SavedPlaceUpsertRequest
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.schemas.tools import CreateTaskArgs, EscalationLevelEnum, ManageSavedPlaceArgs, TaskCategoryEnum
from app.services import transit, weather
from app.services.tools import ToolContext, dispatch
from tests.test_interactions import USER_ID, persona, state  # noqa: F401

TOKYO_TZ = ZoneInfo("Asia/Tokyo")


@pytest.fixture(autouse=True)
def mock_open_meteo_weather(monkeypatch: pytest.MonkeyPatch) -> None:
    """Ensure transit tests never hit real Open-Meteo HTTP endpoints."""
    async def _fake_weather_json(url: str) -> dict:
        date_val = "2026-11-30"
        if "start_date=" in url:
            date_val = url.split("start_date=", 1)[1].split("&", 1)[0]
        return {
            "daily_units": {
                "temperature_2m_min": "°C",
                "temperature_2m_max": "°C",
                "precipitation_probability_max": "%",
            },
            "daily": {
                "time": [date_val],
                "temperature_2m_min": [6.0],
                "temperature_2m_max": [15.0],
                "precipitation_probability_max": [10],
                "weather_code": [1],
            },
        }

    monkeypatch.setattr(weather, "read_json", _fake_weather_json)


def _saved_home() -> dict[str, object]:
    return {
        "id": str(uuid4()),
        "alias": "дом",
        "label": "Дом (рядом с Сакаори)",
        "query_ja": None,
        "latitude": 35.6572,
        "longitude": 138.6001,
        "nearest_station": "sakaori",
        "walk_to_station_min": 5,
        "is_default_origin": True,
    }


def _block(start_hhmm: str, end_hhmm: str, *, title: str = "Дело", location: str | None = None, day: str = "2026-11-30") -> dict[str, object]:
    start_dt = datetime.fromisoformat(f"{day}T{start_hhmm}:00+09:00")
    end_dt = datetime.fromisoformat(f"{day}T{end_hhmm}:00+09:00")
    dur = int((end_dt - start_dt).total_seconds() // 60)
    return {"title": title, "scheduled_at": start_dt, "duration_min": dur, "location": location}


async def test_owner_example_picks_1650_over_1330_for_departures_1405_and_1658(
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Only two windows exist: 13:30-14:30 and 16:50-17:40 with departures 14:05, 14:36, 16:58, 17:32."""
    monkeypatch.setattr(transit, "read_json", AsyncMock(side_effect=AssertionError("No HTTP expected")))
    monkeypatch.setitem(
        transit.DEFAULT_TIMETABLES,
        (transit.CORRIDOR_SAKAORI_KOFU, "weekday"),
        ("14:05", "14:36", "16:58", "17:32"),
    )
    home_at_station = {**_saved_home(), "walk_to_station_min": 5}
    kofu_station = {
        "id": str(uuid4()),
        "alias": "кофу офис",
        "label": "Офис у вокзала Кофу",
        "query_ja": None,
        "latitude": transit.STATIONS["kofu"].latitude,
        "longitude": transit.STATIONS["kofu"].longitude,
        "nearest_station": "kofu",
        "walk_to_station_min": 2,
        "is_default_origin": False,
    }
    snapshot = {
        "active_tasks": [
            _block("08:00", "13:30", title="Утренний блок"),
            _block("14:30", "16:50", title="Дневная пара"),
            _block("17:40", "23:59", title="Вечерние дела"),
        ]
    }
    result = await transit.plan_commute_trip(
        persona,
        snapshot,
        destination="Офис у вокзала Кофу",
        origin="дом",
        date_iso="2026-11-30",
        errand_duration_min=15,
        round_trip=False,
        saved_places=[home_at_station, kofu_station],
        now_local=datetime.fromisoformat("2026-11-30T08:00:00+09:00"),
    )
    assert result["status"] == "ok"
    rec = result["recommended_option"]
    assert rec is not None
    assert rec["window_start_iso"] == "2026-11-30T16:50+09:00"
    assert rec["window_end_iso"] == "2026-11-30T17:40+09:00"
    assert rec["outbound_train"]["departure_iso"] == "2026-11-30T16:58+09:00"
    assert rec["leave_at_iso"] == "2026-11-30T16:50+09:00"
    assert rec["idle_wait_min"] == 0
    assert result["alternatives"][0]["window_start_iso"] == "2026-11-30T13:30+09:00"
    assert result["alternatives"][0]["start_wait_min"] == 27


async def test_round_trip_sakaori_to_city_hall_minimizes_wait_and_sets_leave_at_note(
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Two full windows (09:00-11:30 bad train alignment vs 16:30-19:00 tight train alignment) -> picks lower idle wait."""
    async def fake_read_json(url: str):
        if "routed-foot" in url:
            return {"code": "Ok", "routes": [{"duration": 840.0, "distance": 1050.0}]}
        raise AssertionError(f"Unexpected URL {url}")

    monkeypatch.setattr(transit, "read_json", fake_read_json)
    snapshot = {
        "active_tasks": [
            _block("08:00", "09:00", title="Завтрак"),
            _block("11:30", "16:30", title="Пары"),
            _block("19:00", "23:59", title="Отдых"),
        ]
    }
    # 16:30 window catches 16:39 train (1m wait) vs 09:00 window catches 09:16 train (8m wait);
    # both return cleanly with leave_at_iso and route notes ready for P-58 task details.
    result = await transit.plan_commute_trip(
        persona,
        snapshot,
        destination="Town hall в Кофу",
        destination_query_ja="甲府市役所",
        date_iso="2026-11-30",
        errand_duration_min=30,
        round_trip=True,
        saved_places=[_saved_home()],
        now_local=datetime.fromisoformat("2026-11-30T08:00:00+09:00"),
    )
    assert result["status"] == "ok"
    rec = result["recommended_option"]
    assert rec is not None
    assert rec["feasible"] is True
    assert rec["outbound_train"]["from_station"] == "Сакаори"
    assert rec["outbound_train"]["to_station"] == "Кофу"
    assert rec["return_train"]["from_station"] == "Кофу"
    assert rec["return_train"]["to_station"] == "Сакаори"
    assert rec["recommended_location"] == "Мэрия Кофу (Kofu City Hall)"
    assert rec["total_trip_min"] > 30
    assert "JR" in rec["recommended_agent_note"]
    assert rec["leave_at_iso"] == "2026-11-30T16:31+09:00"
    assert rec["outbound_train"]["departure_iso"] == "2026-11-30T16:39+09:00"


def test_japan_holiday_and_weekday_weekend_timetables() -> None:
    assert transit.resolve_japan_service_calendar(date(2026, 11, 23)) == "weekend"  # Labor Thanksgiving Day
    assert transit.resolve_japan_service_calendar(date(2026, 11, 28)) == "weekend"  # Saturday
    assert transit.resolve_japan_service_calendar(date(2026, 11, 30)) == "weekday"  # Monday
    assert "13:34" in transit.DEFAULT_TIMETABLES[(transit.CORRIDOR_SAKAORI_KOFU, "weekday")]
    assert "13:38" in transit.DEFAULT_TIMETABLES[(transit.CORRIDOR_SAKAORI_KOFU, "weekend")]


async def test_previous_task_origin_inference_uses_campus_without_home(
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(transit, "read_json", AsyncMock(return_value={"code": "Ok", "routes": [{"duration": 600.0}]}))
    snapshot = {
        "active_tasks": [
            _block("08:00", "13:30", title="Утро"),
            _block("13:30", "15:10", title="Risk Management", location="Lecture Theater"),
            _block("17:30", "23:59", title="Вечер"),
        ]
    }
    result = await transit.plan_commute_trip(
        persona,
        snapshot,
        destination="Мэрия Кофу",
        date_iso="2026-11-30",
        errand_duration_min=30,
        saved_places=[],
        now_local=datetime.fromisoformat("2026-11-30T14:00:00+09:00"),
    )
    assert result["status"] == "ok"
    rec = result["recommended_option"]
    assert rec is not None
    assert rec["origin_label"] == "Кампус университета"
    assert rec["origin_source"] == "previous_task:Risk Management"


async def test_missing_origin_returns_origin_required_without_guessing_home(
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(transit, "read_json", AsyncMock(side_effect=AssertionError("No HTTP expected")))
    snapshot = {"active_tasks": [_block("09:00", "10:00", title="Без локации")]}
    result = await transit.plan_commute_trip(
        persona,
        snapshot,
        destination="Мэрия Кофу",
        date_iso="2026-11-30",
        saved_places=[],
        now_local=datetime.fromisoformat("2026-11-30T11:00:00+09:00"),
    )
    assert result["status"] == "origin_required"
    assert result["recommended_option"] is None


async def test_walk_only_short_circuit_and_osrm_haversine_fallback(
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(transit, "read_json", AsyncMock(side_effect=TimeoutError("OSRM offline")))
    snapshot = {"active_tasks": []}
    result = await transit.plan_commute_trip(
        persona,
        snapshot,
        destination="Мэрия Кофу",
        origin="Станция Кофу",
        date_iso="2026-11-30",
        errand_duration_min=20,
        saved_places=[],
        now_local=datetime.fromisoformat("2026-11-30T15:00:00+09:00"),
    )
    assert result["status"] == "ok"
    rec = result["recommended_option"]
    assert rec["mode"] == "walk_only"
    assert rec["outbound_train"] is None
    assert rec["routing_source"] == "haversine_fallback"
    assert rec["walk_to_station_min"] >= 5


async def test_odpt_live_filters_limited_express_and_captures_delay_with_fallback(monkeypatch: pytest.MonkeyPatch) -> None:
    async def fake_odpt_ok(url: str):
        if "StationTimetable" in url:
            return [
                {
                    "odpt:railDirection": "odpt.RailDirection:JR-East.Inbound",
                    "odpt:stationTimetableObject": [
                        {"odpt:departureTime": "16:11", "odpt:trainType": "odpt.TrainType:JR-East.LimitedExpress"},
                        {"odpt:departureTime": "16:18", "odpt:trainType": "odpt.TrainType:JR-East.Local"},
                        {"odpt:departureTime": "16:52", "odpt:trainType": "odpt.TrainType:JR-East.Local"},
                    ],
                }
            ]
        if "TrainInformation" in url:
            return [
                {
                    "odpt:trainInformationStatus": {"ja": "遅延"},
                    "odpt:trainInformationText": {"ja": "中央本線は10分程度の遅れ"},
                }
            ]
        raise AssertionError(url)

    monkeypatch.setattr(transit, "read_json", fake_odpt_ok)
    live = await transit.load_corridor_timetable("kofu", "sakaori", "weekday", odpt_api_key="test-key")
    assert live["source"] == "odpt_live"
    assert live["departures"] == ["16:18", "16:52"]
    assert "遅延" in live["delay_advisory"]

    monkeypatch.setattr(transit, "read_json", AsyncMock(side_effect=OSError("ODPT down")))
    fb = await transit.load_corridor_timetable("kofu", "sakaori", "weekday", odpt_api_key="test-key")
    assert fb["source"] == "jr_east_cached_2026_12"
    assert "16:52" in fb["departures"]


async def test_manage_saved_place_tool_save_nominatim_list_delete_and_validation(
    state: AppState,  # noqa: F811
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(
        transit,
        "read_json",
        AsyncMock(
            return_value=[
                {
                    "name": "酒折三丁目アパート",
                    "display_name": "酒折三丁目, 甲府市, 山梨県, 日本",
                    "lat": "35.6579",
                    "lon": "138.6004",
                }
            ]
        ),
    )
    saved_row = {
        "id": str(uuid4()),
        "alias": "дом",
        "label": "酒折三丁目アパート",
        "query_ja": "酒折三丁目",
        "latitude": 35.6579,
        "longitude": 138.6004,
        "nearest_station": "sakaori",
        "walk_to_station_min": 6,
        "is_default_origin": True,
        "created_at_iso": "2026-11-28T12:00:00+00:00",
        "updated_at_iso": "2026-11-28T12:00:00+00:00",
    }
    repo = Mock(
        upsert_saved_place=AsyncMock(return_value=saved_row),
        list_saved_places=AsyncMock(return_value=[saved_row]),
        delete_saved_place=AsyncMock(side_effect=[True, False]),
    )
    ctx = ToolContext(USER_ID, persona, repo, state)

    save_out = await dispatch(
        "manage_saved_place",
        {"action": "save", "alias": " Дом ", "query": "Dorm", "query_ja": "酒折三丁目", "walk_to_station_min": 6},
        ctx,
    )
    assert not save_out.is_error
    assert save_out.payload["status"] == "saved"
    assert save_out.payload["place"]["walk_to_station_min"] == 6

    list_out = await dispatch("manage_saved_place", {"action": "list"}, ctx)
    assert list_out.payload == {"status": "ok", "places": [saved_row]}

    del_ok = await dispatch("manage_saved_place", {"action": "delete", "alias": "дом"}, ctx)
    assert del_ok.payload == {"status": "deleted", "alias": "дом"}

    del_miss = await dispatch("manage_saved_place", {"action": "delete", "alias": "дом"}, ctx)
    assert del_miss.payload["status"] == "not_found"

    with pytest.raises(ValidationError):
        ManageSavedPlaceArgs(action="save", alias="дом")


async def test_places_and_commute_rest_api(
    state: AppState,  # noqa: F811
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    place_id = uuid4()
    saved_row = {
        "id": str(place_id),
        "alias": "дом",
        "label": "Дом у Сакаори",
        "query_ja": None,
        "latitude": 35.6572,
        "longitude": 138.6001,
        "nearest_station": "sakaori",
        "walk_to_station_min": 5,
        "is_default_origin": True,
        "created_at_iso": "2026-11-28T12:00:00+00:00",
        "updated_at_iso": "2026-11-28T12:00:00+00:00",
    }
    repo = Mock(
        list_saved_places=AsyncMock(return_value=[saved_row]),
        upsert_saved_place=AsyncMock(return_value=saved_row),
        delete_saved_place=AsyncMock(side_effect=[True, False]),
        get_persona_and_active_slice=AsyncMock(return_value=(persona, "[]")),
        get_schedule_planning_snapshot=AsyncMock(return_value={"active_tasks": []}),
    )
    monkeypatch.setattr(places_api, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(transit, "read_json", AsyncMock(return_value={"code": "Ok", "routes": [{"duration": 840.0}]}))

    with pytest.raises(ValidationError):
        SavedPlaceUpsertRequest(alias="дом")

    app = create_app()
    app.state.runtime = state

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as anon:
        assert (await anon.get("/api/v1/places")).status_code == 401
        assert (await anon.post("/api/v1/commute/plan", json={"destination": "Мэрия Кофу"})).status_code == 401

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as auth:
        res_get = await auth.get("/api/v1/places")
        assert res_get.status_code == 200 and res_get.json()["items"][0]["alias"] == "дом"

        res_post = await auth.post(
            "/api/v1/places",
            json={"alias": "дом", "label": "Дом у Сакаори", "nearest_station": "sakaori", "walk_to_station_min": 5},
        )
        assert res_post.status_code == 200 and res_post.json()["id"] == str(place_id)

        res_plan = await auth.post(
            "/api/v1/commute/plan",
            json={
                "destination": "Мэрия Кофу",
                "destination_query_ja": "甲府市役所",
                "date_iso": (datetime.now(TOKYO_TZ).date() + timedelta(days=1)).isoformat(),
                "errand_duration_min": 30,
            },
        )
        assert res_plan.status_code == 200
        assert res_plan.json()["status"] == "ok"
        assert res_plan.json()["recommended_option"]["outbound_train"]["from_station"] == "Сакаори"

        res_del = await auth.delete(f"/api/v1/places/{place_id}")
        assert res_del.status_code == 200 and res_del.json()["deleted"] is True

        res_del_missing = await auth.delete(f"/api/v1/places/{place_id}")
        assert res_del_missing.status_code == 404


@pytest.mark.integration
async def test_saved_places_and_task_location_persistence_and_isolation(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, _ = database_repo
    owner = uuid4()
    other = uuid4()

    first = await repo.upsert_saved_place(
        owner,
        alias="Дом",
        label="Секретный Дом",
        latitude=35.6572,
        longitude=138.6001,
        nearest_station="sakaori",
        walk_to_station_min=6,
        is_default_origin=True,
    )
    second = await repo.upsert_saved_place(
        owner,
        alias="Кампус",
        label="Кампус университета",
        latitude=35.6563,
        longitude=138.6016,
        nearest_station="sakaori",
        walk_to_station_min=5,
        is_default_origin=True,
    )
    assert second["is_default_origin"] is True

    places = await repo.list_saved_places(owner)
    by_alias = {p["alias"]: p for p in places}
    assert by_alias["кампус"]["is_default_origin"] is True
    assert by_alias["дом"]["is_default_origin"] is False
    assert await repo.list_saved_places(other) == []
    assert await repo.delete_saved_place(other, place_id=uuid4()) is False

    # Task location persists in tasks_state_machine and planning snapshot without leaking saved_places into prompt slice.
    start_dt = (datetime.now(TOKYO_TZ) + timedelta(hours=2)).replace(second=0, microsecond=0)
    task_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Поездка в мэрию Кофу",
            category=TaskCategoryEnum.LIFE,
            scheduled_at_iso=start_dt.isoformat(),
            duration_min=70,
            escalation_level=EscalationLevelEnum.SOFT_PUSH,
            location="Мэрия Кофу (Kofu City Hall)",
            notes="Выход 16:50, поезд JR 16:58",
        ),
    )
    today = await repo.list_today_tasks(owner)
    created_row = next(item for item in today["tasks"] if item["id"] == task_id)
    assert created_row["location"] == "Мэрия Кофу (Kofu City Hall)"
    assert created_row["agent_notes"] == "Выход 16:50, поезд JR 16:58"

    snap = await repo.get_schedule_planning_snapshot(owner, anchor_utc=start_dt)
    snap_row = next(item for item in snap["active_tasks"] if item["id"] == task_id)
    assert snap_row["location"] == "Мэрия Кофу (Kofu City Hall)"

    _, active_slice = await repo.get_persona_and_active_slice(owner)
    assert "Секретный Дом" not in active_slice

    await repo.upsert_cached_timetable(
        "sakaori_to_kofu",
        "weekday",
        departures=["14:09", "16:39"],
        ride_minutes=4,
        source="odpt_live",
    )
    cached = await repo.get_cached_timetable("sakaori_to_kofu", "weekday", max_age_hours=24)
    assert cached is not None and cached["departures"] == ["14:09", "16:39"]

    assert await repo.delete_saved_place(owner, alias="дом") is True
    assert first["id"] != second["id"]
