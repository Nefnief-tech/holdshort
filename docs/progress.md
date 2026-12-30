# Progress

Built: provider clients, reconciliation, budgets, adaptive polling, alerts, Trips, Add flight, Detail, Map, History, Settings.

## Changes from PLAN_1.md
- Keyless by default: usual route plus live position, with estimated times. No gates, delays or cancellations without a key.
- No backend, so no Ktor, Postgres, Redis, FCM, contract module or `/v1` API. Alerts come from on-device polling.
- Two modules instead of sixteen.
- Extra poll tiers: 24 h beyond two days out (schedule lookups cost $0.02), 1 h between 6 h and 2 h, 20 min at cruise.
- No forecast band: no available provider returns a range, and Foresight isn't in FlightAware's personal tier.
- Aviationstack is asked only when FlightAware fails or a gate is missing within 4 h of departure (free plan: 100 calls a month).
- Certificate pinning skipped: these are third-party servers whose certificates rotate without notice.

## Open
- Fixtures follow the published schemas. Replace them with recorded responses.
- Keyless mode was checked live (AF1448, CDG to BCN, December 2026). FlightAware, Aviationstack and a real Mapbox token were not.
- Release builds are signed with the debug key.
