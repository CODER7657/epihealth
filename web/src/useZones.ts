import { useCallback, useEffect, useRef, useState } from "react";
import { getZones, type Zone } from "./api";

const TRUST_FOR_MS = 3 * 60_000;

/** Loads zones now and every minute. After a failed reload the last zones stay, but not as fresh. */
export function useZones() {
  const [zones, setZones] = useState<Zone[] | null>(null);
  const [loadedAt, setLoadedAt] = useState<number | null>(null);
  const [tried, setTried] = useState(false);
  const [now, setNow] = useState(() => new Date());
  const latest = useRef(0);

  const reload = useCallback(async () => {
    const turn = ++latest.current;
    const loaded = await getZones().catch(() => null);
    if (turn !== latest.current) return;
    if (loaded) setZones(loaded);
    setLoadedAt(loaded ? Date.now() : null);
    setNow(new Date());
    setTried(true);
  }, []);

  useEffect(() => {
    void reload();
    const loading = setInterval(() => void reload(), 60_000);
    const ticking = setInterval(() => setNow(new Date()), 10_000);
    const wake = () => {
      if (document.visibilityState !== "visible") return;
      setNow(new Date());
      void reload();
    };
    document.addEventListener("visibilitychange", wake);
    return () => {
      clearInterval(loading);
      clearInterval(ticking);
      document.removeEventListener("visibilitychange", wake);
    };
  }, [reload]);

  const fresh = loadedAt !== null && now.getTime() - loadedAt < TRUST_FOR_MS;
  return { zones: zones ?? [], loaded: zones !== null, tried, fresh, now, reload };
}
