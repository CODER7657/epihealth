"""Capture response bodies verbatim for the web and Android zone readers.

Regenerate with EPIHEALTH_WRITE_ZONES=1 python -m pytest tests/test_zone_contract.py.
"""

import json
import os
from datetime import timedelta
from pathlib import Path

from epihealth.zones import Zone

FIXTURE = Path(__file__).resolve().parents[2] / "android/server-zones.json"
FIRST = "00000000-0000-4000-8000-000000000001"
REPLACEMENT = "00000000-0000-4000-8000-000000000002"
SHORT = "00000000-0000-4000-8000-000000000003"
LATER = "00000000-0000-4000-8000-000000000004"


def website_time(when):
    """A time the way the website sends it (JavaScript toISOString)."""
    return when.strftime("%Y-%m-%dT%H:%M:%S.000Z")


def test_zone_lifecycle_answers(client, auth, world, monkeypatch):
    answers = {}

    def save(name, response, status):
        assert response.status_code == status, response.text
        answers[name] = {"status": response.status_code, "body": response.text}
        return response.json() if response.content else None

    def read(name):
        return save(name, client.get("/api/zones"), 200)["features"]

    def post(name, payload, status=201):
        saved = save(name, client.post("/api/zones", json=payload, headers=auth), status)
        answers[name]["request"] = payload  # the web tests send exactly this
        return saved

    def end(name, zone_id, status=204):
        return save(name, client.delete(f"/api/zones/{zone_id}", headers=auth), status)

    first = {
        "id": FIRST,
        "title": "  Market   warning  ",
        "hazard": "heat",
        "severity": "caution",
        "geometry": {
            "type": "Polygon",
            "coordinates": [[[72.5, 23.0], [72.6, 23.0], [72.6, 23.1], [72.5, 23.1], [72.5, 23.0]]],
        },
        "expires_at": website_time(world.now + timedelta(hours=2)),
    }
    saved = post("postNew", first)
    assert saved["properties"]["title"] == "Market warning"
    assert read("new") == [saved]

    # The website can replace a zone by ending it and drawing another one.
    post("conflict", first | {"severity": "danger"}, 409)
    world.now += timedelta(minutes=1)
    changed = post(
        "postChanged",
        first
        | {
            "id": REPLACEMENT,
            "title": "Market danger",
            "severity": "danger",
        },
    )
    assert end("endOriginal", FIRST) is None
    short = post(
        "postShort",
        first
        | {
            "id": SHORT,
            "title": "Short warning",
            "expires_at": website_time(world.now + timedelta(minutes=1)),
        },
    )
    assert read("changed") == [changed, short]

    # Simulate a damaged feature on the wire. The route still serializes the real answer.
    feature = Zone.feature
    with monkeypatch.context() as patch:
        patch.setattr(
            Zone,
            "feature",
            lambda zone: (
                feature(zone) | {"geometry": None} if zone.id == REPLACEMENT else feature(zone)
            ),
        )
        assert read("broken") == [changed | {"geometry": None}, short]

    world.now += timedelta(minutes=1)
    assert read("expired") == [changed]
    assert end("endReplacement", REPLACEMENT) is None
    assert read("removed") == []
    end("endMissing", REPLACEMENT, 404)

    later = post(
        "postLater",
        first
        | {
            "id": LATER,
            "title": "Later danger",
            "severity": "danger",
            "starts_at": website_time(world.now + timedelta(minutes=30)),
        },
    )
    assert read("later") == [later]

    if os.environ.get("EPIHEALTH_WRITE_ZONES") == "1":
        FIXTURE.write_text(
            json.dumps(answers, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
        )
    assert json.loads(FIXTURE.read_text(encoding="utf-8")) == answers
