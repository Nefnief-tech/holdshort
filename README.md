# Holdshort

A flight tracker for Android that follows a flight from the gate to the baggage belt. It has no server and no account: the phone asks the flight data services itself.

**[Download the latest version](https://github.com/Nefnief-tech/holdshort/releases/latest/download/holdshort.apk)** for Android 8 or newer on arm64 phones.

It works without any key, with positions heard by volunteers' receivers and estimated times. With your own key from FlightAware, SkyLink, AeroDataBox or Aviationstack it also knows delays, gates and belts. Keys are typed into Settings and stay on the phone.

## Build

JDK 21 and the Android SDK:

```bash
./gradlew :app:assembleDebug
```

`core/` holds the rules in plain Kotlin, `app/` the Android app, `website/` the public page.

## Licence and credits

GPL version 3, see [LICENSE](LICENSE). Holdshort comes without any warranty. Don't navigate or operate with it.

- Aircraft pictures and the 3D aircraft: rendered from [FlightTrace](https://github.com/flypigJ/flightrace-3d-assets) models, based on FlightGear and FGMEMBERS work (GPLv2)
- Airports in detail: artists of the [X-Plane Scenery Gateway](https://gateway.x-plane.com/) (GPLv2 or later), kept in [holdshort-airports](https://github.com/Nefnief-tech/holdshort-airports) with each artist's name
- Map: [MapLibre](https://maplibre.org/) (BSD), [OpenFreeMap](https://openfreemap.org/) © OpenMapTiles, data from OpenStreetMap contributors
- Airport list: OurAirports. Weather: Open-Meteo (CC BY 4.0)

Airline names and liveries belong to the airlines, which have nothing to do with Holdshort.
