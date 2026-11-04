"""Transactional append-only migrations: python -m app.db.migrate [--baseline]."""

import argparse
import asyncio
import hashlib
import re
from pathlib import Path

import asyncpg

from app.config import Settings

MIGRATIONS_DIR = Path(__file__).resolve().parents[2] / "migrations"
MIGRATION_LOCK = 92470103
LEGACY_TABLES = ("user_persona_state", "tasks_state_machine", "study_materials_registry", "episodic_logs")


def migration_files(directory: Path) -> list[Path]:
    files = sorted(directory.glob("*.sql"))
    versions: set[str] = set()
    for path in files:
        match = re.fullmatch(r"(\d{3})_[a-z0-9_]+\.sql", path.name)
        if not match or match[1] in versions:
            raise ValueError(f"Invalid or duplicate migration number: {path.name}")
        versions.add(match[1])
    if not files:
        raise ValueError("No SQL migrations found")
    return files


def checksum(path: Path) -> str:
    # Universal-newline decoding makes applied checksums stable across Windows/Linux checkouts.
    return hashlib.sha256(path.read_text(encoding="utf-8").encode("utf-8")).hexdigest()


async def apply_migrations(
    conn: asyncpg.Connection,
    directory: Path = MIGRATIONS_DIR,
    *,
    baseline: bool = False,
) -> list[str]:
    files = migration_files(directory)
    applied: list[str] = []
    async with conn.transaction():
        await conn.execute("SELECT pg_advisory_xact_lock($1)", MIGRATION_LOCK)
        await conn.execute("""
            CREATE TABLE IF NOT EXISTS schema_migrations (
                filename TEXT PRIMARY KEY,
                checksum TEXT NOT NULL,
                applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
        """)
        rows = await conn.fetch("SELECT filename, checksum FROM schema_migrations ORDER BY filename")
        recorded = {row["filename"]: row["checksum"] for row in rows}
        available = {path.name: path for path in files}
        for name, digest in recorded.items():
            if name not in available or checksum(available[name]) != digest:
                raise ValueError(f"Applied migration changed or missing: {name}")

        if not recorded:
            existing = [name for name in LEGACY_TABLES if await conn.fetchval("SELECT to_regclass($1)", name)]
            if existing:
                if not baseline:
                    raise ValueError("Untracked legacy schema found; review it and run with --baseline")
                valid = len(existing) == len(LEGACY_TABLES)
                for name in ("task_category", "task_status", "escalation_level", "vector"):
                    valid = bool(await conn.fetchval("SELECT to_regtype($1)", name)) and valid
                if not valid:
                    raise ValueError("Legacy baseline is incomplete; refusing to adopt it")
                for signature in (
                    "get_active_tasks_slice(uuid,timestamp with time zone)",
                    "search_episodic_memory(uuid,vector,integer,double precision)",
                    "trigger_set_timestamp()",
                ):
                    valid = bool(await conn.fetchval("SELECT to_regprocedure($1)", signature)) and valid
                if not valid or files[0].name != "001_init_schema.sql":
                    raise ValueError("Legacy baseline is incomplete; refusing to adopt it")
                await conn.execute(
                    "INSERT INTO schema_migrations (filename, checksum) VALUES ($1, $2)",
                    files[0].name,
                    checksum(files[0]),
                )
                recorded[files[0].name] = checksum(files[0])
                applied.append(f"baseline: {files[0].name}")

        last_version = max(recorded, default="")[:3]
        for path in files:
            if path.name in recorded:
                continue
            if last_version and path.name[:3] <= last_version:
                raise ValueError(f"Migration is not append-only: {path.name}")
            await conn.execute(path.read_text(encoding="utf-8"))
            await conn.execute(
                "INSERT INTO schema_migrations (filename, checksum) VALUES ($1, $2)", path.name, checksum(path)
            )
            applied.append(path.name)
    return applied


async def main(baseline: bool = False) -> None:
    settings = Settings()
    conn = await asyncpg.connect(settings.database_url)
    try:
        changes = await apply_migrations(conn, baseline=baseline)
        print("\n".join(changes) if changes else "Database is up to date")
    finally:
        await conn.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--baseline", action="store_true", help="Adopt a reviewed legacy 001 schema without rerunning it"
    )
    asyncio.run(main(parser.parse_args().baseline))
