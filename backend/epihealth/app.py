"""The web API. Run: uvicorn epihealth.app:from_env --factory --no-access-log"""

import asyncio
import logging
import os
from collections.abc import AsyncIterator, Mapping
from contextlib import asynccontextmanager
from datetime import datetime
from pathlib import Path
from typing import Annotated, Any
from uuid import UUID

import httpx
from fastapi import Depends, FastAPI, Header, HTTPException, Query, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from fastapi.staticfiles import StaticFiles
from pydantic import AwareDatetime, BaseModel, ConfigDict
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from .auth import find_official, parse_officials
from .city import AHMEDABAD, City
from .conditions import assess, grade, read_air, read_weather, stamp
from .feeds import Clock, Reading, air_feed, utc_now, weather_feed
from .hours import add_hours
from .postgis import PostgisStore, PostgresSyncStore
from .sync import MAX_SYNC_BODY, SYNC_PATH, MemorySyncStore, SyncStore, sync_router
from .zones import MemoryStore, StoreDown, ZoneError, ZoneStore, new_zone

log = logging.getLogger(__name__)

MAX_BODY = 100_000
WEB = Path(__file__).resolve().parents[2] / "web" / "dist"
TILES = "https://tile.openstreetmap.org"
HEADERS = {
    "Content-Security-Policy": f"default-src 'self'; img-src 'self' data: blob: {TILES}; "
    f"connect-src 'self' {TILES}; worker-src 'self' blob:; style-src 'self' 'unsafe-inline'; "
    "object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'",
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "strict-origin-when-cross-origin",
    "Permissions-Policy": "geolocation=(self), camera=(), microphone=()",
}


class ZoneIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    title: str
    hazard: str
    severity: str
    geometry: dict[str, Any]
    expires_at: AwareDatetime
    starts_at: AwareDatetime | None = None
    id: UUID | None = None  # chosen by the page, so that a retry can't make a second zone


class Guard:
    """Adds security headers and refuses large bodies before they are read into memory."""

    def __init__(self, app: ASGIApp) -> None:
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        sync = scope["path"].rstrip("/") == SYNC_PATH
        limit = MAX_SYNC_BODY if sync else MAX_BODY
        body, more = bytearray(), True
        while more:
            message = await receive()
            if message["type"] == "http.disconnect":
                return
            piece = message.get("body", b"")
            more = message.get("more_body", False)
            if len(body) + len(piece) > limit:
                too_big = JSONResponse({"detail": "The request is too large."}, 413, HEADERS)
                await too_big(scope, receive, send)
                return
            body += piece
        if sync and body and scope["method"] not in ("POST", "PUT"):
            await JSONResponse({"detail": "No body expected."}, 422, HEADERS)(scope, receive, send)
            return
        sent = False

        async def replay() -> Message:
            nonlocal sent
            if sent:
                return await receive()
            sent = True
            return {"type": "http.request", "body": bytes(body), "more_body": False}

        async def with_headers(message: Message) -> None:
            if message["type"] == "http.response.start":
                extra = [(k.lower().encode(), v.encode()) for k, v in HEADERS.items()]
                if sync:
                    extra.append((b"cache-control", b"no-store"))
                message["headers"] = [*message.get("headers", []), *extra]
            await send(message)

        await self.app(scope, replay, with_headers)


def create_app(
    officials: Mapping[str, str],
    *,
    store: ZoneStore | None = None,
    sync_store: SyncStore | None = None,
    city: City = AHMEDABAD,
    transport: httpx.AsyncBaseTransport | None = None,
    clock: Clock = utc_now,
    web: Path = WEB,
) -> FastAPI:
    zones: ZoneStore = store or MemoryStore()
    client = httpx.AsyncClient(timeout=8, transport=transport)

    def weather_check(got: Reading, now: datetime) -> tuple[bool, bool]:
        # The hours count too: they can hold the only hot value, and an answer with holes in
        # them must not replace the earlier one.
        found = add_hours(city, got, read_weather(got, now), now)
        hours = found["hours"] + found["hours_tomorrow"]
        whole = all(hour["temperature_c"] is not None for hour in hours)
        return found["available"], found["complete"] and whole

    weather = weather_feed(client, weather_check, clock)
    air = air_feed(client, lambda got, now: grade(read_air(got, now)), clock)

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        yield
        await client.aclose()

    app = FastAPI(title="EpiHealth prototype", lifespan=lifespan)
    app.add_middleware(Guard)
    app.include_router(sync_router(sync_store or MemorySyncStore(), clock))

    @app.exception_handler(RequestValidationError)
    async def plain_error(_: Request, error: RequestValidationError) -> JSONResponse:
        # Names the field only: the value that was sent is not repeated back.
        fields = {".".join(str(part) for part in item["loc"][1:]) for item in error.errors()}
        named = ", ".join(sorted(filter(None, fields))) or "the request"
        return JSONResponse({"detail": f"Missing or not valid: {named}."}, 422)

    @app.exception_handler(ZoneError)
    async def zone_error(_: Request, error: ZoneError) -> JSONResponse:
        return JSONResponse({"detail": str(error)}, error.status)

    @app.exception_handler(StoreDown)
    async def store_down(request: Request, _: StoreDown) -> JSONResponse:
        if request.url.path == SYNC_PATH:
            return JSONResponse({"detail": "Sync unavailable. Check before retrying."}, 503)
        detail = "The zones can't be read right now."
        if request.method != "GET":  # the answer to a save can get lost after it worked
            detail = "The zone database didn't answer. Check the list before you try again."
        return JSONResponse({"detail": detail}, 503)

    def official(authorization: Annotated[str | None, Header()] = None) -> str:
        name = find_official(officials, authorization)
        if name is None:
            raise HTTPException(401, "Not a valid token.", {"WWW-Authenticate": "Bearer"})
        return name

    Official = Annotated[str, Depends(official)]

    @app.get("/api/city")
    def get_city() -> dict[str, Any]:
        center = {"lat": city.lat, "lon": city.lon}
        return {"id": city.id, "name": city.name, "center": center, "bbox": list(city.bbox)}

    @app.get("/api/me")
    def get_me(name: Official) -> dict[str, str]:
        return {"name": name}

    @app.get("/api/zones")
    def get_zones() -> dict[str, Any]:
        now = clock()
        features = [zone.feature() for zone in zones.open_zones(now)]
        # The page uses this time, because a phone's own clock can be wrong.
        return {"type": "FeatureCollection", "now": stamp(now), "features": features}

    @app.post("/api/zones", status_code=201)
    def post_zone(name: Official, sent: ZoneIn) -> dict[str, Any]:
        now: datetime = clock()
        zone = new_zone(**sent.model_dump(), official=name, city=city, now=now)
        return zones.add(zone, now).feature()

    @app.delete("/api/zones/{zone_id}", status_code=204)
    def end_zone(zone_id: str, name: Official) -> Response:
        if not zones.end(zone_id, name, clock()):
            raise HTTPException(404, "No open zone with this id.")
        return Response(status_code=204)

    @app.get("/api/conditions")
    async def get_conditions(
        lat: Annotated[float, Query(ge=-90, le=90, allow_inf_nan=False)],
        lon: Annotated[float, Query(ge=-180, le=180, allow_inf_nan=False)],
    ) -> dict[str, Any]:
        # Rounded here too, so an exact position never goes on to the data provider.
        near = (round(lat, 1), round(lon, 1))
        west, south, east, north = city.bbox
        edge = 0.051  # rounding on the device can move a place this far
        if not (south - edge <= lat <= north + edge and west - edge <= lon <= east + edge):
            raise HTTPException(422, f"This place is outside {city.name}.")
        weather_now, air_now = await asyncio.gather(weather.get(*near), air.get(*near))
        now = clock()
        weather_today = add_hours(city, weather_now, read_weather(weather_now, now), now)
        result = assess(city, weather_today, read_air(air_now, now))
        # For the app's background check, when the zones can't be read.
        return {"now": stamp(now), "area": {"lat": near[0], "lon": near[1]}, **result}

    if web.is_dir():
        app.mount("/", StaticFiles(directory=web, html=True))
    return app


def from_env() -> FastAPI:
    officials = parse_officials(os.environ.get("EPIHEALTH_OFFICIALS", ""))
    url = os.environ.get("EPIHEALTH_DATABASE_URL", "").strip()
    if not url:
        log.warning("No EPIHEALTH_DATABASE_URL: zones are lost on restart, as are sync spaces.")
        return create_app(officials)
    return create_app(officials, store=PostgisStore(url), sync_store=PostgresSyncStore(url))
