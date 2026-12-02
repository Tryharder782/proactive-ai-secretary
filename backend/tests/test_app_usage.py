"""P-63 tests for opt-in app-usage aggregation, strict timestamps/duration schema, filters, and full delete."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone
from types import SimpleNamespace
from unittest.mock import Mock

import httpx
import pytest
from pydantic import SecretStr

from app.api import analytics as analytics_api
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState, get_db, get_runtime
from app.schemas.persona import UserPersonaState
from app.services import app_usage
from tests.test_interactions import USER_ID, persona, state  # noqa: F401


def test_app_usage_window_and_night_aggregation() -> None:
    from zoneinfo import ZoneInfo

    tz = ZoneInfo("Asia/Tokyo")
    now = datetime(2026, 11, 29, 6, 30, 0, tzinfo=timezone.utc)  # 15:30 Asia/Tokyo
    s_t, e_t, b_t = app_usage.resolve_app_usage_window(range_key="today", now_utc=now, owner_tz=tz)
    assert b_t == "1h"
    assert s_t.astimezone(tz).hour == 0 and s_t.astimezone(tz).minute == 0

    rows = [
        # 01:00 JST (night 00..05)
        {
            "bucket_start_utc": datetime(2026, 11, 28, 16, 0, 0, tzinfo=timezone.utc),
            "package_name": "com.google.android.youtube",
            "app_label": "YouTube",
            "category": "video",
            "foreground_ms": 1_800_000,  # 30m
            "launch_count": 4,
        },
        # 14:00 JST
        {
            "bucket_start_utc": datetime(2026, 11, 29, 5, 0, 0, tzinfo=timezone.utc),
            "package_name": "org.telegram.messenger",
            "app_label": "Telegram",
            "category": "social",
            "foreground_ms": 600_000,  # 10m
            "launch_count": 7,
        },
    ]
    res = app_usage.aggregate_app_usage(
        rows,
        today_rows=rows,
        week_rows=rows,
        range_key="today",
        start_utc=s_t,
        end_utc=e_t,
        bucket_size=b_t,
        owner_tz=tz,
    )
    assert res["summary"]["total_foreground_ms"] == 2_400_000
    assert res["summary"]["night_foreground_ms"] == 1_800_000
    assert res["summary"]["peak_hour_local"] == 1
    assert res["summary"]["top_app_label"] == "YouTube"
    assert res["summary"]["total_launches"] == 11
    assert res["summary"]["active_apps_count"] == 2
    assert len(res["hourly_profile"]) == 24
    assert res["hourly_profile"][1]["foreground_ms"] == 1_800_000
    assert res["hourly_profile"][14]["foreground_ms"] == 600_000
    assert res["by_app"][0]["share_pct"] == 75.0
    assert res["by_category"][0]["category"] == "video"


async def test_app_usage_endpoints_sync_summary_filters_and_erase(
    state: AppState,  # noqa: F811
    persona: UserPersonaState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    now = datetime(2026, 11, 29, 6, 30, 0, tzinfo=timezone.utc)  # 15:30 JST
    persona_obj = persona
    stored: dict[tuple[str, str], dict] = {}

    class FakeRepo:
        def __init__(self, pool: object) -> None:
            pass

        async def get_persona_and_active_slice(self, user_id: object) -> tuple[object, str]:
            return persona_obj, "[]"

        async def upsert_app_usage_buckets(self, user_id: object, buckets: list[dict]) -> int:
            for item in buckets:
                key = (item["bucket_start_utc"], item["package_name"])
                prev = stored.get(key)
                if prev is None:
                    stored[key] = {
                        "bucket_start_utc": datetime.fromisoformat(item["bucket_start_utc"]),
                        "package_name": item["package_name"],
                        "app_label": item["app_label"],
                        "category": item["category"],
                        "foreground_ms": item["foreground_ms"],
                        "launch_count": item["launch_count"],
                    }
                else:
                    prev["foreground_ms"] = max(prev["foreground_ms"], item["foreground_ms"])
                    prev["launch_count"] = max(prev["launch_count"], item["launch_count"])
            return len(buckets)

        async def list_app_usage_in_range(
            self,
            user_id: object,
            *,
            start_utc: datetime,
            end_utc: datetime,
            package_name: str | None = None,
            category: str | None = None,
        ) -> list[dict]:
            rows = [r for r in stored.values() if start_utc <= r["bucket_start_utc"] <= end_utc]
            if package_name:
                rows = [r for r in rows if r["package_name"] == package_name]
            if category:
                rows = [r for r in rows if r["category"] == category]
            return rows

        async def delete_all_app_usage(self, user_id: object) -> int:
            cnt = len(stored)
            stored.clear()
            return cnt

    monkeypatch.setattr(analytics_api, "MemoryRepository", FakeRepo)
    monkeypatch.setattr(
        analytics_api,
        "datetime",
        SimpleNamespace(now=lambda tz=None: now if tz == timezone.utc else now.astimezone(tz), combine=datetime.combine),
    )

    state.settings.device_tokens = {USER_ID: [SecretStr("dev-tok")]}
    app = create_app()
    app.state.runtime = state
    app.dependency_overrides[get_runtime] = lambda: state
    app.dependency_overrides[get_db] = lambda: Mock()

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        assert (await client.post("/api/v1/analytics/app-usage/sync", json={"buckets": []})).status_code == 401
        assert (await client.get("/api/v1/analytics/app-usage/summary")).status_code == 401
        assert (await client.delete("/api/v1/analytics/app-usage")).status_code == 401

        headers = {"Authorization": "Bearer dev-tok"}

        # Privacy fence: reject screen_text and over-1h durations
        bad_extra = await client.post(
            "/api/v1/analytics/app-usage/sync",
            headers=headers,
            json={
                "buckets": [
                    {
                        "bucket_start_utc": "2026-11-29T05:00:00+00:00",
                        "package_name": "org.telegram.messenger",
                        "app_label": "Telegram",
                        "category": "social",
                        "foreground_ms": 1000,
                        "launch_count": 1,
                        "screen_text": "forbidden",
                    }
                ]
            },
        )
        assert bad_extra.status_code == 422

        bad_ms = await client.post(
            "/api/v1/analytics/app-usage/sync",
            headers=headers,
            json={
                "buckets": [
                    {
                        "bucket_start_utc": "2026-11-29T05:00:00+00:00",
                        "package_name": "org.telegram.messenger",
                        "app_label": "Telegram",
                        "category": "social",
                        "foreground_ms": 3_600_001,
                    }
                ]
            },
        )
        assert bad_ms.status_code == 422

        sync_resp = await client.post(
            "/api/v1/analytics/app-usage/sync",
            headers=headers,
            json={
                "buckets": [
                    {
                        "bucket_start_utc": "2026-11-29T05:23:14+00:00",
                        "package_name": "com.google.android.youtube",
                        "app_label": "YouTube",
                        "category": "video",
                        "foreground_ms": 1_200_000,
                        "launch_count": 3,
                    },
                    {
                        "bucket_start_utc": (now - timedelta(days=2)).replace(minute=0, second=0, microsecond=0).isoformat(),
                        "package_name": "org.telegram.messenger",
                        "app_label": "Telegram",
                        "category": "social",
                        "foreground_ms": 600_000,
                        "launch_count": 5,
                    },
                ]
            },
        )
        assert sync_resp.status_code == 200
        assert sync_resp.json() == {"accepted_buckets": 2, "upserted_rows": 2}

        sum_today = await client.get("/api/v1/analytics/app-usage/summary?range=today", headers=headers)
        assert sum_today.status_code == 200
        dt = sum_today.json()
        assert dt["bucket_size"] == "1h"
        assert dt["today_total_ms"] == 1_200_000
        assert dt["week_total_ms"] == 1_800_000
        assert dt["summary"]["top_app_label"] == "YouTube"
        assert "без содержимого экрана" in dt["privacy_notice"]

        sum_7d_social = await client.get(
            "/api/v1/analytics/app-usage/summary?range=7d&category=social", headers=headers
        )
        assert sum_7d_social.status_code == 200
        ds = sum_7d_social.json()
        assert ds["bucket_size"] == "1d"
        assert ds["summary"]["total_foreground_ms"] == 600_000
        assert len(ds["by_app"]) == 1 and ds["by_app"][0]["app_label"] == "Telegram"

        del_resp = await client.delete("/api/v1/analytics/app-usage", headers=headers)
        assert del_resp.status_code == 200
        assert del_resp.json() == {"deleted_rows": 2}

        after_del = await client.get("/api/v1/analytics/app-usage/summary?range=7d", headers=headers)
        assert after_del.status_code == 200
        assert after_del.json()["summary"]["total_foreground_ms"] == 0

    where_sql, params = MemoryRepository._build_app_usage_where(
        USER_ID, now - timedelta(hours=1), now, package_name="org.telegram.messenger", category="social"
    )
    assert "user_id = $1" in where_sql and "package_name = $4" in where_sql and "category = $5" in where_sql
    assert params[3:] == ["org.telegram.messenger", "social"]
