"""/api/v1: Aufgaben, Gewohnheiten, Zufriedenheit und Notizen für Programme.

Schreibt in dieselben Tabellen wie der Sync; die Apps bekommen Änderungen dadurch
beim nächsten Abgleich. Löschen ist absichtlich nicht vorgesehen.
"""
from __future__ import annotations

import json
import time
import uuid
from datetime import date, datetime
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import BaseModel, ConfigDict, Field

from . import apikeys, db, periods
from .event_bus import event_bus
from .sync import _insert_row, _update_row

router = APIRouter(prefix="/api/v1", tags=["api"])
bearer = HTTPBearer()

MAX_TEXT = 100_000


def reader(creds: HTTPAuthorizationCredentials = Depends(bearer)) -> str:
    return apikeys.resolve(creds.credentials)[0]


def writer(creds: HTTPAuthorizationCredentials = Depends(bearer)) -> str:
    user_id, can_write = apikeys.resolve(creds.credentials)
    if not can_write:
        raise HTTPException(status_code=403, detail="Dieser Schlüssel darf nur lesen")
    return user_id


# --- Helfer ---

def _now() -> int:
    return int(time.time() * 1000)


def _iso(value: int | None) -> str | None:
    return None if value is None else periods.local(value).strftime("%Y-%m-%dT%H:%M")


def _parse_time(value: str) -> int:
    try:
        return periods.millis(datetime.fromisoformat(value))
    except ValueError:
        raise HTTPException(status_code=422, detail=f"Kein Datum: {value} (erwartet 2026-01-31T18:00)")


def _rows(conn, table: str, user_id: str, where: str = "", args: tuple = (), order: str = "createdAt") -> list[dict]:
    query = f"SELECT * FROM {table} WHERE userId = ? AND deletedAt IS NULL {where} ORDER BY {order}"
    return [dict(r) for r in conn.execute(query, (user_id, *args)).fetchall()]


def _one(conn, table: str, user_id: str, row_id: str) -> dict:
    found = _rows(conn, table, user_id, "AND id = ?", (row_id,), order="id")
    if not found:
        raise HTTPException(status_code=404, detail="Nicht gefunden")
    return found[0]


def _next_position(conn, table: str, user_id: str, where: str = "", args: tuple = ()) -> int:
    row = conn.execute(
        f"SELECT MAX(position) AS p FROM {table} WHERE userId = ? {where}", (user_id, *args)
    ).fetchone()
    return (row["p"] or 0) + 1


def _changed(user_id: str) -> None:
    """Offene Apps sollen gleich abgleichen."""
    event_bus.publish(user_id, except_client_id="")


class Body(BaseModel):
    # Vertippte Feldnamen sollen auffallen statt still verschluckt zu werden.
    model_config = ConfigDict(extra="forbid")


@router.get("/me")
def me(creds: HTTPAuthorizationCredentials = Depends(bearer)) -> dict:
    user_id, can_write = apikeys.resolve(creds.credentials)
    with db.db() as conn:
        user = conn.execute("SELECT username FROM users WHERE id = ?", (user_id,)).fetchone()
    return {"username": user["username"], "can_write": can_write,
            "now": _iso(_now()), "timezone": str(periods.TZ)}


# --- Aufgaben ---

def _todo(row: dict) -> dict:
    return {"id": row["id"], "title": row["title"], "notes": row["notes"], "due": _iso(row["dueAt"]),
            "repeat": row["recurrence"], "done": row["completedAt"] is not None,
            "completed": _iso(row["completedAt"])}


class NewTodo(Body):
    title: str = Field(min_length=1, max_length=500)
    notes: str = Field(default="", max_length=MAX_TEXT)
    due: str | None = None
    repeat: str | None = Field(default=None, max_length=300)


class TodoChange(Body):
    title: str | None = Field(default=None, min_length=1, max_length=500)
    notes: str | None = Field(default=None, max_length=MAX_TEXT)
    due: str | None = None      # "" entfernt die Fälligkeit
    repeat: str | None = None   # "" entfernt die Wiederholung
    done: bool | None = None


def _rule(value: str) -> str:
    rule = value.strip().removeprefix("RRULE:")
    try:
        periods.check_rule(rule)
    except (ValueError, KeyError):
        raise HTTPException(status_code=422, detail=f"Keine gültige RRULE: {value}")
    return rule


def _new_todo_row(user_id: str, title: str, notes: str, due: int | None, repeat: str | None,
                  log: int = 1, style: int = 0) -> dict:
    now = _now()
    return {"id": str(uuid.uuid4()), "userId": user_id, "title": title.strip(), "notes": notes.strip(),
            "dueAt": due, "recurrence": repeat, "completedAt": None, "createdAt": now, "updatedAt": now,
            "deletedAt": None, "logToHistory": log, "notificationStyle": style}


@router.get("/todos")
def list_todos(status: Literal["open", "done", "all"] = "open", user_id: str = Depends(reader)) -> list[dict]:
    where = {"open": "AND completedAt IS NULL", "done": "AND completedAt IS NOT NULL", "all": ""}[status]
    with db.db() as conn:
        rows = _rows(conn, "todos", user_id, where)
    return [_todo(r) for r in rows]


@router.post("/todos", status_code=201)
def create_todo(body: NewTodo, user_id: str = Depends(writer)) -> dict:
    due = _parse_time(body.due) if body.due else None
    repeat = _rule(body.repeat) if body.repeat else None
    row = _new_todo_row(user_id, body.title, body.notes, due, repeat)
    with db.db() as conn:
        _insert_row(conn, "todos", row)
    _changed(user_id)
    return _todo(row)


@router.patch("/todos/{todo_id}")
def change_todo(todo_id: str, body: TodoChange, user_id: str = Depends(writer)) -> dict:
    now = _now()
    follow_up = None
    with db.db() as conn:
        row = _one(conn, "todos", user_id, todo_id)
        if body.title is not None:
            row["title"] = body.title.strip()
        if body.notes is not None:
            row["notes"] = body.notes.strip()
        if body.due is not None:
            row["dueAt"] = _parse_time(body.due) if body.due else None
        if body.repeat is not None:
            row["recurrence"] = _rule(body.repeat) if body.repeat else None
        if body.done is True and row["completedAt"] is None:
            # Wie in der App: ohne Verlauf verschwindet die Aufgabe, mit
            # Wiederholung entsteht die nächste.
            row["completedAt"] = now
            if not row["logToHistory"]:
                row["deletedAt"] = now
            following = row["recurrence"] and periods.follow_up(row["recurrence"], row["dueAt"], now)
            next_id = periods.follow_up_id(todo_id)
            if following and not conn.execute("SELECT 1 FROM todos WHERE id = ?", (next_id,)).fetchone():
                due, rule = following
                follow_up = _new_todo_row(user_id, row["title"], row["notes"], due, rule,
                                          row["logToHistory"], row["notificationStyle"])
                follow_up["id"] = next_id
                _insert_row(conn, "todos", follow_up)
        elif body.done is False:
            row["completedAt"] = None
        row["updatedAt"] = now
        _update_row(conn, "todos", row)
    _changed(user_id)
    result = _todo(row)
    if follow_up:
        result["next"] = _todo(follow_up)
    return result


# --- Gewohnheiten und Zufriedenheit ---

CADENCES = {"day": "DAY", "week": "WEEK", "month": "MONTH", "year": "YEAR", "days": "NDAYS"}
CADENCE_NAMES = {v: k for k, v in CADENCES.items()}


def _habit(conn, row: dict) -> dict:
    out = {"id": row["id"], "title": row["title"], "notes": row["notes"]}
    if row["type"] == "SATISFACTION":
        return {**out, "kind": "satisfaction", "rating": row["currentRating"] or 0}
    start = periods.period_start(row, _now())
    count = conn.execute(
        "SELECT COUNT(*) AS c FROM habit_logs WHERE habitId = ? AND deletedAt IS NULL AND timestamp >= ?",
        (row["id"], start),
    ).fetchone()["c"]
    return {**out, "kind": "habit", "period": CADENCE_NAMES[row["cadenceType"]], "every": row["interval"],
            "goal": row["goalCount"], "count": count, "period_start": _iso(start)}


class NewHabit(Body):
    title: str = Field(min_length=1, max_length=500)
    notes: str = Field(default="", max_length=MAX_TEXT)
    kind: Literal["habit", "satisfaction"] = "habit"
    period: Literal["day", "week", "month", "year", "days"] = "day"
    every: int = Field(default=1, ge=1, le=365)
    goal: int = Field(default=1, ge=1, le=1000)
    rating: int = Field(default=5, ge=0, le=10)
    start: date | None = None


class HabitChange(Body):
    title: str | None = Field(default=None, min_length=1, max_length=500)
    notes: str | None = Field(default=None, max_length=MAX_TEXT)
    every: int | None = Field(default=None, ge=1, le=365)
    goal: int | None = Field(default=None, ge=1, le=1000)
    rating: int | None = Field(default=None, ge=0, le=10)


class LogEntry(Body):
    note: str = Field(default="", max_length=2000)


@router.get("/habits")
def list_habits(user_id: str = Depends(reader)) -> list[dict]:
    with db.db() as conn:
        return [_habit(conn, r) for r in _rows(conn, "habits", user_id, order="position, createdAt")]


@router.post("/habits", status_code=201)
def create_habit(body: NewHabit, user_id: str = Depends(writer)) -> dict:
    now = _now()
    first = body.start
    if first is None:
        # Ohne Angabe beginnen Wochen montags, Monate am 1. und Jahre im Januar.
        today = periods.local(now).date()
        first = today
        if body.period == "week":
            first = date.fromordinal(today.toordinal() - today.weekday())
        elif body.period == "month":
            first = today.replace(day=1)
        elif body.period == "year":
            first = today.replace(month=1, day=1)
    cadence = CADENCES[body.period]
    satisfaction = body.kind == "satisfaction"
    with db.db() as conn:
        row = {
            "id": str(uuid.uuid4()), "userId": user_id, "title": body.title.strip(), "notes": body.notes,
            "cadenceType": cadence, "interval": body.every,
            "resetWeekday": (first.weekday() + 1) % 7 + 1 if cadence == "WEEK" else None,
            "resetAnchorDay": first.day if cadence in ("MONTH", "YEAR") else None,
            "resetAnchorMonth": first.month if cadence == "YEAR" else None,
            "goalCount": body.goal, "startDate": periods.start_of(first), "logToHistory": 1,
            "lastLoggedPeriodStart": None, "type": "SATISFACTION" if satisfaction else "HABIT",
            "currentRating": body.rating if satisfaction else None,
            "position": _next_position(conn, "habits", user_id),
            "createdAt": now, "updatedAt": now, "deletedAt": None,
        }
        _insert_row(conn, "habits", row)
        result = _habit(conn, row)
    _changed(user_id)
    return result


def _cadence_label(row: dict) -> str:
    goal = row["goalCount"]
    if row["cadenceType"] == "NDAYS":
        return f"{goal}x alle {row['interval']} Tage"
    per = {"DAY": "Tag", "WEEK": "Woche", "MONTH": "Monat", "YEAR": "Jahr"}[row["cadenceType"]]
    return f"{goal}x pro {per}"


@router.patch("/habits/{habit_id}")
def change_habit(habit_id: str, body: HabitChange, user_id: str = Depends(writer)) -> dict:
    now = _now()
    with db.db() as conn:
        row = _one(conn, "habits", user_id, habit_id)
        if body.title is not None:
            row["title"] = body.title.strip()
        if body.notes is not None:
            row["notes"] = body.notes
        if body.every is not None:
            row["interval"] = body.every
        if body.goal is not None:
            row["goalCount"] = body.goal
        if body.rating is not None:
            if row["type"] != "SATISFACTION":
                raise HTTPException(status_code=400, detail="Nur Zufriedenheit hat eine Bewertung")
            old = row["currentRating"] or 0
            if body.rating != old:
                row["currentRating"] = body.rating
                if row["logToHistory"]:
                    _insert_row(conn, "habit_history", {
                        "id": str(uuid.uuid4()), "userId": user_id, "habitId": habit_id, "title": row["title"],
                        "cadenceLabel": _cadence_label(row), "periodStart": now, "count": old,
                        "goal": body.rating, "newRating": body.rating, "loggedAt": now,
                        "updatedAt": now, "deletedAt": None,
                    })
        row["updatedAt"] = now
        _update_row(conn, "habits", row)
        result = _habit(conn, row)
    _changed(user_id)
    return result


def _countable(conn, user_id: str, habit_id: str) -> dict:
    row = _one(conn, "habits", user_id, habit_id)
    if row["type"] != "HABIT":
        raise HTTPException(status_code=400, detail="Zufriedenheit wird bewertet, nicht abgehakt")
    return row


@router.post("/habits/{habit_id}/log", status_code=201)
def log_habit(habit_id: str, body: LogEntry | None = None, user_id: str = Depends(writer)) -> dict:
    now = _now()
    with db.db() as conn:
        row = _countable(conn, user_id, habit_id)
        _insert_row(conn, "habit_logs", {
            "id": str(uuid.uuid4()), "userId": user_id, "habitId": habit_id, "timestamp": now,
            "note": body.note if body else "", "updatedAt": now, "deletedAt": None,
        })
        result = _habit(conn, row)
    _changed(user_id)
    return result


@router.post("/habits/{habit_id}/undo")
def undo_habit(habit_id: str, user_id: str = Depends(writer)) -> dict:
    now = _now()
    with db.db() as conn:
        row = _countable(conn, user_id, habit_id)
        latest = conn.execute(
            "SELECT id FROM habit_logs WHERE habitId = ? AND deletedAt IS NULL AND timestamp >= ? "
            "ORDER BY timestamp DESC LIMIT 1",
            (habit_id, periods.period_start(row, now)),
        ).fetchone()
        if latest is None:
            raise HTTPException(status_code=400, detail="In dieser Periode gibt es nichts zurückzunehmen")
        _update_row(conn, "habit_logs", {"id": latest["id"], "deletedAt": now, "updatedAt": now})
        result = _habit(conn, row)
    _changed(user_id)
    return result


@router.get("/habits/{habit_id}/history")
def habit_history(habit_id: str, limit: int = 50, user_id: str = Depends(reader)) -> list[dict]:
    with db.db() as conn:
        _one(conn, "habits", user_id, habit_id)
        rows = _rows(conn, "habit_history", user_id, "AND habitId = ?", (habit_id,), order="loggedAt DESC")
    out = []
    for r in rows[: max(1, min(limit, 500))]:
        if r["newRating"] is not None:
            out.append({"at": _iso(r["loggedAt"]), "rating_before": r["count"], "rating": r["newRating"]})
        else:
            out.append({"period_start": _iso(r["periodStart"]), "count": r["count"], "goal": r["goal"]})
    return out


# --- Notizen ---

def _text(body: str) -> str:
    """Alte Notizen liegen als Block-JSON vor; neue sind schlicht Text."""
    stripped = body.strip()
    if stripped in ("", "[]", "{}"):
        return ""
    if not stripped.startswith("{"):
        return body
    try:
        lines = []
        for block in json.loads(stripped)["blocks"]:
            if block["kind"] == "paragraph":
                lines.append("".join(s["text"] for s in block["segments"]))
            elif block["kind"] == "list":
                for number, item in enumerate(block["items"], 1):
                    prefix = {"ordered": f"{number}. ", "bullet": "- ", "arrow": "→ ",
                              "checkbox": "[x] " if item.get("checked") else "[ ] "}[block["type"]]
                    lines.append(prefix + "".join(s["text"] for s in item["segments"]))
        return "\n".join(lines)
    except (ValueError, KeyError, TypeError):
        return body


def _note(row: dict) -> dict:
    return {"id": row["id"], "title": row["title"], "kind": "chat" if row["type"] == "CHAT" else "note",
            "folder_id": row["folderId"], "updated": _iso(row["updatedAt"])}


def _full_note(conn, user_id: str, row: dict) -> dict:
    if row["type"] != "CHAT":
        return {**_note(row), "text": _text(row["bodyJson"])}
    messages = _rows(conn, "chat_messages", user_id, "AND noteId = ?", (row["id"],), order="position, createdAt")
    return {**_note(row), "messages": [
        {"id": m["id"], "at": _iso(m["createdAt"]), "text": m["text"]} for m in messages
    ]}


class NewNote(Body):
    title: str = Field(min_length=1, max_length=500)
    text: str = Field(default="", max_length=MAX_TEXT)
    folder_id: str | None = None
    kind: Literal["note", "chat"] = "note"


class NoteChange(Body):
    title: str | None = Field(default=None, min_length=1, max_length=500)
    text: str | None = Field(default=None, max_length=MAX_TEXT)
    append: str | None = Field(default=None, max_length=MAX_TEXT)
    folder_id: str | None = None   # "" = oberste Ebene


class Message(Body):
    text: str = Field(min_length=1, max_length=MAX_TEXT)


@router.get("/folders")
def list_folders(user_id: str = Depends(reader)) -> list[dict]:
    with db.db() as conn:
        return [{"id": r["id"], "name": r["name"], "parent_id": r["parentId"]}
                for r in _rows(conn, "folders", user_id, order="name")]


@router.get("/notes")
def list_notes(query: str = "", user_id: str = Depends(reader)) -> list[dict]:
    needle = query.strip().casefold()
    with db.db() as conn:
        rows = _rows(conn, "notes", user_id, order="updatedAt DESC")
        if needle:
            said = {m["noteId"] for m in _rows(conn, "chat_messages", user_id)
                    if needle in m["text"].casefold()}
            rows = [r for r in rows if needle in r["title"].casefold()
                    or needle in _text(r["bodyJson"]).casefold() or r["id"] in said]
    return [_note(r) for r in rows]


@router.get("/notes/{note_id}")
def read_note(note_id: str, user_id: str = Depends(reader)) -> dict:
    with db.db() as conn:
        return _full_note(conn, user_id, _one(conn, "notes", user_id, note_id))


def _add_message(conn, user_id: str, note_id: str, text: str) -> None:
    now = _now()
    _insert_row(conn, "chat_messages", {
        "id": str(uuid.uuid4()), "userId": user_id, "noteId": note_id, "text": text, "createdAt": now,
        "updatedAt": now, "deletedAt": None,
        "position": _next_position(conn, "chat_messages", user_id, "AND noteId = ?", (note_id,)),
        "quotedMessageId": None,
    })


@router.post("/notes", status_code=201)
def create_note(body: NewNote, user_id: str = Depends(writer)) -> dict:
    now = _now()
    chat = body.kind == "chat"
    with db.db() as conn:
        if body.folder_id:
            _one(conn, "folders", user_id, body.folder_id)
        row = {
            "id": str(uuid.uuid4()), "userId": user_id, "folderId": body.folder_id or None,
            "type": "CHAT" if chat else "NOTE", "title": body.title.strip(),
            "bodyJson": "[]" if chat or not body.text else body.text,
            "createdAt": now, "updatedAt": now, "deletedAt": None,
            "position": _next_position(conn, "notes", user_id, "AND folderId IS ?", (body.folder_id or None,)),
        }
        _insert_row(conn, "notes", row)
        if chat and body.text:
            _add_message(conn, user_id, row["id"], body.text)
        result = _full_note(conn, user_id, row)
    _changed(user_id)
    return result


@router.patch("/notes/{note_id}")
def change_note(note_id: str, body: NoteChange, user_id: str = Depends(writer)) -> dict:
    with db.db() as conn:
        row = _one(conn, "notes", user_id, note_id)
        if row["type"] == "CHAT" and (body.text is not None or body.append is not None):
            raise HTTPException(status_code=400, detail="Chat-Notiz: Nachrichten über /messages anhängen")
        if body.title is not None:
            row["title"] = body.title.strip()
        if body.text is not None:
            row["bodyJson"] = body.text or "[]"
        if body.append:
            old = _text(row["bodyJson"]).rstrip("\n")
            row["bodyJson"] = f"{old}\n{body.append}" if old else body.append
        if body.folder_id is not None:
            if body.folder_id:
                _one(conn, "folders", user_id, body.folder_id)
            row["folderId"] = body.folder_id or None
        row["updatedAt"] = _now()
        _update_row(conn, "notes", row)
        result = _full_note(conn, user_id, row)
    _changed(user_id)
    return result


@router.post("/notes/{note_id}/messages", status_code=201)
def add_message(note_id: str, body: Message, user_id: str = Depends(writer)) -> dict:
    with db.db() as conn:
        row = _one(conn, "notes", user_id, note_id)
        if row["type"] != "CHAT":
            raise HTTPException(status_code=400, detail="Keine Chat-Notiz")
        _add_message(conn, user_id, note_id, body.text)
        row["updatedAt"] = _now()
        _update_row(conn, "notes", row)
        result = _full_note(conn, user_id, row)
    _changed(user_id)
    return result
