"""B-13 scheduling, failure isolation, settings and lifespan ownership; no API calls."""

import asyncio
from datetime import date, datetime, timedelta, timezone
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock
from zoneinfo import ZoneInfo

import pytest
from pydantic import ValidationError

from app import main
from app.config import Settings
from app.runtime import AppState
from app.workers import scheduler
from app.workers.archivist import daily_window, latest_run_date
from tests.test_interactions import USER_ID
from tests.test_interactions import state as state

DUE = datetime(2026, 11, 3, 18, tzinfo=timezone.utc)  # 03:00 Tokyo, November 4.


@pytest.mark.parametrize("delta,day", [(-1, date(2026, 11, 3)), (0, date(2026, 11, 4)), (3600, date(2026, 11, 4))])
def test_latest_due_day_uses_configured_local_clock(delta: int, day: date) -> None:
    assert latest_run_date(DUE + timedelta(seconds=delta), ZoneInfo("Asia/Tokyo")) == day


@pytest.mark.parametrize("day,hours", [(date(2024, 3, 10), 23), (date(2024, 11, 3), 25)])
def test_daily_windows_follow_calendar_across_dst(day: date, hours: int) -> None:
    zone = ZoneInfo("America/New_York")
    start, end = daily_window(day, zone)
    assert end - start == timedelta(hours=hours)
    assert start.astimezone(zone).hour == end.astimezone(zone).hour == 3


async def test_before_three_am_does_not_scan_users_or_call_model(
    state: AppState, monkeypatch: pytest.MonkeyPatch
) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetch.return_value = [{"user_id": USER_ID, "timezone": "Asia/Tokyo"}]
    worker = AsyncMock()
    monkeypatch.setattr(scheduler, "run_nightly_archivist_consolidation", worker)
    await scheduler.run_archivist_cycle(state, now=DUE - timedelta(seconds=1))
    worker.assert_not_called()


async def test_cycle_scans_database_users_and_passes_local_run_date(
    state: AppState, monkeypatch: pytest.MonkeyPatch
) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetch.return_value = [{"user_id": USER_ID}, {"user_id": "second-owner"}]
    worker = AsyncMock(return_value={"status": "consolidated"})
    monkeypatch.setattr(scheduler, "run_nightly_archivist_consolidation", worker)
    await scheduler.run_archivist_cycle(state, now=DUE + timedelta(hours=10))  # Catch up after restart.
    assert conn.fetch.await_args.args[1] == date(2026, 11, 4)
    assert worker.await_count == 2
    worker.assert_any_await(USER_ID, state=state, run_date=date(2026, 11, 4))
    worker.assert_any_await("second-owner", state=state, run_date=date(2026, 11, 4))


@pytest.mark.parametrize("timeout", [False, True])
async def test_failure_or_timeout_does_not_block_other_users(
    state: AppState,
    monkeypatch: pytest.MonkeyPatch,
    caplog: pytest.LogCaptureFixture,
    timeout: bool,
) -> None:
    conn = state.db_pool.acquire.return_value.__aenter__.return_value
    conn.fetch.return_value = [{"user_id": "failed-owner"}, {"user_id": USER_ID}]
    state.settings.archivist_timeout_seconds = 0.01

    async def worker(user_id: str, **kwargs: object) -> dict[str, str]:
        if user_id == "failed-owner":
            if timeout:
                await asyncio.Event().wait()
            raise RuntimeError("private-provider-error-with-secret")
        return {"status": "consolidated"}

    fake = AsyncMock(side_effect=worker)
    monkeypatch.setattr(scheduler, "run_nightly_archivist_consolidation", fake)
    await scheduler.run_archivist_cycle(state, now=DUE)
    assert fake.await_count == 2
    assert "Nightly archivist failed" in caplog.text
    assert "private-provider-error-with-secret" not in caplog.text


async def test_loop_retries_cycle_failures_and_propagates_shutdown(
    state: AppState, monkeypatch: pytest.MonkeyPatch
) -> None:
    reached_second = asyncio.Event()
    original_sleep = asyncio.sleep
    cycle = AsyncMock(side_effect=[RuntimeError("database unavailable"), None])

    async def next_poll(seconds: int) -> None:
        if cycle.await_count >= 2:
            reached_second.set()
            await asyncio.Event().wait()
        await original_sleep(0)

    monkeypatch.setattr(scheduler, "run_archivist_cycle", cycle)
    monkeypatch.setattr(scheduler.asyncio, "sleep", next_poll)
    task = asyncio.create_task(scheduler.run_archivist_scheduler(state))
    try:
        await asyncio.wait_for(reached_second.wait(), 1)
    finally:
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    assert cycle.await_count == 2


@pytest.mark.parametrize("enabled", [False, True])
@pytest.mark.parametrize("body_failure", [False, True])
async def test_lifespan_owns_scheduler_and_stops_it_before_closing_pool(
    monkeypatch: pytest.MonkeyPatch,
    enabled: bool,
    body_failure: bool,
) -> None:
    settings = Settings(
        _env_file=None, gemini_api_key="test", archivist_enabled=enabled, homework_recovery_enabled=False,
        artifact_cleanup_enabled=False,
    )
    started, stopped = asyncio.Event(), asyncio.Event()

    async def run(state: AppState) -> None:
        started.set()
        try:
            await asyncio.Event().wait()
        finally:
            stopped.set()

    async def close() -> None:
        assert stopped.is_set() == enabled

    pool = SimpleNamespace(close=AsyncMock(side_effect=close))
    monkeypatch.setattr(main, "Settings", Mock(return_value=settings))
    monkeypatch.setattr(main.asyncpg, "create_pool", AsyncMock(return_value=pool))
    monkeypatch.setattr(main.genai, "Client", Mock(return_value=object()))
    worker = AsyncMock(side_effect=run)
    monkeypatch.setattr(main, "run_archivist_scheduler", worker)
    try:
        async with main.lifespan(main.create_app()):
            if enabled:
                await asyncio.wait_for(started.wait(), 1)
            if body_failure:
                raise RuntimeError("body failed")
    except RuntimeError:
        assert body_failure
    assert worker.await_count == int(enabled)
    pool.close.assert_awaited_once()


@pytest.mark.parametrize("zone", ["missing/timezone", "", "../UTC"])
def test_unknown_scheduler_timezone_is_rejected(zone: str) -> None:
    with pytest.raises(ValidationError, match="archivist_timezone"):
        Settings(_env_file=None, gemini_api_key="test", archivist_timezone=zone)


@pytest.mark.parametrize("timeout", [0, -1])
def test_scheduler_timeout_must_be_positive(timeout: int) -> None:
    with pytest.raises(ValidationError, match="archivist_timeout_seconds"):
        Settings(_env_file=None, gemini_api_key="test", archivist_timeout_seconds=timeout)
