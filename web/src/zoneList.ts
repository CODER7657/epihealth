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
  const kept = previous.filter(({ id }) => !seen.has(id) && (broken.has(null) || broken.has(id)));
  // A kept zone whose id is not among the broken ones may have been ended.
  return [...zones, ...kept.map((zone): Zone => ({ ...zone, earlier: broken.has(zone.id) ? "unreadable" : "may-be-over" }))];
}

export function unreadableZonesText(count: number) {
  const subject = count === 1 ? "One official zone" : `${count} official zones`;
  return `${subject} could not be read. Check again in a minute.`;
}

const EARLIER_TEXT = {
  unreadable: "From an earlier list, because this zone could not be read just now.",
  "may-be-over": "From an earlier list. It may be over.",
};
export const earlierText = ({ earlier }: Zone) => (earlier ? EARLIER_TEXT[earlier] : "");
