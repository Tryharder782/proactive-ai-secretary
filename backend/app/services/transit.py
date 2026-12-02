"""Free hybrid Japan transit & commute planner: JR East 2026 cache + optional ODPT API + OSM/OSRM routing."""

from __future__ import annotations

import asyncio
import json
import logging
import math
import unicodedata
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
from typing import Any, Literal
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen
from zoneinfo import ZoneInfo

from app.services.scheduler import interval_overlaps_any_window, parse_hhmm_window
from app.services.weather import lookup_daily_weather_by_coords

logger = logging.getLogger("proactive_ai_backend")

DAY_OF_WEEK_RU: tuple[str, ...] = (
    "понедельник",
    "вторник",
    "среда",
    "четверг",
    "пятница",
    "суббота",
    "воскресенье",
)

CORRIDOR_SAKAORI_KOFU = "sakaori_to_kofu"
CORRIDOR_KOFU_SAKAORI = "kofu_to_sakaori"
RAIL_RIDE_MINUTES = 4
PLATFORM_BUFFER_MIN = 3
DEFAULT_USER_AGENT = "ProactiveAISecretary/2026.11 (personal assistant)"
MAX_HTTP_BYTES = 262_144

# Official JR East Dec 2026 (2612) local timetables stopping at Sakaori (Limited Express あずさ/かいじ excluded).
# Verified against https://www.jreast-timetable.jp/2612/timetable/tt0726/0726010.html (.11) & tt0671/0671020.html (.21).
DEFAULT_TIMETABLES: dict[tuple[str, str], tuple[str, ...]] = {
    (CORRIDOR_SAKAORI_KOFU, "weekday"): (
        "05:55", "06:38", "07:09", "07:39", "07:55", "08:06", "08:20", "08:35", "08:52", "09:16",
        "09:33", "09:43", "10:20", "10:52", "11:36", "12:17", "12:37", "13:34", "14:09", "14:40",
        "15:14", "15:39", "16:12", "16:39", "17:11", "17:39", "17:55", "18:10", "18:37", "18:51",
        "19:12", "19:22", "19:49", "19:58", "20:14", "20:45", "21:19", "21:43", "22:27", "22:49",
        "23:05", "23:27", "23:55",
    ),
    (CORRIDOR_SAKAORI_KOFU, "weekend"): (
        "05:55", "06:38", "07:08", "07:39", "07:55", "08:09", "08:20", "08:35", "08:52", "09:16",
        "09:33", "09:46", "10:20", "10:52", "11:36", "12:17", "12:37", "13:38", "14:08", "14:40",
        "15:14", "15:39", "16:12", "16:39", "17:11", "17:39", "17:55", "18:10", "18:51", "19:12",
        "19:22", "19:49", "19:58", "20:14", "20:45", "21:19", "21:43", "22:27", "22:49", "23:05",
        "23:27", "23:55",
    ),
    (CORRIDOR_KOFU_SAKAORI, "weekday"): (
        "05:28", "05:52", "06:17", "06:43", "07:06", "07:18", "07:30", "07:53", "08:01", "08:20",
        "08:33", "08:53", "09:12", "09:57", "10:41", "11:21", "11:47", "12:45", "13:23", "13:51",
        "14:08", "14:46", "15:06", "15:33", "15:59", "16:18", "16:52", "17:21", "17:29", "17:50",
        "18:08", "18:22", "18:38", "18:53", "19:22", "19:40", "20:07", "20:39", "21:05", "21:36",
        "22:09", "22:33", "23:02",
    ),
    (CORRIDOR_KOFU_SAKAORI, "weekend"): (
        "05:28", "05:52", "06:17", "06:43", "07:06", "07:18", "07:30", "07:53", "08:01", "08:20",
        "08:33", "08:53", "09:12", "09:56", "10:41", "11:21", "11:47", "12:45", "13:23", "13:51",
        "14:08", "14:46", "15:06", "15:33", "15:59", "16:18", "16:52", "17:21", "17:29", "18:08",
        "18:22", "18:38", "18:53", "19:22", "19:40", "20:07", "20:39", "21:05", "21:36", "22:09",
        "22:33", "23:02",
    ),
}


@dataclass(frozen=True, slots=True)
class StationSpec:
    key: Literal["sakaori", "kofu"]
    name_ru: str
    name_ja: str
    latitude: float
    longitude: float
    odpt_station: str
    odpt_direction_to: dict[str, str]


STATIONS: dict[str, StationSpec] = {
    "sakaori": StationSpec(
        key="sakaori",
        name_ru="Сакаори",
        name_ja="酒折駅",
        latitude=35.6596417,
        longitude=138.5992422,
        odpt_station="odpt.Station:JR-East.Chuo.Sakaori",
        odpt_direction_to={"kofu": "odpt.RailDirection:JR-East.Outbound"},
    ),
    "kofu": StationSpec(
        key="kofu",
        name_ru="Кофу",
        name_ja="甲府駅",
        latitude=35.6673798,
        longitude=138.5690672,
        odpt_station="odpt.Station:JR-East.Chuo.Kofu",
        odpt_direction_to={"sakaori": "odpt.RailDirection:JR-East.Inbound"},
    ),
}


@dataclass(frozen=True, slots=True)
class ResolvedPlace:
    label: str
    latitude: float
    longitude: float
    nearest_station: Literal["sakaori", "kofu"]
    query_ja: str | None = None
    walk_to_station_min: int | None = None
    source: str = "osm_nominatim"

    def to_summary(self) -> dict[str, Any]:
        return {
            "label": self.label,
            "query_ja": self.query_ja,
            "latitude": round(self.latitude, 6),
            "longitude": round(self.longitude, 6),
            "nearest_station": self.nearest_station,
            "walk_to_station_min": self.walk_to_station_min,
            "source": self.source,
        }


@dataclass(frozen=True, slots=True)
class LandmarkSpec:
    place: ResolvedPlace
    exact_aliases: tuple[str, ...]
    substring_aliases: tuple[str, ...] = ()


PUBLIC_LANDMARKS: tuple[LandmarkSpec, ...] = (
    LandmarkSpec(
        place=ResolvedPlace(
            label="Станция Сакаори (JR Chuo)",
            query_ja="酒折駅",
            latitude=STATIONS["sakaori"].latitude,
            longitude=STATIONS["sakaori"].longitude,
            nearest_station="sakaori",
            walk_to_station_min=0,
            source="public_landmark",
        ),
        exact_aliases=("сакаори", "станция сакаори", "жд сакаори", "sakaori", "sakaori station", "酒折", "酒折駅"),
        substring_aliases=("сакаори", "sakaori", "酒折"),
    ),
    LandmarkSpec(
        place=ResolvedPlace(
            label="Станция Кофу (JR Chuo)",
            query_ja="甲府駅",
            latitude=STATIONS["kofu"].latitude,
            longitude=STATIONS["kofu"].longitude,
            nearest_station="kofu",
            walk_to_station_min=0,
            source="public_landmark",
        ),
        exact_aliases=("кофу", "станция кофу", "вокзал кофу", "жд кофу", "kofu", "kofu station", "甲府", "甲府駅"),
        substring_aliases=("станция кофу", "вокзал кофу", "kofu station", "甲府駅"),
    ),
    LandmarkSpec(
        place=ResolvedPlace(
            label="Кампус университета",
            query_ja="大学キャンパス",
            latitude=35.6563628,
            longitude=138.6016277,
            nearest_station="sakaori",
            walk_to_station_min=5,
            source="public_landmark",
        ),
        exact_aliases=(
            "кампус",
            "кампус университета",
            "универ",
            "университет",
            "campus",
            "university",
            "university campus",
        ),
        substring_aliases=("кампус", "университет", "lecture theater", "lecture hall", "room a-201", "room b-104", "campus"),
    ),
    LandmarkSpec(
        place=ResolvedPlace(
            label="Мэрия Кофу (Kofu City Hall)",
            query_ja="甲府市役所",
            latitude=35.6620856,
            longitude=138.5683085,
            nearest_station="kofu",
            walk_to_station_min=15,
            source="public_landmark",
        ),
        exact_aliases=(
            "мэрия",
            "мэрия кофу",
            "мэрия в кофу",
            "администрация кофу",
            "town hall",
            "town hall в кофу",
            "kofu town hall",
            "kofu city hall",
            "city hall",
            "сити холл",
            "сити холл кофу",
            "甲府市役所",
        ),
        substring_aliases=("мэрия кофу", "town hall", "kofu city hall", "city hall", "甲府市役所"),
    ),
)

_DEFAULT_ORIGIN_ALIASES = frozenset({"дом", "домой", "дома", "home", "dorm", "общага", "общежитие"})
_CAMPUS_ROOM_HINTS = ("room a-", "room b-", "lecture theater", "lecture hall", "кампус", "campus", "универ")
_ALIAS_GROUPS: tuple[frozenset[str], ...] = (
    _DEFAULT_ORIGIN_ALIASES,
    frozenset({"кампус", "универ", "университет", "campus", "university"}),
    frozenset({"зал", "gym", "спортзал", "качалка"}),
)

_FIXED_JP_HOLIDAYS: frozenset[tuple[int, int]] = frozenset(
    {
        (1, 1),    # New Year's Day
        (2, 11),   # National Foundation Day
        (2, 23),   # Emperor's Birthday
        (4, 29),   # Showa Day
        (5, 3),    # Constitution Memorial Day
        (5, 4),    # Greenery Day
        (5, 5),    # Children's Day
        (8, 11),   # Mountain Day
        (11, 3),   # Culture Day
        (11, 23),  # Labor Thanksgiving Day
    }
)
_EQUINOX_DAYS: dict[int, tuple[int, int]] = {
    2025: (20, 23),
    2026: (20, 23),
    2027: (21, 23),
    2028: (20, 22),
    2029: (20, 23),
}


def _read_json_sync(url: str) -> Any:
    request = Request(url, headers={"User-Agent": DEFAULT_USER_AGENT})
    with urlopen(request, timeout=5.0) as response:
        body = response.read(MAX_HTTP_BYTES + 1)
    if len(body) > MAX_HTTP_BYTES:
        raise ValueError("Transit HTTP response too large")
    return json.loads(body)


async def read_json(url: str) -> Any:
    """Injectable HTTP JSON boundary; unit tests monkeypatch this with fake payloads."""
    return await asyncio.to_thread(_read_json_sync, url)


def _norm_key(value: str) -> str:
    folded = unicodedata.normalize("NFKC", value).casefold().replace("ё", "е")
    return " ".join(folded.split())


def haversine_meters(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    rlat1, rlon1, rlat2, rlon2 = radians_tuple(lat1, lon1, lat2, lon2)
    dlat = rlat2 - rlat1
    dlon = rlon2 - rlon1
    a = sin_sq(dlat / 2) + math.cos(rlat1) * math.cos(rlat2) * sin_sq(dlon / 2)
    return 6_371_000.0 * 2.0 * math.asin(min(1.0, math.sqrt(a)))


def radians_tuple(a: float, b: float, c: float, d: float) -> tuple[float, float, float, float]:
    return math.radians(a), math.radians(b), math.radians(c), math.radians(d)


def sin_sq(val: float) -> float:
    s = math.sin(val)
    return s * s


def nearest_corridor_station(lat: float, lon: float) -> Literal["sakaori", "kofu"]:
    d_sakaori = haversine_meters(lat, lon, STATIONS["sakaori"].latitude, STATIONS["sakaori"].longitude)
    d_kofu = haversine_meters(lat, lon, STATIONS["kofu"].latitude, STATIONS["kofu"].longitude)
    return "sakaori" if d_sakaori <= d_kofu else "kofu"


def _nth_monday(year: int, month: int, n: int) -> date:
    first = date(year, month, 1)
    offset = (0 - first.weekday()) % 7
    return first + timedelta(days=offset + (n - 1) * 7)


def is_japan_public_holiday(day: date) -> bool:
    """Check weekend/holiday calendar equivalence for Japanese statutory holidays."""
    y = day.year
    vernal, autumn = _EQUINOX_DAYS.get(y, (20, 23))
    holidays: set[date] = {date(y, m, d) for m, d in _FIXED_JP_HOLIDAYS}
    holidays.add(date(y, 3, vernal))
    holidays.add(date(y, 9, autumn))
    holidays.add(_nth_monday(y, 1, 2))   # Coming of Age Day
    holidays.add(_nth_monday(y, 7, 3))   # Marine Day
    holidays.add(_nth_monday(y, 9, 3))   # Respect for the Aged Day
    holidays.add(_nth_monday(y, 10, 2))  # Sports Day

    # Substitute holiday (Furikae Kyujitsu) when a statutory holiday lands on Sunday.
    substitutes: set[date] = set()
    for hol in sorted(holidays):
        if hol.weekday() == 6:
            nxt = hol + timedelta(days=1)
            while nxt in holidays or nxt in substitutes:
                nxt += timedelta(days=1)
            substitutes.add(nxt)
    all_holidays = holidays | substitutes

    # Citizen's holiday sandwiched between two national holidays (e.g. Sept Silver Week).
    if day in all_holidays:
        return True
    return (day - timedelta(days=1)) in all_holidays and (day + timedelta(days=1)) in all_holidays


def resolve_japan_service_calendar(day: date) -> Literal["weekday", "weekend"]:
    if day.weekday() >= 5 or is_japan_public_holiday(day):
        return "weekend"
    return "weekday"


def _alias_candidates(key: str) -> set[str]:
    result = {key}
    for group in _ALIAS_GROUPS:
        if key in group:
            result |= group
    return result


def _from_saved_row(row: Mapping[str, Any]) -> ResolvedPlace:
    lat = float(row["latitude"])
    lon = float(row["longitude"])
    station_raw = str(row.get("nearest_station") or "").strip().lower()
    station: Literal["sakaori", "kofu"] = station_raw if station_raw in STATIONS else nearest_corridor_station(lat, lon)
    walk_val = row.get("walk_to_station_min")
    return ResolvedPlace(
        label=str(row["label"]),
        query_ja=row.get("query_ja"),
        latitude=lat,
        longitude=lon,
        nearest_station=station,
        walk_to_station_min=int(walk_val) if walk_val is not None else None,
        source=f"saved_place:{row['alias']}",
    )


def _match_saved_place(query: str, saved_places: Sequence[Mapping[str, Any]]) -> ResolvedPlace | None:
    key = _norm_key(query)
    if not key:
        return None
    synonyms = _alias_candidates(key)
    for row in saved_places:
        alias = _norm_key(str(row.get("alias") or ""))
        if alias in synonyms:
            return _from_saved_row(row)
    for row in saved_places:
        label = _norm_key(str(row.get("label") or ""))
        q_ja = _norm_key(str(row.get("query_ja") or ""))
        if key in {label, q_ja} or (label and key in label) or (q_ja and key == q_ja):
            return _from_saved_row(row)
    return None


def _match_public_landmark(query: str) -> ResolvedPlace | None:
    key = _norm_key(query)
    if not key:
        return None
    for spec in PUBLIC_LANDMARKS:
        if key in spec.exact_aliases:
            return spec.place
    for spec in PUBLIC_LANDMARKS:
        if any(sub in key for sub in spec.substring_aliases):
            return spec.place
    return None


async def geocode_place(
    query: str,
    *,
    query_ja: str | None = None,
    saved_places: Sequence[Mapping[str, Any]] = (),
    timeout_s: float = 4.0,
) -> dict[str, Any]:
    """Resolve a place via saved_places -> public Kofu landmarks -> OpenStreetMap Nominatim."""
    for candidate_text in (query, query_ja):
        if candidate_text and candidate_text.strip():
            saved = _match_saved_place(candidate_text, saved_places)
            if saved is not None:
                return {"status": "ok", "place": saved}
    for candidate_text in (query_ja, query):
        if candidate_text and candidate_text.strip():
            landmark = _match_public_landmark(candidate_text)
            if landmark is not None:
                return {"status": "ok", "place": landmark}

    searches = [s.strip() for s in (query_ja, query) if isinstance(s, str) and s.strip()]
    if not searches:
        return {"status": "place_not_found", "message": "Не указано название места."}

    last_error: str | None = None
    for q_text in searches:
        params = {
            "q": q_text,
            "format": "jsonv2",
            "limit": "5",
            "countrycodes": "jp",
            "viewbox": "138.45,35.75,138.75,35.55",
            "bounded": "0",
        }
        url = "https://nominatim.openstreetmap.org/search?" + urlencode(params)
        try:
            async with asyncio.timeout(timeout_s):
                rows = await read_json(url)
        except (OSError, TimeoutError, ValueError, TypeError) as exc:
            last_error = type(exc).__name__
            logger.warning("transit_geocode_failed %s", json.dumps({"error_type": last_error}))
            continue
        if not isinstance(rows, list) or not rows:
            continue

        parsed_candidates: list[ResolvedPlace] = []
        for item in rows[:5]:
            if not isinstance(item, dict):
                continue
            try:
                lat = float(item["lat"])
                lon = float(item["lon"])
            except (KeyError, TypeError, ValueError):
                continue
            if not (-90.0 <= lat <= 90.0 and -180.0 <= lon <= 180.0):
                continue
            display = str(item.get("name") or item.get("display_name") or q_text).split(",")[0].strip()
            station = nearest_corridor_station(lat, lon)
            parsed_candidates.append(
                ResolvedPlace(
                    label=display or q_text,
                    query_ja=q_text if any("\u3000" <= ch <= "\u9fff" for ch in q_text) else None,
                    latitude=lat,
                    longitude=lon,
                    nearest_station=station,
                    walk_to_station_min=None,
                    source="osm_nominatim",
                )
            )
        if not parsed_candidates:
            continue

        # Prefer places within 25 km of Kofu basin center unless caller asked elsewhere.
        kofu_local = [
            c for c in parsed_candidates if haversine_meters(c.latitude, c.longitude, 35.664, 138.575) <= 25_000.0
        ]
        if kofu_local:
            chosen = kofu_local[0]
            # Check for two truly distinct local hits (>400m apart with same base name if more than 1 returned)
            distinct = [kofu_local[0]]
            for cand in kofu_local[1:]:
                if all(haversine_meters(cand.latitude, cand.longitude, d.latitude, d.longitude) > 400.0 for d in distinct):
                    distinct.append(cand)
            if len(distinct) > 1 and _norm_key(distinct[0].label) == _norm_key(distinct[1].label):
                return {
                    "status": "place_ambiguous",
                    "message": f"Найдено несколько мест «{query}». Уточните филиал или район.",
                    "candidates": [d.to_summary() for d in distinct[:3]],
                }
            return {"status": "ok", "place": chosen}
        return {"status": "ok", "place": parsed_candidates[0]}

    if last_error:
        return {
            "status": "unavailable",
            "message": "Не удалось связаться с картой OpenStreetMap. Попробуйте указать место на японском или сохранить его.",
            "error_type": last_error,
        }
    return {
        "status": "place_not_found",
        "message": f"Место «{query}» не найдено на карте. Уточните название на японском или сохраните координаты.",
    }


async def estimate_walk_minutes(
    orig_lat: float,
    orig_lon: float,
    dest_lat: float,
    dest_lon: float,
    *,
    override_min: int | None = None,
    timeout_s: float = 3.5,
) -> tuple[int, str]:
    """Estimate realistic walking minutes via saved time, OSRM foot routing, or haversine fallback."""
    if override_min is not None:
        return max(0, int(override_min)), "saved_walk_time"
    straight_m = haversine_meters(orig_lat, orig_lon, dest_lat, dest_lon)
    if straight_m < 30.0:
        return 0, "colocated"

    osrm_url = (
        "https://routing.openstreetmap.de/routed-foot/route/v1/foot/"
        f"{orig_lon:.6f},{orig_lat:.6f};{dest_lon:.6f},{dest_lat:.6f}?overview=false"
    )
    try:
        async with asyncio.timeout(timeout_s):
            payload = await read_json(osrm_url)
        if isinstance(payload, dict) and payload.get("code") == "Ok":
            routes = payload.get("routes") or []
            if routes and isinstance(routes[0], dict):
                duration_s = float(routes[0]["duration"])
                if math.isfinite(duration_s) and duration_s >= 0:
                    return max(1, math.ceil(duration_s / 60.0)), "osrm_foot"
    except (OSError, TimeoutError, ValueError, TypeError, KeyError) as exc:
        logger.warning("osrm_walk_fallback %s", json.dumps({"error_type": type(exc).__name__}))

    # Detour factor 1.3 at comfortable walking speed ~4.5 km/h (75 m/min).
    fallback_min = max(1, math.ceil((straight_m * 1.3) / 75.0))
    return fallback_min, "haversine_fallback"


def _parse_odpt_departures(rows: Any, direction_id: str) -> list[str]:
    if not isinstance(rows, list):
        return []
    departures: set[str] = set()
    for table in rows:
        if not isinstance(table, dict):
            continue
        rail_dir = table.get("odpt:railDirection")
        if rail_dir and rail_dir != direction_id:
            continue
        objects = table.get("odpt:stationTimetableObject") or []
        if not isinstance(objects, list):
            continue
        for item in objects:
            if not isinstance(item, dict):
                continue
            train_type = str(item.get("odpt:trainType") or "")
            if "LimitedExpress" in train_type:
                continue
            dep = item.get("odpt:departureTime")
            if isinstance(dep, str) and len(dep) == 5 and dep[2] == ":":
                departures.add(dep)
    return sorted(departures)


def _extract_odpt_delay_advisory(info_rows: Any) -> str | None:
    if not isinstance(info_rows, list):
        return None
    for item in info_rows:
        if not isinstance(item, dict):
            continue
        status = item.get("odpt:trainInformationStatus")
        status_text = (
            status.get("ja") or status.get("en") if isinstance(status, dict) else str(status or "")
        ).strip()
        info_text = item.get("odpt:trainInformationText")
        detail = (
            info_text.get("ja") or info_text.get("en") if isinstance(info_text, dict) else str(info_text or "")
        ).strip()
        combined = f"{status_text}: {detail}".strip(": ")
        if combined and "平常" not in combined and "on schedule" not in combined.casefold():
            return combined[:240]
    return None


async def load_corridor_timetable(
    orig_station: str,
    dest_station: str,
    calendar_type: Literal["weekday", "weekend"],
    *,
    odpt_api_key: str = "",
    odpt_base_url: str = "https://api.odpt.org/api/v4",
    repo: Any | None = None,
    timeout_s: float = 4.0,
) -> dict[str, Any]:
    """Load departures for orig->dest corridor (DB cache -> ODPT live -> JR East 2026 verified cache)."""
    corridor_key = f"{orig_station}_to_{dest_station}"
    delay_advisory: str | None = None

    if odpt_api_key.strip() and repo is not None:
        get_cache = getattr(repo, "get_cached_timetable", None)
        if callable(get_cache):
            try:
                cached = await get_cache(corridor_key, calendar_type, max_age_hours=24)
                if cached and cached.get("departures"):
                    return {
                        "departures": list(cached["departures"]),
                        "ride_minutes": int(cached.get("ride_minutes") or RAIL_RIDE_MINUTES),
                        "source": str(cached.get("source") or "odpt_cached"),
                        "delay_advisory": None,
                    }
            except Exception as exc:
                logger.warning("timetable_cache_read_failed %s", type(exc).__name__)

    if odpt_api_key.strip() and orig_station in STATIONS and dest_station in STATIONS:
        spec = STATIONS[orig_station]
        direction_id = spec.odpt_direction_to.get(dest_station)
        odpt_calendar = (
            "odpt.Calendar:Weekday"
            if calendar_type == "weekday"
            else "odpt.Calendar:SaturdayHoliday"
        )
        base = odpt_base_url.rstrip("/")
        if direction_id:
            tt_url = (
                f"{base}/odpt:StationTimetable?"
                + urlencode(
                    {
                        "odpt:station": spec.odpt_station,
                        "odpt:calendar": odpt_calendar,
                        "acl:consumerKey": odpt_api_key.strip(),
                    }
                )
            )
            info_url = (
                f"{base}/odpt:TrainInformation?"
                + urlencode(
                    {
                        "odpt:railway": "odpt.Railway:JR-East.Chuo",
                        "acl:consumerKey": odpt_api_key.strip(),
                    }
                )
            )
            try:
                async with asyncio.timeout(timeout_s):
                    tt_payload = await read_json(tt_url)
                deps = _parse_odpt_departures(tt_payload, direction_id)
                if deps:
                    try:
                        async with asyncio.timeout(2.5):
                            info_payload = await read_json(info_url)
                        delay_advisory = _extract_odpt_delay_advisory(info_payload)
                    except (OSError, TimeoutError, ValueError, TypeError):
                        delay_advisory = None
                    if repo is not None and callable(getattr(repo, "upsert_cached_timetable", None)):
                        try:
                            await repo.upsert_cached_timetable(
                                corridor_key,
                                calendar_type,
                                departures=deps,
                                ride_minutes=RAIL_RIDE_MINUTES,
                                source="odpt_live",
                            )
                        except Exception as exc:
                            logger.warning("timetable_cache_write_failed %s", type(exc).__name__)
                    return {
                        "departures": deps,
                        "ride_minutes": RAIL_RIDE_MINUTES,
                        "source": "odpt_live",
                        "delay_advisory": delay_advisory,
                    }
            except (OSError, TimeoutError, ValueError, TypeError) as exc:
                logger.warning("odpt_timetable_fallback %s", quote(type(exc).__name__))

    fallback_deps = list(DEFAULT_TIMETABLES.get((corridor_key, calendar_type), ()))
    return {
        "departures": fallback_deps,
        "ride_minutes": RAIL_RIDE_MINUTES,
        "source": "jr_east_cached_2026_12",
        "delay_advisory": delay_advisory,
    }


@dataclass(frozen=True, slots=True)
class FreeWindow:
    start: datetime
    end: datetime
    in_quiet_hours: bool
    preceding_task_title: str | None = None
    preceding_task_location: str | None = None


def extract_free_windows(
    target_date: date,
    active_tasks: Sequence[Mapping[str, Any]],
    *,
    sleep_window: str,
    quiet_hours: Sequence[str],
    tz: ZoneInfo,
    now_local: datetime,
    window_start: datetime | None = None,
    window_end: datetime | None = None,
) -> list[FreeWindow]:
    """Subtract active tasks from awake hours on `target_date` and capture adjacent task locations."""
    parsed_sleep = parse_hhmm_window(sleep_window)
    awake_start_t = parsed_sleep[1] if parsed_sleep else time(8, 0)
    awake_end_t = parsed_sleep[0] if parsed_sleep else time(0, 0)

    day_start = datetime.combine(target_date, awake_start_t, tzinfo=tz)
    if parsed_sleep and awake_end_t <= awake_start_t:
        day_end = datetime.combine(target_date + timedelta(days=1), awake_end_t, tzinfo=tz)
    else:
        day_end = datetime.combine(target_date, time(23, 59), tzinfo=tz)

    if window_start is not None:
        day_start = max(day_start, window_start.astimezone(tz))
    if window_end is not None:
        day_end = min(day_end, window_end.astimezone(tz))
    if target_date == now_local.astimezone(tz).date():
        day_start = max(day_start, now_local.astimezone(tz).replace(second=0, microsecond=0))

    if day_end <= day_start:
        return []

    busy: list[tuple[datetime, datetime, str, str | None]] = []
    for item in active_tasks:
        raw_start = item.get("scheduled_at")
        if raw_start is None:
            continue
        dt_start = datetime.fromisoformat(raw_start) if isinstance(raw_start, str) else raw_start
        local_start = dt_start.astimezone(tz)
        dur = int(item.get("duration_min") or 45)
        local_end = local_start + timedelta(minutes=dur)
        if local_end <= day_start - timedelta(minutes=45) or local_start >= day_end:
            continue
        loc = item.get("location")
        clean_loc = str(loc).strip() if isinstance(loc, str) and loc.strip() else None
        busy.append((local_start, local_end, str(item.get("title") or ""), clean_loc))

    busy.sort(key=lambda b: (b[0], b[1]))

    # Merge overlapping busy intervals while preserving the latest ended task title/location.
    merged: list[tuple[datetime, datetime, str, str | None]] = []
    for b_start, b_end, b_title, b_loc in busy:
        if not merged or b_start > merged[-1][1]:
            merged.append((b_start, b_end, b_title, b_loc))
        else:
            p_start, p_end, p_title, p_loc = merged[-1]
            if b_end >= p_end:
                merged[-1] = (p_start, b_end, b_title or p_title, b_loc or p_loc)
            else:
                merged[-1] = (p_start, p_end, p_title, p_loc)

    windows: list[FreeWindow] = []
    cursor = day_start
    last_ended_end: datetime | None = None
    last_ended_title: str | None = None
    last_ended_loc: str | None = None

    for b_start, b_end, b_title, b_loc in merged:
        if b_end <= cursor:
            if b_end <= cursor and (last_ended_end is None or b_end >= last_ended_end):
                last_ended_end, last_ended_title, last_ended_loc = b_end, b_title, b_loc
            continue
        if b_start > cursor:
            seg_end = min(b_start, day_end)
            mins = int((seg_end - cursor).total_seconds() // 60)
            if mins >= 15:
                within_prev = (
                    last_ended_end is not None
                    and timedelta(0) <= (cursor - last_ended_end) <= timedelta(minutes=45)
                )
                in_quiet = interval_overlaps_any_window(cursor, mins, quiet_hours)
                windows.append(
                    FreeWindow(
                        start=cursor,
                        end=seg_end,
                        in_quiet_hours=in_quiet,
                        preceding_task_title=last_ended_title if within_prev else None,
                        preceding_task_location=last_ended_loc if within_prev else None,
                    )
                )
        cursor = max(cursor, b_end)
        if b_end >= (last_ended_end or cursor - timedelta(days=1)):
            last_ended_end, last_ended_title, last_ended_loc = b_end, b_title, b_loc
        if cursor >= day_end:
            break

    if cursor < day_end:
        mins = int((day_end - cursor).total_seconds() // 60)
        if mins >= 15:
            within_prev = (
                last_ended_end is not None
                and timedelta(0) <= (cursor - last_ended_end) <= timedelta(minutes=45)
            )
            in_quiet = interval_overlaps_any_window(cursor, mins, quiet_hours)
            windows.append(
                FreeWindow(
                    start=cursor,
                    end=day_end,
                    in_quiet_hours=in_quiet,
                    preceding_task_title=last_ended_title if within_prev else None,
                    preceding_task_location=last_ended_loc if within_prev else None,
                )
            )
    return windows


def resolve_default_origin(saved_places: Sequence[Mapping[str, Any]]) -> ResolvedPlace | None:
    for row in saved_places:
        if row.get("is_default_origin"):
            return _from_saved_row(row)
    for row in saved_places:
        if _norm_key(str(row.get("alias") or "")) in _DEFAULT_ORIGIN_ALIASES:
            return _from_saved_row(row)
    return None


def _resolve_previous_task_origin(
    task_location: str | None, saved_places: Sequence[Mapping[str, Any]]
) -> ResolvedPlace | None:
    if not task_location or not task_location.strip():
        return None
    saved = _match_saved_place(task_location, saved_places)
    if saved is not None:
        return saved
    low = _norm_key(task_location)
    if any(hint in low for hint in _CAMPUS_ROOM_HINTS):
        campus_saved = _match_saved_place("кампус", saved_places)
        if campus_saved is not None:
            return campus_saved
    return _match_public_landmark(task_location)


def _departures_on_date(dep_hhmm_list: Sequence[str], target_date: date, tz: ZoneInfo) -> list[datetime]:
    result: list[datetime] = []
    for raw in dep_hhmm_list:
        parts = raw.split(":")
        if len(parts) != 2:
            continue
        hh, mm = int(parts[0]), int(parts[1])
        result.append(datetime.combine(target_date, time(hh, mm), tzinfo=tz))
    return sorted(result)


def _rank_key(opt: dict[str, Any]) -> tuple[Any, ...]:
    feasible_rank = 0 if opt["feasible"] else 1
    quiet_rank = 0 if not opt["in_quiet_hours"] else 1
    if opt["feasible"]:
        tight_penalty = 3 if opt["slack_after_return_min"] < 5 else 0
        efficiency = opt["idle_wait_min"] + tight_penalty
    else:
        efficiency = -opt["errand_window"]["max_usable_min"]
    return (
        feasible_rank,
        quiet_rank,
        efficiency,
        opt["start_wait_min"],
        opt["leave_at_iso"],
    )


async def plan_commute_trip(
    persona: Any,
    snapshot: Mapping[str, Any] | None,
    *,
    destination: str,
    destination_query_ja: str | None = None,
    origin: str | None = None,
    origin_query_ja: str | None = None,
    date_iso: str | None = None,
    errand_duration_min: int = 30,
    round_trip: bool = True,
    window_start_iso: str | None = None,
    window_end_iso: str | None = None,
    include_trains_only: bool = False,
    saved_places: Sequence[Mapping[str, Any]] = (),
    odpt_api_key: str = "",
    odpt_base_url: str = "https://api.odpt.org/api/v4",
    repo: Any | None = None,
    now_local: datetime | None = None,
    timeout_s: float = 6.0,
) -> dict[str, Any]:
    """Evaluate free windows against walk + JR Chuo train timetables and select the optimal trip slot."""
    tz: ZoneInfo = persona.timezone_info
    current_local = (now_local or datetime.now(tz)).astimezone(tz)
    target_date = date.fromisoformat(date_iso) if date_iso else current_local.date()
    cal_type = resolve_japan_service_calendar(target_date)
    day_of_week_ru = DAY_OF_WEEK_RU[target_date.weekday()]
    is_weekend_or_holiday = cal_type == "weekend"
    day_meta = {
        "date": target_date.isoformat(),
        "day_of_week_ru": day_of_week_ru,
        "calendar_type": cal_type,
        "is_weekend_or_holiday": is_weekend_or_holiday,
    }

    dest_res = await geocode_place(
        destination, query_ja=destination_query_ja, saved_places=saved_places, timeout_s=min(4.0, timeout_s)
    )
    if dest_res["status"] != "ok":
        return {**dest_res, **day_meta}
    dest_place: ResolvedPlace = dest_res["place"]

    explicit_origin: ResolvedPlace | None = None
    if origin and origin.strip():
        orig_res = await geocode_place(
            origin, query_ja=origin_query_ja, saved_places=saved_places, timeout_s=min(4.0, timeout_s)
        )
        if orig_res["status"] != "ok":
            return {
                **orig_res,
                **day_meta,
                "destination": dest_place.to_summary(),
            }
        explicit_origin = orig_res["place"]

    default_origin = resolve_default_origin(saved_places)
    w_start_dt = datetime.fromisoformat(window_start_iso).astimezone(tz) if window_start_iso else None
    w_end_dt = datetime.fromisoformat(window_end_iso).astimezone(tz) if window_end_iso else None

    active_tasks = (snapshot or {}).get("active_tasks") or []
    windows = extract_free_windows(
        target_date,
        active_tasks,
        sleep_window=persona.daily_routine.sleep_window,
        quiet_hours=persona.daily_routine.quiet_hours,
        tz=tz,
        now_local=current_local,
        window_start=w_start_dt,
        window_end=w_end_dt,
    )

    if include_trains_only and not windows:
        anchor_start = max(current_local, w_start_dt) if w_start_dt else current_local
        anchor_end = w_end_dt or (anchor_start + timedelta(hours=3))
        windows = [FreeWindow(start=anchor_start, end=anchor_end, in_quiet_hours=False)]

    # Resolve origin per candidate window so an afternoon free gap after a class starts from campus.
    window_origins: list[tuple[FreeWindow, ResolvedPlace, str]] = []
    for win in windows:
        if explicit_origin is not None:
            window_origins.append((win, explicit_origin, "explicit"))
            continue
        prev_origin = _resolve_previous_task_origin(win.preceding_task_location, saved_places)
        if prev_origin is not None:
            window_origins.append((win, prev_origin, f"previous_task:{win.preceding_task_title or 'task'}"))
            continue
        if default_origin is not None:
            window_origins.append((win, default_origin, "saved_default"))

    if not window_origins:
        if not windows:
            return {
                "status": "no_feasible_window",
                **day_meta,
                "destination": dest_place.to_summary(),
                "recommended_option": None,
                "alternatives": [],
                "message": "На выбранный день нет свободных окон вне сна и текущих задач.",
            }
        return {
            "status": "origin_required",
            **day_meta,
            "destination": dest_place.to_summary(),
            "recommended_option": None,
            "alternatives": [],
            "message": "Уточните, откуда вы поедете (или сохраните адрес «дом» через manage_saved_place), чтобы рассчитать дорогу и поезда.",
        }

    # Cache walk estimates and timetables across windows within this call.
    walk_cache: dict[tuple[float, float, float, float, int | None], tuple[int, str]] = {}
    tt_cache: dict[tuple[str, str], dict[str, Any]] = {}
    dest_station_spec = STATIONS[dest_place.nearest_station]
    dest_walk_info: tuple[int, str] | None = None

    options: list[dict[str, Any]] = []
    timetable_source_used = "walk_only"
    delay_advisory: str | None = None

    for win, orig_place, orig_source in window_origins:
        straight_m = haversine_meters(
            orig_place.latitude,
            orig_place.longitude,
            dest_place.latitude,
            dest_place.longitude,
        )
        same_station = orig_place.nearest_station == dest_place.nearest_station
        direct_walk_min: int | None = None
        direct_walk_src = ""
        if same_station or straight_m <= 1200.0:
            direct_key = (
                orig_place.latitude,
                orig_place.longitude,
                dest_place.latitude,
                dest_place.longitude,
                0 if straight_m < 30.0 else None,
            )
            if direct_key not in walk_cache:
                walk_cache[direct_key] = await estimate_walk_minutes(
                    *direct_key[:4], override_min=direct_key[4], timeout_s=min(3.5, timeout_s)
                )
            direct_walk_min, direct_walk_src = walk_cache[direct_key]

        use_walk_only = same_station or (direct_walk_min is not None and direct_walk_min <= 14)
        if use_walk_only:
            assert direct_walk_min is not None
            leave_at = win.start
            arrive_dest = leave_at + timedelta(minutes=direct_walk_min)
            errand_end = arrive_dest + timedelta(minutes=errand_duration_min)
            return_at = errand_end + (timedelta(minutes=direct_walk_min) if round_trip else timedelta(0))
            feasible = return_at <= win.end
            max_usable = max(
                0,
                int((win.end - arrive_dest - (timedelta(minutes=direct_walk_min) if round_trip else timedelta(0))).total_seconds() // 60),
            )
            slack = int(round((win.end - return_at).total_seconds() / 60))
            total_min = max(5, min(240, math.ceil((return_at - leave_at).total_seconds() / 60)))
            note = (
                f"Старт из «{orig_place.label}» в {leave_at.strftime('%H:%M')} -> "
                f"пешком ~{direct_walk_min}м ({direct_walk_src}) -> «{dest_place.label}» в {arrive_dest.strftime('%H:%M')}"
                + (f", обратно в {return_at.strftime('%H:%M')}" if round_trip else "")
                + "."
            )
            options.append(
                {
                    "window_start_iso": win.start.isoformat(timespec="minutes"),
                    "window_end_iso": win.end.isoformat(timespec="minutes"),
                    "in_quiet_hours": win.in_quiet_hours,
                    "origin_label": orig_place.label,
                    "origin_source": orig_source,
                    "mode": "walk_only",
                    "feasible": feasible,
                    "reason": None if feasible else "window_too_short_for_walk_and_errand",
                    "leave_at_iso": leave_at.isoformat(timespec="minutes"),
                    "return_at_iso": return_at.isoformat(timespec="minutes"),
                    "total_trip_min": total_min,
                    "walk_to_station_min": direct_walk_min,
                    "walk_from_station_min": direct_walk_min if round_trip else 0,
                    "routing_source": direct_walk_src,
                    "outbound_train": None,
                    "errand_window": {
                        "start_iso": arrive_dest.isoformat(timespec="minutes"),
                        "end_iso": errand_end.isoformat(timespec="minutes"),
                        "requested_min": errand_duration_min,
                        "max_usable_min": max_usable,
                    },
                    "return_train": None,
                    "start_wait_min": 0,
                    "return_wait_min": 0,
                    "idle_wait_min": 0,
                    "slack_after_return_min": slack,
                    "recommended_location": dest_place.label[:120],
                    "recommended_agent_note": note,
                }
            )
            continue

        orig_st = orig_place.nearest_station
        dest_st = dest_place.nearest_station
        orig_station_spec = STATIONS[orig_st]
        if dest_walk_info is None:
            dest_walk_info = await estimate_walk_minutes(
                dest_station_spec.latitude,
                dest_station_spec.longitude,
                dest_place.latitude,
                dest_place.longitude,
                override_min=dest_place.walk_to_station_min,
                timeout_s=min(3.5, timeout_s),
            )
        dest_walk_min, dest_walk_src = dest_walk_info
        w_orig_key = (
            orig_place.latitude,
            orig_place.longitude,
            orig_station_spec.latitude,
            orig_station_spec.longitude,
            orig_place.walk_to_station_min,
        )
        if w_orig_key not in walk_cache:
            walk_cache[w_orig_key] = await estimate_walk_minutes(
                *w_orig_key[:4], override_min=w_orig_key[4], timeout_s=min(3.5, timeout_s)
            )
        orig_walk_min, orig_walk_src = walk_cache[w_orig_key]
        routing_source = orig_walk_src if orig_walk_src == dest_walk_src else f"{orig_walk_src}+{dest_walk_src}"

        if (orig_st, dest_st) not in tt_cache:
            tt_cache[(orig_st, dest_st)] = await load_corridor_timetable(
                orig_st, dest_st, cal_type, odpt_api_key=odpt_api_key, odpt_base_url=odpt_base_url, repo=repo, timeout_s=min(4.0, timeout_s)
            )
        out_tt = tt_cache[(orig_st, dest_st)]
        timetable_source_used = out_tt["source"]
        delay_advisory = delay_advisory or out_tt.get("delay_advisory")
        ride_min = int(out_tt["ride_minutes"])

        if round_trip and (dest_st, orig_st) not in tt_cache:
            tt_cache[(dest_st, orig_st)] = await load_corridor_timetable(
                dest_st, orig_st, cal_type, odpt_api_key=odpt_api_key, odpt_base_url=odpt_base_url, repo=repo, timeout_s=min(4.0, timeout_s)
            )
        ret_tt = tt_cache.get((dest_st, orig_st))

        out_deps = _departures_on_date(out_tt["departures"], target_date, tz)
        earliest_board = win.start + timedelta(minutes=orig_walk_min + PLATFORM_BUFFER_MIN)
        out_dep = next((d for d in out_deps if d >= earliest_board and d < win.end), None)

        if out_dep is None:
            options.append(
                {
                    "window_start_iso": win.start.isoformat(timespec="minutes"),
                    "window_end_iso": win.end.isoformat(timespec="minutes"),
                    "in_quiet_hours": win.in_quiet_hours,
                    "origin_label": orig_place.label,
                    "origin_source": orig_source,
                    "mode": "jr_rail",
                    "feasible": False,
                    "reason": "no_outbound_train_in_window",
                    "leave_at_iso": win.start.isoformat(timespec="minutes"),
                    "return_at_iso": win.end.isoformat(timespec="minutes"),
                    "total_trip_min": errand_duration_min,
                    "walk_to_station_min": orig_walk_min,
                    "walk_from_station_min": dest_walk_min,
                    "routing_source": routing_source,
                    "outbound_train": None,
                    "errand_window": {
                        "start_iso": win.start.isoformat(timespec="minutes"),
                        "end_iso": win.start.isoformat(timespec="minutes"),
                        "requested_min": errand_duration_min,
                        "max_usable_min": 0,
                    },
                    "return_train": None,
                    "start_wait_min": int((win.end - win.start).total_seconds() // 60),
                    "return_wait_min": 0,
                    "idle_wait_min": 999,
                    "slack_after_return_min": -999,
                    "recommended_location": dest_place.label[:120],
                    "recommended_agent_note": f"В окне {win.start.strftime('%H:%M')}–{win.end.strftime('%H:%M')} нет подходящего поезда от ст. {orig_station_spec.name_ru}.",
                }
            )
            continue

        leave_at = max(win.start, out_dep - timedelta(minutes=orig_walk_min + PLATFORM_BUFFER_MIN))
        out_arr = out_dep + timedelta(minutes=ride_min)
        arrive_dest = out_arr + timedelta(minutes=dest_walk_min)
        errand_end = arrive_dest + timedelta(minutes=errand_duration_min)
        start_wait_min = max(0, int(round((leave_at - win.start).total_seconds() / 60)))

        outbound_train_info = {
            "line": "JR Chuo Main Line",
            "from_station": orig_station_spec.name_ru,
            "to_station": dest_station_spec.name_ru,
            "departure_iso": out_dep.isoformat(timespec="minutes"),
            "arrival_iso": out_arr.isoformat(timespec="minutes"),
            "ride_min": ride_min,
        }

        if not round_trip:
            feasible = errand_end <= win.end
            max_usable = max(0, int((win.end - arrive_dest).total_seconds() // 60))
            slack = int(round((win.end - errand_end).total_seconds() / 60))
            total_min = max(5, min(240, math.ceil((errand_end - leave_at).total_seconds() / 60)))
            note = (
                f"Выход из «{orig_place.label}» в {leave_at.strftime('%H:%M')} -> "
                f"пешком {orig_walk_min}м до {orig_station_spec.name_ru} -> "
                f"поезд JR {out_dep.strftime('%H:%M')}–{out_arr.strftime('%H:%M')} до {dest_station_spec.name_ru} -> "
                f"пешком {dest_walk_min}м (на месте к {arrive_dest.strftime('%H:%M')}). "
                f"[{out_tt['source']}]"
            )
            options.append(
                {
                    "window_start_iso": win.start.isoformat(timespec="minutes"),
                    "window_end_iso": win.end.isoformat(timespec="minutes"),
                    "in_quiet_hours": win.in_quiet_hours,
                    "origin_label": orig_place.label,
                    "origin_source": orig_source,
                    "mode": "jr_rail",
                    "feasible": feasible,
                    "reason": None if feasible else "arrival_plus_errand_exceeds_window",
                    "leave_at_iso": leave_at.isoformat(timespec="minutes"),
                    "return_at_iso": errand_end.isoformat(timespec="minutes"),
                    "total_trip_min": total_min,
                    "walk_to_station_min": orig_walk_min,
                    "walk_from_station_min": dest_walk_min,
                    "routing_source": routing_source,
                    "outbound_train": outbound_train_info,
                    "errand_window": {
                        "start_iso": arrive_dest.isoformat(timespec="minutes"),
                        "end_iso": errand_end.isoformat(timespec="minutes"),
                        "requested_min": errand_duration_min,
                        "max_usable_min": max_usable,
                    },
                    "return_train": None,
                    "start_wait_min": start_wait_min,
                    "return_wait_min": 0,
                    "idle_wait_min": start_wait_min,
                    "slack_after_return_min": slack,
                    "recommended_location": dest_place.label[:120],
                    "recommended_agent_note": note,
                }
            )
            continue

        assert ret_tt is not None
        ret_deps = _departures_on_date(ret_tt["departures"], target_date, tz)
        ret_ride_min = int(ret_tt["ride_minutes"])
        earliest_ret_board = errand_end + timedelta(minutes=dest_walk_min + PLATFORM_BUFFER_MIN)
        ret_dep = next((d for d in ret_deps if d >= earliest_ret_board), None)

        # Max errand minutes available at destination before last return train that fits inside `win.end`.
        latest_ret_board_in_window = win.end - timedelta(minutes=ret_ride_min + orig_walk_min)
        fit_ret = next((d for d in reversed(ret_deps) if d >= out_arr and d <= latest_ret_board_in_window), None)
        if fit_ret is not None:
            latest_errand_leave = fit_ret - timedelta(minutes=dest_walk_min + PLATFORM_BUFFER_MIN)
            max_usable = max(0, int((latest_errand_leave - arrive_dest).total_seconds() // 60))
        else:
            max_usable = 0

        if ret_dep is None:
            options.append(
                {
                    "window_start_iso": win.start.isoformat(timespec="minutes"),
                    "window_end_iso": win.end.isoformat(timespec="minutes"),
                    "in_quiet_hours": win.in_quiet_hours,
                    "origin_label": orig_place.label,
                    "origin_source": orig_source,
                    "mode": "jr_rail",
                    "feasible": False,
                    "reason": "no_return_train_after_errand",
                    "leave_at_iso": leave_at.isoformat(timespec="minutes"),
                    "return_at_iso": errand_end.isoformat(timespec="minutes"),
                    "total_trip_min": errand_duration_min,
                    "walk_to_station_min": orig_walk_min,
                    "walk_from_station_min": dest_walk_min,
                    "routing_source": routing_source,
                    "outbound_train": outbound_train_info,
                    "errand_window": {
                        "start_iso": arrive_dest.isoformat(timespec="minutes"),
                        "end_iso": errand_end.isoformat(timespec="minutes"),
                        "requested_min": errand_duration_min,
                        "max_usable_min": max_usable,
                    },
                    "return_train": None,
                    "start_wait_min": start_wait_min,
                    "return_wait_min": 0,
                    "idle_wait_min": 999,
                    "slack_after_return_min": -999,
                    "recommended_location": dest_place.label[:120],
                    "recommended_agent_note": (
                        f"Туда поезд JR {out_dep.strftime('%H:%M')}, но после {errand_end.strftime('%H:%M')} нет обратного поезда."
                    ),
                }
            )
            continue

        ret_arr = ret_dep + timedelta(minutes=ret_ride_min)
        return_at = ret_arr + timedelta(minutes=orig_walk_min)
        feasible = return_at <= win.end
        return_wait_min = max(0, int(round((ret_dep - earliest_ret_board).total_seconds() / 60)))
        slack = int(round((win.end - return_at).total_seconds() / 60))
        total_min = max(5, min(240, math.ceil((return_at - leave_at).total_seconds() / 60)))
        return_train_info = {
            "line": "JR Chuo Main Line",
            "from_station": dest_station_spec.name_ru,
            "to_station": orig_station_spec.name_ru,
            "departure_iso": ret_dep.isoformat(timespec="minutes"),
            "arrival_iso": ret_arr.isoformat(timespec="minutes"),
            "ride_min": ret_ride_min,
        }
        note = (
            f"Выход из «{orig_place.label}» в {leave_at.strftime('%H:%M')} -> "
            f"пешком {orig_walk_min}м до {orig_station_spec.name_ru} -> "
            f"поезд JR {out_dep.strftime('%H:%M')}–{out_arr.strftime('%H:%M')} до {dest_station_spec.name_ru} -> "
            f"пешком {dest_walk_min}м (на месте к {arrive_dest.strftime('%H:%M')}). "
            f"Обратно JR {ret_dep.strftime('%H:%M')}–{ret_arr.strftime('%H:%M')}, дома к {return_at.strftime('%H:%M')}. "
            f"[{out_tt['source']}]"
        )
        options.append(
            {
                "window_start_iso": win.start.isoformat(timespec="minutes"),
                "window_end_iso": win.end.isoformat(timespec="minutes"),
                "in_quiet_hours": win.in_quiet_hours,
                "origin_label": orig_place.label,
                "origin_source": orig_source,
                "mode": "jr_rail",
                "feasible": feasible,
                "reason": None if feasible else "round_trip_exceeds_window",
                "leave_at_iso": leave_at.isoformat(timespec="minutes"),
                "return_at_iso": return_at.isoformat(timespec="minutes"),
                "total_trip_min": total_min,
                "walk_to_station_min": orig_walk_min,
                "walk_from_station_min": dest_walk_min,
                "routing_source": routing_source,
                "outbound_train": outbound_train_info,
                "errand_window": {
                    "start_iso": arrive_dest.isoformat(timespec="minutes"),
                    "end_iso": errand_end.isoformat(timespec="minutes"),
                    "requested_min": errand_duration_min,
                    "max_usable_min": max_usable,
                },
                "return_train": return_train_info,
                "start_wait_min": start_wait_min,
                "return_wait_min": return_wait_min,
                "idle_wait_min": start_wait_min + return_wait_min,
                "slack_after_return_min": slack,
                "recommended_location": dest_place.label[:120],
                "recommended_agent_note": note,
            }
        )

    options.sort(key=_rank_key)
    recommended = options[0] if options else None
    has_feasible = bool(recommended and recommended["feasible"])

    # Build compact upcoming departures around first window or current time.
    upcoming_departures: list[str] = []
    if tt_cache:
        first_tt = next(iter(tt_cache.values()))
        ref_dt = w_start_dt or (current_local if target_date == current_local.date() else datetime.combine(target_date, time(8, 0), tzinfo=tz))
        upcoming_departures = [
            d.strftime("%H:%M") for d in _departures_on_date(first_tt["departures"], target_date, tz) if d >= ref_dt
        ][:8]

    weather_summary: dict[str, Any] | None = None
    day_offset = (target_date - current_local.date()).days
    if 0 <= day_offset <= 14:
        weather_summary = await lookup_daily_weather_by_coords(
            dest_place.latitude,
            dest_place.longitude,
            target_date.isoformat(),
            tz,
            timeout_s=min(3.0, timeout_s),
        )

    return {
        "status": "ok" if (has_feasible or include_trains_only) else "no_feasible_window",
        **day_meta,
        "timetable_source": timetable_source_used,
        "delay_advisory": delay_advisory,
        "weather": weather_summary,
        "hours_check_hint": (
            None
            if dest_place.source
            in {"saved_place:дом", "saved_place:кампус", "saved_place:home", "saved_place:campus"}
            else "Проверь часы работы места через lookup_place_info (и search_web для выходных/особых окон), прежде чем ставить задачу."
        ),
        "destination": dest_place.to_summary(),
        "origin": window_origins[0][1].to_summary() if explicit_origin or default_origin else None,
        "recommended_option": recommended,
        "alternatives": options[1:4],
        "upcoming_departures": upcoming_departures,
    }


async def resolve_place_for_save(
    *,
    alias: str,
    label: str | None = None,
    query: str | None = None,
    query_ja: str | None = None,
    latitude: float | None = None,
    longitude: float | None = None,
    nearest_station: Literal["sakaori", "kofu"] | None = None,
    timeout_s: float = 4.0,
) -> dict[str, Any]:
    """Resolve coordinates, canonical label, Japanese query, and nearest station for saving a place."""
    if latitude is not None and longitude is not None:
        lat, lon = float(latitude), float(longitude)
        station = nearest_station or nearest_corridor_station(lat, lon)
        return {
            "status": "ok",
            "label": (label or query or alias).strip(),
            "query_ja": query_ja,
            "latitude": lat,
            "longitude": lon,
            "nearest_station": station,
        }
    if (query or "").strip() or (query_ja or "").strip():
        search_text = (query or query_ja or "").strip()
        geo = await geocode_place(search_text, query_ja=query_ja, timeout_s=min(4.0, timeout_s))
        if geo["status"] != "ok":
            if nearest_station is None:
                return geo
            st = STATIONS[nearest_station]
            return {
                "status": "ok",
                "label": (label or search_text or alias).strip(),
                "query_ja": query_ja,
                "latitude": st.latitude,
                "longitude": st.longitude,
                "nearest_station": nearest_station,
            }
        place: ResolvedPlace = geo["place"]
        return {
            "status": "ok",
            "label": (label or place.label or alias).strip(),
            "query_ja": query_ja or place.query_ja,
            "latitude": place.latitude,
            "longitude": place.longitude,
            "nearest_station": nearest_station or place.nearest_station,
        }
    if nearest_station is None or nearest_station not in STATIONS:
        return {"status": "place_not_found", "message": "Укажите координаты, адрес или ближайшую станцию."}
    st = STATIONS[nearest_station]
    return {
        "status": "ok",
        "label": (label or f"{alias} (у ст. {st.name_ru})").strip(),
        "query_ja": query_ja,
        "latitude": st.latitude,
        "longitude": st.longitude,
        "nearest_station": nearest_station,
    }
