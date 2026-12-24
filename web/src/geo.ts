import inside from "@turf/boolean-point-in-polygon";
import type { City, Place, Zone } from "./api";

const hasStarted = (zone: Zone, now: Date) => new Date(zone.properties.starts_at) <= now;
const isOver = (zone: Zone, now: Date) => new Date(zone.properties.expires_at) <= now;

export const activeZones = (zones: Zone[], now: Date) =>
  zones.filter((zone) => hasStarted(zone, now) && !isOver(zone, now));

const holds = (zone: Zone, place: Place) => inside([place.lon, place.lat], zone.geometry);

/** Worst first, then the one that ends soonest. */
const worstFirst = (zones: Zone[]) =>
  zones.sort(
    (a, b) =>
      Number(b.properties.severity === "danger") - Number(a.properties.severity === "danger") ||
      Date.parse(a.properties.expires_at) - Date.parse(b.properties.expires_at),
  );

/** Active zones that hold this place. A border counts as inside. */
export const zonesAt = (place: Place, zones: Zone[], now: Date) =>
  worstFirst(activeZones(zones, now).filter((zone) => holds(zone, place)));

/** Active zones that the place is not in, but could be, because the location is not exact. */
export function zonesPossible(place: Place, zones: Zone[], now: Date): Zone[] {
  const reach = place.accuracy ?? 0;
  return worstFirst(
    activeZones(zones, now).filter((zone) => !holds(zone, place) && metresToBorder(place, zone) <= reach),
  );
}

const METRES_PER_DEGREE = 111_320;

/** Distance to the nearest border, holes included. The flat-earth error is tiny inside one city. */
function metresToBorder(place: Place, zone: Zone): number {
  const shrink = Math.cos((place.lat * Math.PI) / 180);
  let nearest = Infinity;
  for (const ring of zone.geometry.coordinates) {
    const points = ring.map(([lon = 0, lat = 0]) => ({
      x: (lon - place.lon) * shrink * METRES_PER_DEGREE,
      y: (lat - place.lat) * METRES_PER_DEGREE,
    }));
    points.slice(1).forEach((end, index) => {
      const start = points[index] ?? end;
      const [dx, dy] = [end.x - start.x, end.y - start.y];
      const length = dx * dx + dy * dy;
      const along = length ? Math.min(1, Math.max(0, -(start.x * dx + start.y * dy) / length)) : 0;
      nearest = Math.min(nearest, Math.hypot(start.x + along * dx, start.y + along * dy));
    });
  }
  return nearest;
}

export const onEarth = ({ lat, lon }: Place) => Math.abs(lat) <= 90 && Math.abs(lon) <= 180;

/** About 11 km. This is the only form of the place that ever leaves the device. */
export function roundForServer({ lat, lon }: Place): Place {
  const round = (value: number) => Math.round(value * 10) / 10 + 0;
  return { lat: round(lat), lon: round(lon) };
}

export function covers(city: City, { lat, lon }: Place): boolean {
  const [west, south, east, north] = city.bbox;
  return lat >= south && lat <= north && lon >= west && lon <= east;
}

/** Reads "lat, lon" lines from the box that officials can type into. */
export function parsePoints(text: string): Place[] {
  return text
    .split("\n")
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line, index) => {
      const match = /^(-?\d+(?:\.\d+)?)\s*[, ]\s*(-?\d+(?:\.\d+)?)$/.exec(line);
      if (!match) throw new Error(`Line ${index + 1} should look like 23.02, 72.57`);
      return { lat: Number(match[1]), lon: Number(match[2]) };
    });
}
