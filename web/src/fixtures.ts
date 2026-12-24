import type { City, Conditions, Zone } from "./api";

export const CITY: City = { id: "ahmedabad", name: "Ahmedabad", center: { lat: 23.02, lon: 72.57 }, bbox: [72.35, 22.85, 72.85, 23.25] };
const SOURCE = { name: "Official page", url: "https://example.org/advice", checked_on: "2026-12-25" };

const square = (west: number, south: number, size: number) => [
  [west, south], [west + size, south], [west + size, south + size], [west, south + size], [west, south],
];

/** A square from 72.5, 23.0 to 72.75, 23.25 with a hole from 72.5625 to 72.625 (exact in binary). */
export function zone(id: string, changes: Partial<Zone["properties"]> = {}, hole = false): Zone {
  return {
    type: "Feature",
    id,
    geometry: { type: "Polygon", coordinates: [square(72.5, 23, 0.25), ...(hole ? [square(72.5625, 23.0625, 0.0625)] : [])] },
    properties: {
      title: `Zone ${id}`, hazard: "heat", severity: "caution", created_by: "Dr Test",
      created_at: "2026-01-01T00:00:00Z", starts_at: "2026-01-01T00:00:00Z", expires_at: "2099-01-01T00:00:00Z",
      advice: { items: ["Drink water."], source: SOURCE }, ...changes,
    },
  };
}

export function conditions(changes: Partial<Conditions> = {}): Conditions {
  return {
    status: "none",
    weather: { available: true, complete: true, temperature_c: 28, max_today_c: 30, uv_index: 1, observed_at: new Date().toISOString(), stale: false, source: SOURCE },
    air: {
      available: true, complete: true, overall: { index: 40, category: "Good", dominant: "PM10" }, note: "Estimated.",
      pollutants: [{ name: "PM10", index: 40, category: "Good", average: 40, unit: "ug/m3", hours: 24 }],
      observed_at: new Date().toISOString(), stale: false, source: SOURCE,
    },
    warnings: [],
    ...changes,
  };
}
