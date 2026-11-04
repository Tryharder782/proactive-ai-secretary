"""Connection initialization shared by application pools and database checks."""

import asyncpg
from pgvector.asyncpg import register_vector


async def init_connection(conn: asyncpg.Connection) -> None:
    """Migrations must create the vector extension before opening application pools."""
    await register_vector(conn)
