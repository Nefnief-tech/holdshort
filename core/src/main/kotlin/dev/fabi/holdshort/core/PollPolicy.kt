package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant

private fun h(n: Long) = Duration.ofHours(n)

private fun m(n: Long) = Duration.ofMinutes(n)

/** How long data stays good for this flight; null when there is nothing left to poll. */
fun pollInterval(flight: Flight, now: Instant, throttled: Boolean = false): Duration? {
    if (isPast(flight, now)) return null
    val status = flight.status.value
    val untilDeparture = Duration.between(now, flight.departure.best ?: return waitingInterval(flight, now))
    val untilArrival = Duration.between(now, flight.arrival.best ?: now)
    val interval = when {
        status == FlightStatus.ARRIVED || status == FlightStatus.CANCELLED -> return null

        status == FlightStatus.LANDED || status == FlightStatus.DIVERTED -> m(15)

        // Nothing much changes at cruise, and every poll costs money.
        status.airborne -> if (untilArrival > h(1)) m(20) else m(5)

        // Beyond two days only the pricier schedule endpoint has data, and it rarely changes.
        untilDeparture > h(48) -> h(24)

        untilDeparture > h(24) -> h(6)

        untilDeparture > h(6) -> h(2)

        untilDeparture > h(2) -> h(1)

        untilDeparture > m(30) -> m(20)

        else -> m(5)
    }
    return if (throttled) interval.multipliedBy(3) else interval
}

/** No times known, as with the keyless sources: listen for the aircraft on the day itself. */
private fun waitingInterval(flight: Flight, now: Instant): Duration {
    val dayStarts = flight.localDate.atStartOfDay(flight.origin.zone).toInstant()
    return if (now < dayStarts) minOf(Duration.between(now, dayStarts) + m(1), h(24)) else m(15)
}

/** Finished flights belong to History. */
fun isPast(flight: Flight, now: Instant): Boolean {
    val arrival = flight.arrival.best ?: flight.departure.best
        ?: return now > flight.localDate.plusDays(2).atStartOfDay(flight.origin.zone).toInstant()
    val grace = when (flight.status.value) {
        FlightStatus.ARRIVED, FlightStatus.LANDED -> h(1)
        FlightStatus.CANCELLED, FlightStatus.DIVERTED -> h(3)
        else -> h(24)
    }
    return now > arrival + grace
}

enum class Freshness { LIVE, RECENT, STALE }

fun freshness(flight: Flight, now: Instant): Freshness {
    val age = Duration.between(flight.fetchedAt, now)
    // Judged against the un-throttled interval, so saving money never makes old data look fresh.
    val interval = pollInterval(flight, now) ?: return Freshness.RECENT
    return when {
        age > interval.multipliedBy(2) + m(5) -> Freshness.STALE
        age < m(10) -> Freshness.LIVE
        else -> Freshness.RECENT
    }
}

/**
 * Spend rule. AeroAPI is counted in tenths of a cent per month, the others in calls per month,
 * OpenSky in credits per day. Non-essential calls stop at 80%, everything stops at 100%.
 */
fun maySpend(spent: Int, cost: Int, limit: Int, essential: Boolean): Boolean = spent + cost <= if (essential) limit else limit * 8 / 10
