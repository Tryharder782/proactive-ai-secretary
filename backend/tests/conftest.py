"""Shared disposable PostgreSQL fixtures; tests never need a Gemini API key."""

import os
from collections.abc import AsyncIterator
from uuid import uuid4

import asyncpg
import pytest
import pytest_asyncio

from app.db.migrate import apply_migrations
from app.db.pool import init_connection
from app.db.repository import MemoryRepository


@pytest_asyncio.fixture
async def database() -> AsyncIterator[tuple[asyncpg.Connection, str]]:
    dsn = os.environ.get("TEST_DATABASE_URL")
    if not dsn:
        pytest.skip("Set TEST_DATABASE_URL to a disposable-capable PostgreSQL + pgvector server")
    admin = await asyncpg.connect(dsn)
    name = "as_test_" + uuid4().hex
    created, conn = False, None
    try:
        await admin.execute(f'CREATE DATABASE "{name}"')
        created = True
        conn = await asyncpg.connect(dsn, database=name)
        yield conn, name
    finally:
        try:
            if conn is not None:
                await conn.close()
            # Only the unique database created by this fixture can be removed.
            if created:
                await admin.execute(f'DROP DATABASE "{name}" WITH (FORCE)')
        finally:
            await admin.close()


@pytest_asyncio.fixture
async def database_repo(
    database: tuple[asyncpg.Connection, str],
) -> AsyncIterator[tuple[MemoryRepository, asyncpg.Connection]]:
    conn, name = database
    await apply_migrations(conn)
    await init_connection(conn)
    pool = await asyncpg.create_pool(
        os.environ["TEST_DATABASE_URL"], database=name, min_size=1, max_size=4, init=init_connection
    )
    try:
        yield MemoryRepository(pool), conn
    finally:
        await pool.close()
