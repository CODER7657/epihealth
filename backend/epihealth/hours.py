"""Splits today's heat into hours. The day's own warning comes from conditions.py."""

import math
from datetime import datetime, timedelta
from typing import Any

from .city import City
from .conditions import CELSIUS, POSSIBLE_C, STALE_AFTER, moment, part, stamp, within
from .feeds import Reading

HOUR = timedelta(hours=1)
DAY = timedelta(days=1)
# In 310 real days (five cities, December 2026) the day's maximum was up to 2.7 above the hottest
# hour. With a larger gap the two forecasts contradict each other.
MAX_GAP_C = 3.0


def add_hours(
    city: City, reading: Reading | None, weather: dict[str, Any], now: datetime
) -> dict[str, Any]:
    """The same weather with `hours` and `measured_level`, and never a day cooler than its hours.

    Each hour of the city's day is "danger", "caution", "below" the limits, or "unknown".
    "below" is not "no warning": the day is judged by its maximum, and only `status` can say "none".
    """
    measured = None if weather["stale"] else weather["temperature_c"]
    if measured is None:
        measured_level = None
    else:
        reached = city.heat_level(measured)
        measured_level = reached.severity if reached else "none"
    weather = weather | {"measured_level": measured_level}
    readings = (reading, *reading.earlier) if reading else ()
    day = next((found for r in readings if (found := _today(r.body, now))), None)
    if day is None:
        return weather | {"hours": []}
    temperatures: dict[datetime, float] = {}
    fresh: set[datetime] = set()
    for one in readings:
        for at, celsius in _temperatures(one.body).items():
            if at not in temperatures:
                temperatures[at] = celsius
                if now - one.fetched_at <= STALE_AFTER:
                    fresh.add(at)

    start, end = day
    starts = [start + n * HOUR for n in range((end - start) // HOUR)]
    known = [temperatures[at] for at in (*starts, end) if at in temperatures]
    highest = weather["max_today_c"]
    if known:
        highest = max(*known, -math.inf if highest is None else highest)
        weather = weather | {"available": True, "max_today_c": highest}
    gap = highest - max(known) if known else 0.0
    is_contradiction = gap > MAX_GAP_C

    def level(at: datetime) -> str:
        ends = [t for t in (at, at + HOUR) if t in temperatures]
        # The day's maximum can lie between two hours, so every hour may be that much hotter.
        heat = [temperatures[t] + (0 if is_contradiction else gap) for t in ends]
        # A newer one can come only after the full hour, so it counts for the next hour too.
        if measured is not None and at - HOUR <= now < at + HOUR:
            heat.append(measured)
        found = city.heat_level(round(max(heat), 1)) if heat else None
        if found and found.severity == "danger":
            return found.severity
        # Anything lower could be too calm when an end is missing, old or contradicts the day.
        if len(ends) < 2 or not fresh.issuperset(ends) or is_contradiction:
            return "unknown"
        return found.severity if found else "below"

    hours = [
        {"at": stamp(at), "temperature_c": temperatures.get(at), "level": level(at)}
        for at in starts
    ]
    return weather | {"hours": hours}


def _today(body: dict[str, Any], now: datetime) -> tuple[datetime, datetime] | None:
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
