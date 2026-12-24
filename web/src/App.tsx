import { useCallback, useEffect, useState } from "react";
import { type City, getCity } from "./api";
import { Official } from "./Official";
import { Public } from "./Public";

export function App() {
  const [city, setCity] = useState<City | null>(null);
  const [failed, setFailed] = useState(false);
  const [page, setPage] = useState(window.location.hash);

  const load = useCallback(() => {
    setFailed(false);
    getCity().then(setCity, () => setFailed(true));
  }, []);
  useEffect(load, [load]);
  useEffect(() => {
    const follow = () => setPage(window.location.hash);
    window.addEventListener("hashchange", follow);
    return () => window.removeEventListener("hashchange", follow);
  }, []);

  const official = page === "#official";
  return (
    <>
      <header>
        <h1>EpiHealth{city && <span> {city.name}</span>}</h1>
        <nav>{official ? <a href="#">Public map</a> : <a href="#official">For officials</a>}</nav>
      </header>
      <p className="notice">Student prototype for testing. Do not use it for real health decisions.</p>
      {failed && (
        <div className="problem" role="alert">
          <p>Can't reach the server, so no warnings can be shown.</p>
          <button type="button" onClick={load}>
            Try again
          </button>
        </div>
      )}
      {city && (official ? <Official city={city} /> : <Public city={city} />)}
    </>
  );
}
