"""City settings. Add a city by adding an entry; nothing else is tied to Ahmedabad."""

from dataclasses import dataclass


@dataclass(frozen=True)
class HeatLevel:
    above_c: float
    severity: str
    name: str


@dataclass(frozen=True)
class City:
    id: str
    name: str
    lat: float
    lon: float
    bbox: tuple[float, float, float, float]  # west, south, east, north
    heat_levels: tuple[HeatLevel, ...]  # highest first
    heat_plan: str

    def heat_level(self, celsius: float) -> HeatLevel | None:
        return next((level for level in self.heat_levels if celsius > level.above_c), None)

    def contains(self, lat: float, lon: float) -> bool:
        west, south, east, north = self.bbox
        return south <= lat <= north and west <= lon <= east


AHMEDABAD = City(
    id="ahmedabad",
    name="Ahmedabad",
    lat=23.0225,
    lon=72.5714,
    bbox=(72.35, 22.85, 72.85, 23.25),
    # Ahmedabad Heat Action Plan, 2018 edition (the newest we found), daily maximum:
    # yellow 41.1-43, orange 43.1-44.9, red 45 and above.
    heat_levels=(
        HeatLevel(44.9, "danger", "Extreme heat alert (red)"),
        HeatLevel(43.0, "danger", "Heat alert (orange)"),
        HeatLevel(41.0, "caution", "Hot day advisory (yellow)"),
    ),
    heat_plan="Ahmedabad Heat Action Plan, 2018 edition",
)
