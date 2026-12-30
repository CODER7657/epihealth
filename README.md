# EpiHealth zone warnings (prototype)

A small prototype for the EpiHealth idea in GSoC 2027. A health official draws a danger zone on a map. People inside it see a warning with advice from an official source. People outside don't, unless their location is rough and may touch the zone. Then the page says they may be inside.

It also shows live weather and estimated air quality for Ahmedabad.

It has an Android app for people, a website for officials, and one server for both.

**This is a student prototype. Don't use it for real health decisions.**

[Try the app in two minutes](docs/TRY-THE-APP.md) or read [how it works](docs/ARCHITECTURE.md).

## The Android app
| Today | Later hours | Danger zone around you |
|---|---|---|
| ![A page that says it is dangerously hot, with what to do](docs/images/app-today.png) | ![The dial turned to a hot hour of the afternoon](docs/images/app-dial.png) | ![A warning for a danger zone drawn by an official](docs/images/app-zone.png) |
| What is dangerous now, and what to do | Turn the dial to see when it gets too hot | The phone checks if you are inside |

| Sugar on a label | Compare two products |
|---|---|
| ![A drink label shown as sugar cubes, next to the heat of the day](docs/images/app-label.png) | ![Two drinks side by side with the sugar of each](docs/images/app-compare.png) |
| Take a photo, check the numbers, see the cubes | Only when both labels can be compared |

The weather, the air and the zone in these pictures are sample data. The sugar of the first drink was read from a photo of a real pack from [Open Food Facts](https://world.openfoodfacts.org) (CC BY-SA). The second drink is made up.

## The website for officials
![An official draws a zone on the map](docs/images/official-draws.jpg)

| Inside the zone | Outside | When the database is down |
|---|---|---|
| ![Danger here, with advice](docs/images/inside.jpg) | ![No warnings right now](docs/images/outside.jpg) | ![We can't check everything right now](docs/images/cannot-check.jpg) |

The zone and the official in these pictures are made up. Map © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors.

## What works
- Officials sign in with a token, draw a zone, choose the hazard, level and end time, and can end it early.
- Zones are saved in PostgreSQL with PostGIS, so they survive a restart. If the database is down, the page says it can't check.
- Anyone can check their location, or pick a place on the map or by typing it.
- Live weather and air data from Open-Meteo, with the time of the data. Old or missing data is never shown as "no warnings".
- Air index calculated with CPCB's method. It is an estimate from a weather model, not a CPCB station reading. There is no overall index without 3 pollutants, one of them PM2.5 or PM10.
- Advice is copied word for word from the Health Ministry, CPCB and WHO, with links.

## Privacy
Your exact location stays in the browser or the app, which checks the zones itself. Only a place rounded to 0.1 degree (about 11 km) goes to the server for the weather. The map tiles come from OpenStreetMap, so its server can see which part of the map you look at. The public map stops at a wide zoom level for this reason. The Android app has no map, and it doesn't store or log your location.

## Run it
You need Python 3.12, [uv](https://docs.astral.sh/uv/) and Node 22.

```
cd web
npm ci
npm run build
cd ../backend
uv run python -m epihealth.new_token "Your name"
```

Copy `.env.example` to `.env` and put the line it prints between the quotes of `EPIHEALTH_OFFICIALS`. Then:

```
uv run uvicorn epihealth.app:from_env --factory --env-file .env --port 8010 --no-access-log
```

Open http://127.0.0.1:8010. The officials' page is at http://127.0.0.1:8010/#official.

### Android app
You need JDK 17 and the Android SDK with platform 36.1 and build tools 36.1.0. Start the server as above, then start an Android emulator and run this in `android`:

```
./gradlew :app:installDebug
```

The debug app reads the server on your computer at port 8010. For another address, add `-PepihealthApiUrl=https://...`.

The first page says how the heat, the air and the open zones are where you are, with one line of official advice. Turn the dial to see later hours of today. The button opens the full advice in the source's own words, the numbers and the sources. The app checks on the phone if you are inside, maybe inside, or outside each zone.

**Check a food label** shows how much sugar a packaged drink has, as cubes. You take a photo of the label, choose one, or type the numbers, and you say that they are right. The photo is read on the phone, with [Tesseract](https://github.com/adaptech-cz/Tesseract4Android). It isn't sent or kept. **Settings** can read the warning aloud when you open the app, turn off the picture, and delete your choices.

**Good time to be outside** shows the hours of today and tomorrow with no known warning. Only the air of now is known, so it never says an hour is safe.

**Danger alerts** (off until you turn them on) let the phone check about every 15 minutes while the app is closed, when Android allows it. The phone keeps the last place the app saw, rounded to about 100 metres, in storage that isn't backed up: 24 hours for zones, 7 days for city-wide heat and air. It isn't sent. Alerts can come late or not at all, and don't replace official warnings.

**Compare two products** puts two labels side by side, for the same amount or for each pack. It says when they can't be compared, and leaves out what neither label has.

**Same choices on two devices** (off until you turn it on) shares only the switches in Settings, with a code. There is no account.

It has no accounts, map, push alerts from a server or background location tracking, and it can't draw zones.

A release build only accepts an https address. There is no public server yet, so without an address it can only say that it can't check.

### Keep zones after a restart
Without a database, zones are lost when the server stops. To save them, use PostgreSQL with PostGIS (tested with 18.4 and 3.7.0). Run this once as the database admin:

```
CREATE ROLE epihealth LOGIN PASSWORD 'choose one';
CREATE DATABASE epihealth OWNER epihealth;
\c epihealth
CREATE EXTENSION postgis;
```

Then set `EPIHEALTH_DATABASE_URL` in `.env`, as shown in `.env.example`, with your password and port. In `backend`, make the zones table once, then restart the app:

```
uv run --env-file .env python -m epihealth.setup_db
```

The app never makes this table itself. If the table is ever lost, the page says it can't check, instead of showing no zones.

## Tests
```
cd backend
uv run pytest
uv run ruff check .
uv run mypy
uv run python -m epihealth.check_sources   # is each advice line still on its official page?
cd ../web
npm test
npm run typecheck
cd ../android
./gradlew :core:test :app:testDebugUnitTest ktlint :app:lintDebug :app:lintRelease
```

`web/src/zone-check-cases.json` holds places in and around zones. The web page, the Android app and the server's shape library must all give the same answers for them.

The PostGIS tests are skipped without a test database. To run them too, make one as the database admin, after the steps above:

```
CREATE DATABASE epihealth_test OWNER epihealth;
\c epihealth_test
CREATE EXTENSION postgis;
```

Put the `EPIHEALTH_TEST_DATABASE_URL` line from `.env.example` in a new file `backend/.env.test`, without the `#`. The tests make and delete their own table there. Then, in `backend`:

```
uv run --env-file .env.test pytest
```

## Not done yet
- No push alerts from a server or background location tracking. The Android app was tried on one real phone (Galaxy S24 Ultra, Android 17) with sample days. Its danger alerts were only tried on an emulator.
- The Android app stores only your choices in Settings and, while danger alerts are on, the rounded last place and which alerts it showed. If it is closed and opened again without internet, it can't show the zones you saw before, and says so.
- In the Android app you can't choose a place by hand, or add a second one.
- Photos of labels were tested with made-up labels and with 27 photos of real packs, not with packs in the hand. On a real phone, one label was photographed from a screen. The app asks about each number that it isn't sure of, and many photos still need typing. A very blurred or badly curved label isn't read.
- A comparison can say "the same" for 10.0 and 10.4, because the app drops the zero after the point.
- The Android app draws at most seven sugar cubes. The words give the right number.
- Additives are listed as read from the photo, but not explained.
- It doesn't show official alerts from NDMA or IMD yet, and it covers only Ahmedabad.
- No health expert has reviewed the advice yet. The Android app says so.
- The Android app is in English only. Hindi and Gujarati need someone who can check the health wording.
- The air estimate has not been compared with CPCB station readings.
- Heat levels come from the 2019 update of the Ahmedabad Heat Action Plan. I found no newer edition.

## Sources
- Air index: [CPCB method](https://app.cpcbccr.com/ccr_docs/How_AQI_Calculated.pdf) and [CPCB calculator](https://app.cpcbccr.com/ccr_docs/AQI-Calculator.xls)
- Heat levels: [Ahmedabad Heat Action Plan, 2019 update](https://heathealth.info/wp-content/uploads/ahmedabad-heat-action-plan-2018.pdf)
- Weather and air: [Open-Meteo](https://open-meteo.com/) (free for non-commercial use), air from the CAMS model
- Map: [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors

My own choices, open to change: a warning starts at air index 101 and becomes "danger" at 301, and the 8-hour average needs 6 hours of data.

## AI help
I used AI for this prototype. Claude (Anthropic) and Codex (OpenAI) wrote the design, code and tests from my instructions, and reviewed each other's code.

## License
[MIT](LICENSE), the same as the EpiHealth project.
