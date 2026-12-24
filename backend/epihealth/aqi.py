"""India's air quality index, following CPCB's calculator and "How is AQI Calculated?".

Limits are copied from the Breakpoints sheet of
https://app.cpcbccr.com/ccr_docs/AQI-Calculator.xls (read 2026-12-25).
"""

import math
from collections.abc import Mapping

INDEX_BANDS = ((0, 50), (51, 100), (101, 200), (201, 300), (301, 400), (401, 500))
CATEGORIES = ("Good", "Satisfactory", "Moderate", "Poor", "Very Poor", "Severe")

# Concentration bands in ug/m3, except CO in mg/m3.
BREAKPOINTS: dict[str, tuple[tuple[float, float], ...]] = {
    "PM2.5": ((0, 30), (31, 60), (61, 90), (91, 120), (121, 250), (251, 380)),
    "PM10": ((0, 50), (51, 100), (101, 250), (251, 350), (351, 430), (431, 510)),
    "NO2": ((0, 40), (41, 80), (81, 180), (181, 280), (281, 400), (401, 520)),
    "SO2": ((0, 40), (41, 80), (81, 380), (381, 800), (801, 1600), (1601, 2620)),
    "CO": ((0, 1), (1.1, 2), (2.1, 10), (10.1, 17), (17.1, 34), (34.1, 50)),
    "O3": ((0, 50), (51, 100), (101, 168), (169, 208), (209, 748), (749, 1000)),
}


def cut(pollutant: str, concentration: float) -> float:
    """CPCB cuts a concentration to the table's precision: whole numbers, one decimal for CO."""
    scale = 10 if pollutant == "CO" else 1
    return math.floor(concentration * scale + 1e-9) / scale


def sub_index(pollutant: str, concentration: float) -> int:
    """Interpolates in the CPCB table. 500 is the top."""
    if not math.isfinite(concentration) or concentration < 0:
        raise ValueError("concentration must be a number, zero or more")
    value = cut(pollutant, concentration)
    for (low, high), (index_low, index_high) in zip(
        BREAKPOINTS[pollutant], INDEX_BANDS, strict=True
    ):
        if value <= high:
            exact = (index_high - index_low) / (high - low) * (value - low) + index_low
            return math.floor(exact + 0.5)
    return 500


def category(index: int) -> str:
    for (_, high), name in zip(INDEX_BANDS, CATEGORIES, strict=True):
        if index <= high:
            return name
    return CATEGORIES[-1]


def overall(indices: Mapping[str, int]) -> tuple[int, str] | None:
    """The worst sub-index and its pollutant, or None when CPCB's minimum data is not met."""
    if len(indices) < 3 or not {"PM2.5", "PM10"} & indices.keys():
        return None
    worst = max(indices, key=lambda name: indices[name])
    return indices[worst], worst
