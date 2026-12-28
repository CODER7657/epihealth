import { expect, it } from "vitest";
import { hasSource, isZone } from "./checks";
import { zone } from "./fixtures";
import { keepUnreadableZones, readZoneList, unreadableZonesText } from "./zoneList";

const now = "2026-05-10T09:00:00Z";

it.each([
  ["no body", null],
  ["a list", []],
  ["no time", { features: [] }],
  ["a time without a zone", { now: "2026-05-10T09:00:00", features: [] }],
  ["no features", { now }],
])("refuses a whole answer with %s", (_, body) => {
  expect(() => readZoneList(body)).toThrow("can't be read");
});

it("counts every unreadable feature, with its id when that can be read", () => {
  const { zones, brokenIds } = readZoneList({ now, features: [null, "x", [], { id: 4 }, { id: "a" }, zone("b")] });
  expect(zones.map(({ id }) => id)).toEqual(["b"]);
  expect(brokenIds).toEqual([null, null, null, null, "a"]);
});

it("does not keep an old copy of a zone that the new list holds", () => {
  const list = readZoneList({ now, features: [zone("a", { severity: "danger" }), null] });
  expect(keepUnreadableZones([zone("a")], list)).toEqual(list.zones);
});

it.each([
  ["no author", { created_by: undefined }],
  ["an end at its start", { expires_at: "2026-01-01T00:00:00Z" }],
  ["an end before its start", { expires_at: "2025-12-31T00:00:00Z" }],
])("treats a zone with %s as unreadable", (_, changes) => {
  expect(isZone(zone("a", changes))).toBe(false);
});

it.each([
  ["an item that is not text", { items: [{ text: "x" }] }],
  ["an intro that is not text", { intro: {} }],
  ["a check date that is not text", { source: { name: "A", url: "https://example.org/", checked_on: {} } }],
])("does not show advice with %s", (_, changes) => {
  const good = zone("a").properties.advice;
  expect(hasSource(good)).toBe(true);
  expect(hasSource({ ...good, ...changes })).toBe(false);
});

it("says how many zones could not be read", () => {
  expect(unreadableZonesText(1)).toBe("One official zone could not be read. Check again in a minute.");
  expect(unreadableZonesText(3)).toBe("3 official zones could not be read. Check again in a minute.");
});
