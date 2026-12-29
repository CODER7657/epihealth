# Design

## The one path this prototype proves
A health official draws a danger zone on a map. A person inside it sees a warning with advice copied from an official source and a link to it. A person outside sees none, unless their location is rough and touches the zone: then they are told they may be inside. Beside that, it shows live weather and air data for one Indian city (Ahmedabad).

## What happens, step by step
1. **An official signs in and draws a zone** (`web/src/Official.tsx`, `MapView.tsx`). The server compares the token's hash (`auth.py`) and checks the shape, title and times (`zones.py`).
2. **The server saves the zone** in PostGIS (`postgis.py`).
3. **The public page loads all open zones** and again every minute (`web/src/useZones.ts`). It keeps the zones it can read and says when part of the list can't be read.
4. **The browser finds the zones that hold the person** (`web/src/geo.ts`). The location stays there.
5. **The page asks for weather and air** with a rounded place. The server gets them from Open-Meteo (`feeds.py`), reads each value on its own (`conditions.py`) and works out the air index (`aqi.py`).
6. **The worst level wins** (`web/src/status.ts`). Each warning shows advice from the fixed list (`advice.py`) with its source.

## How it fits the EpiHealth code challenge
| The challenge asks for | Here |
|---|---|
| Live GPS | The browser's location, or a point picked on the map |
| Public weather and AQI API, Indian city | Open-Meteo weather and air quality, no key needed |
| Zone safety status | Zones drawn by officials, plus heat, air and UV levels |
| Diet and health advice | Fixed text from official pages, each with its link |

The Android app does the same check on the phone. See "Android app" below.

## Decisions
1. **Exact location stays on the device.** The server sends all zones and the browser checks which ones contain the person. The public map stops at zoom 13, so the map tile server sees only a wide area. For weather, the browser rounds the position to 0.1 degree (about 11 km) before asking.
2. **Missing data never looks safe.** If any weather or air value is missing or older than 3 hours, or the last update failed, the status is "unknown", not "no warnings". Danger found in the data we do have still shows.
3. **Air numbers are model estimates, not CPCB station readings**, and the page says so. Limits come from CPCB's own calculator. An overall number needs 3 pollutants with PM2.5 or PM10. Otherwise only single pollutants are shown.
4. **Advice is a fixed list.** Nothing generates it. Officials choose a hazard type; they cannot type health advice.
5. **Only officials change zones.** Each has a token; the server keeps only its SHA-256 hash. Each zone records who made it.
6. **Zones always expire** (30 days at most). Ending one early keeps the record.
7. **Zones that overlap all apply.** The worst is shown first. A point on the border counts as inside. If the location is not exact and its circle touches a zone, the person is told they may be inside.
8. **Time comes from the server.** A wrong phone clock can't hide a zone.
9. **A gap or an old value in new data is replaced from an earlier answer** while that one still holds: today's forecast, or a reading under 3 hours old. Each value is judged by its own age, so an old one can't hide a fresh danger. The warning stays, but filled data never gives "no warnings".
10. **Saving again can't make a second zone.** The page picks the zone's id and keeps it until the server confirms the save. If the answer got lost, the same id gets the first zone back.

## API
Coordinates in zones are GeoJSON order: longitude, latitude.

`GET /api/city` -> `{id, name, center:{lat,lon}, bbox:[west,south,east,north]}`

`GET /api/zones` -> GeoJSON FeatureCollection, with `now` (the server's time), of zones that are active or start later (check `starts_at`). Ended and expired zones are left out. Each feature: `id`, `geometry` (Polygon, may have holes), `properties: {title, hazard, severity, created_by, created_at, starts_at, expires_at, advice}`

`POST /api/zones` with `Authorization: Bearer <token>` and `{title, hazard, severity, geometry, expires_at, starts_at?, id?}` -> 201 and the feature. `id` is a UUID chosen by the sender. Sending the same zone with the same `id` again returns the first one. Errors: 401 no or wrong token, 422 `{"detail": "<plain message>"}`, 409 when the `id` was used for a zone with other details, by someone else, or for one that has ended.

`DELETE /api/zones/{id}` with the token -> 204, or 404. Ends the zone now.

Every zone route answers 503 when the database can't be reached. After a failed save the page asks the official to check the list first, because the answer can get lost after the zone was saved. The page says "saved" only when the answer is the zone it sent.

`GET /api/me` with the token -> `{name}` or 401.

`GET /api/conditions?lat=23.0&lon=72.6` -> 
```json
{"now": "...Z", "status": "none|caution|danger|unknown",
 "area": {"lat": 23.0, "lon": 72.6},
 "weather": {"available": true, "complete": true, "temperature_c": 31.2, "max_today_c": 34.0, "uv_index": 5.1, "observed_at": "...Z", "stale": false, "source": {"name": "Open-Meteo", "url": "..."},
  "hours": [{"at": "...Z", "temperature_c": 38.4, "level": "danger|caution|below|unknown"}], "hours_tomorrow": [], "measured_level": "none|caution|danger"},
 "air": {"available": true, "complete": true, "overall": {"index": 120, "category": "Moderate", "dominant": "PM2.5"}, "note": "...", "pollutants": [{"name": "PM2.5", "index": 120, "category": "Moderate", "average": 66.0, "unit": "ug/m3", "hours": 24}], "observed_at": "...Z", "stale": false, "source": {"name": "...", "url": "..."}},
 "warnings": [{"hazard": "air", "severity": "caution", "title": "...", "advice": {}}]}
```
`complete` is true only when every value is there, fresh, and the last update worked. `overall` is null when there is not enough data, and `note` says why. When `available` is false the other fields are null, or `[]` for pollutants. 422 when the point is outside the city.

`weather.hours` splits the city's own day, midnight to midnight, by the heat forecast. `[]` when today isn't known.
- The heat plan judges the whole day by its maximum. `max_today_c` is never under the hottest hour, so `status` and `warnings` can't be calmer than an hour. `below` means "under the limits in this hour", never "no warning".
- An hour counts with the hotter of its start and its end. `temperature_c` is the forecast for its start. The last measurement counts for the hour now and the next one, because a newer one can come only after the full hour.
- The day's maximum is often a little above the hottest hour (up to 2.7 degrees in 310 real days). That difference is added to every hour before judging it. With more than 3 degrees the two contradict each other. A level under `danger` needs both ends of the hour, fresh and without that contradiction. Anything else is `unknown`.
- `hours_tomorrow` has the same form and rules for the next day, with that day's own maximum. It changes nothing about today: not `status`, `warnings`, `max_today_c` or `hours`. Without the maximum of tomorrow, only a danger is said. `[]` when tomorrow isn't known.
- `measured_level` is the level of the last measurement alone, so the app can tell it from the forecast. `null` without a fresh one.
- A missing or impossible value, a wrong unit, or times in a wrong order give `unknown`. So does a forecast more than 3 hours old, but a danger in it stays.

Advice object: `{"items": ["..."], "source": {"name": "...", "url": "...", "checked_on": "2026-12-25"}}`

- `hazard`: `heat`, `air`, `uv`, `mosquito`. `severity`: `caution`, `danger`. Times are UTC, ISO 8601.

## Storage
The routes use a small zone store with two versions: PostGIS, and memory for tests or for running without a database.

- **Each request opens its own connection, at most four at once.** It takes about 25 ms on the same computer. A connection pool was tried first, but after a restart its pauses could fail a good request.
- **A database problem is an error (503), never an empty list.** So the page says it can't check.
- **The app never makes the table.** A setup command does (`setup_db.py`). If the table is lost, a new empty one would look like "no danger", so the app answers 503 instead.
- **A request gives up after 8 seconds,** also when the whole database server stops answering. The database's own limits can't do that.
- **A row the app doesn't understand** makes the whole list an error, because it could be the one that matters.
- **One lock covers counting and saving,** so two requests can't both take the last free place, and a retry waits for the first try. The zone's `id` was already the table's primary key, so existing tables need no change.
- **The database checks each row too:** a valid polygon, a known level, and an end after the start.
- **The phone still does the matching,** so exact locations never reach the server or the database.

## Android app
Code in `android/`. It uses the three public routes above. The dial needs `weather.hours`, which was added for it. With a server that sends no hours, the app speaks only about now.

- **Two modules.** `core` is plain Kotlin: it reads the answers, checks the shapes and decides what may be said. `app` has the network, the location and the screen.
- **"No heat warning" needs everything:** the zones, the weather, the air and the location, all fresh and understood. Anything else is "We can't check the heat", with the reason.
- **An answer that is broken, incomplete or contradicts itself never looks calmer than no answer.** The hours count only as a whole day, and the worst readable air number counts. A danger that can still be read is kept. When the server speaks of a danger that no warning explains, the large words are "We can't check", and the milder warnings stand behind "More".
- **One result for one moment.** `DayView` decides the words, the colour, the ring and the picture together, so they can't disagree. A test checks this for every 5 minutes of today and tomorrow in 22 states.
- **The worst comes first,** a sure danger before a possible one. Heat danger comes before bad air. A mild hour on a day with a heat warning is "Cooler", never "No heat warning".
- **Bad air counts for every later hour of the dial,** because there is no air forecast. On a later hour the words say that we only know the air now.
- **The air has three levels,** from the server's level and number: 101 to 200 is "Take care with the air", 201 to 300 "Bad air", and from 301 "Dangerous air". The picture gets smoky from 201. On a day with a heat warning, 101 to 200 is only named in the sentence, so that it does not hide what the heat does.
- **The sun index is only about now.** From 3 its advice stands behind the button. From 8 ("very high") a day without any warning says "The sun is very strong now." under the large words.
- **The dial rests only at now and at full hours.** It feels like a metal dial: each hour holds the ring, and past the middle it falls into the next one. It stays within 11 minutes of the finger, and a full circle needs no more way than without stops. One number, `STIFFNESS`, sets both the hold and the snap. So the words of an hour name every zone that is open at any time in it. Keys and screen readers move one hour at each step.
- **The dial goes around once: the next 24 hours.** An hour after midnight says "Tomorrow, 9 am", also to a screen reader, and the ring has a line at midnight and "Tomorrow" in its bands. Tomorrow is judged only by its own hours. Today's warning says nothing about it, and what is missing, broken or old there can't be checked. With a server that sends no `hours_tomorrow`, the dial ends at 11 pm.
- **The words on the rim are printed there,** like the numbers: they turn with the ring, keep one size in their band and go out at its edge. A long band repeats its word evenly, only so often that one can always be read. A word that doesn't fit is left out. The colour, the stripes and the large words still say it.
- **A heat danger of tomorrow stands on the first page,** in the place of the hint about the dial: "Heat danger tomorrow from 11 am". It counts for all of tomorrow, also for hours that the dial can't reach yet. It names no hour when an earlier one isn't known, or when the danger begins at midnight. Only the level "danger" is said there. Official zones that begin tomorrow are on the dial and behind "More".
- **A fresh start has an opening of 1.2 seconds,** and never more than 1.5: the glass comes in, the kite rises, and the ring turns once and clicks into now. It runs while the first answers are on their way, and nothing waits for it. The words are there from the first frame, and a danger is said as soon as it is known. Until then the glass is fogged and the page has its neutral colour. The ring gets its hours when the server's time comes within 0.8 seconds. Otherwise it stays empty and doesn't click. Any touch or key ends it. It doesn't play after a return, a turn of the phone or a restore, without animations or pictures, or with a screen reader.
- **The glass glides when a new answer needs more or less room,** for 0.3 seconds, while the words stand there at once. Without animations, or when the screen changes its size, it is at its new place directly.
- **Each hour clicks:** a short sound that we made ourselves (`res/raw/click.wav`) and a light tap, at most 11 in a second. It is silent when the phone is on silent or vibrate, when the system or media volume is off, and while anything speaks. The tap follows the phone's own touch feedback setting. "Dial clicks" in Settings switches both off.
- **A later hour is short:** no advice there, because its button leads back to now.
- **Behind the button** only the main warning has a row for each piece of advice. Every other warning has one row, which opens all of its official words.
- **The samples in the tests are real answers of the server,** in `android/server-days.json`. `backend/tests/test_android_days.py` makes them and fails when they are no longer the same.
- **The words never wait for a picture.** Only a few pictures are in memory. A phone that can't keep up gets the drawing without them, and one that is missing is left out.
- **The same shape check as the web page,** including borders and holes.
- **The location circle is doubled.** Android's accuracy means a 68% chance that you are inside the circle. Browsers are asked for 95%. With Android's number the app would say "outside" too often.
- **Time** is the server's `now` plus the phone's uptime. The phone's own clock is not used.
- **A zone or warning that can't be read hides nothing.** The good ones are shown, and the app says that it can't check everything. On the web and in the app, an unreadable zone can keep its last readable warning until its end. The web page marks it as from an earlier list, and as possibly over when the broken entry has no readable id. Both readers test the same zone responses in `android/server-zones.json`, captured by `backend/tests/test_zone_contract.py`.
- **The location circle grows** until the next location comes, because the person may be moving: by the phone's speed plus speeding up at 2 m/s each second, but never faster than 30 m/s (108 km/h) unless the phone says so. Without a speed from the phone it grows by 30 m/s.
- **Answers are trusted for a short time:** zones 3 minutes, weather and air 15 minutes, a location 1 minute. Locations come about every 5 seconds.
- **Without a location,** the app shows the weather for the middle of the city, and says so.
- **Reading aloud** uses only an English voice that is installed and works without internet.
- **Each zone's shape remembers where the last place lies in it.** The longest list the server can make then costs no visible wait when you come back to the app.
- **No map.** A list works with a screen reader, and tells no map server where you look.
- **Sugar is never guessed.** Added and total sugar, ml and g, and 100 ml and one serving are kept apart. The app asks about anything missing or unclear, such as "1,000". One cube is 4 g. It gives no verdict and no daily limit, because the official limits differ. During a heat warning, the Health Ministry's line about drinks stands next to it.
- **A photo only fills the fields.** The phone's own camera app takes it, so the app needs no camera permission. Its copy is deleted as soon as it is open. A number that could be wrong needs its own "Yes, it's right", and nothing counts before "These are right". Sugar always needs its own yes, unless a second column of the label confirms it, because a lost digit (14.6 read as 4.6) looks like any other number. Total sugar comes before added sugar, because "0 g added" on a juice would look like no sugar.
- **The text reader comes from JitPack and GitHub,** so both checksums stand in `android/gradle/verification-metadata.xml`. The build leaves out its word dictionary: labels are read just as well, and the app is 1.6 MB smaller. It works on ARM phones. On others the app says that photos can't be read.
- **Danger alerts check with a saved place, not with background location.** While they are on, the last place the app saw is kept, rounded to about 100 m, outside backups.
- **Only the choices in Settings, and what danger alerts need, are stored** on the phone. So after a restart without internet, a zone that was seen before is not shown. The app says so.

## Not in this prototype
Push alerts from a server, background location tracking, public reports, trend charts, comparison with CPCB station readings.
