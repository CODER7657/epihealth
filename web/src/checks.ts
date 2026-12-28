import type { Advice, Conditions, Zone } from "./api";

type Loose = Record<string, unknown>;
export const isObject = (value: unknown): value is Loose => typeof value === "object" && value !== null && !Array.isArray(value);
const isSeverity = (value: unknown) => value === "danger" || value === "caution";

/** Only full times with a zone, like 2026-05-10T08:30:00Z. */
export const isTime = (value: unknown): value is string =>
  typeof value === "string" && /^\d{4}-\d\d-\d\dT.+(Z|[+-]\d\d:\d\d)$/.test(value) && !Number.isNaN(Date.parse(value));

/** An outline that doesn't close makes the inside check wrong, so it must end where it starts. */
const isRing = (ring: unknown) =>
  Array.isArray(ring) && ring.length >= 4 && ring.every((point) => Array.isArray(point) && point.length === 2 && point.every(Number.isFinite)) &&
  ring[0][0] === ring.at(-1)[0] && ring[0][1] === ring.at(-1)[1];

export function isZone(value: unknown): value is Zone {
  if (!isObject(value) || typeof value.id !== "string" || !isObject(value.geometry) || !isObject(value.properties)) return false;
  const { type, coordinates } = value.geometry;
  const { title, hazard, severity, starts_at, expires_at } = value.properties;
  return (
    type === "Polygon" && Array.isArray(coordinates) && coordinates.length > 0 && coordinates.every(isRing) &&
    typeof title === "string" && typeof hazard === "string" && isSeverity(severity) &&
    typeof value.properties.created_by === "string" &&
    isTime(starts_at) && isTime(expires_at) && Date.parse(starts_at) < Date.parse(expires_at)
  );
}

export function isConditions(value: unknown): value is Conditions {
  if (!isObject(value) || typeof value.status !== "string" || !Array.isArray(value.warnings)) return false;
  const { weather, air } = value;
  return (
    isObject(weather) && isObject(weather.source) && (weather.observed_at === null || isTime(weather.observed_at)) &&
    isObject(air) && isObject(air.source) && (air.observed_at === null || isTime(air.observed_at)) &&
    Array.isArray(air.pollutants) &&
    value.warnings.every((warning) => isObject(warning) && typeof warning.title === "string" && isSeverity(warning.severity))
  );
}

/** Advice is shown only together with a name and a web link that say where it comes from. */
export function hasSource(advice: unknown): advice is Advice {
  if (!isObject(advice) || !Array.isArray(advice.items) || !isObject(advice.source)) return false;
  const { name, url } = advice.source;
  return typeof name === "string" && name.trim() !== "" && typeof url === "string" && /^https?:\/\/[^/\s]/i.test(url) &&
    advice.items.every((item) => typeof item === "string") &&
    (advice.intro === undefined || typeof advice.intro === "string") &&
    (advice.source.checked_on === undefined || typeof advice.source.checked_on === "string");
}
