package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant

val NOW: Instant = Instant.parse("2026-12-27T12:00:00Z")
val DEPARTS: Instant = Instant.parse("2026-12-27T13:10:00Z")
val ARRIVES: Instant = Instant.parse("2026-12-27T15:50:00Z")

fun mins(n: Long): Duration = Duration.ofMinutes(n)

fun report(
    provider: Provider = Provider.AEROAPI,
    at: Instant = NOW,
    status: FlightStatus = FlightStatus.SCHEDULED,
    departure: StopReport = StopReport(scheduled = DEPARTS),
    arrival: StopReport = StopReport(scheduled = ARRIVES)
) = Report(
    provider,
    at,
    "LH1112",
    "2026-12-27",
    checkNotNull(Airports.find("FRA")),
    checkNotNull(Airports.find("MAD")),
    status,
    departure,
    arrival
)

fun flight(
    status: FlightStatus = FlightStatus.SCHEDULED,
    departure: StopReport = StopReport(scheduled = DEPARTS),
    arrival: StopReport = StopReport(scheduled = ARRIVES),
    at: Instant = NOW
) = reconcile(null, listOf(report(at = at, status = status, departure = departure, arrival = arrival)))
