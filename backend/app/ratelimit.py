"""Bremse gegen Passwort-Durchprobieren (im Speicher, ein uvicorn-Prozess).

Jeder Versuch wird VOR der bcrypt-Prüfung gezählt, damit viele gleichzeitige
Anfragen die Grenze nicht überholen. Erfolgreiche Versuche werden wieder
ausgebucht.
"""
from __future__ import annotations

import ipaddress
import threading
import time

from fastapi import HTTPException, Request

_lock = threading.Lock()
_hits: dict[str, list[float]] = {}
_LONGEST_WINDOW = 3600


def client_ip(request: Request) -> str:
    """IP des Aufrufers. Hinter dem Reverse-Proxy (private Adresse) zählt der
    letzte X-Forwarded-For-Eintrag: den hängt der Proxy selbst an, ein
    Aufrufer aus dem Internet kann ihn also nicht fälschen."""
    peer = request.client.host if request.client else ""
    forwarded = request.headers.get("x-forwarded-for", "")
    try:
        if forwarded and ipaddress.ip_address(peer).is_private:
            return forwarded.split(",")[-1].strip()
    except ValueError:
        pass
    return peer


def reserve(*limits: tuple[str, int, int]) -> float:
    """Zählt einen Versuch in allen (key, max, fenster_sekunden).
    Wirft 429, wenn eine Grenze erreicht ist. Liefert die Marke für [release]."""
    now = time.monotonic()
    with _lock:
        if len(_hits) > 10_000:  # alte Einträge wegräumen
            for key in [k for k, v in _hits.items() if now - v[-1] > _LONGEST_WINDOW]:
                del _hits[key]
        for key, maximum, window in limits:
            recent = [t for t in _hits.get(key, []) if now - t < window]
            _hits[key] = recent
            if len(recent) >= maximum:
                wait = int(window - (now - recent[0])) + 1
                raise HTTPException(
                    status_code=429,
                    detail=f"Zu viele Versuche. Bitte in {(wait + 59) // 60} Minuten erneut probieren.",
                    headers={"Retry-After": str(wait)},
                )
        for key, _, _ in limits:
            _hits[key].append(now)
    return now


def release(mark: float, *keys: str) -> None:
    """Bucht einen erfolgreichen Versuch wieder aus."""
    with _lock:
        for key in keys:
            if mark in _hits.get(key, []):
                _hits[key].remove(mark)


def clear(key: str) -> None:
    with _lock:
        _hits.pop(key, None)
