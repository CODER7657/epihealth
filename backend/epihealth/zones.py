"""Danger zones: checking what an official sends, and storing it."""

import re
import threading
import unicodedata
import uuid
from dataclasses import dataclass, replace
from datetime import UTC, datetime, timedelta
from typing import Any, Protocol

from shapely.geometry import Polygon, mapping
from shapely.validation import explain_validity

from .advice import ADVICE, HAZARDS
from .city import City
from .conditions import stamp
from .feeds import number

SEVERITIES = ("caution", "danger")
MAX_LIFE = timedelta(days=30)
MAX_POINTS = 500
MAX_ZONES = 500


class ZoneError(ValueError):
    """A problem to show to the official."""

    status = 422


class AlreadySaved(ZoneError):
    """This id was used before, and not for the same open zone."""

    status = 409

    def __init__(self) -> None:
        super().__init__(
            "A zone from this form was already saved, with other details or ended since. "
            "Check the list before you save again."
        )


class StoreDown(Exception):
    """The zones can't be read or saved. This must never look like "no zones"."""


def too_many() -> str:
    return f"There are already {MAX_ZONES} open zones. End some first."


@dataclass(frozen=True)
class Zone:
    id: str
    title: str
    hazard: str
    severity: str
    shape: Polygon
    created_by: str
    created_at: datetime
    starts_at: datetime
    expires_at: datetime
    ended_at: datetime | None = None
    ended_by: str | None = None

    def is_open(self, now: datetime) -> bool:
        return self.ended_at is None and now < self.expires_at

    def is_retry_of(self, first: "Zone") -> bool:
        """The same form sent again, because the first answer got lost."""
        # A start time in the past was moved to the moment of the request.
        starts_at = max(first.starts_at, self.created_at)
        return self == replace(first, created_at=self.created_at, starts_at=starts_at)

    def feature(self) -> dict[str, Any]:
        return {
            "type": "Feature",
            "id": self.id,
            "geometry": mapping(self.shape),
            "properties": {
                "title": self.title,
                "hazard": self.hazard,
                "severity": self.severity,
                "created_by": self.created_by,
                "created_at": stamp(self.created_at),
                "starts_at": stamp(self.starts_at),
                "expires_at": stamp(self.expires_at),
                "advice": ADVICE[self.hazard],
            },
        }


class ZoneStore(Protocol):
    def add(self, zone: Zone, now: datetime) -> Zone:
        """Saves the zone. If it is a retry, returns the zone that the first try saved."""
        ...

    def open_zones(self, now: datetime) -> list[Zone]: ...
    def end(self, zone_id: str, official: str, now: datetime) -> bool: ...


class MemoryStore:
    """Keeps zones until the server stops. For tests, and for running without a database."""

    def __init__(self) -> None:
        self._zones: dict[str, Zone] = {}
        self._lock = threading.Lock()

    def add(self, zone: Zone, now: datetime) -> Zone:
        with self._lock:
            first = self._zones.get(zone.id)
            if first:
                if first.is_open(now) and zone.is_retry_of(first):
                    return first
                raise AlreadySaved
            if sum(kept.is_open(now) for kept in self._zones.values()) >= MAX_ZONES:
                raise ZoneError(too_many())
            self._zones[zone.id] = zone
            return zone

    def open_zones(self, now: datetime) -> list[Zone]:
        with self._lock:
            return [zone for zone in self._zones.values() if zone.is_open(now)]

    def end(self, zone_id: str, official: str, now: datetime) -> bool:
        with self._lock:
            zone = self._zones.get(zone_id)
            if zone is None or not zone.is_open(now):
                return False
            self._zones[zone_id] = replace(zone, ended_at=now, ended_by=official)
            return True


def _ring(raw: Any) -> list[tuple[float, float]]:
    if not isinstance(raw, list):
        raise ZoneError("The zone's shape is not a list of points.")
    points = []
    for pair in raw:
        if not isinstance(pair, list) or len(pair) != 2:
            raise ZoneError("Each point needs exactly a longitude and a latitude.")
        lon, lat = number(pair[0]), number(pair[1])
        if lon is None or lat is None:
            raise ZoneError("Each point needs two numbers.")
        points.append((lon, lat))
    if len(points) < 4 or points[0] != points[-1]:
        raise ZoneError("A zone needs at least 3 corners, and must end where it starts.")
    return points


def check_shape(geometry: Any, city: City) -> Polygon:
    if not isinstance(geometry, dict) or geometry.get("type") != "Polygon":
        raise ZoneError("The zone must be one polygon.")
    raw = geometry.get("coordinates")
    if not isinstance(raw, list) or not raw:
        raise ZoneError("The zone has no points.")
    if sum(len(ring) for ring in raw if isinstance(ring, list)) > MAX_POINTS:
        raise ZoneError(f"The zone has too many points. The limit is {MAX_POINTS}.")
    rings = [_ring(ring) for ring in raw]
    points = [point for ring in rings for point in ring]
    if not all(city.contains(lat, lon) for lon, lat in points):
        if all(city.contains(lon, lat) for lon, lat in points):
            raise ZoneError("Latitude and longitude look swapped. Longitude comes first.")
        raise ZoneError(f"The zone goes outside {city.name}.")
    shape = Polygon(rings[0], rings[1:])
    if not shape.is_valid:
        reason = explain_validity(shape).split("[")[0].strip().lower()
        raise ZoneError(f"The zone's outline is not valid ({reason}). Lines must not cross.")
    if shape.area == 0:
        raise ZoneError("The zone has no area.")
    return shape


def check_title(raw: str) -> str:
    title = re.sub(r"\s+", " ", raw).strip()
    if any(unicodedata.category(char) in ("Cc", "Cs", "Co", "Cn") for char in title) or re.search(
        "[\u202a-\u202e\u2066-\u2069\u200b\u200e\u200f\ufeff]", title
    ):
        raise ZoneError("The title has hidden characters. Please type it again.")
    if not 3 <= len(title) <= 80:
        raise ZoneError("The title must have 3 to 80 characters.")
    return title


def new_zone(
    *,
    title: str,
    hazard: str,
    severity: str,
    geometry: Any,
    starts_at: datetime | None,
    expires_at: datetime,
    official: str,
    city: City,
    now: datetime,
    id: uuid.UUID | None = None,
) -> Zone:
    if hazard not in HAZARDS:
        raise ZoneError(f"The hazard must be one of: {', '.join(HAZARDS)}.")
    if severity not in SEVERITIES:
        raise ZoneError(f"The severity must be one of: {', '.join(SEVERITIES)}.")
    if expires_at.tzinfo is None or (starts_at and starts_at.tzinfo is None):
        raise ZoneError("Times need a time zone, for example 2026-12-25T10:00:00Z.")
    starts = max(starts_at or now, now)
    if expires_at <= starts:
        raise ZoneError("The zone must end after it starts, and in the future.")
    if expires_at > now + MAX_LIFE:
        raise ZoneError(f"A zone can last {MAX_LIFE.days} days at most.")
    return Zone(
        id=str(id or uuid.uuid4()),
        title=check_title(title),
        hazard=hazard,
        severity=severity,
        shape=check_shape(geometry, city),
        created_by=official,
        created_at=now,
        starts_at=starts.astimezone(UTC),
        expires_at=expires_at.astimezone(UTC),
    )
