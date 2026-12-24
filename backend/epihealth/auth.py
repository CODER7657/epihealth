"""Officials sign in with a token. Only its SHA-256 hash is kept."""

import hashlib
import hmac
import re
from collections.abc import Mapping


def token_hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def parse_officials(text: str) -> dict[str, str]:
    """Reads "Name:hash,Name:hash". A mistake stops the server instead of being skipped."""
    officials: dict[str, str] = {}
    for entry in filter(None, (part.strip() for part in text.split(","))):
        name, _, digest = (part.strip() for part in entry.rpartition(":"))
        if not name or not re.fullmatch(r"[0-9a-f]{64}", digest):
            raise ValueError("EPIHEALTH_OFFICIALS must look like Name:sha256hash,Name:sha256hash")
        if name in officials or digest in officials.values():
            raise ValueError("EPIHEALTH_OFFICIALS has the same name or token twice")
        officials[name] = digest
    return officials


def find_official(officials: Mapping[str, str], header: str | None) -> str | None:
    scheme, _, token = (header or "").partition(" ")
    if scheme.lower() != "bearer" or not token.strip():
        return None
    given, found = token_hash(token.strip()), None
    for name, digest in officials.items():
        if hmac.compare_digest(given, digest):
            found = name
    return found
