<h1 align="center"><img src="docs/brand/banner.webp" width="100%" alt="Holdshort: your flight, from gate to belt"></h1>

<p align="center">A flight tracker for Android, without an account and without a server: your phone asks the flight data services itself.</p>

<p align="center"><a href="https://github.com/Nefnief-tech/holdshort/releases/latest/download/holdshort.apk"><img src="docs/brand/button.webp" height="56" alt="Download for Android"></a></p>

<p align="center"><a href="https://nefnief-tech.github.io/holdshort/">See it on the website</a></p>

For Android 8 or newer on arm64 phones, which is nearly all of them. Open the file on the phone, then add your first flight number.

![A white aircraft with a neon tail on the runway of London Heathrow, terminals behind it, gate 5 marked in yellow](docs/landing.webp)

<sub>London Heathrow as the app's map draws it. The aircraft comes from the project's website.</sub>

| Before | In the air | Landed | Kept |
| :-: | :-: | :-: | :-: |
| <img src="website/img/gate.webp" width="210" alt="Flight page: departs in 2 h 10 min, 35 min late, gate B12"> | <img src="website/img/air.webp" width="210" alt="Flight page: arrives in Madrid in 1 h 15 min, progress line half filled"> | <img src="website/img/landed.webp" width="210" alt="Flight page: arrived in Madrid, 31 min late, baggage belt 14"> | <img src="website/img/tickets.webp" width="210" alt="History with past flights as tickets"> |

## What it does

- **Says the next thing first.** Time to departure, how late, and one yellow sign: your gate before the flight, your baggage belt after it.
- **Hears takeoff and landing** from the aircraft's own radio signal, and follows it on the map, every second while you watch.
- **Finds your plane before you board.** From 12 hours before departure it looks for the exact aircraft and shows where it is now.
- **Draws 1,127 airports in 3D**, with terminals, jet bridges, taxiway lights and your gate.
- **Warns about tight connections** when a delay eats into the time between two of your flights.
- **Stays in view** with one silent live notification and home screen widgets in any size.
- **Keeps every flight as a ticket**, painted in the sky it landed in.

It never makes anything up: estimates are labelled, and what nobody knows is left empty.

The name comes from the line where a taxiway meets the runway. Aircraft hold short of it until they are cleared, and so does the little plane in the app.

## With or without a key

| | No key | With your own key |
| --- | --- | --- |
| Position on the map | Yes, where a receiver hears it | Yes, where a receiver hears it |
| Takeoff and landing | Heard from the aircraft | Heard, and confirmed by a source |
| Times | Estimates, always labelled | Scheduled, expected and actual |
| Delays and cancellations | No | Yes, with alerts |
| Gate, terminal and belt | No | Yes, once announced |

Keys from FlightAware, SkyLink, AeroDataBox and Aviationstack work. You type them into Settings, and each one goes only to the service it belongs to.

## Build

JDK 21 and the Android SDK:

```bash
./gradlew :app:assembleDebug
```

| Folder | What is in it |
| --- | --- |
| `core/` | The rules in plain Kotlin: sources, alerts, wording |
| `app/` | The Android app: Compose, Room, WorkManager, MapLibre |
| `website/` | The public page, plain HTML, CSS and JavaScript |

The airports live in their own repository, [holdshort-airports](https://github.com/Nefnief-tech/holdshort-airports).

## Licence and credits

GPL version 3, see [LICENSE](LICENSE). Holdshort comes without any warranty. Don't navigate or operate with it.

- Aircraft pictures and the 3D aircraft: rendered from [FlightTrace](https://github.com/flypigJ/flightrace-3d-assets) models, based on FlightGear and FGMEMBERS work (GPLv2)
- Airports in detail: artists of the [X-Plane Scenery Gateway](https://gateway.x-plane.com/) (GPLv2 or later), kept in [holdshort-airports](https://github.com/Nefnief-tech/holdshort-airports) with each artist's name
- Map: [MapLibre](https://maplibre.org/) (BSD), [OpenFreeMap](https://openfreemap.org/) © OpenMapTiles, data from OpenStreetMap contributors
- Airport list: OurAirports. Weather: Open-Meteo (CC BY 4.0)

Holdshort isn't affiliated with any airline. Airline names, logos and liveries belong to the airlines; the app shows them only to say who flies.
