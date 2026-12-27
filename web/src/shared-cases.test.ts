import { describe, expect, it } from "vitest";
import casesJson from "./zone-check-cases.json?raw";
import type { Zone } from "./api";
import { zone } from "./fixtures";
import { zonesAt, zonesPossible } from "./geo";

type SharedCase = {
  name: string;
  coordinates: Zone["geometry"]["coordinates"];
  points: { lat: number; lon: number; accuracy: number; expected: "inside" | "maybe" | "outside" }[];
};

const cases: SharedCase[] = JSON.parse(casesJson);
const now = new Date("2026-05-10T09:00:00Z");

describe("shared zone checks", () => {
  it("has cases", () => expect(cases.length).toBeGreaterThan(0));

  it.each(cases)("$name", ({ name, coordinates, points }) => {
    const fixture = zone(name);
    fixture.geometry.coordinates = coordinates;
    expect(points.length).toBeGreaterThan(0);
    for (const [index, { expected, ...place }] of points.entries()) {
      expect(zonesAt(place, [fixture], now), `point ${index + 1}`).toEqual(expected === "inside" ? [fixture] : []);
      expect(zonesPossible(place, [fixture], now), `point ${index + 1}`).toEqual(expected === "maybe" ? [fixture] : []);
    }
  });
});
