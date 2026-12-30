package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant

/** What one provider said about one flight, in neutral terms. Null means "did not say". */
data class Report(
    val provider: Provider,
    val fetchedAt: Instant,
    val ident: String,
    val date: String,
    val origin: Airport,
    val destination: Airport,
    val status: FlightStatus = FlightStatus.UNKNOWN,
    val departure: StopReport = StopReport(),
    val arrival: StopReport = StopReport(),
    val aircraftType: String? = null,
    val registration: String? = null,
    val callsign: String? = null,
    val icao24: String? = null,
    val faFlightId: String? = null
)

data class StopReport(
    val scheduled: Instant? = null,
    val estimated: Instant? = null,
    val actual: Instant? = null,
    val gate: String? = null,
    val terminal: String? = null,
    val baggage: String? = null
)

private val KNOW_CALLSIGNS = setOf(Provider.AEROAPI, Provider.AERODATABOX)
private val TIME_TOLERANCE: Duration = Duration.ofMinutes(10)

/**
 * Merges provider [reports] (primary first) over the [previous] known state.
 * Primary wins disagreements and the field is flagged; a missing value never erases a known one.
 */
fun reconcile(previous: Flight?, reports: List<Report>): Flight {
    require(reports.isNotEmpty())
    val sorted = reports.sortedBy { it.provider }
    val first = sorted.first()
    return Flight(
        ident = previous?.ident ?: first.ident,
        date = previous?.date ?: first.date,
        origin = previous?.origin ?: first.origin,
        destination = first.destination,
        status = mergeStatus(previous?.status, sorted),
        departure = mergeStop(previous?.departure, sorted) { it.departure },
        arrival = mergeStop(previous?.arrival, sorted) { it.arrival },
        fetchedAt = sorted.maxOf { it.fetchedAt },
        // A swapped aircraft may be another type.
        aircraftType = sorted.firstNotNullOfOrNull { it.aircraftType }
            ?: previous?.takeIf { p ->
                p.registration == null ||
                    sorted.none { it.registration != null && it.registration != p.registration }
            }
                ?.aircraftType,
        registration = sorted.firstNotNullOfOrNull { it.registration } ?: previous?.registration,
        // These two know the real one; the others put it together from the flight number. One that was heard is better.
        callsign = sorted.filter { it.provider in KNOW_CALLSIGNS }.firstNotNullOfOrNull { it.callsign }
            ?: previous?.callsign
            ?: sorted.firstNotNullOfOrNull { it.callsign },
        // A swapped aircraft makes the old transponder address wrong.
        icao24 = sorted.firstNotNullOfOrNull { it.icao24 }
            ?: previous?.icao24?.takeIf { sorted.none { r -> r.registration != null && r.registration != previous.registration } },
        faFlightId = sorted.firstNotNullOfOrNull { it.faFlightId } ?: previous?.faFlightId,
        secondaryAt = previous?.secondaryAt,
        usualType = previous?.usualType,
        expectedAt = previous?.expectedAt,
        taxiing = previous?.taxiing
    )
}

private fun mergeStop(previous: Stop?, reports: List<Report>, side: (Report) -> StopReport): Stop {
    fun time(old: Sourced<Instant>?, latestWins: Boolean, get: (StopReport) -> Instant?) =
        merge(old, reports, latestWins, { a, b -> Duration.between(a, b).abs() <= TIME_TOLERANCE }) { get(side(it)) }

    fun text(old: Sourced<String>?, get: (StopReport) -> String?) =
        merge(old, reports, false, { a, b -> a.equals(b, ignoreCase = true) }) { get(side(it))?.ifBlank { null } }
    return Stop(
        scheduled = time(previous?.scheduled, false) { it.scheduled },
        estimated = time(previous?.estimated, true) { it.estimated },
        actual = time(previous?.actual, true) { it.actual },
        gate = text(previous?.gate) { it.gate },
        terminal = text(previous?.terminal) { it.terminal },
        baggage = text(previous?.baggage) { it.baggage }
    )
}

private fun <T : Any> merge(
    previous: Sourced<T>?,
    reports: List<Report>,
    latestWins: Boolean,
    agree: (T, T) -> Boolean,
    get: (Report) -> T?
): Sourced<T>? {
    val candidates = reports.mapNotNull { r -> get(r)?.let { Sourced(it, r.provider, r.fetchedAt) } }
    if (candidates.isEmpty()) return previous
    // maxBy keeps the first on ties, which is the primary.
    val winner = if (latestWins) candidates.maxBy { it.fetchedAt } else candidates.first()
    return winner.copy(
        conflict = candidates.any { !agree(it.value, winner.value) },
        changedAt = if (previous != null && previous.value != winner.value) winner.fetchedAt else previous?.changedAt
    )
}

private fun mergeStatus(previous: Sourced<FlightStatus>?, reports: List<Report>): Sourced<FlightStatus> {
    val merged = merge(previous, reports, false, ::sameStage) { r -> r.status.takeIf { it != FlightStatus.UNKNOWN } }
        ?: return Sourced(FlightStatus.UNKNOWN, reports.first().provider, reports.first().fetchedAt)
    val old = previous?.value ?: return merged
    // Only the normal lifecycle is ordered; airlines do reinstate cancelled flights.
    val regression = old <= FlightStatus.ARRIVED && merged.value < old
    return if (regression) previous.copy(conflict = true) else merged
}

internal fun sameStage(a: FlightStatus, b: FlightStatus) = a == b || (a.airborne && b.airborne) || (a.down && b.down)
