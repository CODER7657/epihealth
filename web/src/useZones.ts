import { useCallback, useEffect, useRef, useState } from "react";
import { getZones, type Zone } from "./api";

/** Loads zones now and every minute. A failed reload keeps the last zones and says so. */
export function useZones() {
  const [zones, setZones] = useState<Zone[] | null>(null);
  const [fresh, setFresh] = useState(false);
  const [now, setNow] = useState(() => new Date());
  const latest = useRef(0);

  const reload = useCallback(async () => {
    const turn = ++latest.current;
    try {
      const loaded = await getZones();
      if (turn !== latest.current) return;
      setZones(loaded);
      setFresh(true);
    } catch {
      if (turn === latest.current) setFresh(false);
    }
  }, []);

  useEffect(() => {
    void reload();
    const loading = setInterval(() => void reload(), 60_000);
    const ticking = setInterval(() => setNow(new Date()), 10_000);
    return () => {
      clearInterval(loading);
      clearInterval(ticking);
    };
  }, [reload]);

  return { zones: zones ?? [], loaded: zones !== null, fresh, now, reload };
}
