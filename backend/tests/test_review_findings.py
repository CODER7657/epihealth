"""Problems found by the code review. Each one failed before its fix."""

from datetime import timedelta

import httpx
import pytest
from conftest import NOW, air_body, weather_body
from test_conditions import ask, fail


@pytest.mark.parametrize(
    ("changes", "hazard", "status"),
    [
        ({"highest": 46, "uv": None}, "heat", "danger"),
        ({"highest": 46, "temp": None}, "heat", "danger"),
        ({"highest": None, "uv": 9}, "uv", "caution"),
    ],
)
def test_a_missing_weather_value_does_not_hide_another_danger(
    client, world, changes, hazard, status
):
    world.weather = weather_body(**changes)
    body = ask(client)
    assert (body["status"], [w["hazard"] for w in body["warnings"]]) == (status, [hazard])
    assert body["weather"]["complete"] is False


@pytest.mark.parametrize("changes", [{"uv": None}, {"temp": None}, {"highest": None}])
def test_partly_missing_weather_is_not_an_all_clear(client, world, changes):
    world.weather = weather_body(**changes)
    assert ask(client)["status"] == "unknown"


def test_an_old_pollutant_does_not_hide_a_fresh_dangerous_one(client, world):
    world.air = air_body(pm2_5=200, pm10=[40] * 52 + [None] * 20)
    body = ask(client)
    assert (body["status"], body["air"]["stale"], body["air"]["complete"]) == (
        "danger",
        False,
        False,
    )
    assert "PM10" not in [row["name"] for row in body["air"]["pollutants"]]


def test_one_missing_pollutant_is_not_an_all_clear(client, world):
    world.air = air_body(pm2_5=None)
    body = ask(client)
    assert body["air"]["overall"]["index"] == 40
    assert body["status"] == "unknown"


def test_a_failed_update_is_not_an_all_clear_but_keeps_the_numbers(client, world):
    assert ask(client)["status"] == "none"
    world.weather = fail
    world.now += timedelta(minutes=11)
    body = ask(client)
    assert (body["status"], body["weather"]["temperature_c"]) == ("unknown", 28)
    world.weather = weather_body(world.now)
    world.now += timedelta(minutes=2)
    assert ask(client)["status"] == "none"


def test_a_broken_answer_does_not_replace_a_good_warning(client, world):
    world.weather = weather_body(highest=46)
    assert ask(client)["status"] == "danger"
    world.weather = lambda: httpx.Response(200, json={})
    world.now += timedelta(minutes=11)
    assert ask(client)["status"] == "danger"


@pytest.mark.parametrize("minutes", [1, 30])
def test_readings_closer_than_an_hour_do_not_count_as_hours(client, world, minutes):
    body = air_body()
    body["hourly"]["time"] = [
        (NOW - timedelta(minutes=minutes * (71 - i))).strftime("%Y-%m-%dT%H:%M") for i in range(72)
    ]
    world.air = body
    assert ask(client)["status"] == "unknown"


def test_weather_from_the_future_is_not_trusted(client, world):
    world.weather["current"]["time"] += 86_400
    body = ask(client)
    assert (body["status"], body["weather"]["uv_index"]) == ("unknown", None)


@pytest.mark.parametrize(
    ("lat", "lon"), [(23.0, 72.85), (23.0, 72.9), (23.25, 72.35), (22.8, 72.3), (23.3, 72.9)]
)
def test_places_on_the_city_border_are_covered(client, lat, lon):
    assert ask(client, lat=lat, lon=lon)


def test_the_number_shown_is_the_number_used(client, world):
    world.air = air_body(pm2_5=[61] * 56 + [60] * 16)
    (row,) = [r for r in ask(client)["air"]["pollutants"] if r["name"] == "PM2.5"]
    assert (row["average"], row["index"]) == (60, 100)
