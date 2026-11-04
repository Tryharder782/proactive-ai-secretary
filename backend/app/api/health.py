"""Public readiness probe; never calls Gemini or exposes connection diagnostics."""

import asyncio

import asyncpg
from fastapi import APIRouter, Depends
from fastapi.responses import JSONResponse

from app.runtime import get_db

router = APIRouter()


@router.get("/healthz")
async def healthz(pool: asyncpg.Pool = Depends(get_db)) -> JSONResponse:
    try:
        async with asyncio.timeout(3), pool.acquire() as conn:
            if await conn.fetchval("SELECT 1") != 1:
                raise RuntimeError("Database readiness check failed")
    except Exception:
        return JSONResponse({"status": "unavailable"}, status_code=503)
    return JSONResponse({"status": "ok"})
