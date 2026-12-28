import { type FormEvent, useRef, useState } from "react";
import { type City, createZone, endZone, getMe, type Place, Refused, type Zone } from "./api";
import { parsePoints } from "./geo";
import { MapView } from "./MapView";
import { HAZARD_NAMES, hazardName, localTime } from "./parts";
import { useZones } from "./useZones";
import { earlierText, unreadableZonesText } from "./zoneList";

const errorText = (error: unknown) => (error instanceof Error ? error.message : "Something went wrong.");
const asLines = (points: Place[]) => points.map(({ lat, lon }) => `${lat}, ${lon}`).join("\n");

export function Official({ city }: { city: City }) {
  const [token, setToken] = useState("");
  const [session, setSession] = useState<{ token: string; name: string } | null>(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  const signIn = async (event: FormEvent) => {
    event.preventDefault();
    setError("");
    setBusy(true);
    const sent = token.trim(); // the name must belong to the token that was checked
    try {
      const { name } = await getMe(sent);
      setSession({ token: sent, name });
    } catch (problem) {
      setError(errorText(problem));
    }
    setBusy(false);
  };
  const signOut = () => {
    setToken("");
    setSession(null);
  };

  if (session) return <Desk city={city} {...session} onSignOut={signOut} />;
  return (
    <main className="sign-in">
      <h2>For health officials</h2>
      <form onSubmit={signIn}>
        <label>
          Your token
          <input
            type="password"
            autoComplete="off"
            required
            disabled={busy}
            value={token}
            onChange={(event) => setToken(event.target.value)}
          />
        </label>
        <button type="submit" className="primary" disabled={busy}>
          Sign in
        </button>
      </form>
      {error && <p role="alert">{error}</p>}
      <p className="hint">The token is forgotten when you close or reload this page.</p>
    </main>
  );
}

type DeskProps = { city: City; token: string; name: string; onSignOut: () => void };

function Desk({ city, token, name, onSignOut }: DeskProps) {
  const { zones, loaded, fresh, brokenCount, now, reload } = useZones();
  const [points, setPoints] = useState<Place[]>([]);
  const [text, setText] = useState("");
  const [title, setTitle] = useState("");
  const [hazard, setHazard] = useState("heat");
  const [severity, setSeverity] = useState("caution");
  const [hours, setHours] = useState("6");
  const [message, setMessage] = useState<{ text: string; bad: boolean } | null>(null);
  const [busy, setBusy] = useState(false);
  const [asking, setAsking] = useState<string | null>(null);
  // One id until the zone is saved for sure, so that trying again can't make a second zone.
  const attempt = useRef<{ id: string; form: string; expires: string } | null>(null);

  const change = (next: Place[]) => {
    setPoints(next);
    setText(asLines(next));
  };
  const add = ({ lat, lon }: Place) => {
    if (!busy) change([...points, { lat: +lat.toFixed(5), lon: +lon.toFixed(5) }]);
  };
  const type = (next: string) => {
    setText(next);
    try {
      setPoints(parsePoints(next));
      setMessage(null);
    } catch (problem) {
      setMessage({ text: errorText(problem), bad: true });
    }
  };

  const save = async (event: FormEvent) => {
    event.preventDefault();
    let corners: Place[];
    try {
      corners = parsePoints(text);
    } catch (problem) {
      setMessage({ text: errorText(problem), bad: true });
      return;
    }
    const ring = corners.map(({ lat, lon }) => [lon, lat]);
    const first = ring[0];
    if (!first || ring.length < 3) {
      setMessage({ text: "Mark at least 3 corners on the map.", bad: true });
      return;
    }
    setBusy(true);
    try {
      const form = JSON.stringify([title, hazard, severity, hours, ring]);
      if (attempt.current?.form !== form) {
        const expires = new Date(now.getTime() + Number(hours) * 3_600_000).toISOString();
        attempt.current = { id: attempt.current?.id ?? crypto.randomUUID(), form, expires };
      }
      const { id, expires } = attempt.current;
      const geometry = { type: "Polygon" as const, coordinates: [[...ring, first]] };
      const saved = await createZone(token, { id, title, hazard, severity, expires_at: expires, geometry });
      attempt.current = null;
      change([]);
      setTitle("");
      const until = localTime(saved.properties.expires_at);
      setMessage({ text: `Zone saved, until ${until}. People inside it will see the warning within a minute.`, bad: false });
    } catch (problem) {
      if (problem instanceof Refused && attempt.current) {
        // 409: this id already has a zone. Otherwise nothing was saved, so work out the end time again.
        attempt.current = problem.status === 409 ? null : { ...attempt.current, form: "" };
      }
      setMessage({ text: errorText(problem), bad: true });
    }
    await reload(); // also after an error: the zone can be saved although the answer got lost
    setBusy(false);
  };

  const end = async (zone: Zone) => {
    setAsking(null);
    try {
      await endZone(token, zone.id);
      setMessage({ text: `Ended "${zone.properties.title}".`, bad: false });
    } catch (problem) {
      setMessage({ text: errorText(problem), bad: true });
    }
    await reload();
  };

  const open = zones.filter((zone) => new Date(zone.properties.expires_at) > now);
  return (
    <main className="official">
      <section className="side">
        <p className="who">
          <span>
            Signed in as <strong>{name}</strong>
          </span>
          <button type="button" onClick={onSignOut}>
            Sign out
          </button>
        </p>
        <form onSubmit={save}>
          <h2>New danger zone</h2>
          <fieldset disabled={busy}>
          <p>Click the map to mark the corners, or type them below.</p>
          <label>
            Corners, one per line: latitude, longitude
            <textarea rows={5} value={text} onChange={(event) => type(event.target.value)} spellCheck={false} />
          </label>
          <div className="row">
            <button type="button" onClick={() => change(points.slice(0, -1))} disabled={!points.length}>
              Undo corner
            </button>
            <button type="button" onClick={() => change([])} disabled={!text}>
              Clear
            </button>
          </div>
          <label>
            Title
            <input required minLength={3} maxLength={80} value={title} onChange={(event) => setTitle(event.target.value)} />
          </label>
          <label>
            Hazard
            <select value={hazard} onChange={(event) => setHazard(event.target.value)}>
              {Object.entries(HAZARD_NAMES).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </label>
          <label>
            Level
            <select value={severity} onChange={(event) => setSeverity(event.target.value)}>
              <option value="caution">Take care</option>
              <option value="danger">Danger</option>
            </select>
          </label>
          <label>
            Ends after
            <select value={hours} onChange={(event) => setHours(event.target.value)}>
              <option value="1">1 hour</option>
              <option value="6">6 hours</option>
              <option value="24">1 day</option>
              <option value="72">3 days</option>
              <option value="168">1 week</option>
            </select>
          </label>
          <p className="hint">People see fixed advice from an official source for the hazard you choose.</p>
          <button type="submit" className="primary" disabled={busy}>
            {busy ? "Saving…" : "Save zone"}
          </button>
          </fieldset>
          {message && <p role={message.bad ? "alert" : "status"}>{message.text}</p>}
        </form>

        <h2>Open zones</h2>
        {!fresh && (loaded || zones.length > 0) && <p role="alert">This list may be out of date.</p>}
        {!loaded && <p>{fresh ? "Loading…" : "The list has not loaded yet."}</p>}
        {brokenCount > 0 && <p role="alert">{unreadableZonesText(brokenCount)}</p>}
        {loaded && !brokenCount && open.length === 0 && <p>There are no open zones.</p>}
        <ul className="zones">
          {open.map((zone, index) => (
            // A list could hold one id twice; repeated keys would leave old entries on the page.
            <li key={`${zone.id} ${index}`}>
              <strong>{zone.properties.title}</strong>
              <span>
                {hazardName(zone.properties.hazard)}, by {zone.properties.created_by}, until{" "}
                {localTime(zone.properties.expires_at)}
              </span>
              {zone.earlier && <span>{earlierText(zone)}</span>}
              {asking === zone.id ? (
                <div className="row">
                  <button type="button" className="stop" onClick={() => void end(zone)}>
                    Yes, end it now
                  </button>
                  <button type="button" onClick={() => setAsking(null)}>
                    Keep it
                  </button>
                </div>
              ) : (
                <button type="button" onClick={() => setAsking(zone.id)} aria-label={`End zone ${zone.properties.title}`}>
                  End zone
                </button>
              )}
            </li>
          ))}
        </ul>
      </section>
      <MapView city={city} zones={open} drawing={points} maxZoom={18} onPick={add} />
    </main>
  );
}
