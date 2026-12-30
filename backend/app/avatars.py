"""Profilbilder: angenommen und ausgeliefert werden nur echte Bilder.

Der Typ kommt aus dem Inhalt, nie aus Angaben des Clients. Sonst ließe sich
eine HTML-Seite hochladen, die auf der eigenen Adresse Skripte ausführt.
"""
from __future__ import annotations

import base64
import binascii
import os
from pathlib import Path

from fastapi import HTTPException
from fastapi.responses import Response

MAX_BYTES = 15_000_000
_MEDIA_TYPES = {
    "png": "image/png", "jpg": "image/jpeg", "gif": "image/gif",
    "webp": "image/webp", "bmp": "image/bmp", "heic": "image/heic",
}


def _dir() -> Path:
    return Path(os.environ.get("DATA_DIR", "data")) / "avatars"


def _detect(data: bytes) -> str | None:
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        return "png"
    if data.startswith(b"\xff\xd8\xff"):
        return "jpg"
    if data.startswith((b"GIF87a", b"GIF89a")):
        return "gif"
    if data.startswith(b"RIFF") and data[8:12] == b"WEBP":
        return "webp"
    if data.startswith(b"BM"):
        return "bmp"
    if data[4:8] == b"ftyp" and data[8:12] in (b"heic", b"heix", b"heif", b"mif1"):
        return "heic"
    return None


def save(user_id: str, encoded: object) -> str:
    """Speichert das Bild und liefert den Dateinamen."""
    if not isinstance(encoded, str) or len(encoded) > MAX_BYTES * 4 // 3 + 4:
        raise HTTPException(status_code=413, detail="Bild fehlt oder ist zu groß (max. 15 MB)")
    try:
        data = base64.b64decode(encoded, validate=True)
    except (binascii.Error, ValueError):
        raise HTTPException(status_code=400, detail="Bild ist beschädigt")
    ext = _detect(data)
    if ext is None:
        raise HTTPException(status_code=400, detail="Das ist kein unterstütztes Bild")
    directory = _dir()
    directory.mkdir(parents=True, exist_ok=True)
    for old in directory.glob(f"{user_id}.*"):
        old.unlink()
    filename = f"{user_id}.{ext}"
    (directory / filename).write_bytes(data)
    return filename


def response(filename: str | None) -> Response:
    """Antwort für /avatars/{id}. Auch früher gespeicherte Dateien werden nur
    ausgeliefert, wenn ihr Inhalt ein Bild ist."""
    path = _dir() / filename if filename else None
    if path is None or not path.is_file() or path.stat().st_size > MAX_BYTES:
        raise HTTPException(status_code=404, detail="kein profilbild")
    data = path.read_bytes()
    ext = _detect(data)
    if ext is None:
        raise HTTPException(status_code=404, detail="kein profilbild")
    return Response(data, media_type=_MEDIA_TYPES[ext], headers={
        "X-Content-Type-Options": "nosniff",
        "Content-Security-Policy": "default-src 'none'; sandbox",
    })
