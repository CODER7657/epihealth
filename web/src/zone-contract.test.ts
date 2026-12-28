import { afterEach, expect, it, vi } from "vitest";
import answers from "../../android/server-zones.json";
import { createZone, endZone, getZones, type NewZone } from "./api";
import { zonesAt } from "./geo";
import { keepUnreadableZones } from "./zoneList";

const first = "00000000-0000-4000-8000-000000000001";
const replacement = "00000000-0000-4000-8000-000000000002";
const short = "00000000-0000-4000-8000-000000000003";
const later = "00000000-0000-4000-8000-000000000004";
const place = { lat: 23.05, lon: 72.55 };

function serve(key: keyof typeof answers) {
  const { status, body } = answers[key];
  const request = vi.fn(async (_url: string, _init?: RequestInit) => new Response(body || null, { status }));
  vi.stubGlobal("fetch", request);
  return request;
}

afterEach(() => vi.unstubAllGlobals());

it("reads the exact lists after creating, replacing, expiring and ending zones", async () => {
  const cases = [
    ["new", [[first, "Market warning", "caution"]]],
    ["changed", [[replacement, "Market danger", "danger"], [short, "Short warning", "caution"]]],
    ["expired", [[replacement, "Market danger", "danger"]]],
    ["removed", []],
  ] as const;
  for (const [key, expected] of cases) {
    const request = serve(key);
    const list = await getZones();
    expect(request.mock.calls[0]?.[0]).toBe("/api/zones");
    expect(list.brokenIds).toEqual([]);
    expect(zonesAt(place, list.zones, new Date(list.serverTime))
      .map(({ id, properties }) => [id, properties.title, properties.severity]))
      .toEqual(expected);
  }
  serve("changed");
  const beforeExpiry = await getZones();
  serve("expired");
  const atExpiry = await getZones();
  expect(zonesAt(place, beforeExpiry.zones, new Date(atExpiry.serverTime)).map(({ id }) => id)).toEqual([replacement]);
});

it("shows a later zone only from its start time", async () => {
  serve("later");
  const list = await getZones();
  expect(list.brokenIds).toEqual([]);
  expect(list.zones.map(({ id }) => id)).toEqual([later]);
  const start = Date.parse(list.zones[0]!.properties.starts_at);
  expect(start).toBeGreaterThan(list.serverTime);
  expect(zonesAt(place, list.zones, new Date(start - 1))).toEqual([]);
  expect(zonesAt(place, list.zones, new Date(start)).map(({ id }) => id)).toEqual([later]);
});

it("reads the actual write answers, including refusals", async () => {
  // The very requests the backend accepted, so the website and the server can't drift apart.
  const sent = answers.postNew.request as NewZone;
  const post = serve("postNew");
  await expect(createZone("test-token", sent)).resolves.toEqual(JSON.parse(answers.postNew.body));
  expect(post).toHaveBeenCalledWith("/api/zones", expect.objectContaining({
    method: "POST", body: JSON.stringify(sent), headers: expect.objectContaining({ Authorization: "Bearer test-token" }),
  }));
  serve("postChanged");
  await expect(createZone("test-token", answers.postChanged.request as NewZone))
    .resolves.toEqual(JSON.parse(answers.postChanged.body));
  serve("conflict");
  await expect(createZone("test-token", { ...sent, severity: "danger" })).rejects.toMatchObject({ status: 409 });

  const end = serve("endReplacement");
  await expect(endZone("test-token", replacement)).resolves.toBeUndefined();
  expect(end).toHaveBeenCalledWith(`/api/zones/${replacement}`, expect.objectContaining({
    method: "DELETE", headers: { Authorization: "Bearer test-token" },
  }));
  serve("endMissing");
  await expect(endZone("test-token", replacement)).rejects.toMatchObject({ status: 404 });
});

it("keeps the readable zone and reports the damaged zone from the same answer", async () => {
  serve("changed");
  const last = await getZones();
  serve("broken");
  const partial = await getZones();
  expect(partial.brokenIds).toEqual([replacement]);
  expect(partial.zones.map(({ id }) => id)).toEqual([short]);
  expect(keepUnreadableZones(last.zones, partial).map(({ id }) => id)).toEqual([short, replacement]);
  expect(keepUnreadableZones(last.zones, { ...partial, brokenIds: ["unrelated"] })).toEqual(partial.zones);
  expect(keepUnreadableZones(last.zones, { ...partial, brokenIds: [null] }).map(({ id }) => id)).toEqual([short, replacement]);
});
