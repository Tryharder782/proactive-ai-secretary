"""P-02 unit and PostgreSQL integration tests for per-user timezones in slices, runtime state, and archivist."""

import json
import re
from datetime import date, datetime, timedelta, timezone
from unittest.mock import AsyncMock, Mock
from uuid import UUID

import asyncpg
import httpx
import pytest
from pydantic import ValidationError

from app.api import orchestrator
from app.config import Settings
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState
from app.schemas.persona import IdentitySummary, UserPersonaState, resolve_timezone
from app.workers import scheduler
from tests.fakes import FakeLLMClient
from tests.test_interactions import USER_ID, completed, state  # noqa: F401


def test_identity_summary_validates_iana_timezone_and_preserves_deterministic_prefix() -> None:
    default_persona = UserPersonaState(
        identity_summary={},
        priority_matrix={},
        energy_and_procrastination_patterns={},
    )
    assert default_persona.identity_summary.timezone == "Asia/Tokyo"
    assert default_persona.timezone_info.key == "Asia/Tokyo"

    moscow_persona = UserPersonaState(
        identity_summary={"timezone": "Europe/Moscow"},
        priority_matrix={},
        energy_and_procrastination_patterns={},
    )
    assert moscow_persona.identity_summary.timezone == "Europe/Moscow"
    assert moscow_persona.timezone_info.key == "Europe/Moscow"
    assert moscow_persona.to_compact_prompt_block() == moscow_persona.to_compact_prompt_block()
    assert '"timezone":"Europe/Moscow"' in moscow_persona.to_compact_prompt_block()


@pytest.mark.parametrize("invalid_tz", ["", "   ", "Mars/Olympus", "../UTC", "UTC+99"])
def test_identity_summary_rejects_invalid_timezone(invalid_tz: str) -> None:
    with pytest.raises(ValidationError, match="timezone"):
        IdentitySummary(timezone=invalid_tz)


def test_resolve_timezone_falls_back_cleanly() -> None:
    assert resolve_timezone("Europe/Berlin").key == "Europe/Berlin"
    assert resolve_timezone("invalid/zone", "Europe/Moscow").key == "Europe/Moscow"
    assert resolve_timezone(None, "invalid/fallback").key == "Asia/Tokyo"


async def test_orchestrator_formats_runtime_state_now_in_user_timezone(
    state: AppState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    moscow_persona = UserPersonaState(
        identity_summary={"timezone": "Europe/Moscow"},
        priority_matrix={},
        energy_and_procrastination_patterns={},
    )
    client = FakeLLMClient([completed("turn-tz", "Ок.")])
    state.genai_client = client
    repo = Mock(
        get_persona_and_active_slice=AsyncMock(
            return_value=(moscow_persona, '[{"id":"t1","at":"2026-11-04T19:00+03:00"}]')
        ),
        append_episodic_log=AsyncMock(),
        owns_interaction=AsyncMock(return_value=True),
        record_interaction=AsyncMock(),
    )
    monkeypatch.setattr(orchestrator, "MemoryRepository", Mock(return_value=repo))
    monkeypatch.setattr(orchestrator, "synthesize_tts_kick", AsyncMock(return_value=None))
    monkeypatch.setattr(orchestrator, "compute_embedding", AsyncMock(return_value=None))

    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        res = await http.post(
            "/api/v1/orchestrator/voice-turn",
            json={"voice_transcript": "Что по плану?"},
        )
    assert res.status_code == 200
    prompt_input = client.requests[0]["contents"][-1].parts[0].text
    match = re.search(r'<RUNTIME_STATE now="([^"]+)"', prompt_input)
    assert match is not None
    assert match.group(1).endswith("+03:00")
    assert '"at":"2026-11-04T19:00+03:00"' in prompt_input


@pytest.mark.integration
async def test_sql_and_repository_render_active_slice_in_user_local_timezone(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    now_utc = datetime(2026, 11, 3, 22, 0, tzinfo=timezone.utc)

    # Check DST & non-hour offset formatting in SQL helper.
    assert (
        await conn.fetchval(
            "SELECT format_local_iso_minute($1, 'Asia/Tokyo')",
            now_utc,
        )
        == "2026-11-04T07:00+09:00"
    )
    assert (
        await conn.fetchval(
            "SELECT format_local_iso_minute($1, 'Europe/Moscow')",
            now_utc,
        )
        == "2026-11-04T01:00+03:00"
    )
    assert (
        await conn.fetchval(
            "SELECT format_local_iso_minute($1, 'America/New_York')",
             datetime(2026, 7, 1, 12, 0, tzinfo=timezone.utc),
        )
        == "2026-07-01T08:00-04:00"
    )
    assert (
        await conn.fetchval(
            "SELECT format_local_iso_minute($1, 'America/New_York')",
            now_utc,
        )
        == "2026-11-03T17:00-05:00"
    )
    assert (
        await conn.fetchval(
            "SELECT format_local_iso_minute($1, 'Asia/Kathmandu')",
            now_utc,
        )
        == "2026-11-04T03:45+05:45"
    )
    assert (
        await conn.fetchval(
            "SELECT format_local_iso_minute($1, 'invalid/zone')",
            now_utc,
        )
        == "2026-11-04T07:00+09:00"
    )

    moscow_persona = UserPersonaState(
        identity_summary={"timezone": "Europe/Moscow"},
        priority_matrix={},
        energy_and_procrastination_patterns={},
    )
    user_id: UUID = await conn.fetchval(
        "INSERT INTO user_persona_state (persona_payload) VALUES ($1::jsonb) RETURNING user_id",
        moscow_persona.model_dump_json(),
    )
    scheduled = datetime.now(timezone.utc).replace(second=0, microsecond=0) + timedelta(hours=2)
    await conn.execute(
        """
        INSERT INTO tasks_state_machine (user_id, title, category, status, scheduled_at)
        VALUES ($1, 'Сети', 'study_exam', 'pending', $2)
        """,
        user_id,
        scheduled,
    )

    # 2-arg SQL overload stays backward-compatible with UTC ('Z').
    utc_rows = json.loads(await conn.fetchval("SELECT get_active_tasks_slice($1, $2)", user_id, scheduled))
    assert utc_rows[0]["at"].endswith("Z")

    # Repository fetches slice in user's configured timezone (Europe/Moscow, +03:00).
    loaded_persona, slice_json = await repo.get_persona_and_active_slice(user_id)
    assert loaded_persona.identity_summary.timezone == "Europe/Moscow"
    local_rows = json.loads(slice_json)
    expected_moscow = scheduled.astimezone(loaded_persona.timezone_info).strftime("%Y-%m-%dT%H:%M+03:00")
    assert local_rows[0]["at"] == expected_moscow


@pytest.mark.integration
async def test_multi_timezone_archivist_runs_at_each_user_local_three_am(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    tokyo_persona = UserPersonaState(
        identity_summary={"timezone": "Asia/Tokyo"},
        priority_matrix={},
        energy_and_procrastination_patterns={},
    )
    moscow_persona = UserPersonaState(
        identity_summary={"timezone": "Europe/Moscow"},
        priority_matrix={},
        energy_and_procrastination_patterns={},
    )
    tokyo_user: UUID = await conn.fetchval(
        "INSERT INTO user_persona_state (persona_payload) VALUES ($1::jsonb) RETURNING user_id",
        tokyo_persona.model_dump_json(),
    )
    moscow_user: UUID = await conn.fetchval(
        "INSERT INTO user_persona_state (persona_payload) VALUES ($1::jsonb) RETURNING user_id",
        moscow_persona.model_dump_json(),
    )

    # Seed prior-day receipts for 2026-11-03 so only 2026-11-04 is pending.
    await conn.execute(
        "INSERT INTO archivist_runs (user_id, run_date, result) VALUES ($1, $2, '{\"status\":\"consolidated\"}'::jsonb)",
        tokyo_user,
        date(2026, 11, 3),
    )
    await conn.execute(
        "INSERT INTO archivist_runs (user_id, run_date, result) VALUES ($1, $2, '{\"status\":\"consolidated\"}'::jsonb)",
        moscow_user,
        date(2026, 11, 3),
    )

    # Seed one episodic log for each user on 2026-11-03 at 15:00 UTC.
    log_time = datetime(2026, 11, 3, 15, 0, tzinfo=timezone.utc)
    for uid in (tokyo_user, moscow_user):
        await conn.execute(
            """
            INSERT INTO episodic_logs (user_id, event_type, raw_transcript, system_action_taken, created_at)
            VALUES ($1, 'voice_command', 'Проверка', '{}'::jsonb, $2)
            """,
            uid,
            log_time,
        )

    runtime = AppState()
    runtime.settings = Settings(_env_file=None, gemini_api_key="test-only", archivist_timezone="Asia/Tokyo")
    runtime.db_pool = repo.pool
    runtime.genai_client = FakeLLMClient(
        [
            completed("arch-tokyo", tokyo_persona.model_dump_json()),
            completed("arch-moscow", moscow_persona.model_dump_json()),
        ]
    )

    # 1) At 2026-11-03 18:05 UTC:
    #    - Tokyo is 2026-11-04 03:05 (due for 2026-11-04).
    #    - Moscow is 2026-11-03 21:05 (2026-11-03 already processed; not yet 2026-11-04).
    await scheduler.run_archivist_cycle(runtime, now=datetime(2026, 11, 3, 18, 5, tzinfo=timezone.utc))
    assert len(runtime.genai_client.requests) == 1
    tokyo_digest = json.loads(runtime.genai_client.requests[0]["input"])
    assert tokyo_digest["episodic_events"][0]["at"].endswith("+09:00")
    assert await conn.fetchval(
        "SELECT EXISTS(SELECT 1 FROM archivist_runs WHERE user_id=$1 AND run_date=$2)",
        tokyo_user,
        date(2026, 11, 4),
    )
    assert not await conn.fetchval(
        "SELECT EXISTS(SELECT 1 FROM archivist_runs WHERE user_id=$1 AND run_date=$2)",
        moscow_user,
        date(2026, 11, 4),
    )

    # 2) At 2026-11-03 23:30 UTC:
    #    - Tokyo is 2026-11-04 08:30 (already processed for 2026-11-04).
    #    - Moscow is 2026-11-04 02:30 (before 03:00 Moscow time!).
    await scheduler.run_archivist_cycle(runtime, now=datetime(2026, 11, 3, 23, 30, tzinfo=timezone.utc))
    assert len(runtime.genai_client.requests) == 1
    assert not await conn.fetchval(
        "SELECT EXISTS(SELECT 1 FROM archivist_runs WHERE user_id=$1 AND run_date=$2)",
        moscow_user,
        date(2026, 11, 4),
    )

    # 3) At 2026-11-04 00:05 UTC:
    #    - Moscow reaches 2026-11-04 03:05 (now due for 2026-11-04!).
    await scheduler.run_archivist_cycle(runtime, now=datetime(2026, 11, 4, 0, 5, tzinfo=timezone.utc))
    assert len(runtime.genai_client.requests) == 2
    moscow_digest = json.loads(runtime.genai_client.requests[1]["input"])
    assert moscow_digest["episodic_events"][0]["at"].endswith("+03:00")
    assert await conn.fetchval(
        "SELECT EXISTS(SELECT 1 FROM archivist_runs WHERE user_id=$1 AND run_date=$2)",
        moscow_user,
        date(2026, 11, 4),
    )
