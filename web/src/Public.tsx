import { type FormEvent, useEffect, useMemo, useRef, useState } from "react";
import { type City, type Conditions, getConditions, type Place } from "./api";
import { activeZones, covers, onEarth, roundForServer, zonesAt, zonesPossible } from "./geo";
import { MapView } from "./MapView";
import { localTime, SourceLink, WarningCard } from "./parts";
import { isOld, LEVEL_TEXT, MAYBE_TEXT, pageLevel } from "./status";
import { useZones } from "./useZones";
import { earlierText, unreadableZonesText } from "./zoneList";

const LOCATION_ERRORS: Record<number, string> = {
  1: "Location is turned off for this page.",
  2: "Your device can't find its location.",
  3: "Finding your location took too long.",
};
const OTHER_WAYS = "You can click the map or type a place instead.";

export function Public({ city }: { city: City }) {
  const { zones, loaded, tried, fresh, brokenCount, now } = useZones();
  const [place, setPlace] = useState<Place | null>(null);
  const [message, setMessage] = useState("");
  const [locating, setLocating] = useState(false);
  const [conditions, setConditions] = useState<Conditions | null>(null);
  const [failed, setFailed] = useState(false);
  const choice = useRef(0);
  const [lat, setLat] = useState("");
  const [lon, setLon] = useState("");

  const covered = place !== null && covers(city, place);
  const area = covered ? roundForServer(place) : null;
  const areaLat = area?.lat;
  const areaLon = area?.lon;

  useEffect(() => {
    setConditions(null);
    setFailed(false);
    if (areaLat === undefined || areaLon === undefined) return;
    let current = true;
    let timer: ReturnType<typeof setTimeout>;
    let asked = 0;
    let shown = 0;
    const load = async () => {
      const turn = ++asked;
      const answer = await getConditions({ lat: areaLat, lon: areaLon }).catch(() => null);
      if (!current) return;
      if (answer && turn > shown) {
        shown = turn; // an older answer can't replace a newer one
        setConditions(answer);
      }
      if (turn !== asked) return;
      setFailed(!answer); // the last warnings stay on the page
      clearTimeout(timer);
      const complete = answer?.weather.complete && answer.air.complete;
      timer = setTimeout(() => void load(), complete ? 10 * 60_000 : 65_000);
    };
    const wake = () => {
      if (document.visibilityState === "visible") void load();
    };
    void load();
    document.addEventListener("visibilitychange", wake);
    return () => {
      current = false;
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", wake);
    };
  }, [areaLat, areaLon]);

  const moment = Math.floor(now.getTime() / 10_000); // the map and lists change only when time does
  const { active, here, maybe } = useMemo(
    () => ({
      active: activeZones(zones, now),
      here: covered && place ? zonesAt(place, zones, now) : [],
      maybe: place ? zonesPossible(place, zones, now) : [],
    }),
    [covered, place, zones, moment],
  );

  const choose = (next: Place) => {
    choice.current += 1; // a location still being looked up is now out of date
    setLocating(false);
    setMessage("");
    setPlace(next);
    setLat(String(next.lat));
    setLon(String(next.lon));
  };
  const locate = () => {
    if (!navigator.geolocation) {
      setMessage(`This browser has no location feature. ${OTHER_WAYS}`);
      return;
    }
    const turn = ++choice.current;
    setLocating(true);
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => {
        if (turn !== choice.current) return;
        if (!Number.isFinite(coords.accuracy) || coords.accuracy < 0) {
          setLocating(false);
          setMessage(`Your device didn't say how exact its location is. ${OTHER_WAYS}`);
          return;
        }
        choose({ lat: coords.latitude, lon: coords.longitude, accuracy: coords.accuracy });
      },
      (error) => {
        if (turn !== choice.current) return;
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
    if (!onEarth(next)) {
      setMessage("Latitude goes from -90 to 90, and longitude from -180 to 180.");
      return;
    }
    // Checking the same numbers again must not make a rough location look exact.
    const same = place?.lat === next.lat && place.lon === next.lon;
    choose(same ? place : next);
  };

  const found = here.length + maybe.length > 0 || Boolean(conditions?.warnings.length);
  const waiting = covered && !found && (!tried || (!conditions && !failed));
  const level = pageLevel([...here, ...maybe], fresh && !brokenCount, failed ? conditions && { ...conditions, status: "unknown" } : conditions, now);
  let heading = LEVEL_TEXT[level];
  let look: string = level;
  const certain = [...here.map((zone) => zone.properties), ...(conditions?.warnings ?? [])];
  if ((level === "danger" || level === "caution") && !certain.some(({ severity }) => severity === level)) {
    heading = MAYBE_TEXT[level];
  }
  if (!place) [heading, look] = ["Choose a place to check", "idle"];
  else if (!covered && !found) [heading, look] = [`We don't cover this place yet, only ${city.name}`, "idle"];
  else if (waiting) [heading, look] = ["Checking…", "idle"];
  // Without a place, or outside the city, the map still shows zones, so say when they can't be trusted.
  const missing = !waiting && (covered || tried) ? gaps(loaded, fresh, failed, conditions, now) : [];

  return (
    <main className="public">
      <section className="side">
        <div className={`status ${look}`} role="status" aria-live="polite">
          <h2>{heading}</h2>
          {brokenCount > 0 && <p>{unreadableZonesText(brokenCount)}</p>}
          {active.some((zone) => zone.earlier === "may-be-over") && (
            <p>A zone from an earlier list is still shown. It may be over.</p>
          )}
          {missing.map((line) => (
            <p key={line}>{line}</p>
          ))}
          {place?.accuracy !== undefined && <p>Your location is exact to about {distance(place.accuracy)}.</p>}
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
            The map pictures come from OpenStreetMap, which can see the part of the map you open.
          </p>
        </div>

        {here.map((zone, index) => (
          <WarningCard
            key={`${zone.id} ${index}`}
            {...zone.properties}
            detail={`Set by ${zone.properties.created_by}, until ${localTime(zone.properties.expires_at)}. ${earlierText(zone)}`}
          />
        ))}
        {maybe.map((zone, index) => (
          <WarningCard
            key={`${zone.id} maybe ${index}`}
            {...zone.properties}
            detail={`You may be inside this zone, because your location is not exact. Set by ${zone.properties.created_by}, until ${localTime(zone.properties.expires_at)}. ${earlierText(zone)}`}
          />
        ))}
        {conditions?.warnings.map((warning) => <WarningCard key={warning.hazard} {...warning} />)}
        {conditions && <Readings {...conditions} />}
      </section>
      <MapView city={city} zones={active} place={covered ? place : null} maxZoom={13} onPick={choose} />
    </main>
  );
}

function gaps(loaded: boolean, fresh: boolean, failed: boolean, conditions: Conditions | null, now: Date): string[] {
  const lines = [];
  if (!loaded) lines.push("Official zones could not be loaded.");
  else if (!fresh) lines.push("The official zones may be out of date.");
  if (!conditions) return failed ? [...lines, "Weather and air data could not be loaded."] : lines;
  if (failed) lines.push("Weather and air data could not be updated.");
  const { weather, air } = conditions;
  if (!weather.available) lines.push("Weather data is missing.");
  else if (weather.stale || (weather.observed_at && isOld(weather.observed_at, now))) lines.push("Weather data is old.");
  else if (!weather.complete) lines.push("Weather data is not complete or not up to date.");
  if (!air.available) lines.push("Air data is missing.");
  else if (air.stale || (air.observed_at && isOld(air.observed_at, now))) lines.push("Air data is old.");
  else if (!air.complete) lines.push("Air data is not complete or not up to date.");
  return lines;
}

const distance = (metres: number) =>
  metres < 1000 ? `${Math.max(1, Math.ceil(metres))} m` : `${Math.ceil(metres / 100) / 10} km`;

const orUnknown = (value: number | null, unit = "") => (value === null ? "Not known" : `${value}${unit}`);

function Readings({ weather, air }: Conditions) {
  return (
    <section className="readings">
      <h2>Weather and air</h2>
      {weather.available && (
        <>
          <dl>
            <div>
              <dt>Now</dt>
              <dd>{orUnknown(weather.temperature_c, " °C")}</dd>
            </div>
            <div>
              <dt>Highest today</dt>
              <dd>{orUnknown(weather.max_today_c, " °C")}</dd>
            </div>
            <div>
              <dt>UV index</dt>
              <dd>{orUnknown(weather.uv_index)}</dd>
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
