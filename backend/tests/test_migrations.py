"""B-09 migration/codec checks; real DB cases use disposable databases, never Gemini."""

import asyncio
import json
import os
from pathlib import Path

import asyncpg
import pytest

from app.db.migrate import MIGRATIONS_DIR, apply_migrations, checksum, migration_files
from app.db.pool import init_connection
from app.db.repository import MemoryRepository
from app.schemas.persona import UserPersonaState


def test_migration_filenames_and_line_endings(tmp_path: Path) -> None:
    path = tmp_path / "001_example.sql"
    path.write_bytes(b"SELECT 1;\r\n")
    windows_digest = checksum(path)
    path.write_bytes(b"SELECT 1;\n")
    assert checksum(path) == windows_digest
    assert migration_files(tmp_path) == [path]
    (tmp_path / "001_duplicate.sql").write_text("SELECT 2;", encoding="utf-8")
    with pytest.raises(ValueError, match="duplicate"):
        migration_files(tmp_path)


@pytest.mark.integration
async def test_fresh_migration_repeat_and_pool_vector_roundtrip(database: tuple[asyncpg.Connection, str]) -> None:
    conn, name = database
    assert await apply_migrations(conn) == [
        "001_init_schema.sql",
        "002_database_hygiene.sql",
        "003_orchestrator_sessions.sql",
        "004_archivist_runs.sql",
        "005_homework_jobs.sql",
        "006_homework_leases.sql",
        "007_study_session_recovery.sql",
        "008_user_timezones.sql",
        "009_study_materials_ingestion.sql",
        "010_typed_timers.sql",
        "011_timer_completion.sql",
        "012_owner_persona_profile.sql",
        "013_task_lifecycle_and_recurrence.sql",
        "014_recurring_schedules.sql",
        "015_task_checkin_and_anchor_identity.sql",
        "016_recurring_anchor_intervals.sql",
        "017_ideas_inbox.sql",
        "018_task_agent_notes.sql",
        "019_saved_places_and_transit.sql",
        "020_llm_usage_ledger.sql",
        "021_llm_usage_turn_details.sql",
        "022_app_usage_activity.sql",
        "023_client_diagnostic_events.sql",
        "024_finance_wallet.sql",
        "025_orchestrator_turn_memory.sql",
    ]
    assert await apply_migrations(conn) == []
    user_id = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    payload = json.loads(
        await conn.fetchval("SELECT persona_payload FROM user_persona_state WHERE user_id=$1", user_id)
    )
    UserPersonaState.model_validate(payload)
    assert payload["identity_summary"]["timezone"] == "Asia/Tokyo"
    assert "Study_style" not in payload["identity_summary"]
    assert "reviewsfor" not in payload["priority_matrix"]["study_routine"]
    pool = await asyncpg.create_pool(
        os.environ["TEST_DATABASE_URL"], database=name, min_size=1, max_size=2, init=init_connection
    )
    try:
        repo = MemoryRepository(pool)
        vector = [1.0] + [0.0] * 767
        await repo.append_episodic_log(user_id, "voice_command", "test", {}, embedding=vector)
        await repo.append_episodic_log(user_id, "voice_command", "no embedding", {})
        assert (
            await conn.fetchval("SELECT vector_dims(embedding) FROM episodic_logs WHERE embedding IS NOT NULL") == 768
        )
        matches = await repo.search_episodic_memory(user_id, vector, 3, "voice_command")
        assert len(matches) == 1
        assert matches[0]["similarity"] == pytest.approx(1.0)
        assert await conn.fetchval("SELECT count(*) FROM episodic_logs WHERE embedding IS NULL") == 1
    finally:
        await pool.close()


@pytest.mark.integration
async def test_legacy_baseline_repairs_rows_and_fix_sql_is_idempotent(database: tuple[asyncpg.Connection, str]) -> None:
    conn, _ = database
    await conn.execute((MIGRATIONS_DIR / "001_init_schema.sql").read_text(encoding="utf-8"))
    first = await conn.fetchval("INSERT INTO user_persona_state DEFAULT VALUES RETURNING user_id")
    old = json.loads(await conn.fetchval("SELECT persona_payload FROM user_persona_state WHERE user_id=$1", first))
    old["identity_summary"]["study_style"] = "Preserve customized style"
    second = await conn.fetchval(
        "INSERT INTO user_persona_state(persona_payload) VALUES($1::jsonb) RETURNING user_id", json.dumps(old)
    )
    with pytest.raises(ValueError, match="--baseline"):
        await apply_migrations(conn)
    assert await conn.fetchval("SELECT to_regclass('schema_migrations')") is None
    assert await apply_migrations(conn, baseline=True) == [
        "baseline: 001_init_schema.sql",
        "002_database_hygiene.sql",
        "003_orchestrator_sessions.sql",
        "004_archivist_runs.sql",
        "005_homework_jobs.sql",
        "006_homework_leases.sql",
        "007_study_session_recovery.sql",
        "008_user_timezones.sql",
        "009_study_materials_ingestion.sql",
        "010_typed_timers.sql",
        "011_timer_completion.sql",
        "012_owner_persona_profile.sql",
        "013_task_lifecycle_and_recurrence.sql",
        "014_recurring_schedules.sql",
        "015_task_checkin_and_anchor_identity.sql",
        "016_recurring_anchor_intervals.sql",
        "017_ideas_inbox.sql",
        "018_task_agent_notes.sql",
        "019_saved_places_and_transit.sql",
        "020_llm_usage_ledger.sql",
        "021_llm_usage_turn_details.sql",
        "022_app_usage_activity.sql",
        "023_client_diagnostic_events.sql",
        "024_finance_wallet.sql",
        "025_orchestrator_turn_memory.sql",
    ]
    for _ in range(2):
        await conn.execute((MIGRATIONS_DIR / "002_database_hygiene.sql").read_text(encoding="utf-8"))
        await conn.execute((MIGRATIONS_DIR / "008_user_timezones.sql").read_text(encoding="utf-8"))
    payload = json.loads(await conn.fetchval("SELECT persona_payload FROM user_persona_state WHERE user_id=$1", second))
    assert payload["identity_summary"]["study_style"] == "Preserve customized style"
    assert payload["identity_summary"]["timezone"] == "Asia/Tokyo"
    assert "Study_style" not in payload["identity_summary"]
    assert "reviewsfor" not in payload["priority_matrix"]["study_routine"]
    assert await conn.fetchval("SELECT count(*) FROM user_persona_state") == 2


@pytest.mark.integration
async def test_failure_rolls_back_schema_and_history(database: tuple[asyncpg.Connection, str], tmp_path: Path) -> None:
    conn, _ = database
    (tmp_path / "001_create.sql").write_text("CREATE TABLE rollback_probe (id INT);", encoding="utf-8")
    (tmp_path / "002_fail.sql").write_text("SELECT missing_column FROM rollback_probe;", encoding="utf-8")
    with pytest.raises(asyncpg.UndefinedColumnError):
        await apply_migrations(conn, tmp_path)
    assert await conn.fetchval("SELECT to_regclass('rollback_probe')") is None
    assert await conn.fetchval("SELECT to_regclass('schema_migrations')") is None


@pytest.mark.integration
async def test_changed_applied_migration_is_rejected(database: tuple[asyncpg.Connection, str], tmp_path: Path) -> None:
    conn, _ = database
    path = tmp_path / "001_create.sql"
    path.write_text("CREATE TABLE checksum_probe (id INT);", encoding="utf-8")
    await apply_migrations(conn, tmp_path)
    path.write_text("SELECT 2;", encoding="utf-8")
    with pytest.raises(ValueError, match="changed or missing"):
        await apply_migrations(conn, tmp_path)
    assert await conn.fetchval("SELECT count(*) FROM schema_migrations") == 1


@pytest.mark.integration
async def test_partial_legacy_schema_is_not_adopted(database: tuple[asyncpg.Connection, str]) -> None:
    conn, _ = database
    await conn.execute("CREATE TABLE user_persona_state (user_id UUID)")
    with pytest.raises(ValueError, match="incomplete"):
        await apply_migrations(conn, baseline=True)
    assert await conn.fetchval("SELECT to_regclass('schema_migrations')") is None


@pytest.mark.integration
async def test_concurrent_migration_runners_apply_each_file_once(database: tuple[asyncpg.Connection, str]) -> None:
    conn, name = database
    other = await asyncpg.connect(os.environ["TEST_DATABASE_URL"], database=name)
    try:
        changes = await asyncio.wait_for(asyncio.gather(apply_migrations(conn), apply_migrations(other)), timeout=10)
        assert sorted(len(result) for result in changes) == [0, 25]
        assert await conn.fetchval("SELECT count(*) FROM schema_migrations") == 25
    finally:
        await other.close()
