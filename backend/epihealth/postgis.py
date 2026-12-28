"""Keeps zones in PostgreSQL with PostGIS, so they survive a restart.

Any database problem raises StoreDown. An empty list here always means "no open zones".
"""

import logging
import math
import threading
import time
import uuid
from collections.abc import Iterator, Sequence
from contextlib import closing, contextmanager
from datetime import datetime
from typing import Any

import psycopg
from psycopg.conninfo import conninfo_to_dict
from shapely import from_wkb, to_wkb

from . import zones
from .advice import ADVICE
from .sync import Preferences, State, cutoff
from .zones import AlreadySaved, StoreDown, Zone, ZoneError

log = logging.getLogger(__name__)

LOCK = 7_020_260_510  # any fixed number: one writer at a time, across all app processes
WAIT_SECONDS = 3
MAX_CONNECTIONS = 4
LIMIT_SECONDS = 8  # more than the database's own limits, less than the page waits
# For the whole process: the zones and the sync spaces share these.
_SLOTS = threading.BoundedSemaphore(MAX_CONNECTIONS)
COLUMNS = (
    "id, title, hazard, severity, ST_AsBinary(shape), created_by, created_at, starts_at, expires_at"
)
TABLE = """
CREATE TABLE zones (
    n bigint GENERATED ALWAYS AS IDENTITY,
    id uuid PRIMARY KEY,
    title text NOT NULL,
    hazard text NOT NULL,
    severity text NOT NULL CHECK (severity IN ('caution', 'danger')),
    shape geometry(Polygon, 4326) NOT NULL CHECK (ST_IsValid(shape) AND NOT ST_IsEmpty(shape)),
    created_by text NOT NULL,
    created_at timestamptz NOT NULL,
    starts_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > starts_at),
    ended_at timestamptz,
    ended_by text,
    CHECK ((ended_at IS NULL) = (ended_by IS NULL))
);
CREATE INDEX zones_not_ended ON zones (expires_at) WHERE ended_at IS NULL;
"""


class NotAsExpected(Exception):
    """The database answered, but not with what the app needs."""


def check_address(url: str) -> str:
    try:
        conninfo_to_dict(url)
    except psycopg.ProgrammingError:  # its text can repeat a part of the password
        raise ValueError("The database address can't be read. Check it in .env.") from None
    return url


def make_table(url: str) -> bool:
    """Says if a new table was made. Only the setup command does this, never the running app:
    if the table gets lost, a new empty one would look like "no danger"."""
    with psycopg.connect(check_address(url), connect_timeout=WAIT_SECONDS) as connection:
        found = connection.execute("SELECT to_regclass('zones')").fetchone()
        if found and found[0]:
            return False
        connection.execute(TABLE)
        return True


class LimitedConnection(psycopg.Connection[Any]):
    """Gives up when a request takes too long, also if the whole server stops answering.

    The database's own time limits can't do that, because they run on the server.
    """

    deadline = math.inf

    def wait(self, *args: Any, **kwargs: Any) -> Any:
        left = max(self.deadline - time.monotonic(), 0.001)
        kwargs["timeout"] = left if left < math.inf else None
        return super().wait(*args, **kwargs)


class _Database:
    label = "Zone"
    def __init__(self, url: str) -> None:
        self._url = check_address(url)
        self._free = _SLOTS

    @contextmanager
    def _transaction(self) -> Iterator[psycopg.Connection[Any]]:
        """Commits at the end, or undoes everything after an error.

        Each call gets a new connection. That takes about 25 ms on the same computer, and no
        dead connection can be left over when the database comes back.
        """
        if not self._free.acquire(timeout=WAIT_SECONDS):
            log.warning("%s database problem: too many requests are waiting", self.label)
            raise StoreDown
        try:
            with closing(
                LimitedConnection.connect(
                    self._url,
                    autocommit=True,  # the transaction below starts and ends by itself
                    connect_timeout=WAIT_SECONDS,
                    options="-c statement_timeout=5000 -c lock_timeout=5000",
                )
            ) as connection:
                connection.deadline = time.monotonic() + LIMIT_SECONDS
                # Each statement must see what others saved while it waited for the lock.
                connection.isolation_level = psycopg.IsolationLevel.READ_COMMITTED
                with connection.transaction():
                    yield connection
                # The driver skips the commit without an error when the connection is lost.
                if connection.closed:
                    raise NotAsExpected
        except (psycopg.Error, NotAsExpected) as error:
            # The kind of error only: the full text can hold the address or a zone's data.
            log.warning("%s database problem: %s", self.label, type(error).__name__)
            raise StoreDown from None
        finally:
            self._free.release()


class PostgisStore(_Database):
    def add(self, zone: Zone, now: datetime) -> Zone:
        with self._transaction() as connection:
            # Held until the commit, so two requests can't both take the last free place.
            connection.execute("SELECT pg_advisory_xact_lock(%s)", (LOCK,))
            found = connection.execute(
                f"SELECT {COLUMNS}, ended_at FROM zones WHERE id = %s",  # noqa: S608 (fixed text)
                (zone.id,),
            ).fetchone()
            if found:
                *kept, ended_at = found
                first = _zone(kept)
                if ended_at is None and first.is_open(now) and zone.is_retry_of(first):
                    return first
                raise AlreadySaved
            row = connection.execute(
                "SELECT count(*) FROM zones WHERE ended_at IS NULL AND expires_at > %s", (now,)
            ).fetchone()
            if row is None or row[0] >= zones.MAX_ZONES:
                raise ZoneError(zones.too_many())
            saved = connection.execute(
                "INSERT INTO zones (id, title, hazard, severity, shape, created_by, created_at,"
                " starts_at, expires_at)"
                " VALUES (%s, %s, %s, %s, ST_GeomFromWKB(%s, 4326), %s, %s, %s, %s)",
                (
                    zone.id,
                    zone.title,
                    zone.hazard,
                    zone.severity,
                    to_wkb(zone.shape),
                    zone.created_by,
                    zone.created_at,
                    zone.starts_at,
                    zone.expires_at,
                ),
            )
            if saved.rowcount != 1:
                raise NotAsExpected
        return zone

    def open_zones(self, now: datetime) -> list[Zone]:
        with self._transaction() as connection:
            rows = connection.execute(
                f"SELECT {COLUMNS} FROM zones"  # noqa: S608 (fixed text, no input)
                " WHERE ended_at IS NULL AND expires_at > %s ORDER BY n",
                (now,),
            ).fetchall()
            return [_zone(row) for row in rows]

    def end(self, zone_id: str, official: str, now: datetime) -> bool:
        try:
            if str(uuid.UUID(zone_id)) != zone_id:
                return False
        except ValueError:
            return False
        with self._transaction() as connection:
            ended = connection.execute(
                "UPDATE zones SET ended_at = %s, ended_by = %s"
                " WHERE id = %s AND ended_at IS NULL AND expires_at > %s",
                (now, official, zone_id, now),
            )
            return ended.rowcount == 1


def _zone(row: Sequence[Any]) -> Zone:
    zone_id, title, hazard, severity, shape, created_by, *times = row
    created_at, starts_at, expires_at = times
    if hazard not in ADVICE:
        raise NotAsExpected
    return Zone(
        id=str(zone_id),
        title=title,
        hazard=hazard,
        severity=severity,
        shape=from_wkb(bytes(shape)),
        created_by=created_by,
        created_at=created_at,
        starts_at=starts_at,
        expires_at=expires_at,
    )


SYNC_TABLE = """
CREATE TABLE IF NOT EXISTS sync_spaces (
    code_hash text PRIMARY KEY CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    version bigint NOT NULL CHECK (version >= 1),
    read_aloud boolean NOT NULL,
    picture_3d boolean NOT NULL,
    dial_clicks boolean NOT NULL,
    language text NOT NULL CHECK (language = 'en'),
    last_used timestamptz NOT NULL
);
"""


class PostgresSyncStore(_Database):
    label = "Sync"

    def create(self, key: str, preferences: Preferences, now: datetime) -> bool:
        with self._transaction() as db:
            return db.execute(
                "INSERT INTO sync_spaces"
                " (code_hash, version, read_aloud, picture_3d, dial_clicks, language, last_used)"
                " VALUES (%s, 1, %s, %s, %s, %s, %s)"
                " ON CONFLICT (code_hash) DO NOTHING",
                (key, preferences.read_aloud, preferences.picture_3d,
                 preferences.dial_clicks, preferences.language, now),
            ).rowcount == 1

    def access(
        self, key: str, now: datetime, update: State | None
    ) -> tuple[State, bool] | None:
        with self._transaction() as db:
            # Touching the row also locks it through the version check and replacement.
            row = db.execute(
                "UPDATE sync_spaces SET last_used = greatest(last_used, %s) WHERE code_hash = %s"
                " AND last_used > %s"
                " RETURNING version, read_aloud, picture_3d, dial_clicks, language",
                (now, key, cutoff(now)),
            ).fetchone()
            if row is None:
                return None
            version, aloud, picture, clicks, language = row
            if update is None or update.version != version:
                try:
                    prefs = Preferences(
                        read_aloud=aloud, picture_3d=picture, dial_clicks=clicks, language=language
                    )
                    return State(version=version, preferences=prefs), update is not None
                except ValueError:
                    raise NotAsExpected from None
            prefs = update.preferences
            saved = db.execute(
                "UPDATE sync_spaces SET version = version + 1, read_aloud = %s,"
                " picture_3d = %s, dial_clicks = %s, language = %s WHERE code_hash = %s",
                (prefs.read_aloud, prefs.picture_3d, prefs.dial_clicks, prefs.language, key),
            )
            if saved.rowcount != 1:
                raise NotAsExpected
            return State(version=version + 1, preferences=prefs), False

    def delete(self, key: str) -> bool:
        with self._transaction() as db:
            return db.execute("DELETE FROM sync_spaces WHERE code_hash = %s", (key,)).rowcount == 1

    def expire(self, now: datetime) -> int:
        with self._transaction() as db:
            return db.execute(
                "DELETE FROM sync_spaces WHERE last_used <= %s", (cutoff(now),)
            ).rowcount
