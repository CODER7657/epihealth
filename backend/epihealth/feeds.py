"""Live data from Open-Meteo: free for non-commercial use, no key needed."""

import asyncio
import math
from collections.abc import Callable
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Any

import httpx

WEATHER_URL = "https://api.open-meteo.com/v1/forecast"
AIR_URL = "https://air-quality-api.open-meteo.com/v1/air-quality"
FRESH_FOR = timedelta(minutes=10)
RETRY_AFTER = timedelta(minutes=1)
KEEP_FOR = timedelta(hours=12)

Clock = Callable[[], datetime]


def utc_now() -> datetime:
    return datetime.now(UTC)


def number(value: Any) -> float | None:
    """A finite number, or None. Feeds send null for gaps."""
    if isinstance(value, bool) or not isinstance(value, int | float):
        return None
    return float(value) if math.isfinite(value) else None


def parse_time(value: Any) -> datetime:
    if not isinstance(value, str):
        raise ValueError("time is not text")
    parsed = datetime.fromisoformat(value)
    return parsed.replace(tzinfo=UTC) if parsed.tzinfo is None else parsed.astimezone(UTC)


@dataclass(frozen=True)
class Reading:
    body: dict[str, Any]
    fetched_at: datetime


class Feed:
    """One API. Reuses answers for ten minutes and falls back to the last good one."""

    def __init__(
        self, client: httpx.AsyncClient, url: str, params: dict[str, str], clock: Clock = utc_now
    ) -> None:
        self._client, self._url, self._params, self._clock = client, url, params, clock
        self._good: dict[tuple[float, float], Reading] = {}
        self._tried: dict[tuple[float, float], datetime] = {}
        self._locks: dict[tuple[float, float], asyncio.Lock] = {}

    async def get(self, lat: float, lon: float) -> Reading | None:
        key = (lat, lon)
        async with self._locks.setdefault(key, asyncio.Lock()):
            now = self._clock()
            good = self._good.get(key)
            if good and now - good.fetched_at < FRESH_FOR:
                return good
            tried = self._tried.get(key)
            if tried is None or now - tried >= RETRY_AFTER:
                self._tried[key] = now
                body = await self._fetch(lat, lon)
                if body is not None:
                    good = self._good[key] = Reading(body, now)
            return good if good and now - good.fetched_at < KEEP_FOR else None

    async def _fetch(self, lat: float, lon: float) -> dict[str, Any] | None:
        try:
            response = await self._client.get(
                self._url, params={"latitude": lat, "longitude": lon, **self._params}
            )
            response.raise_for_status()
            body = response.json()
        except (httpx.HTTPError, ValueError):
            return None
        return body if isinstance(body, dict) else None


def weather_feed(client: httpx.AsyncClient, clock: Clock = utc_now) -> Feed:
    return Feed(
        client,
        WEATHER_URL,
        {
            "current": "temperature_2m,uv_index",
            "daily": "temperature_2m_max",
            "forecast_days": "1",
            "timezone": "auto",
            "timeformat": "unixtime",
        },
        clock,
    )


def air_feed(client: httpx.AsyncClient, clock: Clock = utc_now) -> Feed:
    return Feed(
        client,
        AIR_URL,
        {
            "hourly": "pm2_5,pm10,nitrogen_dioxide,sulphur_dioxide,carbon_monoxide,ozone",
            "past_days": "2",
            "forecast_days": "1",
            "timezone": "UTC",
        },
        clock,
    )
