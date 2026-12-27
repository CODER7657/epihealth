import json
from pathlib import Path

import pytest
from shapely.geometry import Point

from epihealth.city import AHMEDABAD
from epihealth.zones import check_shape

CASES = json.loads(
    (Path(__file__).resolve().parents[2] / "web" / "src" / "zone-check-cases.json").read_text(
        encoding="utf-8"
    )
)


def test_shared_cases_are_present():
    assert CASES


@pytest.mark.parametrize("case", CASES, ids=[case["name"] for case in CASES])
def test_shared_zone_case(case):
    shape = check_shape({"type": "Polygon", "coordinates": case["coordinates"]}, AHMEDABAD)
    assert case["points"]
    for index, point in enumerate(case["points"], start=1):
        assert shape.covers(Point(point["lon"], point["lat"])) == (point["expected"] == "inside"), (
            f"point {index}"
        )
