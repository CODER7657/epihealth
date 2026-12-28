import type { Zone } from "./api";
import { isObject, isTime, isZone } from "./checks";

export function readZoneList(body: unknown) {
  if (!isObject(body) || !isTime(body.now) || !Array.isArray(body.features)) {
    throw new Error("The list of zones can't be read.");
  }
  const zones: Zone[] = [];
  const brokenIds: (string | null)[] = [];
  for (const feature of body.features) {
    if (isZone(feature)) zones.push(feature);
    else brokenIds.push(isObject(feature) && typeof feature.id === "string" ? feature.id : null);
  }
  return { zones, brokenIds, serverTime: Date.parse(body.now) };
}

/** An unreadable id could belong to any of the missing zones. Their original end times still apply. */
export function keepUnreadableZones(previous: Zone[], { zones, brokenIds }: ReturnType<typeof readZoneList>) {
  if (!brokenIds.length) return zones;
  const seen = new Set(zones.map(({ id }) => id));
  const broken = new Set(brokenIds);
  return [...zones, ...previous.filter(({ id }) => !seen.has(id) && (broken.has(null) || broken.has(id)))];
}

export function unreadableZonesText(count: number) {
  const subject = count === 1 ? "One danger zone" : `${count} danger zones`;
  return `${subject} could not be read. Check again in a minute.`;
}
