"""Confirms that every advice line is still on its official page. Needs the internet.

Run: uv run python -m epihealth.check_sources
"""

import html
import io
import re
import sys

import httpx

from .advice import ADVICE


def squash(text: str) -> str:
    return re.sub(r"\s+", "", html.unescape(text)).lower()


def page_text(url: str) -> str:
    response = httpx.get(
        url, timeout=40, follow_redirects=True, headers={"User-Agent": "Mozilla/5.0"}
    )
    response.raise_for_status()
    if response.content.startswith(b"%PDF"):
        from pypdf import PdfReader

        pages = PdfReader(io.BytesIO(response.content)).pages
        return "".join(page.extract_text() for page in pages)
    return re.sub(r"<[^>]+>", "", re.sub(r"(?s)<(script|style).*?</\1>", "", response.text))


def main() -> None:
    missing = 0
    for hazard, advice in ADVICE.items():
        try:
            text = squash(page_text(advice["source"]["url"]))
        except httpx.HTTPError as error:
            print(f"{hazard}: page not reachable ({type(error).__name__})")
            missing += 1
            continue
        for line in [*filter(None, [advice.get("intro")]), *advice["items"]]:
            found = squash(line) in text
            missing += not found
            print(f"{hazard}: {'ok     ' if found else 'MISSING'} {line[:70]}")
    sys.exit(1 if missing else 0)


if __name__ == "__main__":
    main()
