"""Small SQLite persistence layer.

Only bearer-token hashes and an encrypted Roborock session blob are stored.
Nothing in this module logs or returns secret material.
"""

from __future__ import annotations

import asyncio
import uuid
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import aiosqlite

SCHEMA = """
CREATE TABLE IF NOT EXISTS installations (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    created_at TEXT NOT NULL,
    last_seen_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS roborock_session (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    payload BLOB NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS room_names (
    device_duid TEXT NOT NULL,
    segment_id INTEGER NOT NULL,
    name TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    PRIMARY KEY (device_duid, segment_id)
);
"""


def _now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


class Database:
    def __init__(self, path: Path) -> None:
        self._path = path
        self._connection: aiosqlite.Connection | None = None
        self._lock = asyncio.Lock()

    async def connect(self) -> None:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        self._connection = await aiosqlite.connect(self._path)
        self._connection.row_factory = aiosqlite.Row
        await self._connection.execute("PRAGMA journal_mode=WAL")
        await self._connection.execute("PRAGMA foreign_keys=ON")
        await self._connection.executescript(SCHEMA)
        await self._connection.commit()

    async def close(self) -> None:
        if self._connection is not None:
            await self._connection.close()
            self._connection = None

    def _require_connection(self) -> aiosqlite.Connection:
        if self._connection is None:
            raise RuntimeError("Database is not connected")
        return self._connection

    async def count_installations(self) -> int:
        async with self._lock:
            conn = self._require_connection()
            cursor = await conn.execute("SELECT COUNT(*) AS n FROM installations")
            row = await cursor.fetchone()
            return int(row["n"])

    async def create_installation(self, name: str, token_hash: str) -> str:
        installation_id = str(uuid.uuid4())
        now = _now()
        async with self._lock:
            conn = self._require_connection()
            await conn.execute(
                "INSERT INTO installations (id, name, token_hash, created_at, last_seen_at) "
                "VALUES (?, ?, ?, ?, ?)",
                (installation_id, name, token_hash, now, now),
            )
            await conn.commit()
        return installation_id

    async def find_installation(self, token_hash: str) -> dict[str, Any] | None:
        async with self._lock:
            conn = self._require_connection()
            cursor = await conn.execute(
                "SELECT id, name, created_at, last_seen_at FROM installations WHERE token_hash = ?",
                (token_hash,),
            )
            row = await cursor.fetchone()
            if row is None:
                return None
            await conn.execute(
                "UPDATE installations SET last_seen_at = ? WHERE id = ?",
                (_now(), row["id"]),
            )
            await conn.commit()
            return dict(row)

    async def delete_installation(self, installation_id: str) -> None:
        async with self._lock:
            conn = self._require_connection()
            await conn.execute("DELETE FROM installations WHERE id = ?", (installation_id,))
            await conn.commit()

    async def save_session(self, payload: bytes) -> None:
        async with self._lock:
            conn = self._require_connection()
            await conn.execute(
                "INSERT INTO roborock_session (id, payload, updated_at) VALUES (1, ?, ?) "
                "ON CONFLICT(id) DO UPDATE SET payload = excluded.payload, updated_at = excluded.updated_at",
                (payload, _now()),
            )
            await conn.commit()

    async def load_session(self) -> bytes | None:
        async with self._lock:
            conn = self._require_connection()
            cursor = await conn.execute("SELECT payload FROM roborock_session WHERE id = 1")
            row = await cursor.fetchone()
            return bytes(row["payload"]) if row is not None else None

    async def delete_session(self) -> None:
        async with self._lock:
            conn = self._require_connection()
            await conn.execute("DELETE FROM roborock_session WHERE id = 1")
            await conn.commit()

    async def get_room_names(self, device_duid: str) -> dict[int, str]:
        async with self._lock:
            conn = self._require_connection()
            cursor = await conn.execute(
                "SELECT segment_id, name FROM room_names WHERE device_duid = ?",
                (device_duid,),
            )
            rows = await cursor.fetchall()
            return {int(row["segment_id"]): str(row["name"]) for row in rows}

    async def set_room_name(self, device_duid: str, segment_id: int, name: str) -> None:
        async with self._lock:
            conn = self._require_connection()
            await conn.execute(
                "INSERT INTO room_names (device_duid, segment_id, name, updated_at) VALUES (?, ?, ?, ?) "
                "ON CONFLICT(device_duid, segment_id) DO UPDATE SET name = excluded.name, "
                "updated_at = excluded.updated_at",
                (device_duid, segment_id, name, _now()),
            )
            await conn.commit()

    async def delete_room_names(self) -> None:
        async with self._lock:
            conn = self._require_connection()
            await conn.execute("DELETE FROM room_names")
            await conn.commit()
