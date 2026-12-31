"""Applies this service's own schema on startup. The SQL is written idempotently (CREATE TABLE/INDEX
IF NOT EXISTS) rather than pulling in a migration framework for a single table."""

from pathlib import Path

import asyncpg

_MIGRATIONS_DIR = Path(__file__).resolve().parent.parent / "migrations"


async def apply(pool: asyncpg.Pool) -> None:
    for sql_file in sorted(_MIGRATIONS_DIR.glob("*.sql")):
        sql = sql_file.read_text(encoding="utf-8")
        async with pool.acquire() as conn:
            await conn.execute(sql)
