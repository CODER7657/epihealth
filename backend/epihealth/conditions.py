"""Turns raw weather and air data into levels, warnings and one status."""

import math
from datetime import UTC, datetime, timedelta
from typing import Any

from .advice import ADVICE
from .aqi import category, cut, overall, sub_index
from .city import City
from .feeds import Reading, number, parse_time

STALE_AFTER = timedelta(hours=3)
CELSIUS = "\N{DEGREE SIGN}C"
# Outside these, a number is a fault and not weather. The hottest air ever measured is under 60 C.
POSSIBLE_C = (-90.0, 60.0)
POSSIBLE_UV = (0.0, 30.0)
POSSIBLE_POLLUTION = (0.0, 1_000_000.0)  # ug/m3
CLOCK_SLACK = timedelta(minutes=20)  # the provider's clock may run a little ahead
MIN_HOURS_IN_24 = 16  # CPCB: needed for any sub-index
MIN_HOURS_IN_8 = 6  # Our choice; CPCB's page gives no figure for the 8-hour average
UV_ADVICE_FROM = 3  # WHO: protect yourself when the UV index is 3 or above
AIR_CAUTION_FROM = 101  # CPCB "Moderate": sensitive groups should reduce exertion
AIR_DANGER_FROM = 301  # CPCB "Very Poor"

# API field -> name, averaging hours, factor to the unit in the CPCB table, unit
POLLUTANTS = {
    "pm2_5": ("PM2.5", 24, 1.0, "ug/m3"),
    "pm10": ("PM10", 24, 1.0, "ug/m3"),
    "nitrogen_dioxide": ("NO2", 24, 1.0, "ug/m3"),
    "sulphur_dioxide": ("SO2", 24, 1.0, "ug/m3"),
    "carbon_monoxide": ("CO", 8, 0.001, "mg/m3"),
    "ozone": ("O3", 8, 1.0, "ug/m3"),
}
WEATHER_SOURCE = {"name": "Open-Meteo weather forecast", "url": "https://open-meteo.com/"}
AIR_SOURCE = {
    "name": "Open-Meteo air quality (CAMS model)",
    "url": "https://open-meteo.com/en/docs/air-quality-api",
}


def stamp(moment: datetime) -> str:
    return moment.astimezone(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def warning(hazard: str, severity: str, title: str) -> dict[str, Any]:
    return {"hazard": hazard, "severity": severity, "title": title, "advice": ADVICE[hazard]}


def grade(result: dict[str, Any]) -> tuple[bool, bool]:
    return result["available"], result["complete"]


def _part(body: dict[str, Any], name: str) -> dict[str, Any]:
    part = body.get(name)
    return part if isinstance(part, dict) else {}


def _within(value: Any, limits: tuple[float, float]) -> float | None:
    found = number(value)
    return found if found is not None and limits[0] <= found <= limits[1] else None


def _moment(value: Any) -> datetime | None:
    seconds = number(value)
    try:
        return None if seconds is None else datetime.fromtimestamp(seconds, UTC)
    except (ValueError, OverflowError, OSError):
        return None


def _highest_today(body: dict[str, Any], now: datetime) -> float | None:
    daily = _part(body, "daily")
    starts, values = daily.get("time"), daily.get("temperature_2m_max")
    if _part(body, "daily_units").get("temperature_2m_max") != CELSIUS:
        return None
    if not isinstance(starts, list) or not isinstance(values, list) or len(starts) != len(values):
        return None
    for start, value in zip(starts, values, strict=True):
        day = _moment(start)
        if day and timedelta(0) <= now - day < timedelta(days=1):
            return _within(value, POSSIBLE_C)
    return None


Measured = tuple[datetime, float]


def _measured(body: dict[str, Any], now: datetime) -> dict[str, Measured]:
    """The latest temperature and UV index, each with its time. Missing ones are left out."""
    current = _part(body, "current")
    observed = _moment(current.get("time"))
    if observed is None or observed > now + CLOCK_SLACK:
        return {}
    found = {"uv_index": _within(current.get("uv_index"), POSSIBLE_UV)}
    if _part(body, "current_units").get("temperature_2m") == CELSIUS:
        found["temperature_2m"] = _within(current.get("temperature_2m"), POSSIBLE_C)
    return {name: (observed, value) for name, value in found.items() if value is not None}


def read_weather(reading: Reading | None, now: datetime) -> dict[str, Any]:
    """Reads each value on its own, so a missing one can't hide a danger in another.

    A missing or old value is replaced from an earlier answer while that one still holds: a
    forecast for today, or a measurement under three hours old. That never counts as complete.
    """
    result: dict[str, Any] = {
        "available": False,
        "complete": False,
        "temperature_c": None,
        "max_today_c": None,
        "uv_index": None,
        "observed_at": None,
        "stale": False,
        "source": WEATHER_SOURCE,
    }
    if reading is None:
        return result
    highest, measured = _highest_today(reading.body, now), _measured(reading.body, now)

    def only_fresh(values: dict[str, Measured]) -> dict[str, Measured]:
        return {name: value for name, value in values.items() if now - value[0] <= STALE_AFTER}

    fresh = only_fresh(measured)
    complete = highest is not None and len(fresh) == 2 and not reading.update_failed
    for older in reading.earlier:
        if highest is None:
            highest = _highest_today(older.body, now)
        for name, found in only_fresh(_measured(older.body, now)).items():
            if name not in fresh or found[0] > fresh[name][0]:
                fresh[name] = found
    # An old value is left out, so that it can't hide a fresh one.
    kept = fresh or measured
    if highest is None and not kept:
        return result
    oldest = min((observed for observed, _ in kept.values()), default=None)
    temperature, uv = kept.get("temperature_2m"), kept.get("uv_index")
    return result | {
        "available": True,
        "complete": complete,
        "temperature_c": round(temperature[1], 1) if temperature else None,
        "max_today_c": None if highest is None else round(highest, 1),
        "uv_index": round(uv[1], 1) if uv else None,
        "observed_at": stamp(oldest) if oldest else None,
        "stale": bool(kept) and not fresh,
    }


Row = tuple[datetime, dict[str, Any]]  # the newest hour used, and what the page shows


def _air_rows(reading: Reading, now: datetime) -> dict[str, Row]:
    """The index of every pollutant that has enough hours. Faulty ones are left out."""
    hourly, units = _part(reading.body, "hourly"), _part(reading.body, "hourly_units")
    # Hours after the download are forecasts, so they never count as past data.
    cutoff = min(now, reading.fetched_at)
    try:
        times = [parse_time(value) for value in hourly["time"]]
        latest = max(moment for moment in times if moment <= cutoff)
    except (KeyError, TypeError, ValueError, OverflowError):
        return {}
    if any(t.minute or t.second or t.microsecond for t in times) or len(set(times)) != len(times):
        return {}  # the averages below need separate, whole hours

    rows: dict[str, Row] = {}
    for field, (name, hours, factor, unit) in POLLUTANTS.items():
        values = hourly.get(field)
        if not isinstance(values, list) or len(values) != len(times):
            continue
        if units.get(field) not in ("μg/m³", "µg/m³"):
            continue
        seen = {
            moment: value
            for moment, raw in zip(times, values, strict=True)
            if latest - timedelta(hours=24) < moment <= latest
            and (value := _within(raw, POSSIBLE_POLLUTION)) is not None
        }
        used = [value for t, value in seen.items() if t > latest - timedelta(hours=hours)]
        if len(seen) < MIN_HOURS_IN_24 or (hours == 8 and len(used) < MIN_HOURS_IN_8):
            continue
        average = cut(name, sum(used) / len(used) * factor)
        index = sub_index(name, average)
        rows[name] = (
            max(seen),
            {
                "name": name,
                "index": index,
                "category": category(index),
                "average": average,
                "unit": unit,
                "hours": hours,
            },
        )
    return rows


def read_air(reading: Reading | None, now: datetime) -> dict[str, Any]:
    """Gaps are filled from earlier answers under three hours old, as for the weather."""
    result: dict[str, Any] = {
        "available": False,
        "complete": False,
        "overall": None,
        "note": "Air data is not available right now.",
        "pollutants": [],
        "observed_at": None,
        "stale": False,
        "source": AIR_SOURCE,
    }
    if reading is None:
        return result

    def only_fresh(rows: dict[str, Row]) -> dict[str, Row]:
        return {name: row for name, row in rows.items() if now - row[0] <= STALE_AFTER}

    rows = _air_rows(reading, now)
    fresh = only_fresh(rows)
    complete = len(fresh) == len(POLLUTANTS) and not reading.update_failed
    for older in reading.earlier:
        fresh = only_fresh(_air_rows(older, now)) | fresh
    # An old pollutant is left out, so that it can't hide a fresh one.
    kept = fresh or rows
    if not kept:
        return result
    best = overall({name: row["index"] for name, (_, row) in kept.items()})
    return result | {
        "available": True,
        "complete": complete,
        "overall": best and {"index": best[0], "category": category(best[0]), "dominant": best[1]},
        "note": "Estimated with CPCB's method from a weather model, not from CPCB stations."
        if best
        else "Not enough data for an overall index: CPCB needs 3 pollutants, "
        "one of them PM2.5 or PM10.",
        "pollutants": [row for _, row in kept.values()],
        "observed_at": stamp(min(newest for newest, _ in kept.values())),
        "stale": not fresh,
    }


def assess(city: City, weather: dict[str, Any], air: dict[str, Any]) -> dict[str, Any]:
    warnings = []
    # Today's forecast holds all day, also from a saved answer. The real temperature can pass it.
    heat = [(weather["max_today_c"], "up to {} C forecast for today")]
    if not weather["stale"]:
        heat.append((weather["temperature_c"], "{} C now"))
    hottest, words = max(heat, key=lambda pair: -math.inf if pair[0] is None else pair[0])
    if hottest is not None:
        for level in city.heat_levels:
            if hottest > level.above_c:
                title = f"{level.name}: {words.format(hottest)}"
                warnings.append(warning("heat", level.severity, title))
                break
    uv = weather["uv_index"]
    if uv is not None and not weather["stale"] and uv >= UV_ADVICE_FROM:
        warnings.append(
            warning("uv", "caution", f"UV index is {uv}: protect yourself from the sun")
        )
    if air["available"] and not air["stale"]:
        worst = max(air["pollutants"], key=lambda row: row["index"])
        if worst["index"] >= AIR_CAUTION_FROM:
            severity = "danger" if worst["index"] >= AIR_DANGER_FROM else "caution"
            title = f"Air estimate is {worst['category']} ({worst['name']}: {worst['index']})"
            warnings.append(warning("air", severity, title))
    warnings.sort(key=lambda item: item["severity"] != "danger")

    # "none" needs every value, fresh, from an update that worked. Anything less is "unknown".
    if warnings:
        status = warnings[0]["severity"]
    elif weather["complete"] and air["complete"]:
        status = "none"
    else:
        status = "unknown"
    return {"status": status, "weather": weather, "air": air, "warnings": warnings}
