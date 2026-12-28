"""Real answers of this server for the tests of the Android app, so that no sample is made by hand.

To write them again: `EPIHEALTH_WRITE_DAYS=1 python -m pytest tests/test_android_days.py`.
"""

import json
import os
import re
from datetime import UTC, datetime, timedelta
from pathlib import Path

import httpx
import pytest
from conftest import CELSIUS, World, air_body, weather_body
from fastapi.testclient import TestClient

from epihealth.app import create_app
from epihealth.aqi import category
from epihealth.city import AHMEDABAD
from epihealth.conditions import assess

ANDROID = Path(__file__).resolve().parents[2] / "android"
DAYS = ANDROID / "server-days.json"
MIDNIGHT = datetime(2026, 5, 9, 18, 30, tzinfo=UTC)  # in Ahmedabad
AT = {"now": "14:00", "uv": 1}

# From midnight to midnight.
HOT = [31.5, 31, 30.4, 30, 29.6, 29.2, 29.4, 31, 33.8, 37, 40.2, 42, 42.9]
HOT += [43.9, 44.2, 45.6, 44.6, 42.6, 40.6, 38.1, 36.2, 34.4, 33, 32.4, 31.9]
WARM = [min(c, 42.0) for c in HOT]
FINE = [round(33.4 - abs(n - 15) * 0.9, 1) for n in range(25)]
HOLES = [None if n in (17, 18) else c for n, c in enumerate(HOT)]

# The PM2.5 that gives exactly this index in CPCB's table.
PM25 = {40: 24, 83: 50, 100: 60, 101: 61, 142: 73, 180: 84, 200: 90, 201: 91, 249: 105, 300: 120}
PM25 |= {301: 121, 320: 146}
EDGES = (100, 101, 200, 201, 300, 301)


def day(hours, temp, air=40, **changes):
    return AT | {"hours": hours, "temp": temp, "air": air} | changes


CASES = {
    **{f"air-{index}": day(FINE, 32, index) for index in EDGES},
    **{f"heat-air-{index}": day(HOT, 44.2, index, uv=9) for index in EDGES},
    **{f"warm-air-{index}": day(WARM, 42, index) for index in EDGES},
    "air-missing": day(FINE, 32, None),
    "heat-air-missing": day(HOT, 44.2, None),
    "air-old": day(FINE, 32, 249, air_age=30),
    "sun-below": day(FINE, 32, uv=2.9),
    "sun": day(FINE, 32, uv=3),
    "sun-high": day(FINE, 32, uv=7.4),
    "sun-very-high": day(FINE, 32, uv=7.5),
    "sun-strong": day(FINE, 32, uv=8),
    "sun-extreme": day(FINE, 32, uv=11),
    # The states of the design.
    "hot": day(HOT, 44.2, 142, uv=9),
    "care": day(HOT, 42.3, 142, uv=2, now="17:25"),
    "fine": day(FINE, 27, 83, uv=4, now="09:30"),
    "night": day(HOT, 33, 142, uv=0, now="22:00"),
    "morning": day(HOT, 31, 83, uv=0, now="07:10"),
    "air-care": day(FINE, 29, 180, uv=5, now="11:00"),
    "smoke": day(FINE, 29, 249, uv=5, now="11:00"),
    "smoke-danger": day(FINE, 29, 320, uv=5, now="11:00"),
    "both": day(HOT, 44.2, 320, uv=9),
    "holes": day(HOLES, 43.8, 142, uv=9, now="13:10"),
    # Tomorrow is like today, except here.
    "hot-tomorrow": day(FINE, 32, tomorrow=HOT),
    "fine-tomorrow": day(HOT, 44.2, uv=9, tomorrow=FINE),
    "holes-tomorrow": day(FINE, 32, tomorrow=HOLES),
    "hot-tomorrow-evening": day(FINE, 29, uv=0, now="21:20", tomorrow=HOT),
    "no-tomorrow": day(FINE, 32, tomorrow=None),
}


def answer(case):
    hour, minute = map(int, case["now"].split(":"))
    now = MIDNIGHT + timedelta(hours=hour, minutes=minute)
    tomorrow = case.get("tomorrow", case["hours"]) or [None] * 25
    highest, highest_tomorrow = (
        max((c for c in hours if c is not None), default=None)
        for hours in (case["hours"], tomorrow)
    )
    world = World()
    world.now = now
    world.weather = weather_body(
        now=now, highest=highest, uv=case["uv"], temp=case["temp"], tomorrow=highest_tomorrow
    )
    world.weather["hourly"] = {
        "time": [int(MIDNIGHT.timestamp()) + 3600 * n for n in range(49)],
        # The midnight between them belongs to both.
        "temperature_2m": [*case["hours"], *tomorrow[1:]],
    }
    world.weather["hourly_units"] = {"temperature_2m": CELSIUS}
    if case["air"] is None:
        world.air = lambda: httpx.Response(500)
    else:
        air_now = now - timedelta(hours=case.get("air_age", 0))
        world.air = air_body(now=air_now, pm2_5=PM25[case["air"]])
        if "air_age" in case:
            keep = sum(t <= air_now.strftime("%Y-%m-%dT%H:%M") for t in world.air["hourly"]["time"])
            world.air["hourly"] = {k: v[:keep] for k, v in world.air["hourly"].items()}
    app = create_app(
        {}, transport=httpx.MockTransport(world.handle), clock=lambda: now, web=ANDROID / "none"
    )
    with TestClient(app) as client:
        response = client.get("/api/conditions", params={"lat": 23.0, "lon": 72.6})
    assert response.status_code == 200
    return {"now": now.strftime("%Y-%m-%dT%H:%M:%SZ"), "conditions": response.json()}


def test_the_samples_of_the_app_are_real_answers():
    made = {name: answer(case) for name, case in CASES.items()}
    if os.environ.get("EPIHEALTH_WRITE_DAYS"):
        lines = [f"{json.dumps(name)}: {json.dumps(value)}" for name, value in made.items()]
        DAYS.write_text("{\n" + ",\n".join(lines) + "\n}\n", encoding="utf-8", newline="\n")
    assert json.loads(DAYS.read_text(encoding="utf-8")) == made


def test_every_sample_has_the_air_that_it_asks_for():
    for name, case in CASES.items():
        found = answer(case)["conditions"]
        index = (found["air"]["overall"] or {}).get("index")
        assert (name, index) == (name, case["air"])
        air = [w["severity"] for w in found["warnings"] if w["hazard"] == "air"]
        is_old = index is None or "air_age" in case
        level = [] if is_old or index < 101 else ["caution"] if index < 301 else ["danger"]
        assert (name, air) == (name, level)


SAMPLES = [
    ANDROID / "app/src/test/kotlin/io/github/coder7657/epihealth/Answers.kt",
    ANDROID / "core/src/test/kotlin/io/github/coder7657/epihealth/core/Samples.kt",
]


@pytest.mark.parametrize("file", SAMPLES, ids=["app", "core"])
def test_the_short_samples_have_the_warnings_that_this_server_would_send(file):
    """Those in the Kotlin files are short, so that a test can break one thing at a time."""
    text = re.search(r'CONDITIONS =\s+"""(.*?)"""', file.read_text(encoding="utf-8"), re.S)
    sample = json.loads(text[1].replace("$ADVICE", "null"))
    air = sample["air"]
    assert air["overall"]["category"] == category(air["overall"]["index"])
    for row in air["pollutants"]:
        row["category"] = category(row["index"])
    result = assess(AHMEDABAD, sample["weather"], air)
    assert sample["status"] == result["status"]
    kinds = [(w["hazard"], w["severity"]) for w in sample["warnings"]]
    assert kinds == [(w["hazard"], w["severity"]) for w in result["warnings"]]
