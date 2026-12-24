import type { Polygon } from "geojson";
import { isConditions, isTime, isZone } from "./checks";

/** accuracy: the real place is within this many metres. Absent for a place someone picked. */
export type Place = { lat: number; lon: number; accuracy?: number };
export type Severity = "caution" | "danger";
export type Source = { name: string; url: string; checked_on?: string };
export type Advice = { intro?: string; items: string[]; source: Source };
export type City = { id: string; name: string; center: Place; bbox: [number, number, number, number] };
export type Zone = {
  type: "Feature";
  id: string;
  geometry: Polygon;
  properties: {
    title: string;
    hazard: string;
    severity: Severity;
    created_by: string;
    created_at: string;
    starts_at: string;
    expires_at: string;
    advice: Advice;
  };
};
export type Weather = {
  available: boolean;
  complete: boolean;
  temperature_c: number | null;
  max_today_c: number | null;
  uv_index: number | null;
  observed_at: string | null;
  stale: boolean;
  source: Source;
};
export type Air = {
  available: boolean;
  complete: boolean;
  overall: { index: number; category: string; dominant: string } | null;
  note: string;
  pollutants: { name: string; index: number; category: string; average: number; unit: string; hours: number }[];
  observed_at: string | null;
  stale: boolean;
  source: Source;
};
export type Warning = { hazard: string; severity: Severity; title: string; advice: Advice };
export type Conditions = {
  status: "none" | "caution" | "danger" | "unknown";
  weather: Weather;
  air: Air;
  warnings: Warning[];
};
export type NewZone = { title: string; hazard: string; severity: string; expires_at: string; geometry: Polygon };

async function call<T>(path: string, init: RequestInit = {}): Promise<T> {
  let response: Response;
  try {
    response = await fetch(path, { ...init, signal: AbortSignal.timeout(20_000) });
  } catch {
    throw new Error(
      init.method && init.method !== "GET"
        ? "No answer from the server. Check the list before you try again."
        : "Can't reach the server. Check your connection and try again.",
    );
  }
  if (response.status === 204) return undefined as T;
  const body: unknown = await response.json().catch(() => null);
  if (!response.ok) {
    const detail = (body as { detail?: unknown } | null)?.detail;
    throw new Error(typeof detail === "string" ? detail : "The server had a problem. Try again.");
  }
  if (body === null) throw new Error("The server sent an answer that can't be read.");
  return body as T;
}

const signedIn = (token: string) => ({ Authorization: `Bearer ${token}` });

export const getCity = () => call<City>("/api/city");
export async function getZones(): Promise<{ zones: Zone[]; serverTime: number }> {
  const body = await call<{ now?: unknown; features?: unknown }>("/api/zones");
  // One zone that can't be read could be the one that matters, so the whole list is refused.
  if (!isTime(body.now) || !Array.isArray(body.features) || !body.features.every(isZone)) {
    throw new Error("The list of zones can't be read.");
  }
  return { zones: body.features, serverTime: Date.parse(body.now) };
}

export async function getConditions(area: Place): Promise<Conditions> {
  const body = await call<unknown>(`/api/conditions?lat=${area.lat}&lon=${area.lon}`);
  if (!isConditions(body)) throw new Error("The weather answer can't be read.");
  return body;
}
export const getMe = (token: string) => call<{ name: string }>("/api/me", { headers: signedIn(token) });
export const createZone = (token: string, zone: NewZone) =>
  call<Zone>("/api/zones", {
    method: "POST",
    headers: { ...signedIn(token), "Content-Type": "application/json" },
    body: JSON.stringify(zone),
  });
export const endZone = (token: string, id: string) =>
  call<void>(`/api/zones/${encodeURIComponent(id)}`, { method: "DELETE", headers: signedIn(token) });
