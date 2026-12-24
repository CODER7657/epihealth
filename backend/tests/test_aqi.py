import math

import pytest

from epihealth.aqi import BREAKPOINTS, INDEX_BANDS, category, overall, sub_index


@pytest.mark.parametrize(
    ("concentration", "expected"),
    [(31, 51), (45, 75), (60, 100)],  # the worked example in CPCB's "How is AQI Calculated?"
)
def test_cpcb_worked_example(concentration, expected):
    assert sub_index("PM2.5", concentration) == expected


@pytest.mark.parametrize("pollutant", BREAKPOINTS)
def test_every_band_edge_gives_the_table_value(pollutant):
    for (low, high), (index_low, index_high) in zip(
        BREAKPOINTS[pollutant], INDEX_BANDS, strict=True
    ):
        assert sub_index(pollutant, low) == index_low
        assert sub_index(pollutant, high) == index_high


@pytest.mark.parametrize("pollutant", BREAKPOINTS)
def test_index_never_falls_as_pollution_rises(pollutant):
    top = BREAKPOINTS[pollutant][-1][1] * 1.2
    values = [sub_index(pollutant, top * step / 3000) for step in range(3001)]
    assert values == sorted(values)
    assert values[0] == 0 and values[-1] == 500


def test_values_between_bands_are_cut_down_as_cpcb_says():
    assert sub_index("PM2.5", 30.9) == 50
    assert sub_index("CO", 1.09) == 50
    assert sub_index("CO", 1.1) == 51


@pytest.mark.parametrize("bad", [-1, math.nan, math.inf])
def test_impossible_concentrations_are_refused(bad):
    with pytest.raises(ValueError):
        sub_index("PM10", bad)


def test_overall_needs_three_pollutants_with_a_particle():
    assert overall({"PM2.5": 300, "PM10": 200}) is None
    assert overall({"NO2": 300, "SO2": 20, "O3": 10, "CO": 5}) is None
    assert overall({"NO2": 300, "SO2": 20, "PM10": 10}) == (300, "NO2")
    assert overall({}) is None


@pytest.mark.parametrize(
    ("index", "name"),
    [(0, "Good"), (50, "Good"), (51, "Satisfactory"), (200, "Moderate"), (201, "Poor"),
     (400, "Very Poor"), (401, "Severe"), (500, "Severe")],
)  # fmt: skip
def test_categories(index, name):
    assert category(index) == name
