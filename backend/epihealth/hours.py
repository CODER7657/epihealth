"""Splits the heat of today and tomorrow into hours. The day's warning comes from conditions.py."""

import math
from collections.abc import Iterable
from datetime import datetime, timedelta
from typing import Any

from .city import City
from .conditions import CELSIUS, POSSIBLE_C, STALE_AFTER, highest_on, moment, part, stamp, within
from .feeds import Reading

HOUR = timedelta(hours=1)
DAY = timedelta(days=1)
# In 310 real days (five cities, December 2026) the day's maximum was up to 2.7 above the hottest
# hour. With a larger gap the two forecasts contradict each other.
MAX_GAP_C = 3.0

Day = tuple[datetime, datetime]


def add_hours(
    city: City, reading: Reading | None, weather: dict[str, Any], now: datetime
) -> dict[str, Any]:
    """The same weather with `hours`, `hours_tomorrow` and `measured_level`.

    The day is never cooler than its hours. Tomorrow changes nothing about today.
    Each hour of the city's day is "danger", "caution", "below" the limits, or "unknown".
    "below" is not "no warning": the day is judged by its maximum, and only `status` can say "none".
    """
    measured = None if weather["stale"] else weather["temperature_c"]
    if measured is None:
        measured_level = None
    else:
        reached = city.heat_level(measured)
        measured_level = reached.severity if reached else "none"
    weather = weather | {"measured_level": measured_level, "hours": [], "hours_tomorrow": []}
    readings = (reading, *reading.earlier) if reading else ()
    today = _first(_day_of(r.body, now) for r in readings)
    if today is None:
        return weather
    forecast = _Forecast(city, readings, measured, now)
    known = forecast.known(today)
    highest = weather["max_today_c"]
    if known:
        highest = max(*known, -math.inf if highest is None else highest)
        weather = weather | {"available": True, "max_today_c": highest}
    weather = weather | {"hours": forecast.hours(today, highest)}
    end = today[1]
    tomorrow = _first(_day_of(r.body, end) for r in readings)
    if tomorrow is None:
        return weather
    is_fresh = [r for r in readings if now - r.fetched_at <= STALE_AFTER]
    highest = _first(highest_on(r.body, end) for r in is_fresh)
    return weather | {"hours_tomorrow": forecast.hours(tomorrow, highest)}


class _Forecast:
    """The hourly temperatures of all readings. The newest reading that has an hour counts."""

    def __init__(
        self, city: City, readings: tuple[Reading, ...], measured: float | None, now: datetime
    ) -> None:
        self.city, self.measured, self.now = city, measured, now
        self.temperatures: dict[datetime, float] = {}
        self.fresh: set[datetime] = set()
        for one in readings:
            for at, celsius in _temperatures(one.body).items():
                if at not in self.temperatures:
                    self.temperatures[at] = celsius
                    if now - one.fetched_at <= STALE_AFTER:
                        self.fresh.add(at)

    def known(self, day: Day) -> list[float]:
        found = (self.temperatures.get(at) for at in (*_starts(day), day[1]))
        return [celsius for celsius in found if celsius is not None]

    def hours(self, day: Day, highest: float | None) -> list[dict[str, Any]]:
        known = self.known(day)
        gap = max(0.0, highest - max(known)) if known and highest is not None else 0.0
        # Without its maximum, nobody knows how hot the day gets between two hours.
        is_sure = highest is not None and gap <= MAX_GAP_C
        return [
            {
                "at": stamp(at),
                "temperature_c": self.temperatures.get(at),
                "level": self._level(at, gap, is_sure),
            }
            for at in _starts(day)
        ]

    def _level(self, at: datetime, gap: float, is_sure: bool) -> str:
        ends = [t for t in (at, at + HOUR) if t in self.temperatures]
        # The day's maximum can lie between two hours, so every hour may be that much hotter.
        heat = [self.temperatures[t] + (gap if is_sure else 0) for t in ends]
        # A newer one can come only after the full hour, so it counts for the next hour too.
        if self.measured is not None and at - HOUR <= self.now < at + HOUR:
            heat.append(self.measured)
        found = self.city.heat_level(round(max(heat), 1)) if heat else None
        if found and found.severity == "danger":
            return found.severity
        # Anything lower could be too calm when an end is missing, old or contradicts the day.
        if len(ends) < 2 or not self.fresh.issuperset(ends) or not is_sure:
            return "unknown"
        return found.severity if found else "below"


def _first[T](found: Iterable[T | None]) -> T | None:
    return next((one for one in found if one is not None), None)


def _starts(day: Day) -> list[datetime]:
    start, end = day
    return [start + n * HOUR for n in range((end - start) // HOUR)]


def _day_of(body: dict[str, Any], now: datetime) -> Day | None:
    """Midnight to midnight in the city. A day has 23 or 25 hours when the clocks change."""
    starts = part(body, "daily").get("time")
    days = [moment(value) for value in starts] if isinstance(starts, list) else []
    for n, start in enumerate(days):
        if start is None:
            continue
        following = days[n + 1] if n + 1 < len(days) else None
        end = following if following and abs(following - start - DAY) <= HOUR else start + DAY
        if start <= now < end:
            return start, end
    return None


def _temperatures(body: dict[str, Any]) -> dict[datetime, float]:
    """Nothing at all when the times can't be trusted. Single bad values are left out."""
    hourly = part(body, "hourly")
    times, values = hourly.get("time"), hourly.get("temperature_2m")
    if part(body, "hourly_units").get("temperature_2m") != CELSIUS:
        return {}
    if not isinstance(times, list) or not isinstance(values, list) or len(times) != len(values):
        return {}
    moments = [at for value in times if (at := moment(value))]
    if len(moments) != len(times) or any(
        b <= a for a, b in zip(moments, moments[1:], strict=False)
    ):
        return {}
    found = zip(moments, (within(value, POSSIBLE_C) for value in values), strict=True)
    return {at: round(celsius, 1) for at, celsius in found if celsius is not None}
