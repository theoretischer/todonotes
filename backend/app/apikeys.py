"""API-Schlüssel für Programme wie einen Assistenten.

Ein Schlüssel gilt ausschließlich für /api/v1: nicht für /sync, Konto, Admin oder
Löschen. Gespeichert wird nur sein Hash; den Schlüssel selbst gibt es genau einmal
bei der Erstellung.
"""
from __future__ import annotations

import hashlib
import secrets
import time

from fastapi import HTTPException

from . import db

PREFIX = "tn_"
MAX_KEYS = 20


def _hash(key: str) -> str:
    # Der Schlüssel ist zufällig und lang, ein langsames Hashing wie bei
    # Passwörtern braucht es deshalb nicht.
    return hashlib.sha256(key.encode()).hexdigest()


def _public(row) -> dict:
    return {
        "id": row["id"],
        "name": row["name"],
        "can_write": bool(row["can_write"]),
        "created_at": row["created_at"],
        "last_used_at": row["last_used_at"],
    }


def list_keys(user_id: str) -> list[dict]:
    with db.db() as conn:
        rows = conn.execute(
            "SELECT * FROM api_keys WHERE user_id = ? ORDER BY created_at", (user_id,)
        ).fetchall()
    return [_public(r) for r in rows]


def create_key(user_id: str, name: str, can_write: bool) -> dict:
    name = name.strip()[:60]
    if not name:
        raise HTTPException(status_code=400, detail="Name fehlt")
    key = PREFIX + secrets.token_urlsafe(32)
    key_id = secrets.token_urlsafe(12)
    now = int(time.time() * 1000)
    with db.db() as conn:
        count = conn.execute(
            "SELECT COUNT(*) AS c FROM api_keys WHERE user_id = ?", (user_id,)
        ).fetchone()["c"]
        if count >= MAX_KEYS:
            raise HTTPException(status_code=400, detail="Zu viele Schlüssel, lösche zuerst einen")
        conn.execute(
            "INSERT INTO api_keys (id, user_id, name, key_hash, can_write, created_at) "
            "VALUES (?, ?, ?, ?, ?, ?)",
            (key_id, user_id, name, _hash(key), int(can_write), now),
        )
    return {"id": key_id, "name": name, "can_write": can_write, "created_at": now,
            "last_used_at": None, "key": key}


def delete_key(user_id: str, key_id: str) -> None:
    with db.db() as conn:
        cur = conn.execute(
            "DELETE FROM api_keys WHERE id = ? AND user_id = ?", (key_id, user_id)
        )
        if cur.rowcount == 0:
            raise HTTPException(status_code=404, detail="Schlüssel nicht gefunden")


def resolve(key: str) -> tuple[str, bool]:
    """Schlüssel → (user_id, darf_schreiben), sonst 401."""
    with db.db() as conn:
        row = conn.execute(
            "SELECT id, user_id, can_write FROM api_keys WHERE key_hash = ?", (_hash(key),)
        ).fetchone()
        if row is None:
            raise HTTPException(status_code=401, detail="Ungültiger API-Schlüssel")
        conn.execute(
            "UPDATE api_keys SET last_used_at = ? WHERE id = ?",
            (int(time.time() * 1000), row["id"]),
        )
    return row["user_id"], bool(row["can_write"])
