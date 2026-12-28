import asyncio
import json
import logging
import re
import selectors
import sys
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import timedelta
from pathlib import Path
from threading import Barrier, Event

import psycopg
import pytest
from fastapi.testclient import TestClient

from epihealth import sync
from epihealth.app import create_app
from epihealth.auth import token_hash
from epihealth.postgis import (
    MAX_CONNECTIONS,
    SYNC_TABLE,
    LimitedConnection,
    PostgisStore,
    PostgresSyncStore,
)

URL = "/api/sync"
PREFS = {"read_aloud": True, "picture_3d": True, "dial_clicks": False, "language": "en"}
CREATE = {"preferences": PREFS | {"read_aloud": False, "dial_clicks": True}}
UPDATE = {"version": 1, "preferences": PREFS}


class OfflineSelector(selectors.SelectSelector):
    """Windows asyncio normally opens a localhost socket pair even for in-process ASGI.
    These tests need only timer and thread wakeups, which work without networking.
    """

    def __init__(self):
        super().__init__()
        self.wakeup = Event()

    def select(self, timeout=None):
        self.wakeup.wait(timeout)
        self.wakeup.clear()
        return []


class OfflineLoop(asyncio.SelectorEventLoop):
    def __init__(self):
        super().__init__(OfflineSelector())

    def _make_self_pipe(self):
        pass

    def _close_self_pipe(self):
        pass

    def _write_to_self(self):
        self._selector.wakeup.set()


def browser(app):
    options = {"loop_factory": OfflineLoop} if sys.platform == "win32" else {}
    return TestClient(app, backend_options=options)


@pytest.fixture(params=["memory", "postgres"])
def spaces(request):
    if request.param == "memory":
        yield sync.MemorySyncStore()
        return
    url = request.getfixturevalue("database_url")

    class IsolatedStore(PostgresSyncStore):
        @contextmanager
        def _transaction(self):
            with super()._transaction() as connection:
                connection.execute("SET LOCAL search_path TO sync_test")
                yield connection

    with psycopg.connect(url, autocommit=True) as db:
        # setup_db may already have created public.sync_spaces. Leave it alone.
        db.execute("CREATE SCHEMA sync_test")
        try:
            db.execute("SET search_path TO sync_test")
            db.execute(SYNC_TABLE)
            yield IsolatedStore(url)
        finally:
            db.execute("DROP TABLE IF EXISTS sync_test.sync_spaces")
            db.execute("DROP SCHEMA sync_test")


@pytest.fixture
def device(spaces, world):
    with browser(create_app({}, sync_store=spaces, clock=lambda: world.now)) as client:
        yield client


def create(client):
    response = client.post(URL, json=CREATE)
    assert response.status_code == 201
    assert response.headers["cache-control"] == "no-store"
    state = response.json()
    code = state.pop("code")
    assert re.fullmatch(r"[A-HJKMNP-Z2-9]{4}(-[A-HJKMNP-Z2-9]{4}){5}", code)
    assert state == CREATE | {"version": 1}
    return {"X-Sync-Code": code}, state


def test_two_devices(device, spaces, world):
    backend = Path(__file__).resolve().parents[1]
    assert Path(sync.__file__).resolve() == backend / "epihealth/sync.py"
    headers, initial = create(device)
    code = headers["X-Sync-Code"]
    compact = code.replace("-", "")
    digest = token_hash(compact)
    if isinstance(spaces, sync.MemorySyncStore):
        assert list(spaces._rows) == [digest]
    else:
        with spaces._transaction() as db:
            assert db.execute("SELECT code_hash FROM sync_spaces").fetchall() == [(digest,)]
    other = {"X-Sync-Code": "  ".join(compact.lower())}
    with browser(create_app({}, sync_store=spaces, clock=lambda: world.now)) as second:
        read = second.get(URL, headers=other)
        assert read.status_code == 200
        assert read.json() == CREATE | {"version": 1}
        saved = device.put(URL, headers=headers, json=UPDATE)
        assert saved.status_code == 200
        assert saved.json() == UPDATE | {"version": 2}
        conflict = second.put(URL, headers=other, json=initial)
        assert conflict.status_code == 409
        assert conflict.json() == saved.json() == second.get(URL, headers=other).json()
        retry = second.put(URL, headers=other, json=initial | {"version": 2})
        assert retry.json() == initial | {"version": 3}
        assert device.get(URL, headers=headers).json() == retry.json()
        assert second.delete(URL, headers=other).status_code == 204
    if isinstance(spaces, sync.MemorySyncStore):
        assert not spaces._rows
    else:
        with spaces._transaction() as db:
            assert db.execute("SELECT count(*) FROM sync_spaces").fetchone() == (0,)
    create(device)
    wrong = device.get(URL, headers={"X-Sync-Code": "A" * 24})
    assert wrong.status_code == 404
    for response in (
        device.get(URL, headers=headers),
        device.put(URL, headers=headers, json=UPDATE),
        device.delete(URL, headers=headers),
        device.get(URL),
        device.get(URL, headers={"X-Sync-Code": compact[:-1]}),
        device.get(URL, headers={"X-Sync-Code": "0" + compact[1:]}),
        device.get(URL, headers=[("X-Sync-Code", code)] * 2),
    ):
        assert (response.status_code, response.json()) == (404, wrong.json())


def test_concurrent_writes(device):
    headers, _ = create(device)
    barrier = Barrier(2)

    def write(clicks):
        barrier.wait(timeout=5)
        body = UPDATE | {"preferences": PREFS | {"dial_clicks": clicks}}
        return device.put(URL, headers=headers, json=body)

    with ThreadPoolExecutor(2) as pool:
        answers = list(pool.map(write, [True, False]))
    assert sorted(r.status_code for r in answers) == [200, 409]
    assert answers[0].json() == answers[1].json() == device.get(URL, headers=headers).json()
    assert answers[0].json()["version"] == 2


def test_expiry(device, spaces, world):
    old, _ = create(device)
    active, _ = create(device)
    world.now += timedelta(days=30)
    assert device.get(URL, headers=active).status_code == 200
    world.now += timedelta(days=335)
    assert spaces.expire(world.now) == 1
    assert device.get(URL, headers=old).status_code == 404
    assert device.get(URL, headers=active).status_code == 200


def saved(spaces):
    if isinstance(spaces, sync.MemorySyncStore):
        return len(spaces._rows)
    with spaces._transaction() as db:
        return db.execute("SELECT count(*) FROM sync_spaces").fetchone()[0]


def test_an_expired_space_reads_as_gone(device, world):
    old, _ = create(device)
    end = world.now.replace(year=world.now.year + 1)
    world.now = end - timedelta(hours=1)
    create(device)  # the cleanup of this day runs now, before the old space expires
    world.now = end
    assert device.get(URL, headers=old).status_code == 404
    assert device.put(URL, headers=old, json=UPDATE).status_code == 404
    assert device.get(URL, headers=old).status_code == 404


@pytest.mark.parametrize("use", ["create", "read"])
def test_normal_use_removes_untouched_spaces(device, spaces, world, use):
    create(device)
    world.now += timedelta(days=200)
    active, _ = create(device)
    world.now += timedelta(days=200)
    if use == "create":
        create(device)
    else:
        assert device.get(URL, headers=active).status_code == 200
    assert saved(spaces) == (2 if use == "create" else 1)


def test_a_failed_cleanup_does_not_fail_the_request(world, monkeypatch):
    store = sync.MemorySyncStore()

    def down(now):
        raise sync.StoreDown

    monkeypatch.setattr(store, "expire", down)
    with browser(create_app({}, sync_store=store, clock=lambda: world.now)) as client:
        headers, _ = create(client)
        assert client.get(URL, headers=headers).status_code == 200


@pytest.fixture
def local(world):
    with browser(create_app({}, clock=lambda: world.now)) as client:
        yield client


def test_invalid_bodies_and_no_leaks(local, caplog):
    caplog.set_level(logging.DEBUG)
    headers, state = create(local)
    code = headers["X-Sync-Code"]
    errors = [
        local.put(URL, headers=headers, json=body)
        for body in [
            {}, [], UPDATE | {code: True},
            *[UPDATE | {"version": v} for v in (False, 0, -1, "1", 1.0, None)],
            *[UPDATE | {"preferences": prefs} for prefs in (
                {}, PREFS | {"language": "fr"}, PREFS | {"read_aloud": 1},
                PREFS | {"dial_clicks": "false"}, PREFS | {"picture_3d": None},
                PREFS | {"location": code},
            )],
        ]
    ]
    errors.extend(local.put(URL, headers=headers, content=b) for b in (b"", b"{", b"\xff"))
    duplicate = '{"version":2,' + json.dumps(UPDATE)[1:]
    errors.append(local.put(URL, headers=headers, content=duplicate))
    errors.append(local.post(URL, json={"name": code}))
    assert all(r.status_code == 422 for r in errors)
    huge = local.put(URL, headers=headers, content=b" " * (sync.MAX_SYNC_BODY + 1))
    assert huge.status_code == 413
    assert local.get(URL, headers=headers).json() == state
    assert local.delete(URL, headers=headers).status_code == 204
    missing = local.get(URL, headers=headers)
    assert code not in caplog.text
    assert all(code not in r.text for r in [*errors, huge, missing])


def test_collision_does_not_overwrite(local, monkeypatch):
    headers, _ = create(local)
    saved = local.put(URL, headers=headers, json=UPDATE).json()
    codes = iter([headers["X-Sync-Code"], sync.new_code()])
    monkeypatch.setattr(sync, "new_code", lambda: next(codes))
    other, _ = create(local)
    assert other != headers
    assert local.get(URL, headers=headers).json() == saved


def test_invalid_creation_does_not_create_or_consume_quota(world):
    store = sync.MemorySyncStore()
    with browser(create_app({}, sync_store=store, clock=lambda: world.now)) as client:
        invalid = [
            client.post(URL),
            client.post(URL, content=b"{"),
            client.post(URL, json=CREATE | {"version": 1}),
            client.post(URL, json={"preferences": PREFS | {"location": "somewhere"}}),
            client.post(URL, json={"preferences": PREFS | {"dial_clicks": 1}}),
            client.post(URL, json={"preferences": PREFS | {"language": "fr"}}),
            client.post(URL, json={"preferences": {"language": "en"}}),
        ]
        assert all(response.status_code == 422 for response in invalid)
        huge = json.dumps(CREATE).encode().ljust(sync.MAX_SYNC_BODY + 1)
        assert client.post(URL, content=huge).status_code == 413
        assert not store._rows
        for _ in range(sync.CREATE_LIMIT):
            create(client)
        assert client.post(URL, json=CREATE).status_code == 429


def test_limits(local, world):
    headers, _ = create(local)
    for _ in range(sync.CREATE_LIMIT - 1):
        create(local)
    assert local.post(URL, json=CREATE).status_code == 429
    for _ in range(sync.MISS_LIMIT):
        assert local.get(URL, headers=headers).status_code == 200
        assert local.get(URL, headers={"X-Sync-Code": "bad"}).status_code == 404
    assert local.delete(URL, headers={"X-Sync-Code": "A" * 24}).status_code == 429
    assert local.get(URL, headers={"X-Forwarded-For": "other"}).status_code == 429
    world.now += sync.WINDOW
    assert local.get(URL, headers=headers).status_code == 200
    create(local)


def test_bounded_addresses(monkeypatch, world):
    monkeypatch.setattr(sync, "MAX_CLIENTS", 2)
    limits = sync.Limits(1)
    for host in ("one", "two", "three"):
        request = sync.Request({"type": "http", "client": (host, 80)})
        limits.reserve(request, world.now)
    assert list(limits._clients) == ["two", "three"]


def test_database_down(monkeypatch, caplog):
    code = sync.new_code()

    def down(*args, **kwargs):
        raise psycopg.OperationalError(code)

    monkeypatch.setattr(LimitedConnection, "connect", down)
    with browser(create_app({}, sync_store=PostgresSyncStore("dbname=unused"))) as client:
        headers = {"X-Sync-Code": code}
        for answer in (
            client.post(URL, json=CREATE), client.get(URL, headers=headers),
            client.put(URL, headers=headers, json=UPDATE), client.delete(URL, headers=headers),
        ):
            assert answer.status_code == 503
            assert "Sync" in answer.text
            assert code not in answer.text
    assert "Sync database problem" in caplog.text
    assert code not in caplog.text


def test_both_stores_share_one_connection_limit(monkeypatch):
    monkeypatch.setattr("epihealth.postgis.WAIT_SECONDS", 0.05)
    connections = []

    def connect(*args, **kwargs):
        connections.append(args)
        raise psycopg.OperationalError

    monkeypatch.setattr(LimitedConnection, "connect", connect)
    zones, spaces = PostgisStore("dbname=unused"), PostgresSyncStore("dbname=unused")
    held = 0
    try:
        while held < MAX_CONNECTIONS:
            assert zones._free.acquire(blocking=False)
            held += 1
        with pytest.raises(sync.StoreDown):
            spaces.delete("0" * 64)
        assert not connections, "a fifth connection was opened"
    finally:
        for _ in range(held):
            zones._free.release()
