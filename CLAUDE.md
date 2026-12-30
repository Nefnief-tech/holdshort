# Project: Holdshort

Public repository under the GPL 3: nothing private goes in, and what is added has to fit that licence.

Android flight tracker for personal use. There is no backend: the phone calls the providers directly.

## Layout
- `core/`: plain Kotlin. Provider clients, reconciliation, poll policy, change detection, UI wording. No Android.
- `website/`: the public page, plain HTML, CSS and JS, no build step. `flight.js` holds the playground's rules (`node website/flight.js` checks them); keep them like the app's. `website/map/` is made by `tools/website_map.sh` from the app's map: change it there, never here.
- `app/`: Compose UI, Room, DataStore, WorkManager, notifications, maps.

## Rules
- API keys are typed into Settings on the device, or sent there from `.env` by `tools/install.sh`. Never put them in code, BuildConfig, fixtures, logs or the APK, and never print `.env`.
- Without a FlightAware, SkyLink, AeroDataBox or Aviationstack key the app uses only free sources (`Keyless.kt`): hexdb.io and adsbdb routes (often wrong, so the aircraft's position decides), adsb.lol/adsb.fi positions (adsb.fi wants a link to its site in the credits; only its question for nearby planes is at `v3`).
  Their times are estimates: label them, and never derive delays or alerts from them.
- Sources are asked in the order FlightAware, SkyLink, AeroDataBox, Aviationstack; never two for the same question. The next one steps in only when the one before is out of calls, fails or does not know the flight (`firstAnswer`).
- Flight numbers and radio callsigns differ (FR8699 flew as RYR239A). A flight in the air that nobody hears is looked up once in AeroDataBox or Aviationstack and then followed by its transponder address. The same goes for a flight 10 minutes overdue, because SkyLink can miss the departure; that is asked again every 20 minutes for up to two hours.
- Departures are heard, not asked: from 15 minutes before until 2 hours after its time a flight is listened for every 3 minutes, free (`isAwaited`). If nobody uses the expected callsign, `searchNearby` takes the one aircraft of that airline near the origin whose callsign flies this route (hexdb.io). `DepartureReceiver` wakes the phone for it, because WorkManager can be half an hour late.
- Which aircraft will fly is asked once per flight (`expect`): before departure the sources rarely know, so the last one (`usualType`) is shown as a hint, labelled. The real one is heard for free.
- `Flight.taxiing` is only ever heard from the aircraft (`Ground.kt`), at either end, and is not a `FlightStatus`: sources neither know nor undo it. On the ground positions come from the free receivers only, by callsign before departure. No alert for it.
- While a flight or its map is on screen its position is asked every second (`POSITION_EVERY`), or every 5 while nobody hears it, from the free receivers only; OpenSky costs credits and is asked every 30 seconds at most. A receiver answering 429 rests for a minute.
- `Inbound.kt`: from 12 hours before departure the flight page says where the exact aircraft is now (known by registration or address, never by `usualType`), once a minute, free sources only. Its landing time is a guess: "about", no warning or delay from it.
- The map (`Scene` in `MapScreen.kt`, drawn by `FreeMap.kt`: MapLibre GL JS 6.23.1 from `assets/map` in a web view, tiles from OpenFreeMap, no key). No Mapbox: its SDK isn't free software and can't be combined with the GPL. Its credit line has to stay visible. Up close it is an airport map: runway, taxiway and gate names come from its data, terminals are the buildings gates touch, and `signOf`'s gate gets the yellow sign if `gates.js` finds it in exactly one place (`node tools/gates_test.mjs`). Large airports are drawn in detail (`airports.js`) from our own snapshot of X-Plane Scenery Gateway packs, github.com/Nefnief-tech/holdshort-airports (`holdshort-airports/`, its own git repository; `python3 update.py` there fetches changed packs and converts them, then commit and push). `AirportDrawings.kt` loads the list once a day and each airport once, and keeps them in `filesDir/airports`. The app must never ask the Gateway itself: Laminar Research said no (December 2026), but allows a snapshot if the app itself is under the GPL. Runway lights (`lights.js`, `node tools/lights_test.mjs`) are the usual pattern on real runways, not data, on the dark map only. The 3D button is part of the page; up close in 3D the plane is a plain A320 for every type (`plane.js`, shape and the model's own plain paint from `tools/map_plane.py`, GPLv2), never smaller than 96 px and at most 250 m up, and the camera follows it until dragged. Once MapLibre for Android releases its globe, it can replace the web view.
- On maps the aircraft glides to each new position (`map.js`), one position behind. Tapping the inbound row opens `InboundScreen`. History has a globe with every route once (`RoutesGlobe`), still on the page, to turn on its own screen.
- The path of a landed flight comes from OpenSky (login needed, 4 to 600 credits by age), once: it stays in `filesDir/paths`.
- SkyLink's docs are out of date: `SkyFlight` follows real answers from December 2026.
- AeroDataBox follows its OpenAPI description only; check `BoxFlight` against real answers once there is a key.
- Metered calls (FlightAware, SkyLink, AeroDataBox, Aviationstack, OpenSky) go through `Ledger.trySpend`. FlightAware bills per query.
- Connections (`core/Connection.kt`) are derived, never entered: the next saved flight out of the airport where one lands, within 24 hours and not straight back. Under 45 minutes is tight. Only a delay is news, not a short timetable; estimated times never warn. What was told is `Baseline.layover` of the first flight.
- Delays: "On time" needs somebody who said so. Past its time without a departure a flight is `OVERDUE`, never on time; a late one whose arrival still equals the timetable (`arrivalUnconfirmed`) only "left late". `punctuality` shows both ends with their source.
- Time differences compare with `Settings.homeZone`, remembered at first launch, not with the phone's current zone.
- Every shown value is a `Sourced<T>`. Never invent a gate, time or forecast; null is valid.
- Changes to reconcile, poll or change-detection rules need a test in `core/src/test`.
- Colors, radii and motion live only in `ui/Tokens.kt`. State is never shown by color alone.
- Accent means on time, live progress or the one main action. Not links, not neutral states.
- Yellow (`sign`) is for where to go and nothing else: gate and baggage belt, black on yellow as on airport signs. `signOf` picks the one that matters now, `SignBadge` shows it as a small icon and number.
- Home: `leadOf` picks the one flight shown large (`StatusHero` with `onOpen`); the others are quiet cards under the headings of `groupsOf`: in the air first, then by day.
- Pop-ups are `HoldSheet` or `ConfirmSheet` (`ui/Sheets.kt`), settings rows are `Group`/`GroupRow`. `destructive` is only for deleting, always with a label that says so.
- Live notification: exactly one, silent, for `leadOf` among the flights in their window (`Live.kt`). A quiet alarm (`LiveReceiver`) redraws it every 10 minutes, or once the phone wakes, often without a connection: it must never ask a source. Swiped away stays away.
- Widgets (`Widgets.kt`, `WidgetViews.kt`, `core/Glance.kt`): the cards of the home screen as RemoteViews, one layout per shape, drawn for the exact size. The three picker entries differ only in starting size. Redrawn with the live notification and by its alarm, so they never ask a source. `WidgetLook` in Settings applies to all of them. System font, because RemoteViews ignore the app's; what doesn't fit is left out, never cut off. The picker pictures `drawable-nodpi/widget_preview_*` are cut from `widget_delayed_dark_1x.png`.
- Alerts say the news first, right after the flight number, short enough for one collapsed line. News from one poll is one notification.
- Airline colors (`HoldColors.airline`) say who flies: card marker, hero wash, plane and flown path on the map. Never a state.
- `Extras.kt` (weather, aircraft) is optional garnish from free sources: fetched when a flight is opened, absent when unknown.
- Detail screen: the sky with the aircraft and `StatusHero` are one piece, as wide as the screen; the bar above has the color of its sky (`barSky`). `StatusHero` leads with the next moment and the sign, then map and one `PlaceCard` per airport (weather, gate, terminal, belt) in the order of `phaseOf`: before, flying, after. The rest is folded under "Details"; removing comes last, alone. Say each thing once: what the sign shows is left out of its `PlaceCard`.
- Behind the aircraft on the flight page and on tickets is the sky by local time (`sunAround`, `skyAround`): over the origin, then along the way, then as it was on landing. No weather, and it says nothing about the flight.
- The big card at home starts with the same sky as the flight page. Clouds drift (`rememberWind`, faster in the air); nothing else moves by itself there. Without flights the sky is by the phone's time zone (`sunHere`), never by its position. `SoFar` at the end counts the way flown, as laps around the Earth.
- `WelcomeScreen` comes once, to an app without flights, and again from Settings ("Introduction"). Always dark, three pages, one sky from day to night. The neon plane (`brand_plane`, from `tools/render_site.py`) belongs to the app itself: only there and where there is no flight.
- History shows flights as tickets (`Ticket.kt`), with `ticketFacts` below the perforation. Nothing on them is made up: no seat, name or barcode.
- `PlaceCard` is plain and only says what the sky is like when you are there: the one painted sky on the page is the one of now.
- What upsets plans (delayed, overdue, cancelled, diverted) has the strongest fill, and "late" is set larger: bad news is seen no later than good news.
- On light pages neon stays neon but gets a dark edge (progress line, switches); only text and the hold-short line use the darker `accent`.
- An arrival gate names its airport ("JFK 8", `Sign.text`), except in small widgets. A state said by the heading or the chip isn't repeated.
- The signature is the hold-short line in `FlightTrack`: the plane waits behind it and rolls over it at departure. Besides that and the clouds only changed times (`FlipText`) and a new gate or belt (`SignBadge`) move, once. Takeoff and news are felt through `Vibration.kt`, not as touch feedback, which many people switch off. Keep everything around it quiet.
- Don't copy third-party names, logos, icons, screenshots or wording. One exception: airline paint on aircraft images (`tools/render_aircraft.py`), credited in Settings.
- Airline paint stays inside the app. Website, readme, video and store pictures show the neon plane or a plain white one.
- An airline's paint is only shown on exactly its aircraft type. Without it the aircraft is plain white, where a close sibling may stand in (`picturesOf`). While the type is unknown a plain one stands in and the detail screen says so. GPLv2 applies to them, so sharing the APK means offering the source.
- Ask before adding a dependency.

## Commands (JDK 21)
- `./gradlew :core:test ktlintCheck detekt`
- `./gradlew :app:verifyRoborazziDebug` runs the app tests and compares screenshots; `recordRoborazziDebug` updates them.
- `./gradlew :app:assembleRelease`
- `tools/install.sh` installs `holdshort.apk` over USB and fills in the keys from `.env`; `--fresh` wipes the app first.
- Sample flights, debug build only: `adb shell am broadcast -n dev.fabi.holdshort/.SeedReceiver` (`--es only in_air` for a single one)
- `tools/website.sh` makes the pictures of the website from `WebsiteShots` (app screens, `app/src/test/website`), widget screenshots and, if given, frames of `tools/render_site.py` + `tools/neon.py`. `map.png` there is taken by hand from the emulator.
