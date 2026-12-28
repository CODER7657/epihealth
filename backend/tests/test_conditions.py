from datetime import timedelta

import httpx
import pytest
from conftest import CLEAN, air_body, weather_body

PLACE = {"lat": 23.0225, "lon": 72.5714}


def ask(client, **place):
    response = client.get("/api/conditions", params=place or PLACE)
    assert response.status_code == 200, response.text
    return response.json()


def fail():
    raise httpx.ConnectTimeout("down")


def test_calm_day(client, world):
    body = ask(client)
    assert body["now"] == world.now.strftime("%Y-%m-%dT%H:%M:%SZ")
    assert (body["status"], body["warnings"]) == ("none", [])
    assert body["air"]["overall"] == {"index": 40, "category": "Good", "dominant": "PM10"}
    assert "not from CPCB stations" in body["air"]["note"]


@pytest.mark.parametrize(
    ("highest", "status", "words"),
    [(41.0, "none", None), (41.1, "caution", "yellow"), (43.0, "caution", "yellow"),
     (43.1, "danger", "orange"), (44.9, "danger", "orange"), (45.0, "danger", "red")],
)  # fmt: skip
def test_heat_levels_follow_the_ahmedabad_plan(client, world, highest, status, words):
    world.weather = weather_body(highest=highest)
    body = ask(client)
    assert body["status"] == status
    if words:
        assert words in body["warnings"][0]["title"]
        assert body["warnings"][0]["advice"]["source"]["url"].startswith("https://ncdc.mohfw")


@pytest.mark.parametrize(("uv", "count"), [(0, 0), (2.9, 0), (3, 1), (12, 1)])
def test_uv_advice_starts_at_three(client, world, uv, count):
    world.weather = weather_body(uv=uv)
    assert len(ask(client)["warnings"]) == count


def test_worst_warning_comes_first(client, world):
    world.weather = weather_body(highest=42, uv=9)
    world.air = air_body(pm2_5=130)
    body = ask(client)
    assert body["status"] == "danger"
    assert [w["hazard"] for w in body["warnings"]] == ["air", "heat", "uv"]


def test_co_is_converted_and_uses_eight_hours(client, world):
    world.air = air_body(carbon_monoxide=[50_000] * 48 + [1500] * 24)
    rows = {row["name"]: row for row in ask(client)["air"]["pollutants"]}
    assert (rows["CO"]["average"], rows["CO"]["unit"], rows["CO"]["hours"]) == (1.5, "mg/m3", 8)


def test_hours_still_to_come_are_not_counted(client, world):
    # The clock is 08:30, so index 56 is 08:00 today and everything after it is a forecast.
    world.air = air_body(pm2_5=[20] * 57 + [370] * 15)
    rows = {row["name"]: row for row in ask(client)["air"]["pollutants"]}
    assert rows["PM2.5"]["average"] == 20


@pytest.mark.parametrize(("known", "listed"), [(16, True), (15, False)])
def test_sixteen_hours_are_needed(client, world, known, listed):
    world.air = air_body(pm2_5=[None] * (57 - known) + [20] * known + [20] * 15)
    names = [row["name"] for row in ask(client)["air"]["pollutants"]]
    assert ("PM2.5" in names) is listed


def test_two_pollutants_give_no_overall_index_and_no_all_clear(client, world):
    gaps = dict.fromkeys(CLEAN, None) | {"pm2_5": 20, "pm10": 40}
    world.air = air_body(**gaps)
    body = ask(client)
    assert body["air"]["overall"] is None
    assert "CPCB needs 3 pollutants" in body["air"]["note"]
    assert len(body["air"]["pollutants"]) == 2
    assert body["status"] == "unknown"


def test_one_bad_pollutant_still_warns(client, world):
    world.air = air_body(**(dict.fromkeys(CLEAN, None) | {"pm2_5": 200}))
    body = ask(client)
    assert (body["status"], body["air"]["overall"]) == ("danger", None)


@pytest.mark.parametrize("broken", ["weather", "air"])
def test_a_failed_source_is_unknown_never_all_clear(client, world, broken):
    setattr(world, broken, fail)
    body = ask(client)
    assert body["status"] == "unknown"
    assert body[broken]["available"] is False


def test_danger_still_shows_when_the_other_source_fails(client, world):
    world.weather = fail
    world.air = air_body(pm2_5=200)
    assert ask(client)["status"] == "danger"


@pytest.mark.parametrize(
    "answer",
    [
        lambda: httpx.Response(500),
        lambda: httpx.Response(429),
        lambda: httpx.Response(302, headers={"location": "http://localhost/"}),
        lambda: httpx.Response(200, text="<html>"),
        lambda: httpx.Response(200, json=[]),
        lambda: httpx.Response(200, json={}),
        lambda: httpx.Response(200, json={"hourly": None, "current": "x", "daily": 3}),
        lambda: httpx.Response(200, json={"hourly": {"time": []}, "hourly_units": {}}),
    ],
)
def test_strange_answers_are_unknown(client, world, answer):
    world.weather = world.air = answer
    body = ask(client)
    assert body["status"] == "unknown"
    assert not body["weather"]["available"] and not body["air"]["available"]


@pytest.mark.parametrize("value", [None, "hot", True, -1])
def test_bad_uv_values_are_not_trusted(client, world, value):
    world.weather = weather_body(uv=value)
    assert ask(client)["status"] == "unknown"


def test_other_units_are_not_trusted(client, world):
    world.weather["current_units"]["temperature_2m"] = "\N{DEGREE SIGN}F"
    world.weather["daily_units"]["temperature_2m_max"] = "\N{DEGREE SIGN}F"
    world.air["hourly_units"] = dict.fromkeys(world.air["hourly_units"], "ppb")
    body = ask(client)
    assert (body["weather"]["temperature_c"], body["weather"]["max_today_c"]) == (None, None)
    assert not body["air"]["available"]
    assert body["status"] == "unknown"


def test_negative_pollution_is_ignored(client, world):
    world.air = air_body(pm2_5=-5)
    assert "PM2.5" not in [row["name"] for row in ask(client)["air"]["pollutants"]]


def test_answers_are_reused_for_ten_minutes(client, world):
    ask(client)
    world.now += timedelta(minutes=9)
    ask(client)
    assert len(world.requests) == 2
    world.now += timedelta(minutes=2)
    ask(client)
    assert len(world.requests) == 4


def test_failures_are_not_retried_at_once(client, world):
    world.weather = world.air = fail
    ask(client)
    ask(client)
    assert len(world.requests) == 4  # two tries for each source
    world.now += timedelta(minutes=2)
    ask(client)
    assert len(world.requests) == 8


def test_old_answers_are_shown_as_old_and_lose_the_all_clear(client, world):
    assert ask(client)["status"] == "none"
    world.weather = world.air = fail
    world.now += timedelta(hours=4)
    body = ask(client)
    assert body["status"] == "unknown"
    assert body["weather"]["stale"] and body["air"]["stale"]
    world.now += timedelta(hours=9)
    assert not ask(client)["weather"]["available"]


def test_the_day_changes_at_midnight_in_the_city(client, world):
    world.now = world.now.replace(hour=18, minute=0)  # 23:30 in Ahmedabad
    world.weather = weather_body(world.now, highest=46, yesterday=20, tomorrow=42)
    world.air = air_body(world.now)
    assert ask(client)["status"] == "danger"
    world.weather = fail
    world.now += timedelta(hours=1)  # after midnight there, still using the saved answer
    body = ask(client)
    assert (body["weather"]["max_today_c"], body["status"]) == (42, "caution")


def test_no_forecast_for_today_is_unknown(client, world):
    world.weather = weather_body(world.now - timedelta(days=3), highest=46)
    body = ask(client)
    assert (body["weather"]["max_today_c"], body["status"]) == (None, "unknown")


def test_one_lost_connection_is_tried_again(client, world):
    answers = iter([fail, lambda: httpx.Response(200, json=weather_body())])
    world.weather = lambda: next(answers)()
    assert ask(client)["status"] == "none"


def test_failures_are_logged_without_the_place(client, world, caplog):
    world.weather = lambda: httpx.Response(429)
    ask(client)
    assert "api.open-meteo.com gave no data: status 429" in caplog.text
    assert "72.6" not in caplog.text
    assert sum("air-quality" not in url.host for url in world.requests) == 1


def test_exact_place_is_not_passed_on(client, world):
    body = ask(client, lat=23.0225123, lon=72.5714987)
    assert body["area"] == {"lat": 23.0, "lon": 72.6}
    for url in world.requests:
        assert (url.params["latitude"], url.params["longitude"]) == ("23.0", "72.6")


@pytest.mark.parametrize(
    "place",
    [
        {"lat": 72.57, "lon": 23.02},
        {"lat": 28.6, "lon": 77.2},
        {"lat": "nan", "lon": 72.6},
        {"lat": "inf", "lon": 72.6},
        {"lat": "x", "lon": 72.6},
        {"lat": 23.0},
    ],
)
def test_places_not_covered(client, world, place):
    response = client.get("/api/conditions", params=place)
    assert response.status_code == 422
    assert isinstance(response.json()["detail"], str)
    assert world.requests == []
