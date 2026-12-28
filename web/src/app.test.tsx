import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { Conditions, Zone } from "./api";
import { App } from "./App";
import { CITY, conditions, zone } from "./fixtures";

vi.mock("maplibre-gl", () => ({
  setWorkerUrl: () => {},
  Map: class {
    constructor() {
      throw new Error("no WebGL in tests");
    }
  },
}));
vi.mock("maplibre-gl/dist/maplibre-gl.css", () => ({}));

type Answer = Response | Promise<Response>;
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });
let zones: () => Answer;
let weather: (url: string) => Answer;
let desk: (url: string, init: RequestInit) => Answer;
let calls: { url: string; init: RequestInit }[];

const list = (features: unknown[], now = new Date().toISOString()) => json({ now, features });
const showZones = (...features: Zone[]) => (zones = () => list(features));
const showWeather = (changes: Partial<Conditions> = {}) => (weather = () => json(conditions(changes)));

beforeEach(() => {
  calls = [];
  window.location.hash = "";
  showZones();
  showWeather();
  desk = (_, init) => (init.method === "POST" ? json(made(init), 201) : json({ name: "Dr Test" }));
  vi.stubGlobal("fetch", async (url: string, init: RequestInit = {}) => {
    calls.push({ url, init });
    if (url === "/api/city") return json(CITY);
    if (url === "/api/zones" && !init.method) return zones();
    if (url.startsWith("/api/conditions")) return weather(url);
    return desk(url, init);
  });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

function stubLocation(run: (ok: PositionCallback, no: PositionErrorCallback) => void) {
  const getCurrentPosition = vi.fn(run);
  Object.defineProperty(navigator, "geolocation", { configurable: true, value: { getCurrentPosition } });
  return getCurrentPosition;
}
const position = (latitude: number, longitude: number, accuracy = 10) =>
  ({ coords: { latitude, longitude, accuracy } }) as GeolocationPosition;
const found = (latitude: number, longitude: number, accuracy = 10) =>
  stubLocation((ok) => ok(position(latitude, longitude, accuracy)));

async function check(lat: string, lon: string) {
  const user = userEvent.setup();
  await user.clear(await screen.findByLabelText("Latitude"));
  await user.type(screen.getByLabelText("Latitude"), lat);
  await user.clear(screen.getByLabelText("Longitude"));
  await user.type(screen.getByLabelText("Longitude"), lon);
  await user.click(screen.getByRole("button", { name: "Check" }));
}
const banner = () => screen.getByRole("status");
const says = (text: string | RegExp) => waitFor(() => expect(banner().textContent).toMatch(text));

it("does not ask for the location until the button is pressed", async () => {
  const ask = found(23.1, 72.6);
  render(<App />);
  await says("Choose a place");
  expect(ask).not.toHaveBeenCalled();
});

it("warns a person inside a zone, with the official source", async () => {
  showZones(zone("a", { severity: "danger" }));
  found(23.1234567, 72.6123456);
  render(<App />);
  await userEvent.click(await screen.findByRole("button", { name: "Use my location" }));
  await says("Danger here");
  const card = screen.getByRole("article");
  expect(card.textContent).toContain("Set by Dr Test");
  const link = within(card).getByRole("link", { name: "Official page" });
  expect(link.getAttribute("href")).toBe("https://example.org/advice");
  expect(link.getAttribute("rel")).toBe("noopener noreferrer");
});

it("never sends the exact place anywhere", async () => {
  found(23.1234567, 72.6123456);
  render(<App />);
  await userEvent.click(await screen.findByRole("button", { name: "Use my location" }));
  await says("No warnings");
  const sent = JSON.stringify(calls);
  expect(sent).toContain("lat=23.1&lon=72.6");
  expect(sent).not.toMatch(/23\.12|72\.61/);
  expect(localStorage.length + sessionStorage.length).toBe(0);
});

it("shows no zone warning outside the zone", async () => {
  showZones(zone("a", { severity: "danger" }));
  render(<App />);
  await check("23.1", "72.4");
  await says("No warnings right now");
  expect(screen.queryByRole("article")).toBeNull();
});

it.each([
  [1, "turned off"],
  [2, "can't find"],
  [3, "too long"],
])("explains location problem %i and offers another way", async (code, words) => {
  stubLocation((_, no) => no({ code } as GeolocationPositionError));
  render(<App />);
  await userEvent.click(await screen.findByRole("button", { name: "Use my location" }));
  const alert = await screen.findByRole("alert");
  expect(alert.textContent).toContain(words);
  expect(alert.textContent).toContain("type a place");
  expect(calls.some(({ url }) => url.includes("conditions"))).toBe(false);
});

it.each([
  ["zones", "Official zones could not be loaded"],
  ["weather", "Weather and air data could not be loaded"],
])("does not give the all clear when %s fail", async (which, words) => {
  if (which === "zones") zones = () => json({}, 500);
  else weather = () => Promise.reject(new TypeError("offline"));
  render(<App />);
  await check("23.1", "72.6");
  await says(/can't check everything/);
  expect(banner().textContent).toContain(words);
});

it("says so when the place is not covered, and does not ask the server", async () => {
  render(<App />);
  await check("72.57", "23.02");
  await says("don't cover this place");
  expect(calls.some(({ url }) => url.includes("conditions"))).toBe(false);
});

it("refuses empty or wrong numbers", async () => {
  render(<App />);
  await check("abc", "72.6");
  expect((await screen.findByRole("alert")).textContent).toContain("Type both numbers");
});

it("ignores a late answer for an older place", async () => {
  let finishFirst: (response: Response) => void = () => {};
  weather = (url) =>
    url.includes("lat=23.1") ? new Promise((done) => (finishFirst = done)) : json(conditions());
  render(<App />);
  await check("23.1", "72.6");
  await check("22.9", "72.6");
  await says("No warnings");
  const late = { hazard: "air", severity: "danger" as const, title: "Late", advice: zone("x").properties.advice };
  finishFirst(json(conditions({ status: "danger", warnings: [late] })));
  await new Promise((done) => setTimeout(done, 50));
  expect(banner().textContent).toContain("No warnings");
});

it("ignores a late answer for the same place", async () => {
  const heat = { hazard: "heat", severity: "danger" as const, title: "Very hot", advice: zone("x").properties.advice };
  render(<App />);
  await check("23.1", "72.6");
  await says("No warnings");
  const waiting: ((response: Response) => void)[] = [];
  weather = () => new Promise((done) => waiting.push(done));
  const wake = () => act(() => void document.dispatchEvent(new Event("visibilitychange")));
  wake();
  wake();
  await waitFor(() => expect(waiting).toHaveLength(2));
  await act(async () => waiting[1]?.(json(conditions({ status: "danger", warnings: [heat] }))));
  await says("Danger here");
  await act(async () => waiting[0]?.(json(conditions())));
  await new Promise((done) => setTimeout(done, 50));
  expect(banner().textContent).toContain("Danger here");
});

it.each([-2, 2])("goes by the server's time when the phone is %i days off", async (days) => {
  const real = Date.now();
  const at = (hours: number) => new Date(real + hours * 3_600_000).toISOString();
  zones = () => list([zone("a", { severity: "danger", starts_at: at(-1), expires_at: at(1) })], at(0));
  const calm = conditions();
  showWeather({ weather: { ...calm.weather, observed_at: at(0) }, air: { ...calm.air, observed_at: at(0) } });
  vi.useFakeTimers({ toFake: ["Date"], now: real + days * 86_400_000 });
  render(<App />);
  await check("23.1", "72.6");
  await says("Danger here");
  cleanup();
  showZones();
  zones = () => list([], at(0));
  render(<App />);
  await check("23.1", "72.6");
  await says("No warnings");
});

it("says the person may be inside when the location is not exact", async () => {
  showZones(zone("a", { severity: "danger" }));
  found(23.1, 72.499, 200); // about 102 m west of the zone
  render(<App />);
  await userEvent.click(await screen.findByRole("button", { name: "Use my location" }));
  await says("You may be in a danger zone");
  expect(banner().textContent).toContain("exact to about 200 m");
  expect(screen.getByRole("article").textContent).toContain("You may be inside this zone");
  await userEvent.click(screen.getByRole("button", { name: "Check" }));
  await says("You may be in a danger zone");
  await check("23.1", "72.4");
  await says("No warnings");
  expect(banner().textContent).not.toContain("exact to about");
});

it("says nothing about a zone that the accuracy circle does not reach", async () => {
  showZones(zone("a", { severity: "danger" }));
  found(23.1, 72.499, 90);
  render(<App />);
  await userEvent.click(await screen.findByRole("button", { name: "Use my location" }));
  await says("No warnings");
});

it("warns about a zone in reach even from just outside the city", async () => {
  showZones(zone("a", { severity: "danger" }));
  found(23.2501, 72.6, 500);
  render(<App />);
  await userEvent.click(await screen.findByRole("button", { name: "Use my location" }));
  await says("You may be in a danger zone");
});

it.each([Number.NaN, undefined, -5])("does not use a location with accuracy %s", async (accuracy) => {
  stubLocation((ok) => ok({ coords: { latitude: 23.1, longitude: 72.4, accuracy } } as GeolocationPosition));
  render(<App />);
  await userEvent.click(await screen.findByRole("button", { name: "Use my location" }));
  expect((await screen.findByRole("alert")).textContent).toContain("didn't say how exact");
  expect(banner().textContent).toContain("Choose a place");
});

it.each<[unknown]>([[{}], [{ ...conditions(), air: null }], [{ ...conditions(), warnings: null }], [{ ...conditions(), warnings: [{}] }]])(
  "does not trust a broken weather answer: %j",
  async (body) => {
    weather = () => json(body);
    render(<App />);
    await check("23.1", "72.6");
    await says(/can't check everything/);
  },
);

const SAFE = { name: "Official page", url: "https://example.org" };
it.each<[unknown]>([
  [undefined],
  [{ items: ["Hidden tip"] }],
  [{ items: ["Hidden tip"], source: { ...SAFE, name: " " } }],
  [{ items: ["Hidden tip"], source: { name: "Official page" } }],
  [{ items: ["Hidden tip"], source: { ...SAFE, url: "javascript:alert(1)" } }],
])("shows the warning but not advice without a source: %j", async (advice) => {
  showZones(zone("a", { severity: "danger", advice: advice as Zone["properties"]["advice"] }));
  render(<App />);
  await check("23.1", "72.6");
  await says("Danger here");
  expect(screen.getByText("Zone a")).toBeTruthy();
  expect(screen.queryByText("Hidden tip")).toBeNull();
  expect(screen.getByText(/official source is missing/)).toBeTruthy();
});

it("shows titles as text and never makes a link from an unsafe address", async () => {
  const advice = { items: ["x"], source: { name: "Bad link", url: "javascript:alert(1)" } };
  showZones(zone("a", { title: "<img src=x onerror=alert(1)>", advice }));
  const { container } = render(<App />);
  await check("23.1", "72.6");
  await says("Take care");
  expect(screen.getByText("<img src=x onerror=alert(1)>")).toBeTruthy();
  expect(container.querySelector("img")).toBeNull();
  expect(screen.queryByRole("link", { name: "Bad link" })).toBeNull();
});

it("labels the air numbers as an estimate and marks old data", async () => {
  const air = { ...conditions().air, overall: null, note: "Not enough data.", stale: true };
  showWeather({ status: "unknown", air });
  render(<App />);
  await check("23.1", "72.6");
  await says("Air data is old");
  expect(screen.getByText(/not an official CPCB reading/)).toBeTruthy();
  expect(screen.getByText("Air: no overall index")).toBeTruthy();
  expect(screen.getByText("Old data.")).toBeTruthy();
});

it("lets a newer choice win over a slow location answer", async () => {
  let answer: PositionCallback = () => {};
  stubLocation((ok) => (answer = ok));
  showZones(zone("a", { severity: "danger" }));
  render(<App />);
  await userEvent.click(await screen.findByRole("button", { name: "Use my location" }));
  await check("23.1", "72.6");
  await says("Danger here");
  act(() => answer(position(23.1, 72.4)));
  await new Promise((done) => setTimeout(done, 50));
  expect(banner().textContent).toContain("Danger here");
});

it("checks the same place again without moving it", async () => {
  const near = zone("a", { severity: "danger" });
  near.geometry.coordinates = [[[72.50002, 23], [72.6, 23], [72.6, 23.2], [72.50002, 23.2], [72.50002, 23]]];
  showZones(near);
  render(<App />);
  await check("23.1", "72.50004");
  await says("Danger here");
  await userEvent.click(screen.getByRole("button", { name: "Check" }));
  await says("Danger here");
});

it("refuses a latitude that does not exist", async () => {
  render(<App />);
  await check("91", "72.6");
  expect((await screen.findByRole("alert")).textContent).toContain("-90 to 90");
});

const NOW_TEXT = new Date().toISOString();
const broken = (change: (copy: Zone) => void) => {
  const copy = structuredClone(zone("a", { severity: "danger" }));
  change(copy);
  return { now: NOW_TEXT, features: [zone("fine", { expires_at: "2026-01-02T00:00:00Z" }), copy] };
};
it.each<[unknown]>([
  [{}],
  [{ now: NOW_TEXT, features: null }],
  [{ now: NOW_TEXT, features: [{}] }],
  [{ features: [] }],
  [{ now: "soon", features: [] }],
  [broken((z) => Reflect.deleteProperty(z.properties, "starts_at"))],
  [broken((z) => Reflect.deleteProperty(z.properties, "expires_at"))],
  [broken((z) => (z.properties.starts_at = "tomorrow"))],
  [broken((z) => (z.properties.expires_at = "2026-13-45T99:00:00Z"))],
  [broken((z) => (z.geometry.coordinates = []))],
  [broken((z) => (z.geometry.coordinates = [[[72, 23]]]))],
  [broken((z) => z.geometry.coordinates[0]?.pop())], // the outline does not close
])("does not trust a broken zone list: %j", async (body) => {
  zones = () => json(body);
  render(<App />);
  await check("23.1", "72.6");
  await says(/can't check everything/);
});

it("stops saying Checking when everything fails", async () => {
  zones = weather = () => Promise.reject(new TypeError("offline"));
  render(<App />);
  await check("23.1", "72.6");
  await says(/can't check everything/);
  expect(banner().textContent).toContain("Weather and air data could not be loaded");
});

it("says the zones may be old when their next update fails", async () => {
  render(<App />);
  await check("23.1", "72.6");
  await says("No warnings");
  zones = () => json({}, 500);
  act(() => void document.dispatchEvent(new Event("visibilitychange")));
  await says("may be out of date");
  expect(banner().textContent).not.toContain("No warnings");
});

it("does not trust its zones after a long sleep until new ones arrive", async () => {
  render(<App />);
  await check("23.1", "72.6");
  await says("No warnings");
  zones = () => new Promise(() => {}); // the phone wakes, but the network is slow
  vi.useFakeTimers({ toFake: ["Date"], now: Date.now() + 10 * 60_000 });
  act(() => void document.dispatchEvent(new Event("visibilitychange")));
  await says("may be out of date");
});

it("keeps a warning on the page when the next update fails", async () => {
  const heat = { hazard: "heat", severity: "danger" as const, title: "Very hot", advice: zone("x").properties.advice };
  showWeather({ status: "danger", warnings: [heat] });
  render(<App />);
  await check("23.1", "72.6");
  await says("Danger here");
  weather = () => json({}, 500);
  act(() => void document.dispatchEvent(new Event("visibilitychange")));
  await says("could not be updated");
  expect(banner().textContent).toContain("Danger here");
});

it("offers to try again when the server can't be reached", async () => {
  const working = globalThis.fetch;
  vi.stubGlobal("fetch", () => Promise.reject(new TypeError("offline")));
  render(<App />);
  expect((await screen.findByRole("alert")).textContent).toContain("no warnings can be shown");
  vi.stubGlobal("fetch", working);
  await userEvent.click(screen.getByRole("button", { name: "Try again" }));
  await says("Choose a place");
});

/** Answers like the server: the zone that was sent, with its id. */
const made = (init: RequestInit): Zone => {
  const { id, geometry, ...sent } = JSON.parse(String(init.body));
  return { ...zone(id, sent), geometry };
};
const posts = () => calls.filter(({ init }) => init.method === "POST").map(({ init }) => JSON.parse(String(init.body)));
const save = () => userEvent.click(screen.getByRole("button", { name: "Save zone" }));

async function fillForm() {
  await signIn();
  await userEvent.type(await screen.findByLabelText(/Corners/), "23, 72.5\n23, 72.6\n23.1, 72.6");
  await userEvent.type(screen.getByLabelText("Title"), "Test zone");
}

async function signIn() {
  window.location.hash = "#official";
  render(<App />);
  await userEvent.type(await screen.findByLabelText("Your token"), "secret-token");
  await userEvent.click(screen.getByRole("button", { name: "Sign in" }));
}

it("keeps the token out of the address and storage", async () => {
  await signIn();
  await screen.findByText("New danger zone");
  expect(calls.every(({ url }) => !url.includes("secret-token"))).toBe(true);
  expect(window.location.href).not.toContain("secret-token");
  expect(localStorage.length + sessionStorage.length).toBe(0);
});

it("uses the token that was checked, and locks the form while saving", async () => {
  let finish: (response: Response) => void = () => {};
  desk = () => new Promise((done) => (finish = done));
  await signIn();
  expect(screen.getByLabelText<HTMLInputElement>("Your token").disabled).toBe(true);
  finish(json({ name: "Dr Test" }));
  await userEvent.type(await screen.findByLabelText(/Corners/), "23, 72.5\n23, 72.6\n23.1, 72.6");
  await userEvent.type(screen.getByLabelText("Title"), "Test zone");
  await userEvent.click(screen.getByRole("button", { name: "Save zone" }));
  expect(screen.getByLabelText("Title").matches(":disabled")).toBe(true);
  expect(calls.at(-1)?.init.headers).toMatchObject({ Authorization: "Bearer secret-token" });
  finish(json(made(calls.at(-1)!.init), 201));
  await screen.findByText(/Zone saved/);
});

it("shows why a token was refused", async () => {
  desk = () => json({ detail: "Not a valid token." }, 401);
  await signIn();
  expect((await screen.findByRole("alert")).textContent).toBe("Not a valid token.");
});

it("saves a typed zone in longitude, latitude order", async () => {
  await signIn();
  await userEvent.type(await screen.findByLabelText(/Corners/), "23, 72.5\n23, 72.6\n23.1, 72.6");
  await userEvent.type(screen.getByLabelText("Title"), "Test zone");
  await userEvent.click(screen.getByRole("button", { name: "Save zone" }));
  await screen.findByText(/Zone saved/);
  const post = calls.find(({ init }) => init.method === "POST");
  expect(JSON.parse(String(post?.init.body)).geometry.coordinates).toEqual([
    [[72.5, 23], [72.6, 23], [72.6, 23.1], [72.5, 23]],
  ]);
});

it("sets the end time by the server's clock", async () => {
  zones = () => list([], "2026-05-10T08:30:00Z");
  await signIn();
  await userEvent.type(await screen.findByLabelText(/Corners/), "23, 72.5\n23, 72.6\n23.1, 72.6");
  await userEvent.type(screen.getByLabelText("Title"), "Test zone");
  await userEvent.click(screen.getByRole("button", { name: "Save zone" }));
  await screen.findByText(/Zone saved/);
  const post = calls.find(({ init }) => init.method === "POST");
  expect(JSON.parse(String(post?.init.body)).expires_at).toMatch(/^2026-05-10T14:30/);
});

it("keeps the drawing when saving fails", async () => {
  await signIn();
  const corners = await screen.findByLabelText<HTMLTextAreaElement>(/Corners/);
  await userEvent.type(corners, "23, 72.5\n23.1, 72.6\n23, 72.6");
  await userEvent.type(screen.getByLabelText("Title"), "Test zone");
  desk = () => json({ detail: "Lines must not cross." }, 422);
  await userEvent.click(screen.getByRole("button", { name: "Save zone" }));
  expect((await screen.findByRole("alert")).textContent).toBe("Lines must not cross.");
  expect(corners.value).toContain("23.1, 72.6");
});

/** A server that keeps zones by id, and can lose its answer after saving. */
function keepZones() {
  const kept = new Map<string, Zone>();
  const server = { kept, lost: false };
  desk = (_, init) => {
    const zone = made(init);
    zone.id ??= crypto.randomUUID(); // without an id, every save is a new zone
    const first = kept.get(zone.id) ?? zone;
    if (first.properties.title !== zone.properties.title) return json({ detail: "A zone from this form was already saved." }, 409);
    kept.set(zone.id, first);
    if (server.lost) throw new TypeError("Failed to fetch");
    return json(first, 201);
  };
  zones = () => list([...kept.values()]);
  return server;
}

it("shows the zone that was saved although the answer got lost, and a retry makes no second one", async () => {
  await fillForm();
  const server = keepZones();
  server.lost = true;
  await save();
  expect((await screen.findByRole("alert")).textContent).toMatch(/Check the list before you try again/);
  await screen.findByRole("button", { name: "End zone Test zone" });
  server.lost = false;
  await save();
  await screen.findByText(/Zone saved/);
  expect(posts()).toHaveLength(2);
  expect(posts()[1]).toEqual(posts()[0]);
  expect(server.kept.size).toBe(1);
  expect(screen.getAllByRole("button", { name: "End zone Test zone" })).toHaveLength(1);
});

it("makes no second zone when the list can't be loaded either", async () => {
  await fillForm();
  const server = keepZones();
  const working = zones;
  server.lost = true;
  zones = () => Promise.reject(new TypeError("offline"));
  await save();
  await screen.findByText(/may be out of date/);
  expect(server.kept.size).toBe(1);
  server.lost = false;
  zones = working;
  await save();
  await screen.findByText(/Zone saved/);
  expect(server.kept.size).toBe(1);
});

it("uses a new id for the next zone", async () => {
  await fillForm();
  const server = keepZones();
  await save();
  await screen.findByText(/Zone saved/);
  await userEvent.type(screen.getByLabelText(/Corners/), "23, 72.5\n23, 72.6\n23.1, 72.6");
  await userEvent.type(screen.getByLabelText("Title"), "Test zone");
  await save();
  await waitFor(() => expect(server.kept.size).toBe(2));
});

it("keeps the id when the form is changed after a lost answer, until the server says it was saved", async () => {
  await fillForm();
  const server = keepZones();
  server.lost = true;
  await save();
  await screen.findByText(/No answer from the server/);
  server.lost = false;
  await userEvent.type(screen.getByLabelText("Title"), " two");
  await save();
  await screen.findByText(/already saved/);
  expect(server.kept.size).toBe(1);
  expect(posts()[1].id).toBe(posts()[0].id);
  await save();
  await screen.findByText(/Zone saved/);
  expect(server.kept.size).toBe(2);
});

it("works out a new end time when the form was changed or refused", async () => {
  zones = () => list([], "2026-05-10T08:30:00Z");
  await fillForm();
  desk = () => json({ detail: "The zone must end after it starts, and in the future." }, 422);
  await save();
  await screen.findByText(/must end after/);
  zones = () => list([], "2026-05-10T09:30:00Z");
  act(() => void document.dispatchEvent(new Event("visibilitychange")));
  await waitFor(() => expect(calls.filter(({ url, init }) => url === "/api/zones" && !init.method).length).toBeGreaterThan(2));
  await save();
  await waitFor(() => expect(posts()).toHaveLength(2));
  expect(posts()[0].expires_at).toMatch(/^2026-05-10T14:30/);
  expect(posts()[1].expires_at).toMatch(/^2026-05-10T15:30/);
});

it.each([
  ["another object", () => json({ ok: true })],
  ["another zone", () => json(zone("other"), 201)],
  ["the right id but no shape", (init: RequestInit) => json({ ...made(init), geometry: null }, 201)],
  ["the right id but another level", (init: RequestInit) => json(zone(made(init).id, { severity: "danger" }), 201)],
  ["no body", () => new Response(null, { status: 204 })],
  ["broken JSON", () => new Response("{", { status: 201 })],
  ["a web page", () => new Response("<html>Sign in to this Wi-Fi</html>", { status: 200 })],
] as [string, (init: RequestInit) => Response][])("does not say saved when the answer is %s", async (_, answer) => {
  await fillForm();
  desk = (_, init) => answer(init);
  await save();
  expect((await screen.findByRole("alert")).textContent).toMatch(/can't be read. Check the list before you try again/);
  expect(screen.queryByText(/Zone saved/)).toBeNull();
  expect(screen.getByLabelText<HTMLInputElement>("Title").value).toBe("Test zone");
});

it("does not say ended when the answer is not the server's", async () => {
  showZones(zone("a"));
  await signIn();
  await userEvent.click(await screen.findByRole("button", { name: "End zone Zone a" }));
  desk = () => json({ ok: true });
  await userEvent.click(screen.getByRole("button", { name: "Yes, end it now" }));
  await screen.findByText(/can't be read. Check the list/);
  expect(screen.queryByText(/Ended "Zone a"/)).toBeNull();
});

it("asks before ending a zone", async () => {
  showZones(zone("a"));
  await signIn();
  await userEvent.click(await screen.findByRole("button", { name: "End zone Zone a" }));
  expect(calls.some(({ init }) => init.method === "DELETE")).toBe(false);
  desk = () => new Response(null, { status: 204 });
  await userEvent.click(screen.getByRole("button", { name: "Yes, end it now" }));
  await screen.findByText(/Ended "Zone a"/);
  expect(calls.filter(({ init }) => init.method === "DELETE").map(({ url }) => url)).toEqual(["/api/zones/a"]);
});

const unreadable = (id: unknown = "b") => ({ ...zone("b"), id, geometry: null });
const wake = () => act(async () => void document.dispatchEvent(new Event("visibilitychange")));

it("never looks calm when a zone can't be read", async () => {
  zones = () => list([unreadable()]);
  render(<App />);
  await check("23.1", "72.6");
  await says("We can't check everything right now");
  expect(banner().textContent).toContain("One official zone could not be read. Check again in a minute.");
  expect(banner().textContent).not.toContain("No warnings");
});

it("still warns about the readable zones when another can't be read", async () => {
  zones = () => list([zone("a", { severity: "danger" }), unreadable(), unreadable(7)]);
  render(<App />);
  await check("23.1", "72.6");
  await says("Danger here");
  expect(banner().textContent).toContain("2 official zones could not be read");
  expect(screen.getByRole("article").textContent).toContain("Zone a");
});

it("keeps a zone that turns unreadable, and drops it once a full list is without it", async () => {
  showZones(zone("b", { severity: "danger" }));
  render(<App />);
  await check("23.1", "72.6");
  await says("Danger here");
  zones = () => list([unreadable()]);
  await wake();
  await says("could not be read");
  expect(banner().textContent).toContain("Danger here");
  expect(screen.getByRole("article").textContent).toContain("Zone b");
  showZones();
  await wake();
  await says("No warnings right now");
  expect(banner().textContent).not.toContain("could not be read");
  expect(screen.queryByRole("article")).toBeNull();
});

it("tells the official that a zone can't be read, and not that none are open", async () => {
  zones = () => list([unreadable()]);
  window.location.hash = "#official";
  render(<App />);
  await userEvent.type(await screen.findByLabelText(/token/i), "test-token");
  await userEvent.click(screen.getByRole("button", { name: /sign in/i }));
  expect((await screen.findByRole("alert")).textContent).toContain("One official zone could not be read");
  expect(screen.queryByText("There are no open zones.")).toBeNull();
});

it.each(["constructor", "__proto__", "toString"])("shows the hazard %s as plain text", async (hazard) => {
  showZones(zone("a", { hazard }));
  render(<App />);
  await check("23.1", "72.6");
  await says("Take care here");
  expect(screen.getByRole("article").textContent).toContain(hazard);
});

const official = async () => {
  await signIn();
  await screen.findByText("Open zones");
};
const offline = () => (zones = () => Promise.reject(new TypeError("offline")));
const EARLIER = "From an earlier list, because this zone could not be read just now.";
const OVER = "From an earlier list. It may be over.";

it("says on a kept card, public and official, that it is from an earlier list", async () => {
  showZones(zone("b", { severity: "danger" }));
  render(<App />);
  await check("23.1", "72.6");
  await says("Danger here");
  expect(screen.getByRole("article").textContent).not.toContain("earlier list");
  zones = () => list([unreadable()]);
  await wake();
  await says("could not be read");
  expect(screen.getByRole("article").textContent).toContain(EARLIER);
  expect(screen.getByRole("article").textContent).not.toContain("may be over");
  expect(banner().textContent).not.toContain("may be over");
  showZones(zone("b", { severity: "danger" }));
  await wake();
  await waitFor(() => expect(screen.getByRole("article").textContent).not.toContain("earlier list"));
});

it("says a kept zone may be over when the broken one has no id, without hiding it", async () => {
  showZones(zone("b", { severity: "danger" }));
  render(<App />);
  await check("23.1", "72.6");
  await says("Danger here");
  zones = () => list([null]);
  await wake();
  await says("may be over");
  expect(banner().textContent).toContain("Danger here");
  expect(screen.getByRole("article").textContent).toContain(OVER);
  offline();
  await wake();
  await says("may be out of date");
  expect(screen.getByRole("article").textContent).toContain(OVER);
});

it("says so when the person may be inside a kept zone", async () => {
  showZones(zone("b"));
  found(23.1, 72.4999, 100);
  render(<App />);
  await userEvent.click(await screen.findByRole("button", { name: "Use my location" }));
  await says("You may be in a warning zone");
  zones = () => list([null]);
  await wake();
  await says("may be over");
  expect(screen.getByRole("article").textContent).toContain(OVER);
});

it("marks the kept zone in the official's list too", async () => {
  showZones(zone("b"));
  await official();
  await screen.findByText("Zone b");
  zones = () => list([null]);
  await wake();
  await waitFor(() => expect(screen.getByRole("listitem").textContent).toContain(OVER));
});

it("says the zones could not be loaded before any place is chosen", async () => {
  offline();
  render(<App />);
  await says("zones could not be loaded");
  expect(banner().textContent).toContain("Choose a place");
  expect(banner().textContent).not.toContain("Weather");
});

it("says the zones may be old for a place outside the city too", async () => {
  render(<App />);
  await check("19", "72");
  await says("don't cover");
  offline();
  await wake();
  await says("may be out of date");
});

it.each(["constructor", "__proto__", "toString"])("shows the official the hazard %s as plain text", async (hazard) => {
  showZones(zone("a", { hazard }));
  await official();
  expect((await screen.findByRole("listitem")).textContent).toContain(`${hazard}, by Dr Test`);
});

it("leaves no ghost zone after a list with the same id twice", async () => {
  const errors = vi.spyOn(console, "error").mockImplementation(() => {});
  showZones(zone("a"), zone("a", { severity: "danger" }), zone("c"));
  render(<App />);
  await check("23.1", "72.6");
  await says("Danger here");
  showZones(zone("c"), zone("a"));
  await wake();
  showZones();
  await wake();
  await says("No warnings");
  expect(screen.queryAllByRole("article")).toEqual([]);
  errors.mockRestore();
});

it("drops a kept zone at its end time, and still does not look calm", async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true, toFake: ["Date", "performance", "setInterval", "setTimeout", "clearInterval", "clearTimeout"] });
  showZones(zone("b", { severity: "danger", expires_at: new Date(Date.now() + 90_000).toISOString() }));
  render(<App />);
  await act(() => vi.advanceTimersByTimeAsync(100));
  zones = () => list([null]);
  await wake();
  offline();
  await act(() => vi.advanceTimersByTimeAsync(120_000));
  expect(banner().textContent).toContain("could not be read");
  expect(banner().textContent).not.toContain("may be over");
  expect(banner().textContent).not.toContain("No warnings");
  await check("23.1", "72.6");
  expect(screen.queryByText("Zone b")).toBeNull();
});

it("keeps every zone of a huge list that turns broken", async () => {
  const many = Array.from({ length: 2000 }, (_, i) => zone(`z${i}`, { title: "<img src=x onerror=alert(1)>\u202e".repeat(3) }));
  showZones(...many);
  await official();
  await waitFor(() => expect(screen.getAllByRole("listitem")).toHaveLength(2000), { timeout: 20_000 });
  zones = () => list([null]);
  await wake();
  await waitFor(() => expect(screen.getAllByText(/may be over/).length).toBeGreaterThan(1999), { timeout: 20_000 });
  expect(document.querySelector("img")).toBeNull();
}, 60_000);

it("says the zones may be old when the phone's clock is moved, either way", async () => {
  showZones(zone("a", { severity: "danger" }));
  render(<App />);
  await check("23.1", "72.6");
  await says("Danger here");
  const real = Date.now();
  for (const moved of [-86_400_000, 86_400_000]) {
    vi.useFakeTimers({ toFake: ["Date"], now: real + moved });
    offline();
    await wake();
    await says("may be out of date");
    expect(banner().textContent).toContain("Danger here");
    vi.useRealTimers();
  }
});
