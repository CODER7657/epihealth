import { describe, expect, it } from "vitest";
import { CITY, conditions, zone } from "./fixtures";
import { activeZones, covers, parsePoints, roundForServer, zonesAt, zonesPossible } from "./geo";
import { pageLevel } from "./status";

const NOW = new Date("2026-05-10T09:00:00Z");
const count = (lat: number, lon: number, hole = false) => zonesAt({ lat, lon }, [zone("a", {}, hole)], NOW).length;

describe("zonesAt", () => {
  it.each([
    ["middle", 23.1, 72.6, 1],
    ["on the west border", 23.1, 72.5, 1],
    ["on a corner", 23, 72.5, 1],
    ["just outside the west border", 23.1, 72.499999, 0],
    ["just inside the west border", 23.1, 72.500001, 1],
    ["far away", 28.6, 77.2, 0],
    ["latitude and longitude swapped", 72.6, 23.1, 0],
  ])("%s", (_, lat, lon, expected) => expect(count(lat, lon)).toBe(expected));

  it("treats a hole as outside but its border as inside", () => {
    expect(count(23.09, 72.59, true)).toBe(0);
    expect(count(23.09, 72.5625, true)).toBe(1);
    expect(count(23.2, 72.7, true)).toBe(1);
  });

  it("returns every overlapping zone, worst first, then the one ending soonest", () => {
    const zones = [
      zone("late"),
      zone("danger", { severity: "danger" }),
      zone("soon", { expires_at: "2026-05-11T00:00:00Z" }),
    ];
    expect(zonesAt({ lat: 23.1, lon: 72.6 }, zones, NOW).map((z) => z.id)).toEqual(["danger", "soon", "late"]);
  });

  it("leaves out zones that ended this second or have not started", () => {
    const at = NOW.toISOString();
    expect(activeZones([zone("over", { expires_at: at })], NOW)).toHaveLength(0);
    expect(activeZones([zone("later", { starts_at: "2026-05-10T09:00:01Z" })], NOW)).toHaveLength(0);
    expect(activeZones([zone("starting", { starts_at: at })], NOW)).toHaveLength(1);
  });
});

describe("zonesPossible", () => {
  const near = (lat: number, lon: number, accuracy?: number, hole = false) =>
    zonesPossible({ lat, lon, accuracy }, [zone("a", {}, hole)], NOW).length;
  // 0.001 degree of longitude is 102.4 m here, and 0.001 degree of latitude is 111.3 m.
  it.each([
    ["west side in reach", near(23.1, 72.499, 103), 1],
    ["west side out of reach", near(23.1, 72.499, 102), 0],
    ["south side in reach", near(22.999, 72.6, 112), 1],
    ["south side out of reach", near(22.999, 72.6, 111), 0],
    ["corner in reach", near(22.999, 72.499, 152), 1],
    ["corner out of reach", near(22.999, 72.499, 151), 0],
    ["surely inside is not 'maybe'", near(23.1, 72.6, 50), 0],
    ["inside a hole, border in reach", near(23.09, 72.563, 60, true), 1],
    ["inside a hole, border out of reach", near(23.09, 72.59, 60, true), 0],
    ["picked by hand", near(23.1, 72.49999), 0],
    ["very rough location", near(28.6, 77.2, 1_000_000), 1],
  ])("%s", (_, count, expected) => expect(count).toBe(expected));
});

it("rounds the place, also below zero, without a minus zero", () => {
  expect(roundForServer({ lat: 23.0225123, lon: 72.5714 })).toEqual({ lat: 23, lon: 72.6 });
  expect(roundForServer({ lat: -23.07, lon: -0.01 })).toEqual({ lat: -23.1, lon: 0 });
});

it("knows what the city covers", () => {
  expect(covers(CITY, { lat: 23.02, lon: 72.57 })).toBe(true);
  expect(covers(CITY, { lat: 72.57, lon: 23.02 })).toBe(false);
  expect(covers(CITY, { lat: Number.NaN, lon: 72.57 })).toBe(false);
});

it("reads typed corners and names the wrong line", () => {
  expect(parsePoints("23.02, 72.57\n\n 23.1 72.6 ")).toEqual([{ lat: 23.02, lon: 72.57 }, { lat: 23.1, lon: 72.6 }]);
  expect(() => parsePoints("23.02, 72.57\nabc")).toThrow("Line 2");
  expect(() => parsePoints("23.02")).toThrow("Line 1");
});

describe("pageLevel", () => {
  const clock = new Date();
  const heat = { hazard: "heat", severity: "danger" as const, title: "Hot", advice: zone("x").properties.advice };
  const old = new Date(clock.getTime() - 3 * 3_600_000 - 1000).toISOString();
  it.each([
    ["nothing found, all loaded", [], true, conditions(), "none"],
    ["zones not fresh", [], false, conditions(), "unknown"],
    ["no weather answer", [], true, null, "unknown"],
    ["server is unsure", [], true, conditions({ status: "unknown" }), "unknown"],
    ["weather got old while the page was open", [], true, conditions({ weather: { ...conditions().weather, observed_at: old } }), "unknown"],
    ["air got old while the page was open", [], true, conditions({ air: { ...conditions().air, observed_at: old } }), "unknown"],
    ["danger zone, weather failed", [zone("a", { severity: "danger" })], false, null, "danger"],
    ["caution zone, weather danger", [zone("a")], true, conditions({ status: "danger", warnings: [heat] }), "danger"],
    ["caution zone only", [zone("a")], true, conditions(), "caution"],
    ["danger warning in partial data", [], false, conditions({ status: "unknown", warnings: [heat] }), "danger"],
  ] as const)("%s", (_, zones, fresh, answer, level) => expect(pageLevel([...zones], fresh, answer, clock)).toBe(level));
});
