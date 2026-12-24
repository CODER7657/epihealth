"""Turns raw weather and air data into levels, warnings and one status."""

from datetime import UTC, datetime, timedelta
from typing import Any

from .advice import ADVICE
from .aqi import category, overall, sub_index
from .city import City
from .feeds import Reading, number, parse_time

STALE_AFTER = timedelta(hours=3)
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
    result: dict[str, Any] = {
        "available": False,
        "temperature_c": None,
        "max_today_c": None,
        "uv_index": None,
        "observed_at": None,
        "stale": False,
        "source": WEATHER_SOURCE,
    }
    if reading is None:
        return result
    try:
        current, daily = reading.body["current"], reading.body["daily"]
        observed = datetime.fromtimestamp(current["time"], UTC)
        temperature = number(current["temperature_2m"])
        highest = None
        for start, value in zip(daily["time"], daily["temperature_2m_max"], strict=True):
            if timedelta(0) <= now - datetime.fromtimestamp(start, UTC) < timedelta(days=1):
                highest = number(value)
        uv = number(current["uv_index"])
        units_ok = reading.body["current_units"]["temperature_2m"] == "\N{DEGREE SIGN}C"
    except (KeyError, IndexError, TypeError, ValueError, OverflowError, OSError):
        return result
    if temperature is None or highest is None or uv is None or uv < 0 or not units_ok:
        return result
    return result | {
        "available": True,
        "temperature_c": round(temperature, 1),
        "max_today_c": round(highest, 1),
        "uv_index": round(uv, 1),
        "observed_at": stamp(observed),
        "stale": now - observed > STALE_AFTER,
    }


def read_air(reading: Reading | None, now: datetime) -> dict[str, Any]:
    result: dict[str, Any] = {
        "available": False,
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
        hourly, units = reading.body["hourly"], reading.body["hourly_units"]
        times = [parse_time(value) for value in hourly["time"]]
        # Hours after the download are forecasts, so they never count as past data.
        cutoff = min(now, reading.fetched_at)
        latest = max(moment for moment in times if moment <= cutoff)
        rows: list[dict[str, Any]] = []
        newest: datetime | None = None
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
                and (value := number(raw)) is not None
                and value >= 0
            }
            used = [v for t, v in seen.items() if t > latest - timedelta(hours=hours)]
            if len(seen) < MIN_HOURS_IN_24 or (hours == 8 and len(used) < MIN_HOURS_IN_8):
                continue
            average = sum(used) / len(used) * factor
            index = sub_index(name, average)
            rows.append(
                {
                    "name": name,
                    "index": index,
                    "category": category(index),
                    "average": round(average, 2 if name == "CO" else 1),
                    "unit": unit,
                    "hours": hours,
                }
            )
            newest = min(newest, max(seen)) if newest else max(seen)
    except (KeyError, TypeError, ValueError, AttributeError, OverflowError):
        return result
    if not rows or newest is None:
        return result
    best = overall({row["name"]: row["index"] for row in rows})
    return result | {
        "available": True,
        "overall": best and {"index": best[0], "category": category(best[0]), "dominant": best[1]},
        "note": "Estimated with CPCB's method from a weather model, not from CPCB stations."
        if best
        else "Not enough data for an overall index: CPCB needs 3 pollutants, "
        "one of them PM2.5 or PM10.",
        "pollutants": rows,
        "observed_at": stamp(newest),
        "stale": now - newest > STALE_AFTER,
    }


def assess(city: City, weather: dict[str, Any], air: dict[str, Any]) -> dict[str, Any]:
    warnings = []
    if weather["available"] and not weather["stale"]:
        for level in city.heat_levels:
            if weather["max_today_c"] > level.above_c:
                title = f"{level.name}: up to {weather['max_today_c']} C today"
                warnings.append(warning("heat", level.severity, title))
                break
        if weather["uv_index"] >= UV_ADVICE_FROM:
            title = f"UV index is {weather['uv_index']}: protect yourself from the sun"
            warnings.append(warning("uv", "caution", title))
    if air["available"] and not air["stale"]:
        worst = max(air["pollutants"], key=lambda row: row["index"])
        if worst["index"] >= AIR_CAUTION_FROM:
            severity = "danger" if worst["index"] >= AIR_DANGER_FROM else "caution"
            title = f"Air estimate is {worst['category']} ({worst['name']}: {worst['index']})"
            warnings.append(warning("air", severity, title))
    warnings.sort(key=lambda item: item["severity"] != "danger")

    complete = (
        weather["available"] and air["available"] and not weather["stale"] and not air["stale"]
    )
    # Without an overall index the air picture has gaps, so it must not read as "none".
    if warnings:
        status = warnings[0]["severity"]
    elif complete and air["overall"]:
        status = "none"
    else:
        status = "unknown"
    return {"status": status, "weather": weather, "air": air, "warnings": warnings}
