"""The hours of the day may never look calmer than the day itself."""

import json
import math
from datetime import UTC, datetime, timedelta

import httpx
import pytest
from conftest import CELSIUS, NOW, weather_body
from test_conditions import ask

from epihealth.city import AHMEDABAD
from epihealth.conditions import read_weather
from epihealth.feeds import Reading
from epihealth.hours import add_hours

DAY_START = datetime(2026, 5, 9, 18, 30, tzinfo=UTC)  # midnight in Ahmedabad
HOT_DAY = [30] * 11 + [40, 42, 44, 44, 42] + [38] * 9  # 24 hours and the midnight after them


def with_hours(temperatures, **day):
    """`temperatures` starts at midnight today. The real answer also has yesterday and tomorrow."""
    body = weather_body(**{"highest": max(30, *numbers(temperatures))} | day)
    start = int(DAY_START.timestamp())
    body["hourly"] = {
        "time": [start + 3600 * n for n in range(len(temperatures))],
        "temperature_2m": list(temperatures),
    }
    body["hourly_units"] = {"temperature_2m": CELSIUS}
    return body


def numbers(values):
    return [v for v in values if isinstance(v, int | float) and math.isfinite(v)] or [0]


def levels(client):
    return [hour["level"] for hour in ask(client)["weather"]["hours"]]


def test_hours_of_a_hot_day(client, world):
    world.weather = with_hours(HOT_DAY)
    hours = ask(client)["weather"]["hours"]
    assert [h["level"] for h in hours] == (
        ["below"] * 11 + ["caution"] + ["danger"] * 3 + ["caution"] + ["below"] * 8
    )
    assert hours[0] == {"at": "2026-05-09T18:30:00Z", "temperature_c": 30, "level": "below"}
    assert hours[23]["at"] == "2026-05-10T17:30:00Z"


def test_an_hour_counts_with_the_hotter_of_its_two_ends(client, world):
    world.weather = with_hours([30] * 12 + [43.5] + [30] * 12)
    found = levels(client)
    assert (found[10], found[11], found[12], found[13]) == ("below", "danger", "danger", "below")


@pytest.mark.parametrize(
    ("highest", "level"),
    [(41.0, "below"), (41.1, "caution"), (43.0, "caution"), (43.1, "danger"), (45.0, "danger")],
)
def test_hours_use_the_same_limits_as_the_day(client, world, highest, level):
    world.weather = with_hours([highest] * 25)
    body = ask(client)
    assert {hour["level"] for hour in body["weather"]["hours"]} == {level}
    assert body["status"] == {"below": "none"}.get(level, level)


def test_a_day_maximum_above_every_hour_lifts_the_hours(client, world):
    # In real data the day's maximum is often above the hottest hour, by up to 2.7 degrees.
    world.weather = with_hours(HOT_DAY, highest=45.5)
    found = levels(client)
    assert found[11:16] == ["danger"] * 5
    assert found[16] == "below"
    hours = ask(client)["weather"]["hours"]
    assert hours[13]["temperature_c"] == 44, "the forecast itself is shown as it came"


@pytest.mark.parametrize("highest", [41.5, 43.5, 46, 59])
@pytest.mark.parametrize("hottest_hour", [20, 38, 39, 40.9, 42, 43, 44])
def test_hours_never_look_calmer_than_the_day(client, world, highest, hottest_hour):
    world.weather = with_hours([20] * 13 + [hottest_hour] + [20] * 11, highest=highest)
    body = ask(client)
    found = {hour["level"] for hour in body["weather"]["hours"]}
    enough = {"caution": {"caution", "danger"}, "danger": {"danger"}}[body["status"]]
    assert found & enough or found == {"unknown"}


def test_hours_that_contradict_the_day_are_unknown(client, world):
    world.weather = with_hours([20] * 25, highest=44)
    body = ask(client)
    assert {hour["level"] for hour in body["weather"]["hours"]} == {"unknown"}
    assert body["status"] == "danger"


def test_an_hour_hotter_than_the_day_maximum_keeps_its_own_level(client, world):
    world.weather = with_hours(HOT_DAY, highest=30)
    body = ask(client)
    assert body["weather"]["hours"][13]["level"] == "danger"
    assert body["status"] == "danger", "the day is as hot as its hottest hour"
    warning = body["warnings"][0]
    assert (warning["hazard"], warning["severity"]) == ("heat", "danger")
    assert "44" in warning["title"]
    assert warning["advice"]["items"]
    assert body["weather"]["max_today_c"] == 44


@pytest.mark.parametrize("highest", [30, 41.5, None])
@pytest.mark.parametrize("hottest_hour", [38, 41.1, 42, 43.1, 59])
@pytest.mark.parametrize("at", [0, 13, 23, 24])
def test_the_day_never_looks_calmer_than_one_of_its_hours(client, world, highest, hottest_hour, at):
    hours = [30] * 25
    hours[at] = hottest_hour
    world.weather = with_hours(hours, highest=highest)
    body = ask(client)
    order = ["below", "caution", "danger"]
    known = [h["level"] for h in body["weather"]["hours"] if h["level"] != "unknown"]
    worst = max(known, key=order.index, default="below")
    assert worst == "below" or order.index(body["status"]) >= order.index(worst)


@pytest.mark.parametrize("temp", [41.5, 43.4])
def test_a_measured_heat_counts_for_the_hour_now_and_the_next(client, world, temp):
    # NOW is 14:00 in Ahmedabad. A newer measurement can come only after the full hour.
    world.weather = with_hours([38] * 25, temp=temp)
    level = "caution" if temp < 43 else "danger"
    assert levels(client)[13:17] == ["below", level, level, "below"]
    world.now += timedelta(minutes=9)
    assert levels(client)[13:17] == ["below", level, level, "below"]


def test_a_measured_danger_stays_while_nothing_newer_comes(client, world):
    world.weather = with_hours([38] * 25, temp=43.4)
    ask(client)
    world.weather = lambda: httpx.Response(500)
    world.now += timedelta(hours=1, minutes=30)
    assert levels(client)[15:17] == ["danger", "danger"]


@pytest.mark.parametrize(
    ("temp", "level"), [(30, "none"), (41.5, "caution"), (43.4, "danger"), (None, None)]
)
def test_the_measurement_has_its_own_level(client, world, temp, level):
    # The forecast is dangerous all day, so only this field tells what was measured.
    world.weather = with_hours([44] * 25, temp=temp)
    assert ask(client)["weather"]["measured_level"] == level


def test_an_old_or_missing_measurement_has_no_level(client, world):
    world.weather = with_hours([38] * 25, temp=44)
    world.weather["current"]["time"] -= 4 * 3600
    assert ask(client)["weather"]["measured_level"] is None
    world.now += timedelta(minutes=11)
    world.weather = lambda: httpx.Response(500)
    world.now += timedelta(days=2)
    assert ask(client)["weather"]["measured_level"] is None


@pytest.mark.parametrize("ends", [(42, None), (None, 42)])
@pytest.mark.parametrize(("highest", "level"), [(42, "unknown"), (43, "unknown"), (45, "danger")])
def test_a_missing_end_can_be_the_danger(client, world, ends, highest, level):
    world.weather = with_hours([38] * 13 + [*ends] + [38] * 10, highest=highest)
    assert levels(client)[13] == level


def test_a_measured_care_with_a_missing_end_is_not_sure(client, world):
    world.weather = with_hours([38] * 15 + [None] + [38] * 9, temp=42)
    assert levels(client)[14] == "unknown"


@pytest.mark.parametrize("bad", [None, "44", True, -200, 99, [], {}])
def test_one_bad_value_is_unknown_and_so_is_the_hour_before_it(client, world, bad):
    world.weather = with_hours([38] * 14 + [bad] + [38] * 10)
    found = levels(client)
    assert found[12:16] == ["below", "unknown", "unknown", "below"]


def test_a_bad_value_cannot_hide_the_hot_end_of_an_hour(client, world):
    world.weather = with_hours([38] * 13 + [44, None] + [38] * 10)
    assert levels(client)[12:15] == ["danger", "danger", "unknown"]


def test_nan_and_endless_values_are_unknown(client, world):
    body = with_hours([38] * 25)
    body["hourly"]["temperature_2m"][5:7] = [math.nan, math.inf]
    text = json.dumps(body)
    world.weather = lambda: httpx.Response(200, text=text)
    assert levels(client)[4:7] == ["unknown"] * 3


def spoil(name):
    def change(body):
        hourly = body["hourly"]
        times = hourly["time"]
        match name:
            case "no part":
                del body["hourly"]
            case "part is a list":
                body["hourly"] = [1, 2]
            case "no times":
                del hourly["time"]
            case "no values":
                del hourly["temperature_2m"]
            case "wrong unit":
                body["hourly_units"] = {"temperature_2m": "\N{DEGREE SIGN}F"}
            case "no unit":
                del body["hourly_units"]
            case "short values":
                hourly["temperature_2m"].pop()
            case "duplicate":
                times[7] = times[6]
            case "unsorted":
                times[6], times[7] = times[7], times[6]
            case "text time":
                times[3] = "2026-05-10T03:00"
            case "endless time":
                times[3] = 1e300
            case "empty":
                hourly["time"], hourly["temperature_2m"] = [], []
            case "between the hours":
                hourly["time"] = [t + 1800 for t in times]
            case "another day":
                hourly["time"] = [t - 7 * 86400 for t in times]

    return change


BROKEN = (
    "no part,part is a list,no times,no values,wrong unit,no unit,short values,duplicate,unsorted,"
    "text time,endless time,empty,between the hours,another day"
).split(",")


@pytest.mark.parametrize("name", BROKEN)
@pytest.mark.parametrize("highest", [38, 44])
def test_a_broken_hourly_part_changes_nothing_else(client, world, name, highest):
    world.weather = with_hours([38] * 25, highest=highest)
    good = ask(client)
    world.now += timedelta(minutes=11)
    spoil(name)(world.weather)
    broken = ask(client)
    times = [datetime.fromisoformat(body.pop("now")) for body in (good, broken)]
    assert times[1] - times[0] == timedelta(minutes=11)
    assert broken == good


@pytest.mark.parametrize("name", BROKEN)
def test_a_broken_hourly_part_alone_leaves_the_hours_unknown(client, world, name):
    world.weather = with_hours([38] * 25, highest=38)
    spoil(name)(world.weather)
    weather = ask(client)["weather"]
    for day in ("hours", "hours_tomorrow"):
        assert all(hour["level"] == "unknown" for hour in weather[day])
    assert weather["max_today_c"] == 38


def test_hours_alone_are_weather_too(client, world):
    world.weather = with_hours([30] * 24 + [44] * 25, tomorrow=None)
    del world.weather["current"]
    ask(client)
    world.weather = lambda: httpx.Response(500)
    world.now = DAY_START + timedelta(days=1, minutes=1)
    body = ask(client)
    assert body["status"] == "danger"
    weather = body["weather"]
    assert (weather["available"], weather["complete"]) == (True, False)
    assert weather["max_today_c"] == 44


def test_no_day_no_hours(client, world):
    world.weather = with_hours([44] * 25)
    del world.weather["daily"]
    assert ask(client)["weather"]["hours"] == []


def test_no_weather_no_hours(client, world):
    world.weather = lambda: httpx.Response(500)
    assert ask(client)["weather"]["hours"] == []


def test_an_old_forecast_can_warn_but_not_calm(client, world):
    world.weather = with_hours(HOT_DAY)
    ask(client)
    world.weather = lambda: httpx.Response(500)
    world.now += timedelta(hours=2)
    assert levels(client).count("below") == 19, "still fresh enough"
    world.now += timedelta(hours=1, minutes=1)
    found = levels(client)
    assert found[11:16] == ["unknown", "danger", "danger", "danger", "unknown"]
    assert "below" not in found


def test_an_earlier_answer_fills_a_gap(client, world):
    world.weather = with_hours(HOT_DAY)
    ask(client)
    world.now += timedelta(minutes=11)
    world.weather = with_hours([None] * 25, highest=None)
    assert levels(client)[13] == "danger"


@pytest.mark.parametrize(("hours", "count"), [(23, 23), (24, 24), (25, 25), (40, 24)])
def test_a_day_can_be_an_hour_shorter_or_longer(client, world, hours, count):
    world.weather = with_hours([30] * 48)
    days = world.weather["daily"]["time"]
    days[2] = days[1] + hours * 3600
    assert len(levels(client)) == count


def test_the_hours_change_to_the_new_day_at_midnight(client, world):
    world.weather = with_hours([30] * 24 + [44] * 25, tomorrow=44)
    assert set(levels(client)) == {"below", "danger"}
    world.now = DAY_START + timedelta(days=1, minutes=1)
    hours = ask(client)["weather"]["hours"]
    assert hours[0]["at"] == "2026-05-10T18:30:00Z"
    assert {hour["level"] for hour in hours} <= {"danger", "unknown"}


def test_the_hours_are_asked_for_in_the_same_request(client, world):
    ask(client)
    asked = [url for url in world.requests if "air-quality" not in url.host]
    assert len(asked) == 1
    assert asked[0].params["hourly"] == "temperature_2m"
    assert asked[0].params["current"] == "temperature_2m,uv_index"


def test_an_old_measurement_says_nothing_about_now(client, world):
    world.weather = with_hours([38] * 25, temp=44)
    world.weather["current"]["time"] -= 4 * 3600
    assert levels(client)[14] == "below"


def test_the_newest_forecast_wins(client, world):
    world.weather = with_hours([38] * 25)
    ask(client)
    world.now += timedelta(minutes=11)
    world.weather = with_hours([38] * 13 + [44] + [38] * 11, uv=None)
    assert levels(client)[13] == "danger"


HOT_TOMORROW = [30] * 11 + [40, 42, 44, 44, 42] + [38] * 8


def two_days(today, tomorrow, after=30, **day):
    """With the first hour of the day after, where the last hour of tomorrow ends."""
    hottest = [t for t in numbers(tomorrow) if t <= 60]
    maximums = {"highest": max(numbers(today)), "highest_tomorrow": max(hottest)} | day
    maximums["tomorrow"] = maximums.pop("highest_tomorrow")
    return with_hours([*today, *tomorrow, after], **maximums)


def tomorrow_levels(client):
    return [hour["level"] for hour in ask(client)["weather"]["hours_tomorrow"]]


def test_tomorrow_has_its_own_hours_with_the_same_limits(client, world):
    world.weather = two_days([30] * 24, HOT_TOMORROW)
    hours = ask(client)["weather"]["hours_tomorrow"]
    assert [h["level"] for h in hours] == (
        ["below"] * 11 + ["caution"] + ["danger"] * 3 + ["caution"] + ["below"] * 8
    )
    assert hours[0] == {"at": "2026-05-10T18:30:00Z", "temperature_c": 30, "level": "below"}
    assert hours[23]["at"] == "2026-05-11T17:30:00Z"


def weather_of(body, now=NOW):
    reading = Reading(body, now)
    return add_hours(AHMEDABAD, reading, read_weather(reading, now), now)


TOMORROWS = [[30] * 24, [59] * 24, [None] * 24, ["x"] * 24, HOT_TOMORROW]


@pytest.mark.parametrize("tomorrow", TOMORROWS)
@pytest.mark.parametrize("highest", [10, 30, 59, None, "x"])
@pytest.mark.parametrize("today", [[30] * 24, HOT_DAY[:24], [None] * 24])
@pytest.mark.parametrize("at", [0, 14, 23.9])
def test_tomorrow_changes_nothing_about_today(tomorrow, highest, today, at):
    now = DAY_START + timedelta(hours=at)
    # Midnight belongs to both days.
    body = two_days(today, [30, *tomorrow[1:]], highest_tomorrow=highest, now=now)
    alone = with_hours([*today, 30], highest=max(numbers(today)), now=now)
    found, expected = weather_of(body, now), weather_of(alone, now)
    del found["hours_tomorrow"], expected["hours_tomorrow"]
    assert found == expected


@pytest.mark.parametrize("bad", [None, "44", -200, 99])
def test_a_bad_value_tomorrow_is_unknown(client, world, bad):
    world.weather = two_days([30] * 24, [38] * 14 + [bad] + [38] * 9)
    assert tomorrow_levels(client)[12:16] == ["below", "unknown", "unknown", "below"]


@pytest.mark.parametrize("highest", [None, "44", 99])
def test_tomorrow_without_its_maximum_is_never_calm(client, world, highest):
    world.weather = two_days([30] * 24, HOT_TOMORROW, highest_tomorrow=highest)
    found = tomorrow_levels(client)
    assert set(found) == {"unknown", "danger"}
    assert found.count("danger") == 3


def test_a_maximum_of_tomorrow_above_every_hour_lifts_its_hours(client, world):
    world.weather = two_days([30] * 24, HOT_TOMORROW, highest_tomorrow=45.5)
    assert tomorrow_levels(client)[11:17] == ["danger"] * 5 + ["below"]
    world.now += timedelta(minutes=11)
    world.weather = two_days([30] * 24, [30] * 24, highest_tomorrow=44)
    assert set(tomorrow_levels(client)) == {"unknown"}, "the two contradict each other"


def test_the_last_hour_of_tomorrow_needs_its_end(client, world):
    world.weather = two_days([30] * 24, [30] * 24, after=None)
    assert tomorrow_levels(client) == ["below"] * 23 + ["unknown"]
    asked = [url for url in world.requests if "air-quality" not in url.host]
    assert asked[0].params["forecast_days"] == "3"


def test_an_old_forecast_of_tomorrow_can_warn_but_not_calm(client, world):
    world.weather = two_days([30] * 24, HOT_TOMORROW)
    ask(client)
    world.weather = lambda: httpx.Response(500)
    world.now += timedelta(hours=3, minutes=1)
    found = tomorrow_levels(client)
    assert found[11:16] == ["unknown", "danger", "danger", "danger", "unknown"]
    assert "below" not in found


def test_tomorrow_becomes_today_at_midnight(client, world):
    world.weather = two_days([30] * 24, HOT_TOMORROW)
    before = ask(client)["weather"]["hours_tomorrow"]
    world.weather = lambda: httpx.Response(500)
    world.now = DAY_START + timedelta(days=1, minutes=1)
    after = ask(client)["weather"]
    assert [h["at"] for h in after["hours"]] == [h["at"] for h in before]
    assert after["hours_tomorrow"] == [], "nobody asked for that day yet"


def test_a_measurement_before_midnight_counts_for_the_first_hour_of_tomorrow(client, world):
    world.now = DAY_START + timedelta(hours=23, minutes=30)
    world.weather = two_days([30] * 24, [30] * 24, temp=43.4, now=world.now)
    assert tomorrow_levels(client)[:2] == ["danger", "below"]


def test_a_day_after_without_tomorrow_has_no_hours(client, world):
    world.weather = two_days([30] * 24, [30] * 24)
    world.weather["daily"] = {k: v[:2] for k, v in world.weather["daily"].items()}
    weather = ask(client)["weather"]
    assert weather["hours_tomorrow"] == []
    assert len(weather["hours"]) == 24


@pytest.mark.parametrize("name", ["duplicate", "unsorted", "text time", "endless time"])
def test_a_fault_in_the_times_of_tomorrow_hides_no_danger_of_today(client, world, name):
    world.weather = two_days(HOT_DAY[:24], [30] * 24, highest=38)
    good = ask(client)
    times = world.weather["hourly"]["time"]
    today, tomorrow = times[:25], {"hourly": {"time": times[25:]}}
    spoil(name)(tomorrow)
    world.weather["hourly"]["time"] = today + tomorrow["hourly"]["time"]
    world.now += timedelta(minutes=11)
    broken = ask(client)
    assert broken["status"] == "danger"
    assert broken["weather"]["hours"] == good["weather"]["hours"]
    # What the first good answer said still fills the holes.
    good_tomorrow = good["weather"]["hours_tomorrow"]
    assert broken["weather"]["hours_tomorrow"] in (
        good_tomorrow,
        [h | {"temperature_c": None, "level": "unknown"} for h in good_tomorrow],
    )


@pytest.mark.parametrize("day", [0, 1])
def test_an_old_hot_hour_does_not_explain_a_maximum_that_the_new_hours_contradict(day):
    old, new = [30] * 14 + [44] + [30] * 9, [30] * 14 + [None] + [30] * 9
    days = [[30] * 24, [30] * 24]
    before = NOW - timedelta(hours=4)
    hot = {"highest": 44} if day == 0 else {"highest_tomorrow": 44}
    readings = []
    for hours, at in ((old, before), (new, NOW)):
        days[day] = hours
        readings.append(Reading(two_days(*days, now=at, **hot), at))
    reading = Reading(readings[1].body, NOW, earlier=(readings[0],))
    weather = add_hours(AHMEDABAD, reading, read_weather(reading, NOW), NOW)
    found = [hour["level"] for hour in weather[("hours", "hours_tomorrow")[day]]]
    assert found == ["unknown"] * 13 + ["danger"] * 2 + ["unknown"] * 9


def test_an_hour_that_may_reach_the_limit_stays_a_danger_beside_unsure_hours():
    before = NOW - timedelta(hours=4)
    old = Reading(with_hours([30] * 12 + [42] * 2 + [30] * 11, highest=44, now=before), before)
    body = with_hours([30] * 12 + [None] * 2 + [30] * 11, highest=44)
    reading = Reading(body, NOW, earlier=(old,))
    weather = add_hours(AHMEDABAD, reading, read_weather(reading, NOW), NOW)
    found = [hour["level"] for hour in weather["hours"]]
    assert found == ["unknown"] * 11 + ["danger"] * 3 + ["unknown"] * 10


def test_the_only_hot_reading_can_be_in_the_hours(client, world):
    world.weather = with_hours([44] * 25, highest=None)
    del world.weather["current"]
    body = ask(client)
    assert body["status"] == "danger"
    weather = body["weather"]
    assert (weather["available"], weather["complete"]) == (True, False)
    assert weather["max_today_c"] == 44


@pytest.mark.parametrize("holes", [[None] * 25, []])
def test_holes_do_not_replace_good_earlier_hours(client, world, holes):
    world.weather = with_hours(HOT_DAY, highest=44)
    before = ask(client)["weather"]["hours"]
    world.now += timedelta(minutes=11)
    world.weather = with_hours(holes, highest=44)  # current and daily are all there
    body = ask(client)
    assert body["weather"]["hours"] == before
    assert body["weather"]["complete"] is True
