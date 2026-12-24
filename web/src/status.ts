import type { Conditions, Zone } from "./api";

export type Level = "danger" | "caution" | "unknown" | "none";

/** One level for the whole page. Missing information can never turn into "none". */
export function pageLevel(zones: Zone[], zonesFresh: boolean, conditions: Conditions | null): Level {
  const found = [
    ...zones.map((zone) => zone.properties.severity),
    ...(conditions?.warnings.map((warning) => warning.severity) ?? []),
  ];
  if (found.includes("danger") || conditions?.status === "danger") return "danger";
  if (found.length > 0 || conditions?.status === "caution") return "caution";
  return zonesFresh && conditions?.status === "none" ? "none" : "unknown";
}

export const LEVEL_TEXT: Record<Level, string> = {
  danger: "Danger here",
  caution: "Take care here",
  unknown: "We can't check everything right now",
  none: "No warnings right now",
};
