import inside from "@turf/boolean-point-in-polygon";
import type { City, Place, Zone } from "./api";

const hasStarted = (zone: Zone, now: Date) => new Date(zone.properties.starts_at) <= now;
const isOver = (zone: Zone, now: Date) => new Date(zone.properties.expires_at) <= now;

export const activeZones = (zones: Zone[], now: Date) =>
  zones.filter((zone) => hasStarted(zone, now) && !isOver(zone, now));

/** Active zones that hold this place, worst first, then the one that ends soonest. A border counts. */
export function zonesAt(place: Place, zones: Zone[], now: Date): Zone[] {
  return activeZones(zones, now)
    .filter((zone) => inside([place.lon, place.lat], zone.geometry))
    .sort(
      (a, b) =>
        Number(b.properties.severity === "danger") - Number(a.properties.severity === "danger") ||
        Date.parse(a.properties.expires_at) - Date.parse(b.properties.expires_at),
    );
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
