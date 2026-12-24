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

const showZones = (...list: Zone[]) => (zones = () => json({ features: list }));
const showWeather = (changes: Partial<Conditions> = {}) => (weather = () => json(conditions(changes)));

beforeEach(() => {
  calls = [];
  window.location.hash = "";
  showZones();
  showWeather();
  desk = () => json({ name: "Dr Test" });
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
});

function stubLocation(run: (ok: PositionCallback, no: PositionErrorCallback) => void) {
  const getCurrentPosition = vi.fn(run);
  Object.defineProperty(navigator, "geolocation", { configurable: true, value: { getCurrentPosition } });
  return getCurrentPosition;
}
const found = (latitude: number, longitude: number) =>
  stubLocation((ok) => ok({ coords: { latitude, longitude } } as GeolocationPosition));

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
  ["zones", "Official danger zones could not be loaded"],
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
  act(() => answer({ coords: { latitude: 23.1, longitude: 72.4 } } as GeolocationPosition));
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

it.each([[{}], [{ features: null }], [{ features: [{}] }]])("does not trust a broken zone list: %j", async (body) => {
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
  finish(json({}, 201));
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
