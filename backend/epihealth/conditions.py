"""Turns raw weather and air data into levels, warnings and one status."""

from datetime import UTC, datetime, timedelta
from typing import Any

from .advice import ADVICE
from .aqi import category, cut, overall, sub_index
from .city import City
from .feeds import Reading, number, parse_time

STALE_AFTER = timedelta(hours=3)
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


def read_weather(reading: Reading | None, now: datetime) -> dict[str, Any]:
    """Reads each value on its own, so a missing one can't hide a danger in another."""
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
    highest = temperature = uv = observed = None
    try:
        current, daily = reading.body["current"], reading.body["daily"]
        celsius = reading.body["current_units"]["temperature_2m"] == "\N{DEGREE SIGN}C"
        for start, value in zip(daily["time"], daily["temperature_2m_max"], strict=True):
            if timedelta(0) <= now - datetime.fromtimestamp(start, UTC) < timedelta(days=1):
                highest = number(value) if celsius else None
        moment = datetime.fromtimestamp(current["time"], UTC)
        if moment <= now + CLOCK_SLACK:
            observed = moment
            temperature = number(current["temperature_2m"]) if celsius else None
            uv = number(current["uv_index"])
    except (KeyError, IndexError, TypeError, ValueError, OverflowError, OSError):
        return result
    if uv is not None and uv < 0:
        uv = None
    values = [None if value is None else round(value, 1) for value in (temperature, highest, uv)]
    if values == [None, None, None]:
        return result
    stale = observed is not None and now - observed > STALE_AFTER
    return result | {
        "available": True,
        "complete": None not in values and not stale and not reading.update_failed,
        "temperature_c": values[0],
        "max_today_c": values[1],
        "uv_index": values[2],
        "observed_at": stamp(observed) if observed else None,
        "stale": stale,
    }


def _hourly(body: dict[str, Any], cutoff: datetime) -> tuple[dict[str, dict[datetime, float]], Any]:
    """The real past values of each pollutant, by hour, and the newest hour before the cutoff."""
    hourly, units = body["hourly"], body["hourly_units"]
    times = [parse_time(value) for value in hourly["time"]]
    if any(t.minute or t.second or t.microsecond for t in times) or len(set(times)) != len(times):
        raise ValueError("times are not whole, separate hours")
    latest = max(moment for moment in times if moment <= cutoff)
    found = {}
    for field in POLLUTANTS:
        values = hourly.get(field)
        if not isinstance(values, list) or len(values) != len(times):
            continue
        if units.get(field) not in ("μg/m³", "µg/m³"):
            continue
        found[field] = {
            moment: value
            for moment, raw in zip(times, values, strict=True)
            if latest - timedelta(hours=24) < moment <= latest
            and (value := number(raw)) is not None
            and value >= 0
        }
    return found, latest


def read_air(reading: Reading | None, now: datetime) -> dict[str, Any]:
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
    try:
        # Hours after the download are forecasts, so they never count as past data.
        found, latest = _hourly(reading.body, min(now, reading.fetched_at))
    except (KeyError, TypeError, ValueError, AttributeError, OverflowError):
        return result

    rows: list[tuple[datetime, dict[str, Any]]] = []
    for field, seen in found.items():
        name, hours, factor, unit = POLLUTANTS[field]
        used = [value for t, value in seen.items() if t > latest - timedelta(hours=hours)]
        if len(seen) < MIN_HOURS_IN_24 or (hours == 8 and len(used) < MIN_HOURS_IN_8):
            continue
        average = cut(name, sum(used) / len(used) * factor)
        index = sub_index(name, average)
        row = {
            "name": name,
            "index": index,
            "category": category(index),
            "average": average,
            "unit": unit,
            "hours": hours,
        }
        rows.append((max(seen), row))
    if not rows:
        return result

    # An old pollutant is left out, so that it can't hide a fresh one.
    fresh = [(newest, row) for newest, row in rows if now - newest <= STALE_AFTER]
    kept = fresh or rows
    best = overall({row["name"]: row["index"] for _, row in kept})
    return result | {
        "available": True,
        "complete": len(fresh) == len(POLLUTANTS) and not reading.update_failed,
        "overall": best and {"index": best[0], "category": category(best[0]), "dominant": best[1]},
        "note": "Estimated with CPCB's method from a weather model, not from CPCB stations."
        if best
        else "Not enough data for an overall index: CPCB needs 3 pollutants, "
        "one of them PM2.5 or PM10.",
        "pollutants": [row for _, row in kept],
        "observed_at": stamp(min(newest for newest, _ in kept)),
        "stale": not fresh,
    }


def assess(city: City, weather: dict[str, Any], air: dict[str, Any]) -> dict[str, Any]:
    warnings = []
    highest, uv = weather["max_today_c"], weather["uv_index"]
    if highest is not None:  # today's forecast stays valid all day, also from a saved answer
        for level in city.heat_levels:
            if highest > level.above_c:
                title = f"{level.name}: up to {highest} C today"
                warnings.append(warning("heat", level.severity, title))
                break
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
