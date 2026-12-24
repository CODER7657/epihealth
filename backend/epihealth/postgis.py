"""Keeps zones in PostgreSQL with PostGIS, so they survive a restart.

Any database problem raises StoreDown. An empty list here always means "no open zones".
"""

import logging
import threading
import uuid
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import datetime
from typing import Any

import psycopg
from psycopg.conninfo import conninfo_to_dict
from shapely import from_wkb, to_wkb

from . import zones
from .zones import StoreDown, Zone, ZoneError

log = logging.getLogger(__name__)

LOCK = 7_020_260_510  # any fixed number: one writer at a time, across all app processes
WAIT_SECONDS = 3
MAX_CONNECTIONS = 4
COLUMNS = (
    "id, title, hazard, severity, ST_AsBinary(shape), created_by, created_at, starts_at, expires_at"
)
TABLE = """
CREATE TABLE IF NOT EXISTS zones (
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
CREATE INDEX IF NOT EXISTS zones_not_ended ON zones (expires_at) WHERE ended_at IS NULL;
"""


class PostgisStore:
    def __init__(self, url: str) -> None:
        try:
            conninfo_to_dict(url)
        except psycopg.ProgrammingError:  # its text can repeat a part of the password
            raise ValueError("The database address can't be read. Check it in .env.") from None
        self._url = url
        self._free = threading.BoundedSemaphore(MAX_CONNECTIONS)
        self._ready = False
        self._setup = threading.Lock()

    @contextmanager
    def _transaction(self) -> Iterator[psycopg.Connection[Any]]:
        """Commits at the end, or undoes everything after an error.

        Each call gets a new connection. That takes about 25 ms on the same computer, and no
        dead connection can be left over when the database comes back.
        """
        if not self._free.acquire(timeout=WAIT_SECONDS):
            log.warning("Zone database problem: too many requests are waiting")
            raise StoreDown
        try:
            with psycopg.connect(
                self._url,
                connect_timeout=WAIT_SECONDS,
                options="-c statement_timeout=5000 -c lock_timeout=5000",
                keepalives_idle=10,
                keepalives_interval=5,
                keepalives_count=3,
            ) as connection:
                self._make_table(connection)
                yield connection
        except psycopg.Error as error:
            # The kind of error only: the full text can hold the address or a zone's data.
            log.warning("Zone database problem: %s", type(error).__name__)
            raise StoreDown from error
        finally:
            self._free.release()

    def _make_table(self, connection: psycopg.Connection[Any]) -> None:
        if self._ready:
            return
        with self._setup:
            if not self._ready:
                connection.execute("SELECT pg_advisory_xact_lock(%s)", (LOCK,))
                connection.execute(TABLE)
                connection.commit()
                self._ready = True

    def add(self, zone: Zone, now: datetime) -> None:
        with self._transaction() as connection:
            # Held until the commit, so two requests can't both take the last free place.
            connection.execute("SELECT pg_advisory_xact_lock(%s)", (LOCK,))
            row = connection.execute(
                "SELECT count(*) FROM zones WHERE ended_at IS NULL AND expires_at > %s", (now,)
            ).fetchone()
            if row is None or row[0] >= zones.MAX_ZONES:
                raise ZoneError(zones.too_many())
            connection.execute(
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


def _zone(row: tuple[Any, ...]) -> Zone:
    zone_id, title, hazard, severity, shape, created_by, *times = row
    created_at, starts_at, expires_at = times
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
