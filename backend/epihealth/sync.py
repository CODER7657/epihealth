"""Anonymous preference sync. Only the creating response contains the bearer code."""

import json
import secrets
import threading
from collections import OrderedDict
from collections.abc import Iterator
from contextlib import contextmanager, suppress
from datetime import datetime, timedelta
from typing import Annotated, Literal, Protocol

from fastapi import APIRouter, Depends, HTTPException, Request, Response
from pydantic import BaseModel, ConfigDict, Field

from .auth import token_hash
from .feeds import Clock
from .zones import StoreDown

SYNC_PATH = "/api/sync"
MAX_SYNC_BODY = 1024
ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
MAX_CLIENTS = 4096
WINDOW = timedelta(minutes=10)
CREATE_LIMIT = 5
MISS_LIMIT = 20
SWEEP_EVERY = timedelta(days=1)  # how often normal use removes expired spaces


def new_code() -> str:
    # Six groups of four independent choices from 31 symbols (about 119 bits).
    return "-".join("".join(secrets.choice(ALPHABET) for _ in range(4)) for _ in range(6))


def code_hash(code: str) -> str | None:
    if not code.isascii():
        return None
    compact = "".join(code.split()).replace("-", "").upper()
    if len(compact) != 24 or any(c not in ALPHABET for c in compact):
        return None
    return token_hash(compact)


class Preferences(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid", frozen=True)
    read_aloud: bool
    picture_3d: bool
    dial_clicks: bool
    language: Literal["en"]


class Creation(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid", frozen=True)
    preferences: Preferences


class State(Creation):
    version: int = Field(ge=1, le=2**63 - 1)


def cutoff(now: datetime) -> datetime:
    """Twelve calendar months ago, clamping February 29 to February 28."""
    try:
        return now.replace(year=now.year - 1)
    except ValueError:
        return now.replace(year=now.year - 1, day=28)


class SyncStore(Protocol):
    def create(self, key: str, preferences: Preferences, now: datetime) -> bool: ...
    def access(
        self, key: str, now: datetime, update: State | None
    ) -> tuple[State, bool] | None:
        """Atomically touch, compare and optionally replace. Return state and conflict flag."""
        ...

    def delete(self, key: str) -> bool: ...
    def expire(self, now: datetime) -> int: ...


class MemorySyncStore:
    def __init__(self) -> None:
        self._rows: dict[str, tuple[State, datetime]] = {}
        self._lock = threading.Lock()

    def create(self, key: str, preferences: Preferences, now: datetime) -> bool:
        with self._lock:
            if key in self._rows:
                return False
            self._rows[key] = State(version=1, preferences=preferences), now
            return True

    def access(
        self, key: str, now: datetime, update: State | None
    ) -> tuple[State, bool] | None:
        with self._lock:
            if key not in self._rows:
                return None
            state, used = self._rows[key]
            if used <= cutoff(now):
                del self._rows[key]
                return None
            conflict = update is not None and update.version != state.version
            if update is not None and not conflict:
                state = State(version=state.version + 1, preferences=update.preferences)
            self._rows[key] = state, max(used, now)
            return state, conflict

    def delete(self, key: str) -> bool:
        with self._lock:
            return self._rows.pop(key, None) is not None

    def expire(self, now: datetime) -> int:
        before = cutoff(now)
        with self._lock:
            stale = [key for key, (_, used) in self._rows.items() if used <= before]
            for key in stale:
                del self._rows[key]
            return len(stale)


# Per process only. A proxy may collapse clients onto one address. Configure trusted
# proxy handling upstream, never trust arbitrary forwarded headers. Workers don't share
# counts and enough distinct clients can evict entries.
class Limits:
    def __init__(self, maximum: int) -> None:
        self.maximum = maximum
        self._clients: OrderedDict[str, list[datetime]] = OrderedDict()
        self._lock = threading.Lock()

    def reserve(self, request: Request, now: datetime) -> list[datetime]:
        address = request.client.host if request.client else ""
        with self._lock:
            attempts = self._clients.setdefault(address, [])
            self._clients.move_to_end(address)
            if len(self._clients) > MAX_CLIENTS:
                self._clients.popitem(last=False)
            attempts[:] = [t for t in attempts if t > now - WINDOW]
            if len(attempts) >= self.maximum:
                raise HTTPException(429, "Too many attempts. Try again later.")
            attempts.append(now)
            return attempts

    def refund(self, attempts: list[datetime], now: datetime) -> None:
        with self._lock:
            if now in attempts:
                attempts.remove(now)


def unique_keys(pairs: list[tuple[str, object]]) -> dict[str, object]:
    fields = dict(pairs)
    if len(fields) != len(pairs):
        raise ValueError("Repeated field")
    return fields


async def parse_body[Body: BaseModel](request: Request, model: type[Body], detail: str) -> Body:
    # Never echo even an unknown field name, which could itself contain a code.
    try:
        body = (await request.body()).decode("utf-8")
        return model.model_validate(json.loads(body, object_pairs_hook=unique_keys))
    except (ValueError, RecursionError):
        raise HTTPException(422, detail) from None


async def creation(request: Request) -> Creation:
    return await parse_body(request, Creation, "Expected all four valid preferences.")


async def replacement(request: Request) -> State:
    return await parse_body(request, State, "Expected a version and all four valid preferences.")


def sync_router(store: SyncStore, clock: Clock) -> APIRouter:
    router = APIRouter()
    creates, misses = Limits(CREATE_LIMIT), Limits(MISS_LIMIT)

    swept: datetime | None = None

    def sweep(now: datetime) -> None:
        """Removes untouched spaces. A failure waits for the next day and breaks nothing."""
        nonlocal swept
        if swept is None or now - swept >= SWEEP_EVERY:
            swept = now
            with suppress(StoreDown):
                store.expire(now)

    @router.post(SYNC_PATH, status_code=201)
    def create(request: Request, sent: Annotated[Creation, Depends(creation)]) -> dict[str, object]:
        # Validate before reserving so rejected bodies don't count against the creation limit.
        now = clock()
        creates.reserve(request, now)
        sweep(now)
        for _ in range(3):
            code = new_code()
            key = code_hash(code)
            if key and store.create(key, sent.preferences, now):
                return {"code": code, "version": 1, **sent.model_dump()}
        raise StoreDown

    @contextmanager
    def attempt(request: Request, now: datetime) -> Iterator[str]:
        # Reserve before lookup so concurrent guesses cannot bypass the limit.
        attempts = misses.reserve(request, now)
        headers = request.headers.getlist("X-Sync-Code")
        key = code_hash(headers[0]) if len(headers) == 1 else None
        if not key:
            raise HTTPException(404, "Sync space not found.")
        try:
            yield key
        except StoreDown:
            misses.refund(attempts, now)
            raise
        else:
            misses.refund(attempts, now)

    def use(request: Request, response: Response, update: State | None = None) -> State:
        now = clock()
        with attempt(request, now) as key:
            result = store.access(key, now, update)
            if result is None:
                raise HTTPException(404, "Sync space not found.")
        sweep(now)
        state, conflict = result
        if conflict:
            response.status_code = 409
        return state

    @router.get(SYNC_PATH)
    def read(request: Request, response: Response) -> State:
        return use(request, response)

    @router.put(SYNC_PATH)
    def replace(
        request: Request, response: Response, sent: Annotated[State, Depends(replacement)]
    ) -> State:
        return use(request, response, sent)

    @router.delete(SYNC_PATH, status_code=204)
    def delete(request: Request) -> Response:
        now = clock()
        with attempt(request, now) as key:
            if not store.delete(key):
                raise HTTPException(404, "Sync space not found.")
        return Response(status_code=204)

    return router

