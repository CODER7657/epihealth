import type { Conditions, Zone } from "./api";

export type Level = "danger" | "caution" | "unknown" | "none";
const STALE_AFTER_MS = 3 * 3_600_000;

/** The server checks this too, but a page can stay open, or a phone can sleep, for hours. */
export function isOld(observed: string | null, now: Date): boolean {
  return observed === null || now.getTime() - Date.parse(observed) > STALE_AFTER_MS;
}

/** One level for the whole page. Missing information can never turn into "none". */
export function pageLevel(zones: Zone[], zonesFresh: boolean, conditions: Conditions | null, now: Date): Level {
  const found = [
    ...zones.map((zone) => zone.properties.severity),
    ...(conditions?.warnings.map((warning) => warning.severity) ?? []),
  ];
  if (found.includes("danger")) return "danger";
  if (found.length > 0) return "caution";
  const allKnown =
    zonesFresh &&
    conditions?.status === "none" &&
    !isOld(conditions.weather.observed_at, now) &&
    !isOld(conditions.air.observed_at, now);
  return allKnown ? "none" : "unknown";
}

/** Used when the only zones found are ones the person may be in. */
export const MAYBE_TEXT = { danger: "You may be in a danger zone", caution: "You may be in a warning zone" };

export const LEVEL_TEXT: Record<Level, string> = {
  danger: "Danger here",
  caution: "Take care here",
  unknown: "We can't check everything right now",
  none: "No warnings right now",
};
