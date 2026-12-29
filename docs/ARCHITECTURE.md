# How EpiHealth works

One server, two apps. Officials use the website to warn people. People use the Android app or the website to see what matters where they are.

```mermaid
flowchart LR
  official["Official<br/>website"] -->|draws a danger zone| server["Server<br/>FastAPI"]
  weather["Open-Meteo<br/>weather and air"] --> server
  server <--> db[("PostgreSQL + PostGIS<br/>zones, shared choices")]
  server -->|zones, weather, air| web["Public page"]
  server -->|zones, weather, air| app["Android app"]
  photo["Label photo"] -->|read on the phone| app
```

## The four parts
| Part | Folder | What it does |
|---|---|---|
| Server | `backend` | Stores zones, gets weather and air, works out the air index, adds the official advice |
| Website | `web` | Officials draw and end zones. Anyone can check a place |
| App rules | `android/core` | Plain Kotlin without Android: warnings, zones, label reading, comparing. Easy to test |
| App | `android/app` | Screens, location, camera, alerts and storage |

## What happens when you open the app
1. The app asks the server for the open zones and for the weather and air of your area.
2. The server gets only a place rounded to about 11 km.
3. The phone checks if you are inside a zone. Your exact location never leaves it.
4. The most serious danger comes first, with one line of official advice and its source.

## What happens with a label photo
1. The phone reads the text and looks for the nutrition table.
2. It keeps the unit and the column of each number, such as per 100 ml or per serving.
3. It asks you about every number it isn't sure of. Nothing is counted before you agree.
4. You see the sugar of the pack, next to the heat of the day.

## Rules the code keeps
- **Missing isn't safe.** If data is old, broken or missing, the app says that it can't check. It never says "safe".
- **Advice has a source.** It is copied word for word, with a link. The app's own short sentences are listed for the experts. A script checks if each line is still on its page.
- **Private by default.** No account. Photos aren't sent or kept. Alerts and sharing are off until you turn them on.
- **Same answer everywhere.** The website, the app and the server run the same test cases for places in and around zones.

## Tests
Server, website and app have their own tests, and GitHub runs them on every push. They cover missing data, wrong answers, no internet and a database that is down. The commands are in the [README](../README.md#tests).

## What a real launch still needs
- A public server with https, backups and monitoring
- Health experts who check the texts and limits
- Hindi and Gujarati
- Tests on more phones and with real packs in the hand
- A safer way for officials to sign in than one token each
