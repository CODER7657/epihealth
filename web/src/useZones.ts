import { useCallback, useEffect, useRef, useState } from "react";
import { getZones, type Zone } from "./api";
import { keepUnreadableZones } from "./zoneList";

const TRUST_FOR_MS = 3 * 60_000;

/** The server's time at the last answer, and what the two clocks of this device said then. */
type Anchor = { server: number; steady: number; wall: number };

/** Server time now. The steady clock can't be changed by hand, so a wrong phone clock does no harm. */
const serverNow = (anchor: Anchor | null) => new Date(anchor ? anchor.server + performance.now() - anchor.steady : Date.now());

/** Some phones stop the steady clock while asleep, so freshness needs both clocks to agree. */
const isRecent = (anchor: Anchor) =>
  Math.max(performance.now() - anchor.steady, Math.abs(Date.now() - anchor.wall)) < TRUST_FOR_MS;

/** Loads zones now and every minute. After a failed reload the last zones stay, but not as fresh. */
export function useZones() {
  const [zones, setZones] = useState<Zone[] | null>(null);
  const [anchor, setAnchor] = useState<Anchor | null>(null);
  const [failed, setFailed] = useState(false);
  const [brokenCount, setBrokenCount] = useState(0);
  const [tried, setTried] = useState(false);
  const [, tick] = useState(0);
  const latest = useRef(0);

  const reload = useCallback(async () => {
    const turn = ++latest.current;
    const answer = await getZones().catch(() => null);
    if (turn !== latest.current) return;
    if (answer) {
      setZones((previous) => keepUnreadableZones(previous ?? [], answer));
      setBrokenCount(answer.brokenIds.length);
      setAnchor({ server: answer.serverTime, steady: performance.now(), wall: Date.now() });
    }
    setFailed(!answer);
    setTried(true);
  }, []);

  useEffect(() => {
    void reload();
    const loading = setInterval(() => void reload(), 60_000);
    const ticking = setInterval(() => tick((count) => count + 1), 10_000);
    const wake = () => {
      if (document.visibilityState !== "visible") return;
      tick((count) => count + 1);
      void reload();
    };
    document.addEventListener("visibilitychange", wake);
    return () => {
      clearInterval(loading);
      clearInterval(ticking);
      document.removeEventListener("visibilitychange", wake);
    };
  }, [reload]);

  const now = serverNow(anchor);
  const fresh = anchor !== null && !failed && isRecent(anchor);
  return { zones: zones ?? [], loaded: zones !== null, tried, fresh, brokenCount, now, reload };
}
