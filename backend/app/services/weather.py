"""Bounded, read-only Open-Meteo forecast lookup; never infer a city from timezone."""

import asyncio
import json
from datetime import datetime, timedelta, timezone
from typing import Any
from urllib.parse import urlencode
from urllib.request import urlopen
from zoneinfo import ZoneInfo

from pydantic import BaseModel, Field, ValidationError, field_validator

from app.schemas.tools import WeatherQuery


class Location(BaseModel):
    id: int
    name: str = Field(max_length=160)
    latitude: float = Field(ge=-90, le=90, allow_inf_nan=False)
    longitude: float = Field(ge=-180, le=180, allow_inf_nan=False)
    country: str = Field(default="", max_length=160)
    admin1: str = Field(default="", max_length=160)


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
    with urlopen(url, timeout=4) as response:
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


async def lookup_weather(
    query: WeatherQuery, user_timezone: ZoneInfo, *, now: datetime | None = None
) -> dict[str, Any]:
    """Freeze relative dates at turn start; retrieval time remains the actual completed fetch time."""
    if not query.city or not query.city.strip():
        return {"status": "location_required", "message": "Для какого города нужен прогноз?"}
    try:
        async with asyncio.timeout(10):
            params = {"name": query.city.strip(), "count": "5", "language": "ru", "format": "json"}
            if query.country_code:
                params["countryCode"] = query.country_code
            places = await read_json("https://geocoding-api.open-meteo.com/v1/search?" + urlencode(params))
            if places.get("error"):
                raise ValueError("Geocoding unavailable")
            # Prefix search also returns mountains, airports and parks; these are not city alternatives.
            locations = [
                Location.model_validate(row)
                for row in places.get("results", [])[:5]
                if isinstance(row, dict) and str(row.get("feature_code", "")).startswith("PPL")
            ]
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
            date = (local_today + timedelta(days=query.day == "tomorrow")).isoformat()
            params = {
                "latitude": str(location.latitude),
                "longitude": str(location.longitude),
                "timezone": user_timezone.key,
                "start_date": date,
                "end_date": date,
                "daily": "temperature_2m_min,temperature_2m_max,precipitation_probability_max,weather_code",
            }
            forecast_url = "https://api.open-meteo.com/v1/forecast?" + urlencode(params)
            forecast = await read_json(forecast_url)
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
                "user_local_today": local_today.isoformat(),
                "temperature_min_c": low,
                "temperature_max_c": high,
                "precipitation_probability_percent": rain,
                "wmo_weather_code": daily.weather_code[0],
                "source": "Open-Meteo",
                "source_url": forecast_url,
                "geocoding_source": "GeoNames via Open-Meteo",
                "retrieved_at": datetime.now(timezone.utc).isoformat(),
            }
    except (OSError, TimeoutError, ValueError, KeyError, TypeError, ValidationError):
        return {
            "status": "unavailable",
            "source": "Open-Meteo",
            "message": "Свежий прогноз сейчас недоступен. Попробуйте позже.",
        }
