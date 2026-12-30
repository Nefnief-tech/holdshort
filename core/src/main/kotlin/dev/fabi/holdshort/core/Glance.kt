package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** The single time a small widget shows, and what happens then. */
data class Moment(val label: String, val time: Instant?, val at: Airport)

/** What the home screen widgets show: the same flight that leads the app, then the others in the same order. */
fun widgetFlights(flights: List<Flight>, now: Instant, zone: ZoneId): List<Flight> {
    val current = flights.filterNot { isPast(it, now) }
    val lead = leadOf(current)
    return listOfNotNull(lead) + groupsOf(current, lead, now, zone).flatMap { it.second }
}

fun momentOf(f: Flight): Moment {
    val status = f.status.value
    return when {
        status == FlightStatus.CANCELLED || status == FlightStatus.DIVERTED ->
            Moment("To ${short(f.destination)}", f.departure.best, f.origin)
        status.down -> Moment("Landed in ${short(f.destination)}", f.arrival.best, f.destination)
        status.airborne -> Moment("Lands in ${short(f.destination)}", f.arrival.best, f.destination)
        else -> Moment("Leaves ${short(f.origin)}", f.departure.best, f.origin)
    }
}

/** Long names would be cut off. */
private fun short(airport: Airport) = airport.city.takeIf { it.length <= 11 } ?: airport.iata

/** [glance] where there is room for a few words only, and no status next to it. */
fun briefGlance(f: Flight, now: Instant): String = when {
    f.status.value == FlightStatus.CANCELLED || f.status.value == FlightStatus.DIVERTED -> stateOf(f, now).label
    freshness(f, now) == Freshness.STALE -> Duration.between(f.fetchedAt, now).run {
        if (toHours() >
            0
        ) {
            "${toHours()} h old"
        } else {
            "${toMinutes()} min old"
        }
    }
    f.keyless && f.departure.best != null -> "Estimated"
    else -> deltaText(f, now) ?: stateOf(f, now).label
}

/** The one line below the times. Never text that is wrong by the next redraw, and old or estimated data says so first. */
fun glance(f: Flight, now: Instant): String {
    val state = stateOf(f, now)
    val timed = f.departure.best != null || f.arrival.best != null
    return when {
        state == FlightState.CANCELLED || state == FlightState.DIVERTED -> summary(f, now)
        freshness(f, now) == Freshness.STALE -> freshnessText(f, now)
        // The minutes would be wrong by the next redraw.
        state == FlightState.OVERDUE -> "No departure reported yet"
        f.keyless && timed -> "Estimated times"
        else -> deltaText(f, now)?.takeIf { it != state.label } ?: "${f.origin.city} to ${f.destination.city}"
    }
}

/** How long widgets stay right. At least hourly, so that "Tomorrow" becomes "Today" and old flights leave. */
fun nextGlance(flights: List<Flight>, now: Instant): Duration? {
    if (flights.all { isPast(it, now) }) return null
    return minOf(nextLive(flights, emptySet(), now) ?: Duration.ofHours(1), Duration.ofHours(1))
}
