"""Live data from Open-Meteo: free for non-commercial use, no key needed."""

import asyncio
import logging
import math
from collections.abc import Callable
from dataclasses import dataclass, replace
from datetime import UTC, datetime, timedelta
from typing import Any

import httpx

WEATHER_URL = "https://api.open-meteo.com/v1/forecast"
AIR_URL = "https://air-quality-api.open-meteo.com/v1/air-quality"
FRESH_FOR = timedelta(minutes=10)
RETRY_AFTER = timedelta(minutes=1)
KEEP_FOR = timedelta(hours=12)

logger = logging.getLogger("uvicorn.error")

Clock = Callable[[], datetime]


def utc_now() -> datetime:
    return datetime.now(UTC)


def number(value: Any) -> float | None:
    """A finite number, or None. Feeds send null for gaps."""
    if isinstance(value, bool) or not isinstance(value, int | float):
        return None
    try:
        found = float(value)
    except OverflowError:  # a whole number too big for a float
        return None
    return found if math.isfinite(found) else None


def parse_time(value: Any) -> datetime:
    if not isinstance(value, str):
        raise ValueError("time is not text")
    parsed = datetime.fromisoformat(value)
    return parsed.replace(tzinfo=UTC) if parsed.tzinfo is None else parsed.astimezone(UTC)


@dataclass(frozen=True)
class Reading:
    body: dict[str, Any]
    fetched_at: datetime
    update_failed: bool = False  # a newer answer was asked for, but did not come
    earlier: tuple["Reading", ...] = ()  # older answers that fill gaps in this one, newest first


# Says if an answer is (usable at all, complete).
Check = Callable[[Reading, datetime], tuple[bool, bool]]


class Feed:
    """One API. Reuses answers for ten minutes and falls back to the last good one."""

    def __init__(
        self,
        client: httpx.AsyncClient,
        url: str,
        params: dict[str, str],
        check: Check,
        clock: Clock = utc_now,
    ) -> None:
        self._client, self._url, self._params = client, url, params
        self._check, self._clock = check, clock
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
                    new = Reading(body, now)
                    usable, complete = self._check(new, now)
                    if usable:
                        if good and not complete:
                            older = (replace(good, earlier=()), *good.earlier)
                            kept = tuple(r for r in older if now - r.fetched_at < KEEP_FOR)
                            new = replace(new, earlier=kept)
                        self._good[key] = new
                        return new
            if good and now - good.fetched_at < KEEP_FOR:
                return replace(good, update_failed=True)
            return None

    async def _fetch(self, lat: float, lon: float) -> dict[str, Any] | None:
        """Tries twice, because one lost connection is common."""
        problem = ""
        for _ in range(2):
            try:
                response = await self._client.get(
                    self._url, params={"latitude": lat, "longitude": lon, **self._params}
                )
                response.raise_for_status()
                body = response.json()
                if isinstance(body, dict):
                    return body
                problem = "not an object"
            except httpx.HTTPStatusError as error:
                problem = f"status {error.response.status_code}"
                if error.response.status_code == 429:
                    break  # asked to slow down, so don't ask again now
            except (httpx.HTTPError, ValueError) as error:
                problem = type(error).__name__
        # No address in the log: it holds the place.
        logger.warning("%s gave no data: %s", httpx.URL(self._url).host, problem)
        return None


def weather_feed(client: httpx.AsyncClient, check: Check, clock: Clock = utc_now) -> Feed:
    return Feed(
        client,
        WEATHER_URL,
        {
            "current": "temperature_2m,uv_index",
            "daily": "temperature_2m_max",
            "hourly": "temperature_2m",
            # Around midnight the provider can still answer with the old day. And the last hour of
            # tomorrow ends with the first of the day after.
            "past_days": "1",
            "forecast_days": "3",
            "timezone": "auto",
            "timeformat": "unixtime",
        },
        check,
        clock,
    )


def air_feed(client: httpx.AsyncClient, check: Check, clock: Clock = utc_now) -> Feed:
    return Feed(
        client,
        AIR_URL,
        {
            "hourly": "pm2_5,pm10,nitrogen_dioxide,sulphur_dioxide,carbon_monoxide,ozone",
            "past_days": "2",
            "forecast_days": "1",
            "timezone": "UTC",
        },
        check,
        clock,
    )
