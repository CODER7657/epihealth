import os
from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from typing import Any

import httpx
import psycopg
import pytest
from fastapi.testclient import TestClient
from psycopg.conninfo import conninfo_to_dict

from epihealth.app import create_app
from epihealth.auth import token_hash
from epihealth.postgis import PostgisStore, make_table
from epihealth.zones import MemoryStore

CELSIUS = "\N{DEGREE SIGN}C"
MARK = "made by the EpiHealth tests"
NOW = datetime(2026, 5, 10, 8, 30, tzinfo=UTC)
AIR_FIELDS = ("pm2_5", "pm10", "nitrogen_dioxide", "sulphur_dioxide", "carbon_monoxide", "ozone")
CLEAN = {
    "pm2_5": 20,
    "pm10": 40,
    "nitrogen_dioxide": 10,
    "sulphur_dioxide": 5,
    "carbon_monoxide": 300,
    "ozone": 30,
}


def weather_body(
    now: datetime = NOW,
    highest: Any = 30,
    uv: Any = 1,
    temp: Any = 28,
    yesterday: Any = 10,
    tomorrow: Any = 10,
) -> dict:
    """Three days like the real API. A day starts at midnight in Ahmedabad."""
    local = now + timedelta(hours=5, minutes=30)
    today = local.replace(hour=0, minute=0, second=0, microsecond=0) - timedelta(
        hours=5, minutes=30
    )
    days = [int((today + timedelta(days=n)).timestamp()) for n in (-1, 0, 1)]
    return {
        "current": {"time": int(now.timestamp()), "temperature_2m": temp, "uv_index": uv},
        "current_units": {"temperature_2m": "\N{DEGREE SIGN}C"},
        "daily_units": {"temperature_2m_max": "\N{DEGREE SIGN}C"},
        "daily": {"time": days, "temperature_2m_max": [yesterday, highest, tomorrow]},
    }


def air_body(now: datetime = NOW, **values: Any) -> dict:
    """72 hours like the real API: two past days and today, including hours still to come."""
    start = now.replace(hour=0, minute=0, second=0, microsecond=0) - timedelta(days=2)
    times = [(start + timedelta(hours=h)).strftime("%Y-%m-%dT%H:%M") for h in range(72)]
    chosen = {**CLEAN, **values}
    hourly = {k: v if isinstance(v, list) else [v] * 72 for k, v in chosen.items()}
    return {
        "hourly": {"time": times, **hourly},
        "hourly_units": {name: "μg/m³" for name in AIR_FIELDS},
    }


class World:
    """A clock and two fake data providers that tests can change or break."""

    def __init__(self) -> None:
        self.now = NOW
        self.weather: Callable[[], httpx.Response] | dict = weather_body()
        self.air: Callable[[], httpx.Response] | dict = air_body()
        self.requests: list[httpx.URL] = []

    def handle(self, request: httpx.Request) -> httpx.Response:
        self.requests.append(request.url)
        answer = self.air if "air-quality" in request.url.host else self.weather
        return answer() if callable(answer) else httpx.Response(200, json=answer)


@pytest.fixture
def world() -> World:
    return World()


@pytest.fixture(scope="session")
def database_url() -> str:
    url = os.environ.get("EPIHEALTH_TEST_DATABASE_URL")
    if not url:
        pytest.skip("no EPIHEALTH_TEST_DATABASE_URL")
    name = conninfo_to_dict(url).get("dbname", "")
    assert str(name).endswith("_test"), "these tests empty the zones table"
    return url


@pytest.fixture
def empty_database(database_url: str):
    """A new table for each test. A table that the tests didn't make is never deleted."""
    with psycopg.connect(database_url, autocommit=True) as connection:
        clear(connection)
        make_table(database_url)
        connection.execute(f"COMMENT ON TABLE zones IS '{MARK}'")
        yield database_url
        clear(connection)


def clear(connection: psycopg.Connection) -> None:
    exists, mark = connection.execute(
        "SELECT to_regclass('zones') IS NOT NULL, obj_description(to_regclass('zones'))"
    ).fetchone()
    if exists and mark != MARK:
        pytest.exit("The test database has a zones table that the tests didn't make.", 2)
    connection.execute("DROP TABLE IF EXISTS zones")


@pytest.fixture
def store(request):
    """Memory, unless a test file asks for both kinds with BOTH_STORES."""
    if getattr(request, "param", "memory") == "memory":
        return MemoryStore()
    return PostgisStore(request.getfixturevalue("empty_database"))


BOTH_STORES = pytest.mark.parametrize("store", ["memory", "postgis"], indirect=True)


@pytest.fixture
def client(world: World, store, tmp_path):
    app = create_app(
        {"Dr Test": token_hash("test-token"), "Dr Two": token_hash("other-token")},
        store=store,
        transport=httpx.MockTransport(world.handle),
        clock=lambda: world.now,
        web=tmp_path / "none",
    )
    with TestClient(app) as test_client:
        yield test_client


@pytest.fixture
def auth() -> dict[str, str]:
    return {"Authorization": "Bearer test-token"}
