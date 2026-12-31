# TodoNotes Backend

Minimaler Sync-Server für die TodoNotes-Android-App (und später Linux-Client).

**Stack**: Python 3.12 + FastAPI + SQLite (roh, kein ORM) + Docker.

## Schnellstart (lokal zum Entwickeln)

```bash
cd backend
cp .env.example .env          # SYNC_TOKEN setzen!
docker compose up -d --build
curl http://localhost:8000/health
# -> {"status":"ok"}
```

## Sync-Protokoll

Ein einziger Endpoint: `POST /sync`

```json
// Request
{
  "last_synced_at": 1722520000000,   // 0 beim ersten Sync
  "client_id": "android-s24-abc123",
  "changes": {
    "todos":            [ {Todo}, ... ],
    "habits":           [ {Habit}, ... ],
    "habit_logs":       [ {HabitLog}, ... ],
    "habit_history":    [ {HabitHistoryEntry}, ... ]
  }
}

// Response
{
  "new_synced_at": 1722520005000,
  "server_changes": {
    "todos":            [ {Todo}, ... ],
    "habits":           [ {Habit}, ... ],
    "habit_logs":       [ {HabitLog}, ... ],
    "habit_history":    [ {HabitHistoryEntry}, ... ]
  }
}
```

### Conflict Resolution: Last-Write-Wins
Pro Zeile: wenn `client.updated_at > server.updated_at` → Client gewinnt,
sonst → Server gewinnt. `deleted_at` ist ein normales Feld (Soft-Delete
wird synchronisiert wie jede andere Änderung).

### Datenvolumen
Der Server returniert **nur** Zeilen, deren `updated_at` (bzw. `logged_at`
bei Logs/History) > `last_synced_at` ist. Wenn sich nichts geändert hat,
sind die Listen leer → Response ist winzig.

## Auth

Login mit Benutzername und Passwort (`POST /auth/login`) liefert ein Token,
das als `Authorization: Bearer <token>` mitgeschickt wird.

- Fehlversuche werden gebremst (429): 5 je Adresse und Benutzer bzw. 20 je
  Adresse in 15 Minuten, 100 je Benutzer in einer Stunde.
- Neue Passwörter brauchen mindestens 10 Zeichen.
- Ein Token verfällt nach 90 Tagen ohne Benutzung, beim Abmelden und (für alle
  anderen Geräte) bei einem Passwortwechsel.
- `SYNC_TOKEN` in `.env` ist nur für alte Clients; leer = abgeschaltet.

## API für Programme (`/api/v1`)

Schlüssel in der App unter Einstellungen → API-Zugang anlegen und als
`Authorization: Bearer tn_…` mitschicken. Er gilt nur hier, nicht für Sync,
Konto oder Admin; „nur lesen“ sperrt alle Änderungen. Löschen kann die API nicht.
Ein Passwortwechsel widerruft alle Schlüssel. Zeiten sind `2026-01-31T18:00` in
`API_TIMEZONE`.

| Pfad | |
|---|---|
| `GET /me` | wem der Schlüssel gehört, aktuelle Zeit |
| `GET /todos?status=open\|done\|all` · `POST /todos` · `PATCH /todos/{id}` | Aufgaben (`done: true` hakt ab) |
| `GET /habits` · `POST /habits` · `PATCH /habits/{id}` | Gewohnheiten und Zufriedenheit (`rating`) |
| `POST /habits/{id}/log` · `/undo` · `GET /habits/{id}/history` | abhaken, Verlauf |
| `GET /folders` · `GET /notes?query=` · `GET /notes/{id}` | Notizen lesen |
| `POST /notes` · `PATCH /notes/{id}` · `POST /notes/{id}/messages` | Notizen schreiben |

Alle Felder: `/docs`. Tests: `python -m pytest test_api.py` (braucht `pytest httpx`).

## Deploy auf Server (mit Reverse-Proxy)

Das Image lauscht auf Port 8000. Für `todo.christopherh.de` einen Reverse-Proxy
davor schalten (Caddy/Nginx/Traefik), der HTTPS terminiert und nach
`localhost:8000` weiterleitet. Beispiel-Caddyfile:

```
todo.christopherh.de {
    reverse_proxy localhost:8000
}
```

Caddy holt automatisch Let's-Encrypt-Zertifikate. In der Android-App dann als
`baseUrl` eintragen: `https://todo.christopherh.de`.

Für lokales Testen ohne Domain: `http://<server-ip>:8000` geht auch (dann
aber keinen Token produktiv nutzen, da HTTP unverschlüsselt).
