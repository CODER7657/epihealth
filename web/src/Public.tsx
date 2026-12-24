import { type FormEvent, useEffect, useMemo, useState } from "react";
import { type City, type Conditions, getConditions, type Place } from "./api";
import { activeZones, covers, roundForServer, zonesAt } from "./geo";
import { MapView } from "./MapView";
import { localTime, SourceLink, WarningCard } from "./parts";
import { LEVEL_TEXT, pageLevel } from "./status";
import { useZones } from "./useZones";

const LOCATION_ERRORS: Record<number, string> = {
  1: "Location is turned off for this page.",
  2: "Your device can't find its location.",
  3: "Finding your location took too long.",
};
const OTHER_WAYS = "You can click the map or type a place instead.";

export function Public({ city }: { city: City }) {
  const { zones, loaded, fresh, now } = useZones();
  const [place, setPlace] = useState<Place | null>(null);
  const [message, setMessage] = useState("");
  const [locating, setLocating] = useState(false);
  const [conditions, setConditions] = useState<Conditions | null>(null);
  const [checking, setChecking] = useState(false);
  const [lat, setLat] = useState("");
  const [lon, setLon] = useState("");

  const covered = place !== null && covers(city, place);
  const area = covered ? roundForServer(place) : null;
  const areaLat = area?.lat;
  const areaLon = area?.lon;

  useEffect(() => {
    setConditions(null);
    if (areaLat === undefined || areaLon === undefined) return;
    let current = true;
    let timer: ReturnType<typeof setTimeout>;
    const load = async () => {
      setChecking(true);
      const answer = await getConditions({ lat: areaLat, lon: areaLon }).catch(() => null);
      if (!current) return;
      setConditions(answer);
      setChecking(false);
      const complete = answer?.weather.available && answer.air.available;
      timer = setTimeout(() => void load(), complete ? 10 * 60_000 : 65_000);
    };
    void load();
    return () => {
      current = false;
      clearTimeout(timer);
    };
  }, [areaLat, areaLon]);

  const shown = useMemo(() => activeZones(zones, now), [zones, now]);
  const here = useMemo(() => (covered && place ? zonesAt(place, zones, now) : []), [covered, place, zones, now]);

  const choose = (next: Place) => {
    setMessage("");
    setPlace(next);
    setLat(next.lat.toFixed(4));
    setLon(next.lon.toFixed(4));
  };
  const locate = () => {
    if (!navigator.geolocation) {
      setMessage(`This browser has no location feature. ${OTHER_WAYS}`);
      return;
    }
    setLocating(true);
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => {
        setLocating(false);
        choose({ lat: coords.latitude, lon: coords.longitude });
      },
      (error) => {
        setLocating(false);
        setMessage(`${LOCATION_ERRORS[error.code] ?? "Your location is not available."} ${OTHER_WAYS}`);
      },
      { enableHighAccuracy: true, timeout: 15_000, maximumAge: 60_000 },
    );
  };
  const submit = (event: FormEvent) => {
    event.preventDefault();
    const next = { lat: Number(lat), lon: Number(lon) };
    if (!lat.trim() || !lon.trim() || !Number.isFinite(next.lat) || !Number.isFinite(next.lon)) {
      setMessage("Type both numbers, for example 23.0225 and 72.5714.");
      return;
    }
    choose(next);
  };

  const waiting = covered && (!loaded || checking) && here.length === 0 && !conditions;
  const level = pageLevel(here, fresh, conditions);
  let heading = LEVEL_TEXT[level];
  let look: string = level;
  if (!place) [heading, look] = ["Choose a place to check", "idle"];
  else if (!covered) [heading, look] = [`We don't cover this place yet, only ${city.name}`, "idle"];
  else if (waiting) [heading, look] = ["Checking…", "idle"];
  const missing = covered && !waiting ? gaps(loaded, fresh, checking, conditions) : [];

  return (
    <main className="public">
      <section className="side">
        <div className={`status ${look}`} role="status" aria-live="polite">
          <h2>{heading}</h2>
          {missing.map((line) => (
            <p key={line}>{line}</p>
          ))}
        </div>

        <div className="chooser">
          <button type="button" className="primary" onClick={locate} disabled={locating}>
            {locating ? "Finding you…" : "Use my location"}
          </button>
          <form onSubmit={submit} noValidate>
            <label>
              Latitude
              <input inputMode="decimal" value={lat} onChange={(event) => setLat(event.target.value)} />
            </label>
            <label>
              Longitude
              <input inputMode="decimal" value={lon} onChange={(event) => setLon(event.target.value)} />
            </label>
            <button type="submit">Check</button>
          </form>
          {message && <p role="alert">{message}</p>}
          <p className="hint">
            Your exact location stays on this device. Only a rough area, about 11 km wide, is sent to get the weather.
          </p>
        </div>

        {here.map((zone) => (
          <WarningCard
            key={zone.id}
            {...zone.properties}
            detail={`Set by ${zone.properties.created_by}, until ${localTime(zone.properties.expires_at)}`}
          />
        ))}
        {conditions?.warnings.map((warning) => <WarningCard key={warning.hazard} {...warning} />)}
        {conditions && <Readings {...conditions} />}
      </section>
      <MapView city={city} zones={shown} place={place} onPick={choose} />
    </main>
  );
}

function gaps(loaded: boolean, fresh: boolean, checking: boolean, conditions: Conditions | null): string[] {
  const lines = [];
  if (!loaded) lines.push("Official danger zones could not be loaded.");
  else if (!fresh) lines.push("The danger zones may be out of date.");
  if (!conditions) {
    if (!checking) lines.push("Weather and air data could not be loaded.");
    return lines;
  }
  const { weather, air } = conditions;
  if (!weather.available) lines.push("Weather data is missing.");
  else if (weather.stale) lines.push("Weather data is old.");
  if (!air.available) lines.push("Air data is missing.");
  else if (air.stale) lines.push("Air data is old.");
  else if (!air.overall) lines.push("Air data is not complete.");
  return lines;
}

function Readings({ weather, air }: Conditions) {
  return (
    <section className="readings">
      <h2>Weather and air</h2>
      {weather.available && (
        <>
          <dl>
            <div>
              <dt>Now</dt>
              <dd>{weather.temperature_c} °C</dd>
            </div>
            <div>
              <dt>Highest today</dt>
              <dd>{weather.max_today_c} °C</dd>
            </div>
            <div>
              <dt>UV index</dt>
              <dd>{weather.uv_index}</dd>
            </div>
          </dl>
          <Updated observed={weather.observed_at} stale={weather.stale} source={weather.source} />
        </>
      )}
      {air.available && (
        <>
          <h3>
            {air.overall ? `Air: ${air.overall.category}, index ${air.overall.index}` : "Air: no overall index"}
          </h3>
          <p>
            <strong>Model estimate, not an official CPCB reading.</strong> {air.note}
          </p>
          <table>
            <thead>
              <tr>
                <th scope="col">Pollutant</th>
                <th scope="col">Average</th>
                <th scope="col">Index</th>
              </tr>
            </thead>
            <tbody>
              {air.pollutants.map((row) => (
                <tr key={row.name}>
                  <th scope="row">{row.name}</th>
                  <td>
                    {row.average} {row.unit.replace("ug", "µg").replace("m3", "m³")}, {row.hours} h
                  </td>
                  <td>
                    {row.index} {row.category}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <Updated observed={air.observed_at} stale={air.stale} source={air.source} />
        </>
      )}
    </section>
  );
}

function Updated({ observed, stale, source }: { observed: string | null; stale: boolean; source: Conditions["air"]["source"] }) {
  return (
    <p className="source">
      {stale && <strong>Old data. </strong>}
      {observed && `Data for ${localTime(observed)}, from `}
      <SourceLink source={source} />
    </p>
  );
}
