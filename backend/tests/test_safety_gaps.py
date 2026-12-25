"""Gaps found in the check of commit 7760dda. Danger in one value must survive faults in others."""

import copy
from datetime import timedelta

import httpx
import pytest
from conftest import AIR_FIELDS, CLEAN, NOW, air_body, weather_body
from test_conditions import ask, fail
from test_zones import zone

HOT = {"highest": 46, "uv": 1}
SUNNY = {"highest": 30, "uv": 9}


def without(body, *path):
    """The same answer with one key gone, which is not the same as null."""
    body = copy.deepcopy(body)
    part = body
    for key in path[:-1]:
        part = part[key]
    del part[path[-1]]
    return body


def hazards(body):
    return [warning["hazard"] for warning in body["warnings"]]


@pytest.mark.parametrize(
    "path",
    [("current", "uv_index"), ("current", "temperature_2m"), ("current", "time"), ("current",),
     ("current_units", "temperature_2m"), ("current_units",)],
)  # fmt: skip
def test_heat_survives_any_absent_key_it_does_not_need(client, world, path):
    world.weather = without(weather_body(**HOT), *path)
    body = ask(client)
    assert (body["status"], hazards(body)) == ("danger", ["heat"])
    assert body["weather"]["complete"] is False


@pytest.mark.parametrize(
    "path",
    [("daily",), ("daily", "time"), ("daily", "temperature_2m_max"), ("daily_units",),
     ("current", "temperature_2m"), ("current_units",)],
)  # fmt: skip
def test_uv_survives_any_absent_key_it_does_not_need(client, world, path):
    world.weather = without(weather_body(**SUNNY), *path)
    body = ask(client)
    assert (body["status"], hazards(body)) == ("caution", ["uv"])


@pytest.mark.parametrize("field", AIR_FIELDS)
@pytest.mark.parametrize("part", ["hourly", "hourly_units"])
def test_an_absent_pollutant_is_unknown_and_hides_nothing(client, world, field, part):
    world.air = without(air_body(), part, field)
    assert ask(client)["status"] == "unknown"
    other = "pm10" if field == "pm2_5" else "pm2_5"
    world.now += timedelta(minutes=11)
    world.air = without(air_body(world.now, **{other: 500}), part, field)
    assert ask(client)["status"] == "danger"


def test_an_absent_day_in_the_forecast_is_unknown(client, world):
    world.weather["daily"] = {"time": [None, "x"], "temperature_2m_max": [46, 46]}
    assert ask(client)["status"] == "unknown"


@pytest.mark.parametrize(
    ("temp", "highest", "status", "words"),
    [
        (46, 30, "danger", "46 C now"),
        (30, 46, "danger", "46 C forecast"),
        (42, None, "caution", "42 C now"),
        (30, 30, "none", None),
    ],
)
def test_heat_uses_the_higher_of_now_and_forecast(client, world, temp, highest, status, words):
    world.weather = weather_body(temp=temp, highest=highest)
    body = ask(client)
    assert body["status"] == status
    assert words is None or words in body["warnings"][0]["title"].replace(".0", "")


def test_an_old_temperature_is_not_called_now(client, world):
    world.weather = weather_body(NOW - timedelta(hours=4), temp=46)
    assert hazards(ask(client)) == []


@pytest.mark.parametrize("value", [1e308, 10**400, -1e308, 2_000_000])
def test_one_impossible_pollutant_does_not_break_the_rest(client, world, value):
    world.air, world.weather = air_body(pm2_5=value), weather_body(**HOT)
    body = ask(client)
    assert (body["status"], hazards(body)) == ("danger", ["heat"])
    assert len(body["air"]["pollutants"]) == 5
    world.weather = weather_body()
    world.now += timedelta(minutes=11)
    assert ask(client)["status"] == "unknown"


@pytest.mark.parametrize("name", ["highest", "temp", "uv"])
@pytest.mark.parametrize("value", [1e308, 10**400, -1e308, 999])
def test_impossible_weather_is_not_shown_or_trusted(client, world, name, value):
    world.weather = weather_body(**{name: value})
    body = ask(client)
    assert (body["status"], body["warnings"]) == ("unknown", [])


def later(world, minutes, **weather):
    world.now += timedelta(minutes=minutes)
    world.weather = weather_body(world.now, **weather)
    world.air = air_body(world.now)


def test_an_answer_with_gaps_does_not_remove_todays_heat_warning(client, world):
    world.weather = weather_body(**HOT)
    assert ask(client)["status"] == "danger"
    for _ in range(3):  # also when the gap comes again and again
        later(world, 11, highest=None)
        body = ask(client)
        assert (body["status"], body["weather"]["max_today_c"]) == ("danger", 46)
        assert body["weather"]["complete"] is False
    later(world, 11, highest=30)
    assert ask(client)["status"] == "none"


def test_a_filled_gap_is_never_an_all_clear(client, world):
    assert ask(client)["status"] == "none"
    later(world, 11, highest=None)
    body = ask(client)
    assert (body["status"], body["weather"]["max_today_c"]) == ("unknown", 30)


def test_the_newest_known_forecast_fills_the_gap(client, world):
    ask(client)
    later(world, 11, highest=46, uv=None)
    ask(client)
    later(world, 11, highest=None)
    assert ask(client)["weather"]["max_today_c"] == 46


def test_yesterdays_forecast_never_fills_a_gap(client, world):
    world.now = NOW.replace(hour=18, minute=20)  # 23:50 in Ahmedabad
    world.weather, world.air = (
        weather_body(world.now, highest=46, tomorrow=None),
        air_body(world.now),
    )
    assert ask(client)["status"] == "danger"
    later(world, 15, highest=None)
    body = ask(client)
    assert (body["status"], body["weather"]["max_today_c"]) == ("unknown", None)


def test_uv_and_air_gaps_are_filled_for_three_hours_only(client, world):
    world.weather, world.air = weather_body(**SUNNY), air_body(pm2_5=400)
    assert hazards(ask(client)) == ["air", "uv"]
    world.now += timedelta(minutes=20)
    world.weather, world.air = weather_body(world.now, uv=None), air_body(world.now, pm2_5=None)
    body = ask(client)
    assert hazards(body) == ["air", "uv"]
    assert (body["weather"]["complete"], body["air"]["complete"]) == (False, False)
    world.now += timedelta(hours=3)
    world.weather, world.air = weather_body(world.now, uv=None), air_body(world.now, pm2_5=None)
    body = ask(client)
    assert (body["status"], hazards(body)) == ("unknown", [])


def test_saved_answers_do_not_pile_up(client, world):
    for _ in range(120):  # 22 hours of answers with a gap
        later(world, 11, uv=None)
        ask(client)
    world.weather = world.air = fail
    world.now += timedelta(minutes=11)
    assert ask(client)["status"] == "unknown"


def test_the_zone_list_says_what_time_it_is(client, world):
    assert client.get("/api/zones").json()["now"] == "2026-05-10T08:30:00Z"


def test_a_huge_whole_number_in_a_zone_is_refused(client, auth):
    body = zone()
    body["geometry"]["coordinates"] = [[[10**400, 23.0]] * 5]
    assert client.post("/api/zones", json=body, headers=auth).status_code == 422


@pytest.mark.parametrize("junk", [None, 5, "x", [], [1], {"a": 1}, True, 1e308])
@pytest.mark.parametrize("key", ["current", "current_units", "daily", "daily_units"])
def test_junk_in_any_weather_part_never_breaks_or_clears(client, world, key, junk):
    world.weather = weather_body(**HOT) | {key: junk}
    assert ask(client)["status"] == ("unknown" if key.startswith("daily") else "danger")


@pytest.mark.parametrize("junk", [None, 5, "x", [], [1], {"a": 1}, True, 1e308])
@pytest.mark.parametrize("key", ["hourly", "hourly_units"])
def test_junk_in_any_air_part_never_breaks_or_clears(client, world, key, junk):
    world.air = air_body() | {key: junk}
    assert ask(client)["status"] == "unknown"
    world.air = lambda: httpx.Response(200, json=air_body() | {key: junk})
    world.weather = weather_body(world.now, **HOT)
    world.now += timedelta(minutes=11)
    assert ask(client)["status"] == "danger"


def test_tomorrows_forecast_is_not_used_today(client, world):
    daily = weather_body(tomorrow=46)["daily"]
    world.weather["daily"] = {name: values[2:] for name, values in daily.items()}
    body = ask(client)
    assert (body["status"], body["weather"]["max_today_c"]) == ("unknown", None)


def test_a_value_too_old_to_fill_a_gap_does_not_make_new_ones_old(client, world):
    world.weather = weather_body(uv=9)
    ask(client)
    later(world, 200, temp=46, uv=None)
    body = ask(client)
    assert (body["status"], body["weather"]["stale"], body["weather"]["uv_index"]) == (
        "danger",
        False,
        None,
    )


def older_answer(world, body, hours=4, minutes=11):
    """The provider goes back: its next answer has values from hours ago."""
    world.now += timedelta(minutes=minutes)
    old = weather_body(world.now - timedelta(hours=hours))["current"]["time"]
    body["current"]["time"] = old
    world.weather, world.air = body, air_body(world.now)


@pytest.mark.parametrize(
    ("danger", "gap", "status", "hazard"),
    [({"uv": 9}, "uv_index", "caution", "uv"), ({"temp": 46}, "temperature_2m", "danger", "heat")],
)
def test_an_old_value_does_not_hide_a_fresh_danger(client, world, danger, gap, status, hazard):
    world.weather = weather_body(**danger)
    assert hazards(ask(client)) == [hazard]
    older_answer(world, without(weather_body(world.now), "current", gap))
    body = ask(client)
    assert (body["status"], hazards(body)) == (status, [hazard])
    assert (body["weather"]["complete"], body["weather"]["stale"]) == (False, False)
    assert body["weather"]["observed_at"] == "2026-05-10T08:30:00Z"


def test_a_fresh_saved_value_is_used_instead_of_the_same_value_from_hours_ago(client, world):
    world.weather = weather_body(uv=9)
    ask(client)
    older_answer(world, weather_body(world.now))
    body = ask(client)
    assert (body["weather"]["uv_index"], hazards(body)) == (9, ["uv"])


def test_the_newest_measurement_wins_when_both_are_under_three_hours_old(client, world):
    world.weather = weather_body(uv=9)
    ask(client)
    older_answer(world, weather_body(world.now, highest=None), hours=2)
    assert hazards(ask(client)) == ["uv"]


def test_only_old_values_are_shown_as_old_and_never_warn(client, world):
    world.weather = weather_body(NOW - timedelta(hours=4), uv=9)
    body = ask(client)
    assert (body["status"], body["weather"]["stale"], body["weather"]["uv_index"]) == (
        "unknown",
        True,
        9,
    )
    assert body["warnings"] == []


def test_an_old_air_value_does_not_hide_a_fresh_danger(client, world):
    world.air = air_body(pm2_5=400)
    assert hazards(ask(client)) == ["air"]
    world.now += timedelta(minutes=11)
    recent = 48 + world.now.hour - 3  # the last four hours are missing
    old = {name: [CLEAN[name]] * recent + [None] * (72 - recent) for name in AIR_FIELDS}
    world.air = without(air_body(world.now, **old), "hourly", "pm2_5")
    body = ask(client)
    assert (body["status"], hazards(body)) == ("danger", ["air"])


def test_an_old_value_never_warns_next_to_a_fresh_one(client, world):
    world.weather = weather_body(uv=None)
    ask(client)
    older_answer(world, weather_body(world.now, temp=None, uv=9))
    body = ask(client)
    assert (body["status"], body["warnings"]) == ("unknown", [])
    assert (body["weather"]["temperature_c"], body["weather"]["uv_index"]) == (28, None)
