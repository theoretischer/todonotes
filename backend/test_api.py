from datetime import datetime

import pytest
from fastapi.testclient import TestClient

from app import db, periods
from app.main import app


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setenv("DB_PATH", str(tmp_path / "t.db"))
    with TestClient(app) as c:
        yield c


def account(client):
    token = client.post("/auth/setup", json={"username": "a", "password": "geheim-geheim"}).json()["token"]
    return {"Authorization": f"Bearer {token}"}


def key(client, session, can_write=True):
    made = client.post("/auth/api-keys", json={"name": "test", "can_write": can_write}, headers=session).json()
    return {"Authorization": f"Bearer {made['key']}"}


def pull(client, session):
    return client.post("/sync", json={"client_id": "t"}, headers=session).json()["server_changes"]


def test_key_only_opens_the_api(client):
    session = account(client)
    api = key(client, session)
    assert client.get("/api/v1/me", headers=api).json()["username"] == "a"
    for path in ("/auth/me", "/auth/api-keys", "/admin/users"):
        assert client.get(path, headers=api).status_code == 401
    assert client.post("/sync", json={"client_id": "t"}, headers=api).status_code == 401
    # Und die Anmeldung der App ist kein API-Schlüssel.
    assert client.get("/api/v1/todos", headers=session).status_code == 401
    listed = client.get("/auth/api-keys", headers=session).json()
    assert "key" not in listed[0] and "key_hash" not in listed[0]


def test_read_only_revoke_and_password_change(client):
    session = account(client)
    api = key(client, session, can_write=False)
    assert client.get("/api/v1/todos", headers=api).status_code == 200
    assert client.post("/api/v1/todos", json={"title": "x"}, headers=api).status_code == 403
    listed = client.get("/auth/api-keys", headers=session).json()
    client.delete(f"/auth/api-keys/{listed[0]['id']}", headers=session)
    assert client.get("/api/v1/todos", headers=api).status_code == 401
    api = key(client, session)
    client.patch("/auth/me", json={"password": "neues-passwort", "current_password": "geheim-geheim"}, headers=session)
    assert client.get("/api/v1/todos", headers=api).status_code == 401


def test_users_do_not_see_each_other(client):
    session = account(client)
    mine = client.post("/api/v1/todos", json={"title": "meins"}, headers=key(client, session)).json()
    client.patch("/admin/settings", json={"open_registration": True}, headers=session)
    other = client.post("/auth/register", json={"username": "b", "password": "geheim-geheim"}).json()["token"]
    api = key(client, {"Authorization": f"Bearer {other}"})
    assert client.get("/api/v1/todos", headers=api).json() == []
    assert client.patch(f"/api/v1/todos/{mine['id']}", json={"done": True}, headers=api).status_code == 404


def test_todo_reaches_sync_and_repeats(client):
    session = account(client)
    api = key(client, session)
    made = client.post("/api/v1/todos", headers=api,
                       json={"title": "Müll", "due": "2030-01-07T18:00", "repeat": "FREQ=WEEKLY"}).json()
    assert pull(client, session)["todos"][0]["title"] == "Müll"
    done = client.patch(f"/api/v1/todos/{made['id']}", json={"done": True}, headers=api).json()
    assert done["done"] and done["next"]["due"] == "2030-01-14T18:00"
    assert [t["due"] for t in client.get("/api/v1/todos", headers=api).json()] == ["2030-01-14T18:00"]
    assert client.post("/api/v1/todos", json={"title": "x", "repeat": "oft"}, headers=api).status_code == 422
    assert client.post("/api/v1/todos", json={"title": "x", "due": "morgen"}, headers=api).status_code == 422
    assert client.post("/api/v1/todos", json={"titel": "x", "title": "x"}, headers=api).status_code == 422


def test_habits_and_satisfaction(client):
    session = account(client)
    api = key(client, session)
    habit = client.post("/api/v1/habits", json={"title": "Sport", "period": "week", "goal": 2}, headers=api).json()
    url = f"/api/v1/habits/{habit['id']}"
    assert client.post(url + "/log", headers=api).json()["count"] == 1
    assert client.post(url + "/log", json={"note": "Lauf"}, headers=api).json()["count"] == 2
    assert client.post(url + "/undo", headers=api).json()["count"] == 1
    mood = client.post("/api/v1/habits", json={"title": "Schlaf", "kind": "satisfaction"}, headers=api).json()
    assert client.patch(f"/api/v1/habits/{mood['id']}", json={"rating": 8}, headers=api).json()["rating"] == 8
    history = client.get(f"/api/v1/habits/{mood['id']}/history", headers=api).json()
    assert history[0]["rating_before"] == 5 and history[0]["rating"] == 8
    assert client.post(f"/api/v1/habits/{mood['id']}/log", headers=api).status_code == 400
    synced = pull(client, session)
    assert {h["type"] for h in synced["habits"]} == {"HABIT", "SATISFACTION"}
    assert len(synced["habit_logs"]) == 2 and synced["habits"][0]["resetWeekday"] == 2


def test_notes_and_chats(client):
    session = account(client)
    api = key(client, session)
    note = client.post("/api/v1/notes", json={"title": "Einkauf", "text": "[ ] Milch"}, headers=api).json()
    url = f"/api/v1/notes/{note['id']}"
    assert client.patch(url, json={"append": "[ ] Brot"}, headers=api).json()["text"] == "[ ] Milch\n[ ] Brot"
    chat = client.post("/api/v1/notes", json={"title": "Log", "kind": "chat", "text": "erste"}, headers=api).json()
    added = client.post(f"/api/v1/notes/{chat['id']}/messages", json={"text": "zweite"}, headers=api).json()
    assert [m["text"] for m in added["messages"]] == ["erste", "zweite"]
    assert client.patch(f"/api/v1/notes/{chat['id']}", json={"text": "x"}, headers=api).status_code == 400
    assert [n["title"] for n in client.get("/api/v1/notes?query=zweite", headers=api).json()] == ["Log"]
    assert len(pull(client, session)["chat_messages"]) == 2


def at(*parts):
    return periods.millis(datetime(*parts))


def test_periods_match_the_app():
    habit = {"startDate": at(2026, 1, 7), "interval": 1, "resetWeekday": 2,
             "resetAnchorDay": 15, "resetAnchorMonth": 3}
    def start(kind, now, **more):
        return periods.local(periods.period_start({**habit, "cadenceType": kind, **more}, now)).date().isoformat()
    assert start("DAY", at(2026, 1, 20, 12)) == "2026-01-20"
    assert start("NDAYS", at(2026, 1, 14, 12), interval=3) == "2026-01-13"
    assert start("WEEK", at(2026, 1, 21, 12)) == "2026-01-19"
    assert start("WEEK", at(2026, 1, 21, 12), interval=2) == "2026-01-19"
    assert start("WEEK", at(2026, 1, 28, 12), interval=2) == "2026-01-19"
    assert start("MONTH", at(2026, 4, 2)) == "2026-03-15"
    assert start("MONTH", at(2026, 4, 2), interval=2) == "2026-02-15"
    assert start("YEAR", at(2028, 2, 1)) == "2027-03-15"
    assert start("WEEK", at(2026, 1, 8)) == "2026-01-07"  # nie vor dem Anfang


def test_limit_counts_down_including_missed_days():
    at = lambda day, hour: periods.millis(datetime(2026, 6, day, hour))
    due, rule = periods.follow_up("FREQ=DAILY;COUNT=10", at(15, 10), at(15, 11))
    assert (due, rule) == (at(16, 10), "FREQ=DAILY;COUNT=9")
    # Dienstag vergessen: zählt trotzdem.
    assert periods.follow_up(rule, due, at(17, 11)) == (at(18, 10), "FREQ=DAILY;COUNT=7")
    assert periods.follow_up("FREQ=DAILY;COUNT=1", at(15, 10), at(15, 11)) is None
    assert periods.follow_up_id("abc~9") == "abc~10"
