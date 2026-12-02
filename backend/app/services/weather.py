"""Bounded, read-only forecast lookup (Open-Meteo with MET Norway fallback); never infer a city from timezone."""

import asyncio
import json
import logging
import unicodedata
from math import asin, cos, isfinite, radians, sin, sqrt
from datetime import datetime, timedelta, timezone
from typing import Any
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from zoneinfo import ZoneInfo

from pydantic import BaseModel, Field, ValidationError, field_validator

from app.schemas.tools import WeatherQuery

logger = logging.getLogger("proactive_ai_backend")


class Location(BaseModel):
    id: int
    name: str = Field(max_length=160)
    latitude: float = Field(ge=-90, le=90, allow_inf_nan=False)
    longitude: float = Field(ge=-180, le=180, allow_inf_nan=False)
    country: str = Field(default="", max_length=160)
    admin1: str = Field(default="", max_length=160)
    feature_code: str = ""


def latin_spelling(value: str) -> str:
    """A spelling fallback, not a place/coordinate guess or a replacement for disambiguation."""
    letters = dict(
        zip(
            "абвгдеёжзийклмнопрстуфхцчшщъыьэюя",
            (
                "a",
                "b",
                "v",
                "g",
                "d",
                "e",
                "yo",
                "zh",
                "z",
                "i",
                "y",
                "k",
                "l",
                "m",
                "n",
                "o",
                "p",
                "r",
                "s",
                "t",
                "u",
                "f",
                "kh",
                "ts",
                "ch",
                "sh",
                "shch",
                "",
                "y",
                "",
                "e",
                "yu",
                "ya",
            ),
            strict=True,
        )
    )
    return "".join(letters.get(char.lower(), char) for char in value)


def name_key(value: str) -> str:
    return " ".join(
        "".join(
            char for char in unicodedata.normalize("NFKD", value.casefold()) if not unicodedata.combining(char)
        ).split()
    )


def city_candidates(rows: list[dict[str, Any]], query: str) -> list[Location]:
    cities = [
        Location.model_validate(row)
        for row in rows[:5]
        if isinstance(row, dict) and str(row.get("feature_code", "")).startswith("PPL")
    ]
    original_name = query.split(",", 1)[0].strip()
    names = {name_key(original_name), name_key(latin_spelling(original_name))}
    exact = [city for city in cities if name_key(city.name) in names]
    if exact:
        cities = exact
    # GeoNames sometimes represents the same city both as regional and municipal capital.
    # Merge only same-name/country/region close administrative levels, never ordinary settlements.
    levels = {"PPLC": 0, "PPLA": 1, "PPLA2": 2, "PPLA3": 3, "PPLA4": 4}
    selected: list[Location] = []
    for city in sorted(cities, key=lambda item: levels.get(item.feature_code, 10)):
        duplicate = False
        for other in selected:
            if (
                city.feature_code not in levels
                or other.feature_code not in levels
                or city.feature_code == other.feature_code
                or not city.country
                or not city.admin1
                or (name_key(city.name), city.country, city.admin1)
                != (name_key(other.name), other.country, other.admin1)
            ):
                continue
            lat = radians(city.latitude - other.latitude)
            lon = radians(city.longitude - other.longitude)
            distance = 12742 * asin(
                min(
                    1,
                    sqrt(
                        sin(lat / 2) ** 2
                        + cos(radians(city.latitude)) * cos(radians(other.latitude)) * sin(lon / 2) ** 2
                    ),
                )
            )
            if distance <= 5:
                duplicate = True
                break
        if not duplicate:
            selected.append(city)
    return selected


class DailyForecast(BaseModel):
    time: list[str] = Field(max_length=16)
    temperature_2m_min: list[float] = Field(max_length=16)
    temperature_2m_max: list[float] = Field(max_length=16)
    precipitation_probability_max: list[float | None] = Field(max_length=16)
    weather_code: list[int] = Field(max_length=16)

    @field_validator("temperature_2m_min", "temperature_2m_max", "precipitation_probability_max")
    @classmethod
    def finite_values(cls, values: list[float | None]) -> list[float | None]:
        from math import isfinite

        if any(value is not None and not isfinite(value) for value in values):
            raise ValueError("Non-finite weather value")
        return values


def _read_json(url: str) -> dict[str, Any]:
    # Only fixed provider hosts are constructed below. Bound response and socket time separately.
    request = Request(url, headers={"User-Agent": "ProactiveAISecretary/2026.11"})
    with urlopen(request, timeout=3.5) as response:
        body = response.read(256_001)
    if len(body) > 256_000:
        raise ValueError("Weather response too large")
    value = json.loads(body)
    if not isinstance(value, dict):
        raise ValueError("Weather response is not an object")
    return value


async def read_json(url: str) -> dict[str, Any]:
    """Injectable I/O boundary; automated tests replace this without making HTTP requests."""
    return await asyncio.to_thread(_read_json, url)


def _finite_number(value: Any) -> float:
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not isfinite(value):
        raise ValueError("Non-finite weather value")
    return float(value)


def _parse_open_meteo_forecast(
    forecast: dict[str, Any],
    location: Location,
    date: str,
    user_timezone: ZoneInfo,
    local_today_iso: str,
    forecast_url: str,
) -> dict[str, Any]:
    daily = DailyForecast.model_validate(forecast["daily"])
    if daily.time != [date] or any(len(getattr(daily, key)) != 1 for key in DailyForecast.model_fields):
        raise ValueError("Missing forecast day")
    units = forecast["daily_units"]
    if (
        not isinstance(units, dict)
        or units.get("temperature_2m_min") != "°C"
        or units.get("temperature_2m_max") != "°C"
        or units.get("precipitation_probability_max") != "%"
    ):
        raise ValueError("Unexpected temperature units")
    low, high, rain = (
        daily.temperature_2m_min[0],
        daily.temperature_2m_max[0],
        daily.precipitation_probability_max[0],
    )
    if low > high or rain is not None and not 0 <= rain <= 100:
        raise ValueError("Invalid weather range")
    return {
        "status": "ok",
        "city": location.name,
        "country": location.country,
        "region": location.admin1,
        "date": date,
        "user_timezone": user_timezone.key,
        "user_local_today": local_today_iso,
        "temperature_min_c": low,
        "temperature_max_c": high,
        "precipitation_probability_percent": rain,
        "wmo_weather_code": daily.weather_code[0],
        "source": "Open-Meteo",
        "source_url": forecast_url,
        "geocoding_source": "GeoNames via Open-Meteo",
        "retrieved_at": datetime.now(timezone.utc).isoformat(),
    }


def _parse_met_norway_forecast(
    forecast: dict[str, Any],
    location: Location,
    date: str,
    user_timezone: ZoneInfo,
    local_today_iso: str,
    forecast_url: str,
) -> dict[str, Any]:
    properties = forecast["properties"]
    if not isinstance(properties, dict):
        raise ValueError("Invalid MET Norway properties")
    meta = properties["meta"]
    if not isinstance(meta, dict):
        raise ValueError("Invalid MET Norway meta")
    units = meta["units"]
    if (
        not isinstance(units, dict)
        or units.get("air_temperature") != "celsius"
        or units.get("precipitation_amount") not in (None, "mm")
    ):
        raise ValueError("Unexpected temperature units")
    timeseries = properties["timeseries"]
    if not isinstance(timeseries, list) or not timeseries:
        raise ValueError("Missing MET Norway timeseries")

    temps: list[float] = []
    precip_mm_values: list[float] = []
    symbol_candidates: list[tuple[int, int, str]] = []
    for index, point in enumerate(timeseries):
        if not isinstance(point, dict):
            raise ValueError("Invalid MET Norway timeseries entry")
        raw_time = point.get("time")
        if not isinstance(raw_time, str):
            raise ValueError("Missing MET Norway timestamp")
        dt = datetime.fromisoformat(raw_time)
        if dt.tzinfo is None:
            raise ValueError("Naive MET Norway timestamp")
        local_dt = dt.astimezone(user_timezone)
        if local_dt.date().isoformat() != date:
            continue
        data = point["data"]
        if not isinstance(data, dict):
            raise ValueError("Invalid MET Norway data")
        instant = data["instant"]
        if not isinstance(instant, dict):
            raise ValueError("Invalid MET Norway instant")
        instant_details = instant["details"]
        if not isinstance(instant_details, dict) or "air_temperature" not in instant_details:
            raise ValueError("Missing MET Norway temperature")
        temps.append(_finite_number(instant_details["air_temperature"]))

        for period_key in ("next_1_hours", "next_6_hours", "next_12_hours"):
            period = data.get(period_key)
            if not isinstance(period, dict):
                continue
            details = period.get("details")
            if isinstance(details, dict) and details.get("precipitation_amount") is not None:
                amount = _finite_number(details["precipitation_amount"])
                if amount < 0:
                    raise ValueError("Invalid precipitation amount")
                precip_mm_values.append(amount)
                break

        for period_key in ("next_12_hours", "next_6_hours", "next_1_hours"):
            period = data.get(period_key)
            if not isinstance(period, dict):
                continue
            summary = period.get("summary")
            if isinstance(summary, dict):
                code = summary.get("symbol_code")
                if isinstance(code, str) and code.strip():
                    symbol_candidates.append((abs(local_dt.hour - 12), index, code.strip()))
                    break

    if not temps:
        raise ValueError("Missing forecast day")
    low, high = min(temps), max(temps)
    if low > high:
        raise ValueError("Invalid weather range")

    result: dict[str, Any] = {
        "status": "ok",
        "city": location.name,
        "country": location.country,
        "region": location.admin1,
        "date": date,
        "user_timezone": user_timezone.key,
        "user_local_today": local_today_iso,
        "temperature_min_c": low,
        "temperature_max_c": high,
        "precipitation_probability_percent": None,
        "source": "MET Norway (api.met.no)",
        "source_url": forecast_url,
        "geocoding_source": "GeoNames via Open-Meteo",
        "retrieved_at": datetime.now(timezone.utc).isoformat(),
    }
    if precip_mm_values:
        result["precipitation_mm"] = round(sum(precip_mm_values), 2)
    if symbol_candidates:
        symbol_candidates.sort(key=lambda item: (item[0], item[1]))
        result["weather_symbol"] = symbol_candidates[0][2]
    return result


async def lookup_weather(
    query: WeatherQuery, user_timezone: ZoneInfo, *, now: datetime | None = None
) -> dict[str, Any]:
    """Freeze relative dates at turn start; retrieval time remains the actual completed fetch time."""
    if not query.city or not query.city.strip():
        return {"status": "location_required", "message": "Для какого города нужен прогноз?"}
    stage = "geocoding"
    try:
        async with asyncio.timeout(12):
            params = {"name": query.city.strip(), "count": "5", "language": "en", "format": "json"}
            if query.country_code:
                params["countryCode"] = query.country_code
            places = await read_json("https://geocoding-api.open-meteo.com/v1/search?" + urlencode(params))
            if places.get("error"):
                raise ValueError("Geocoding unavailable")
            locations = city_candidates(places.get("results", []), query.city)
            fallback = latin_spelling(query.city.strip())
            if not locations and fallback.casefold() != query.city.strip().casefold():
                params["name"] = fallback
                places = await read_json("https://geocoding-api.open-meteo.com/v1/search?" + urlencode(params))
                if places.get("error"):
                    raise ValueError("Geocoding unavailable")
                locations = city_candidates(places.get("results", []), query.city)
            if not locations:
                return {"status": "location_not_found", "message": "Город не найден. Уточните название и страну."}
            if len(locations) > 1:
                return {
                    "status": "location_ambiguous",
                    "message": "Уточните город, регион или страну.",
                    "candidates": [
                        {"name": loc.name, "country": loc.country, "region": loc.admin1} for loc in locations
                    ],
                }
            location = locations[0]
            current = now or datetime.now(timezone.utc)
            local_today = current.astimezone(user_timezone).date()
            local_today_iso = local_today.isoformat()
            date = (local_today + timedelta(days=query.day == "tomorrow")).isoformat()
            stage = "forecast"
            params = {
                "latitude": str(location.latitude),
                "longitude": str(location.longitude),
                "timezone": user_timezone.key,
                "start_date": date,
                "end_date": date,
                "daily": "temperature_2m_min,temperature_2m_max,precipitation_probability_max,weather_code",
            }
            forecast_url = "https://api.open-meteo.com/v1/forecast?" + urlencode(params)
            try:
                async with asyncio.timeout(4):
                    forecast = await read_json(forecast_url)
            except (OSError, TimeoutError) as primary_exc:
                logger.warning(
                    "weather_forecast_fallback %s",
                    json.dumps(
                        {
                            "primary_source": "Open-Meteo",
                            "fallback_source": "MET Norway (api.met.no)",
                            "error_type": type(primary_exc).__name__,
                        }
                    ),
                )
                met_params = {"lat": str(round(location.latitude, 4)), "lon": str(round(location.longitude, 4))}
                met_url = "https://api.met.no/weatherapi/locationforecast/2.0/compact?" + urlencode(met_params)
                met_forecast = await read_json(met_url)
                return _parse_met_norway_forecast(
                    met_forecast, location, date, user_timezone, local_today_iso, met_url
                )
            return _parse_open_meteo_forecast(
                forecast, location, date, user_timezone, local_today_iso, forecast_url
            )
    except (OSError, TimeoutError, ValueError, KeyError, TypeError, ValidationError) as exc:
        error_type = type(exc).__name__
        logger.warning(
            "weather_lookup_unavailable %s",
            json.dumps({"error_stage": stage, "error_type": error_type}),
        )
        return {
            "status": "unavailable",
            "source": "Open-Meteo" if stage == "geocoding" else "Open-Meteo / MET Norway",
            "error_stage": stage,
            "error_type": error_type,
            "message": "Свежий прогноз сейчас недоступен. Попробуйте позже.",
        }


async def lookup_daily_weather_by_coords(
    latitude: float,
    longitude: float,
    date_iso: str,
    user_timezone: ZoneInfo,
    *,
    timeout_s: float = 3.0,
) -> dict[str, Any] | None:
    """Compact daily weather summary for commute planning; falls back to MET Norway on Open-Meteo error."""
    params = {
        "latitude": f"{latitude:.5f}",
        "longitude": f"{longitude:.5f}",
        "timezone": user_timezone.key,
        "start_date": date_iso,
        "end_date": date_iso,
        "daily": "temperature_2m_min,temperature_2m_max,precipitation_probability_max,weather_code",
    }
    url = "https://api.open-meteo.com/v1/forecast?" + urlencode(params)
    try:
        async with asyncio.timeout(min(1.5, timeout_s)):
            payload = await read_json(url)
        daily = DailyForecast.model_validate(payload["daily"])
        if daily.time != [date_iso]:
            raise ValueError("Missing forecast day")
        low = float(daily.temperature_2m_min[0])
        high = float(daily.temperature_2m_max[0])
        rain = daily.precipitation_probability_max[0]
        code = int(daily.weather_code[0])
        rain_warning = bool((rain is not None and rain >= 50) or code >= 51)
        return {
            "date": date_iso,
            "temperature_min_c": low,
            "temperature_max_c": high,
            "precipitation_probability_percent": rain,
            "wmo_weather_code": code,
            "rain_warning": rain_warning,
            "source": "Open-Meteo",
        }
    except (OSError, TimeoutError, ValueError, KeyError, TypeError, ValidationError):
        pass

    met_url = "https://api.met.no/weatherapi/locationforecast/2.0/compact?" + urlencode(
        {"lat": f"{latitude:.4f}", "lon": f"{longitude:.4f}"}
    )
    try:
        async with asyncio.timeout(max(2.0, timeout_s)):
            met_payload = await read_json(met_url)
        parsed = _parse_met_norway_forecast(
            met_payload,
            Location(id=0, name="", latitude=latitude, longitude=longitude),
            date_iso,
            user_timezone,
            date_iso,
            met_url,
        )
        precip_mm = parsed.get("precipitation_mm")
        symbol = str(parsed.get("weather_symbol") or "").lower()
        rain_warning = bool(
            (isinstance(precip_mm, (int, float)) and precip_mm >= 1.0)
            or any(tok in symbol for tok in ("rain", "sleet", "snow", "thunder", "shower"))
        )
        return {
            "date": date_iso,
            "temperature_min_c": parsed["temperature_min_c"],
            "temperature_max_c": parsed["temperature_max_c"],
            "precipitation_probability_percent": None,
            "precipitation_mm": precip_mm,
            "weather_symbol": parsed.get("weather_symbol"),
            "rain_warning": rain_warning,
            "source": "MET Norway (api.met.no)",
        }
    except (OSError, TimeoutError, ValueError, KeyError, TypeError, ValidationError):
        return None
