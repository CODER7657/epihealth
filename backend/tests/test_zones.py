import json
from concurrent.futures import ThreadPoolExecutor
from datetime import timedelta

import pytest
from conftest import BOTH_STORES, NOW

from epihealth import zones as zones_module

pytestmark = BOTH_STORES

SQUARE = [[72.55, 23.0], [72.6, 23.0], [72.6, 23.05], [72.55, 23.05], [72.55, 23.0]]
HOLE = [[72.57, 23.02], [72.58, 23.02], [72.58, 23.03], [72.57, 23.03], [72.57, 23.02]]


def zone(**changes):
    body = {
        "title": "Test heat zone",
        "hazard": "heat",
        "severity": "danger",
        "geometry": {"type": "Polygon", "coordinates": [SQUARE]},
        "expires_at": (NOW + timedelta(hours=6)).isoformat(),
    }
    return body | changes


def shape(*rings, kind="Polygon"):
    return zone(geometry={"type": kind, "coordinates": list(rings)})


def listed(client):
    return client.get("/api/zones").json()["features"]


def test_an_official_draws_a_zone_and_everyone_sees_it(client, auth):
    made = client.post("/api/zones", json=shape(SQUARE, HOLE), headers=auth)
    assert made.status_code == 201
    (seen,) = listed(client)
    assert seen == made.json()
    assert seen["geometry"]["coordinates"] == [SQUARE, HOLE]
    assert seen["properties"]["created_by"] == "Dr Test"
    assert seen["properties"]["advice"]["source"]["url"].startswith("https://")


@pytest.mark.parametrize(
    "header",
    [None, "", "Bearer", "Bearer ", "Bearer wrong", "Basic test-token", "test-token",
     "Bearer test-token extra", "Bearer TEST-TOKEN"],
)  # fmt: skip
def test_only_officials_may_create_or_end_zones(client, auth, header):
    zone_id = client.post("/api/zones", json=zone(), headers=auth).json()["id"]
    headers = {} if header is None else {"Authorization": header}
    assert client.post("/api/zones", json=zone(), headers=headers).status_code == 401
    assert client.delete(f"/api/zones/{zone_id}", headers=headers).status_code == 401
    assert client.get("/api/me", headers=headers).status_code == 401
    assert len(listed(client)) == 1


def test_the_token_decides_the_name_not_the_request(client, auth):
    response = client.post("/api/zones", json=zone(created_by="Minister"), headers=auth)
    assert response.status_code == 422
    assert client.get("/api/me", headers=auth).json() == {"name": "Dr Test"}


def test_ending_a_zone(client, auth):
    zone_id = client.post("/api/zones", json=zone(), headers=auth).json()["id"]
    assert client.delete(f"/api/zones/{zone_id}", headers=auth).status_code == 204
    assert listed(client) == []
    assert client.delete(f"/api/zones/{zone_id}", headers=auth).status_code == 404
    assert client.delete("/api/zones/nothing", headers=auth).status_code == 404


def test_zones_disappear_when_they_expire(client, auth, world):
    client.post("/api/zones", json=zone(), headers=auth)
    world.now = NOW + timedelta(hours=6) - timedelta(seconds=1)
    assert len(listed(client)) == 1
    world.now = NOW + timedelta(hours=6)
    assert listed(client) == []


def test_later_and_overlapping_zones_are_all_listed(client, auth):
    later = (NOW + timedelta(hours=1)).isoformat()
    client.post("/api/zones", json=zone(starts_at=later), headers=auth)
    client.post("/api/zones", json=zone(hazard="air"), headers=auth)
    starts = [f["properties"]["starts_at"] for f in listed(client)]
    assert starts == ["2026-05-10T09:30:00Z", "2026-05-10T08:30:00Z"]


BOWTIE = [[72.55, 23.0], [72.6, 23.05], [72.6, 23.0], [72.55, 23.05], [72.55, 23.0]]
SWAPPED = [[lat, lon] for lon, lat in SQUARE]
DELHI = [[lon + 4.6, lat + 5.6] for lon, lat in SQUARE]


@pytest.mark.parametrize(
    ("body", "words"),
    [
        (shape(BOWTIE), "must not cross"),
        (shape(SWAPPED), "swapped"),
        (shape(DELHI), "outside Ahmedabad"),
        (shape(SQUARE, DELHI), "outside Ahmedabad"),
        (shape(HOLE, SQUARE), "not valid"),
        (shape(SQUARE[:-1]), "end where it starts"),
        (shape(SQUARE[:2] + SQUARE[:1]), "at least 3 corners"),
        (shape([[72.55, 23.0], [72.57, 23.0], [72.6, 23.0], [72.55, 23.0]]), "not valid"),
        (shape([[72.55, 23.0]] * 5), "not valid"),
        (shape([[72.55, 23.0, 9]] * 5), "exactly"),
        (shape([["72.55", 23.0]] * 5), "two numbers"),
        (shape([[True, 23.0]] * 5), "two numbers"),
        (shape([[None, 23.0]] * 5), "two numbers"),
        (shape("abc"), "list of points"),
        (shape(), "no points"),
        (shape(SQUARE * 101), "too many points"),
        (shape([SQUARE], kind="MultiPolygon"), "one polygon"),
        (zone(geometry={}), "one polygon"),
        (zone(hazard="magic"), "hazard must be"),
        (zone(severity="low"), "severity must be"),
        (zone(title="  a "), "3 to 80"),
        (zone(title="x" * 81), "3 to 80"),
        (zone(title="abc\u202egnp"), "hidden"),
        (zone(title="abc\x00def"), "hidden"),
        (zone(expires_at=NOW.isoformat()), "in the future"),
        (zone(expires_at=(NOW + timedelta(days=31)).isoformat()), "30 days"),
        (zone(expires_at="2026-05-10T12:00:00"), "expires_at"),
        (zone(expires_at="soon"), "expires_at"),
        (zone(starts_at=(NOW + timedelta(hours=7)).isoformat()), "end after it starts"),
    ],
)
def test_bad_zones_are_refused_with_a_plain_reason(client, auth, body, words):
    response = client.post("/api/zones", json=body, headers=auth)
    assert response.status_code == 422, response.text
    assert words in response.json()["detail"]
    assert listed(client) == []


@pytest.mark.parametrize("text", ["", "[]", "null", "{", '{"title": NaN}', "[" * 50_000])
def test_broken_json_is_refused(client, auth, text):
    headers = auth | {"Content-Type": "application/json"}
    assert client.post("/api/zones", content=text, headers=headers).status_code in (400, 422)


def test_infinite_numbers_are_refused(client, auth):
    text = json.dumps(zone()).replace("72.55", "1e999")
    headers = auth | {"Content-Type": "application/json"}
    assert client.post("/api/zones", content=text, headers=headers).status_code == 422


def test_large_bodies_are_refused_without_a_token(client):
    assert client.post("/api/zones", content=b"x" * 100_001).status_code == 413
    pieces = (b"x" * 10_000 for _ in range(20))
    assert client.post("/api/zones", content=pieces).status_code == 413


def test_html_in_a_title_is_kept_as_text(client, auth):
    title = "<img src=x onerror=alert(1)>"
    client.post("/api/zones", json=zone(title=title), headers=auth)
    response = client.get("/api/zones")
    assert response.json()["features"][0]["properties"]["title"] == title
    assert response.headers["content-type"] == "application/json"
    assert response.headers["x-content-type-options"] == "nosniff"
    assert "default-src 'self'" in response.headers["content-security-policy"]


def test_hindi_and_gujarati_titles_work(client, auth):
    for title in ("गर्मी का खतरा क्षेत्र", "ગરમીનો ભય વિસ્તાર"):
        assert client.post("/api/zones", json=zone(title=title), headers=auth).status_code == 201


def test_the_limit_holds_when_many_arrive_together(client, auth, monkeypatch):
    monkeypatch.setattr(zones_module, "MAX_ZONES", 5)
    with ThreadPoolExecutor(8) as pool:
        codes = list(
            pool.map(
                lambda _: client.post("/api/zones", json=zone(), headers=auth).status_code,
                range(20),
            )
        )
    assert codes.count(201) == 5
    assert codes.count(422) == 15


KEY = "3f1c9a52-7d0e-4b6a-9c41-0a5b6c7d8e9f"
OTHER = {"Authorization": "Bearer other-token"}


def test_saving_the_same_form_twice_makes_one_zone(client, auth, world):
    first = client.post("/api/zones", json=zone(id=KEY), headers=auth)
    world.now += timedelta(minutes=2)  # the official tries again a bit later
    again = client.post("/api/zones", json=zone(id=KEY), headers=auth)
    assert (first.status_code, again.status_code) == (201, 201)
    assert first.json()["id"] == KEY
    assert again.json() == first.json()
    assert listed(client) == [first.json()]


def test_a_retry_works_when_the_first_try_took_the_last_place(client, auth, monkeypatch):
    monkeypatch.setattr(zones_module, "MAX_ZONES", 1)
    first = client.post("/api/zones", json=zone(id=KEY), headers=auth)
    assert client.post("/api/zones", json=zone(id=KEY), headers=auth).json() == first.json()
    assert client.post("/api/zones", json=zone(), headers=auth).status_code == 422


def test_a_start_time_that_passed_between_two_tries_is_the_same_form(client, auth, world):
    body = zone(id=KEY, starts_at=(NOW + timedelta(minutes=1)).isoformat())
    first = client.post("/api/zones", json=body, headers=auth)
    world.now += timedelta(minutes=2)
    assert client.post("/api/zones", json=body, headers=auth).json() == first.json()


@pytest.mark.parametrize(
    "changes",
    [
        {"title": "Another title"},
        {"hazard": "air"},
        {"severity": "caution"},
        {"expires_at": (NOW + timedelta(hours=7)).isoformat()},
        {"starts_at": (NOW + timedelta(hours=1)).isoformat()},
        {"geometry": {"type": "Polygon", "coordinates": [HOLE]}},
    ],
)
def test_a_changed_form_is_not_called_saved(client, auth, changes):
    first = client.post("/api/zones", json=zone(id=KEY), headers=auth).json()
    answer = client.post("/api/zones", json=zone(id=KEY, **changes), headers=auth)
    assert (answer.status_code, "already saved" in answer.json()["detail"]) == (409, True)
    assert listed(client) == [first]


def test_a_retry_does_not_bring_back_an_ended_zone(client, auth):
    client.post("/api/zones", json=zone(id=KEY), headers=auth)
    client.delete(f"/api/zones/{KEY}", headers=auth)
    assert client.post("/api/zones", json=zone(id=KEY), headers=auth).status_code == 409
    assert listed(client) == []


def test_another_official_cannot_take_over_an_id(client, auth):
    first = client.post("/api/zones", json=zone(id=KEY), headers=auth).json()
    assert client.post("/api/zones", json=zone(id=KEY), headers=OTHER).status_code == 409
    assert listed(client) == [first]


@pytest.mark.parametrize("bad", ["", "x", 5, "' OR 1=1 --", KEY[:-1]])
def test_an_id_must_be_a_uuid(client, auth, bad):
    answer = client.post("/api/zones", json=zone(id=bad), headers=auth)
    assert (answer.status_code, "id" in answer.json()["detail"]) == (422, True)


def test_the_same_form_sent_many_times_at_once_makes_one_zone(client, auth):
    with ThreadPoolExecutor(4) as pool:
        send = lambda _: client.post("/api/zones", json=zone(id=KEY), headers=auth)  # noqa: E731
        answers = list(pool.map(send, range(12)))
    assert {answer.status_code for answer in answers} == {201}
    assert len({answer.text for answer in answers}) == 1
    assert len(listed(client)) == 1
