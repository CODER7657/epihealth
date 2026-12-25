"""What only a real database can show: restarts, races, lost connections and bad rows."""

import logging
import socket
import subprocess
import sys
import threading
import time
import traceback
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager, suppress
from dataclasses import replace
from datetime import timedelta

import psycopg
import pytest
from conftest import MARK, NOW
from fastapi.testclient import TestClient
from psycopg import sql
from psycopg.conninfo import conninfo_to_dict, make_conninfo
from shapely.geometry import Point, Polygon
from test_zones import HOLE, SQUARE, listed, shape, zone

from epihealth import app as app_module
from epihealth import setup_db
from epihealth import zones as zones_module
from epihealth.app import create_app, from_env
from epihealth.auth import token_hash
from epihealth.postgis import LimitedConnection, PostgisStore
from epihealth.zones import MemoryStore, StoreDown, Zone, ZoneError


class Relay:
    """Stands between the app and the database, and can cut, freeze or restore the line."""

    def __init__(self, host: str, port: int) -> None:
        self.target = (host, port)
        self.up = threading.Event()
        self.flowing = threading.Event()
        self.up.set()
        self.flowing.set()
        self.lines: list[socket.socket] = []
        self.lose_next_commit = False
        self.server = socket.create_server(("127.0.0.1", 0))
        self.port = self.server.getsockname()[1]
        threading.Thread(target=self._accept, daemon=True).start()

    def _accept(self) -> None:
        while True:
            try:
                near, _ = self.server.accept()
            except OSError:
                return
            if not self.up.is_set():
                near.close()
                continue
            far = socket.create_connection(self.target)
            self.lines += [near, far]
            for source, sink in ((near, far), (far, near)):
                threading.Thread(target=self._pump, args=(source, sink), daemon=True).start()

    def _pump(self, source: socket.socket, sink: socket.socket) -> None:
        try:
            while data := source.recv(65536):
                self.flowing.wait()
                if self.lose_next_commit and b"C\x00\x00\x00\x0bCOMMIT\x00" in data:
                    self.lose_next_commit = False  # saved, but the app never hears it
                    return
                sink.sendall(data)
        except OSError:
            pass
        finally:
            for line in (source, sink):
                line.close()

    def cut(self) -> None:
        """Every open connection dies, but new ones work."""
        lines, self.lines = self.lines, []
        for line in lines:
            try:
                line.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def down(self) -> None:
        self.up.clear()
        self.cut()


@pytest.fixture
def relay(empty_database):
    parts = conninfo_to_dict(empty_database)
    line = Relay(str(parts["host"]), int(str(parts["port"])))
    line.url = make_conninfo(empty_database, host="127.0.0.1", port=line.port)
    yield line
    line.flowing.set()
    line.down()
    line.server.close()


def make_app(world, url, tmp_path):
    return create_app(
        {"Dr Test": token_hash("test-token")},
        store=PostgisStore(url),
        clock=lambda: world.now,
        web=tmp_path / "none",
    )


def make_zone(number: int = 0, *rings, **changes) -> Zone:
    fields = {
        "id": f"00000000-0000-4000-8000-{number:012d}",
        "title": "Zone",
        "hazard": "heat",
        "severity": "danger",
        "shape": Polygon(rings[0], rings[1:]) if rings else Polygon(SQUARE),
        "created_by": "Dr Test",
        "created_at": NOW,
        "starts_at": NOW,
        "expires_at": NOW + timedelta(hours=1),
    }
    return Zone(**(fields | changes))


@pytest.fixture
def stores(empty_database):
    return MemoryStore(), PostgisStore(empty_database)


def test_zones_survive_a_restart_of_the_app(world, empty_database, tmp_path, auth):
    with TestClient(make_app(world, empty_database, tmp_path)) as first:
        kept = first.post("/api/zones", json=shape(SQUARE, HOLE), headers=auth).json()
        ended = first.post("/api/zones", json=zone(), headers=auth).json()
        assert first.delete(f"/api/zones/{ended['id']}", headers=auth).status_code == 204
    with TestClient(make_app(world, empty_database, tmp_path)) as second:
        assert listed(second) == [kept]
        world.now += timedelta(hours=6)
        assert listed(second) == []


def test_both_stores_return_exactly_the_same_zones(stores):
    awkward = [[72.5 + 1 / 3, 23.0 + 1e-9], [72.6000000001, 23.0], [72.6, 23.0999999999]]
    made = [
        make_zone(1, SQUARE, HOLE, title='Señora\'s "zone"; DROP TABLE zones;-- गर्मी %s'),
        make_zone(2, [*awkward, awkward[0]], starts_at=NOW + timedelta(microseconds=1)),
        make_zone(3, SQUARE[::-1], expires_at=NOW + timedelta(microseconds=1)),
        make_zone(4, expires_at=NOW + timedelta(minutes=5)),
        make_zone(5),
    ]
    for each in stores:
        for item in made:
            each.add(item, NOW)
        assert each.open_zones(NOW) == made
        assert [z.feature() for z in each.open_zones(NOW)] == [z.feature() for z in made]
        assert each.end(made[4].id, "Dr Two", NOW)
        assert each.open_zones(NOW) == made[:4]
        assert each.open_zones(NOW + timedelta(microseconds=1)) == [made[0], made[1], made[3]]
        assert each.open_zones(NOW + timedelta(minutes=5)) == made[:2]


def test_postgis_agrees_about_holes_borders_and_overlaps(stores, database_url):
    _, database = stores
    shapes = [make_zone(1, SQUARE, HOLE), make_zone(2, [[x + 0.02, y] for x, y in SQUARE])]
    for item in shapes:
        database.add(item, NOW)
    places = [(72.545 + x * 0.005, 22.995 + y * 0.005) for x in range(18) for y in range(13)]
    places += [tuple(point) for ring in (SQUARE, HOLE) for point in ring]
    counts = set()
    with psycopg.connect(database_url) as connection:
        for place in places:
            rows = connection.execute(
                "SELECT id::text FROM zones"
                " WHERE ST_Covers(shape, ST_SetSRID(ST_MakePoint(%s, %s), 4326)) ORDER BY n",
                place,
            ).fetchall()
            assert [row[0] for row in rows] == [
                item.id for item in shapes if item.shape.covers(Point(place))
            ]
            counts.add(len(rows))
    assert counts == {0, 1, 2}


def test_two_app_processes_share_one_limit(empty_database, monkeypatch):
    monkeypatch.setattr(zones_module, "MAX_ZONES", 5)
    apps = [PostgisStore(empty_database), PostgisStore(empty_database)]

    def add(number: int) -> bool:
        try:
            apps[number % 2].add(make_zone(number), NOW)
        except ZoneError:
            return False
        return True

    with ThreadPoolExecutor(8) as pool:
        assert sum(pool.map(add, range(40))) == 5
    assert len(apps[0].open_zones(NOW)) == 5


def test_only_one_of_two_requests_ends_a_zone(stores):
    _, database = stores
    database.add(make_zone(), NOW)
    with ThreadPoolExecutor(8) as pool:
        ended = list(pool.map(lambda n: database.end(make_zone().id, f"Dr {n}", NOW), range(8)))
    assert ended.count(True) == 1


def test_cut_connections_do_not_matter_to_the_next_request(world, relay, tmp_path, auth):
    with TestClient(make_app(world, relay.url, tmp_path)) as client:
        kept = client.post("/api/zones", json=zone(), headers=auth).json()
        for _ in range(3):
            relay.cut()
            assert listed(client) == [kept]
        relay.cut()
        assert client.post("/api/zones", json=zone(), headers=auth).status_code == 201


def test_a_line_cut_in_the_middle_saves_nothing_and_recovers(relay, monkeypatch):
    database = PostgisStore(relay.url)
    assert database.open_zones(NOW) == []

    class Limit(int):
        def __le__(self, other: object) -> bool:  # used by "count >= MAX_ZONES"
            relay.cut()
            return False

    monkeypatch.setattr(zones_module, "MAX_ZONES", Limit(500))
    with pytest.raises(StoreDown):
        database.add(make_zone(), NOW)
    monkeypatch.undo()
    assert database.open_zones(NOW) == []
    database.add(make_zone(), NOW)
    assert database.open_zones(NOW) == [make_zone()]


def test_while_the_database_is_down_nothing_looks_calm(world, relay, tmp_path, auth, caplog):
    with TestClient(make_app(world, relay.url, tmp_path)) as client:
        kept = client.post("/api/zones", json=zone(), headers=auth).json()
        relay.down()
        answer = client.get("/api/zones")
        assert answer.status_code == 503
        assert set(answer.json()) == {"detail"}
        assert answer.headers["X-Content-Type-Options"] == "nosniff"
        saved = client.post("/api/zones", json=zone(), headers=auth)
        assert (saved.status_code, "Check the list" in saved.json()["detail"]) == (503, True)
        assert client.delete(f"/api/zones/{kept['id']}", headers=auth).status_code == 503
        assert client.get("/api/city").status_code == 200
        relay.up.set()
        assert listed(client) == [kept]
    assert "password" not in caplog.text
    assert str(conninfo_to_dict(relay.url)["password"]) not in caplog.text


def test_the_app_starts_without_the_database_and_finds_it_later(world, relay, tmp_path):
    relay.down()
    with TestClient(make_app(world, relay.url, tmp_path)) as client:
        assert client.get("/api/zones").status_code == 503
        relay.up.set()
        assert listed(client) == []


def test_a_frozen_database_does_not_block_the_rest_for_long(world, relay, tmp_path):
    with TestClient(make_app(world, relay.url, tmp_path)) as client:
        assert listed(client) == []
        relay.flowing.clear()
        start = time.monotonic()
        with ThreadPoolExecutor(8) as pool:
            waiting = [pool.submit(client.get, "/api/zones") for _ in range(8)]
            assert client.get("/api/city").status_code == 200
            assert time.monotonic() - start < 2
            assert {each.result().status_code for each in waiting} == {503}
        assert time.monotonic() - start < 10
        relay.flowing.set()
        assert listed(client) == []


def test_a_lost_table_is_an_error_also_after_a_restart(world, empty_database, tmp_path, auth):
    with psycopg.connect(empty_database, autocommit=True) as connection:
        connection.execute("DROP TABLE zones")
    for _ in range(2):
        with TestClient(make_app(world, empty_database, tmp_path)) as client:
            assert client.get("/api/zones").status_code == 503
            assert client.post("/api/zones", json=zone(), headers=auth).status_code == 503
            assert client.get("/api/zones").status_code == 503


def test_the_setup_command(empty_database, monkeypatch):
    monkeypatch.setenv("EPIHEALTH_DATABASE_URL", empty_database)
    database = PostgisStore(empty_database)
    database.add(make_zone(), NOW)
    assert "already there" in setup_db.main()
    assert database.open_zones(NOW) == [make_zone()]
    with psycopg.connect(empty_database, autocommit=True) as connection:
        connection.execute("DROP TABLE zones")
        assert "Made a new" in setup_db.main()
        assert database.open_zones(NOW) == []
        connection.execute(f"COMMENT ON TABLE zones IS '{MARK}'")


@pytest.mark.parametrize(
    ("url", "words"),
    [
        ("", "not set"),
        ("postgresql://u:my%secret@h/d", "can't be read"),
        ("postgresql://u:my-secret@127.0.0.1:1/d", "can't be used"),
    ],
)
def test_the_setup_command_explains_a_wrong_address(monkeypatch, url, words):
    monkeypatch.setenv("EPIHEALTH_DATABASE_URL", url)
    with pytest.raises(SystemExit, match=words) as caught:
        setup_db.main()
    assert "secret" not in str(caught.value)
    assert "127.0.0.1" not in str(caught.value)


ISOLATION = "default_transaction_isolation"


def isolation_setting(connection) -> str | None:
    """What this database sets itself, or None."""
    row = connection.execute(
        "SELECT split_part(item, '=', 2) FROM pg_db_role_setting, unnest(setconfig) AS item"
        " WHERE setrole = 0 AND item LIKE %s"
        " AND setdatabase = (SELECT oid FROM pg_database WHERE datname = current_database())",
        (f"{ISOLATION}=%",),
    ).fetchone()
    return row[0] if row else None


@contextmanager
def isolation_default(connection, level: str):
    """Changes the test database's default, and puts back what was there."""

    def change(value: str | None) -> None:
        end = sql.SQL("RESET {}") if value is None else sql.SQL("SET {} = {}")
        end = end.format(
            sql.Identifier(ISOLATION), *([] if value is None else [sql.Literal(value)])
        )
        name = sql.Identifier(connection.info.dbname)
        connection.execute(sql.SQL("ALTER DATABASE {} ").format(name) + end)

    before = isolation_setting(connection)
    change(level)
    try:
        yield
    finally:
        change(before)


def test_the_tests_put_back_the_databases_own_setting(database_url):
    with psycopg.connect(database_url, autocommit=True) as connection:
        before = isolation_setting(connection)
        with isolation_default(connection, "serializable"):
            with isolation_default(connection, "repeatable read"):
                assert isolation_setting(connection) == "repeatable read"
            assert isolation_setting(connection) == "serializable"
        assert isolation_setting(connection) == before


def test_the_limit_holds_whatever_the_database_default_is(empty_database, monkeypatch):
    monkeypatch.setattr(zones_module, "MAX_ZONES", 5)
    database = PostgisStore(empty_database)

    def add(number: int) -> None:
        with suppress(ZoneError, StoreDown):
            database.add(make_zone(number), NOW)

    with (
        psycopg.connect(empty_database, autocommit=True) as connection,
        isolation_default(connection, "repeatable read"),
    ):
        for start in range(0, 100, 20):
            connection.execute("TRUNCATE zones")
            with ThreadPoolExecutor(8) as pool:
                list(pool.map(add, range(start, start + 20)))
            assert len(database.open_zones(NOW)) == 5


COMPETE = """
import sys
sys.path.insert(0, "tests")
from test_postgis import NOW, PostgisStore, ZoneError, make_zone, zones_module
zones_module.MAX_ZONES = 1
database = PostgisStore(sys.argv[1])
print("ready", flush=True)
for line in sys.stdin:
    try:
        database.add(make_zone(int(line)), NOW)
        print("saved", flush=True)
    except ZoneError:
        print("full", flush=True)
"""


def test_two_real_processes_compete_for_the_last_place(empty_database):
    command = [sys.executable, "-c", COMPETE, empty_database]
    pair = [
        subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)  # noqa: S603
        for _ in range(2)
    ]
    try:
        assert [each.stdout.readline().strip() for each in pair] == ["ready", "ready"]
        with psycopg.connect(empty_database, autocommit=True) as connection:
            for turn in range(10):
                connection.execute("TRUNCATE zones")
                for number, each in enumerate(pair):
                    each.stdin.write(f"{turn * 2 + number}\n")
                    each.stdin.flush()
                answers = sorted(each.stdout.readline().strip() for each in pair)
                assert answers == ["full", "saved"]
    finally:
        for each in pair:
            each.kill()
            each.communicate()


def test_a_server_that_stops_answering_in_the_middle_is_cut_off(relay, monkeypatch):
    monkeypatch.setattr("epihealth.postgis.LIMIT_SECONDS", 1, raising=False)
    database = PostgisStore(relay.url)
    assert database.open_zones(NOW) == []

    class Limit(int):
        def __le__(self, other: object) -> bool:  # used by "count >= MAX_ZONES"
            relay.flowing.clear()
            return False

    monkeypatch.setattr(zones_module, "MAX_ZONES", Limit(500))
    with ThreadPoolExecutor(4) as pool:
        waiting = [pool.submit(database.add, make_zone(n), NOW) for n in range(4)]
        try:
            for each in waiting:
                with pytest.raises(StoreDown):
                    each.result(timeout=10)
        finally:
            relay.flowing.set()
    monkeypatch.undo()
    relay.cut()
    assert database.open_zones(NOW) == []


def test_an_unknown_hazard_in_a_row_is_an_error(world, empty_database, tmp_path, auth, caplog):
    with TestClient(make_app(world, empty_database, tmp_path)) as client:
        client.post("/api/zones", json=zone(), headers=auth)
        client.post("/api/zones", json=zone(), headers=auth)
        with psycopg.connect(empty_database, autocommit=True) as connection:
            connection.execute("UPDATE zones SET hazard = 'odd-value' WHERE n = 1")
        assert client.get("/api/zones").status_code == 503
    assert "Zone database problem" in caplog.text
    assert "odd-value" not in caplog.text


def test_a_save_that_changes_nothing_is_an_error(stores, empty_database):
    _, database = stores
    with psycopg.connect(empty_database, autocommit=True) as connection:
        connection.execute("CREATE RULE lose AS ON INSERT TO zones DO INSTEAD NOTHING")
    with pytest.raises(StoreDown):
        database.add(make_zone(), NOW)


@pytest.mark.parametrize(
    "changes",
    [
        {"shape": Polygon([(0, 0), (1, 1), (1, 0), (0, 1)])},
        {"shape": Polygon()},
        {"severity": "mild"},
        {"expires_at": NOW},
        {"title": None},
    ],
)
def test_the_database_refuses_bad_rows_itself(stores, changes, caplog):
    _, database = stores
    with pytest.raises(StoreDown) as caught:
        database.add(replace(make_zone(), **changes), NOW)
    assert "Zone database problem" in caplog.text
    assert "Dr Test" not in caplog.text  # the database repeats the whole row in its error
    assert "Dr Test" not in "".join(traceback.format_exception(caught.value))
    assert database.open_zones(NOW) == []


@pytest.mark.parametrize(
    "zone_id", ["", "x", "' OR 1=1 --", "\x00", "{00000000-0000-4000-8000-000000000000}"]
)
def test_an_odd_id_ends_nothing(stores, zone_id):
    for each in stores:
        each.add(make_zone(), NOW)
        assert each.end(zone_id, "Dr Test", NOW) is False
        assert len(each.open_zones(NOW)) == 1


def test_the_setting_picks_the_store(monkeypatch, caplog):
    picked = []
    monkeypatch.setattr(app_module, "PostgisStore", lambda url: picked.append(url) or MemoryStore())
    monkeypatch.setenv("EPIHEALTH_OFFICIALS", "")
    monkeypatch.setenv("EPIHEALTH_DATABASE_URL", " ")
    with caplog.at_level(logging.WARNING):
        from_env()
    assert (picked, "zones are lost" in caplog.text) == ([], True)
    monkeypatch.setenv("EPIHEALTH_DATABASE_URL", "postgresql://example")
    from_env()
    assert picked == ["postgresql://example"]


def test_a_mistyped_address_is_refused_without_showing_the_password():
    with pytest.raises(ValueError, match="can't be read") as caught:
        PostgisStore("postgresql://epihealth:my%secret@127.0.0.1/epihealth")
    assert "secret" not in str(caught.value)
    assert caught.value.__suppress_context__


def test_only_open_zones_count_toward_the_limit(stores, monkeypatch):
    monkeypatch.setattr(zones_module, "MAX_ZONES", 2)
    later = NOW + timedelta(minutes=5)
    for each in stores:
        each.add(make_zone(1), NOW)
        each.add(make_zone(2, expires_at=later), NOW)
        with pytest.raises(ZoneError, match="already 2 open zones"):
            each.add(make_zone(3), NOW)
        assert each.end(make_zone(1).id, "Dr Test", NOW)
        each.add(make_zone(3), NOW)
        with pytest.raises(ZoneError):
            each.add(make_zone(4), NOW)
        each.add(make_zone(4), later)  # zone 2 has expired


def test_an_expired_zone_cannot_be_ended(stores):
    for each in stores:
        each.add(make_zone(), NOW)
        assert each.end(make_zone().id, "Dr Test", make_zone().expires_at) is False


def saved_rows(url: str) -> list[tuple]:
    with psycopg.connect(url) as connection:
        return connection.execute("SELECT id::text, ended_by FROM zones ORDER BY n").fetchall()


def test_a_connection_lost_just_before_the_commit_changes_nothing(empty_database, monkeypatch):
    database = PostgisStore(empty_database)
    kept, lost = make_zone(1), make_zone(2)
    database.add(kept, NOW)
    real = LimitedConnection.execute
    done = []

    def execute(self, query, *args, **kwargs):
        answer = real(self, query, *args, **kwargs)
        if query.startswith(("INSERT", "UPDATE")):
            done.append((query[:6], answer.rowcount))
            self.close()  # the row was changed, the commit can't be sent anymore
        return answer

    monkeypatch.setattr(LimitedConnection, "execute", execute)
    with pytest.raises(StoreDown):
        database.add(lost, NOW)
    with pytest.raises(StoreDown):
        database.end(kept.id, "Dr Test", NOW)
    assert done == [("INSERT", 1), ("UPDATE", 1)]
    assert saved_rows(empty_database) == [(kept.id, None)]


def test_a_lost_answer_after_the_commit_can_be_tried_again(relay, empty_database):
    database = PostgisStore(relay.url)
    relay.lose_next_commit = True
    with pytest.raises(StoreDown):
        database.add(make_zone(), NOW)
    assert saved_rows(empty_database) == [(make_zone().id, None)]
    again = make_zone(created_at=NOW + timedelta(minutes=1), starts_at=NOW + timedelta(minutes=1))
    assert database.add(again, NOW + timedelta(minutes=1)) == make_zone()
    assert saved_rows(empty_database) == [(make_zone().id, None)]
    relay.lose_next_commit = True
    with pytest.raises(StoreDown):
        database.end(make_zone().id, "Dr Test", NOW)
    assert saved_rows(empty_database) == [(make_zone().id, "Dr Test")]
    assert database.end(make_zone().id, "Dr Two", NOW) is False
    assert saved_rows(empty_database) == [(make_zone().id, "Dr Test")]


def test_a_full_queue_gives_up_soon_and_frees_its_place(stores, monkeypatch):
    _, database = stores
    monkeypatch.setattr("epihealth.postgis.WAIT_SECONDS", 0.2)
    for _ in range(4):
        database._free.acquire()
    start = time.monotonic()
    with pytest.raises(StoreDown):
        database.open_zones(NOW)
    assert time.monotonic() - start < 2
    for _ in range(4):
        database._free.release()
    assert database.open_zones(NOW) == []
