package dev.fabi.holdshort.core

import java.time.Duration

/** Below this a change of planes gets hard at most larger airports. */
private const val TIGHT_MINUTES = 45L

/** Longer than this is a stay, not a layover. */
private val LONGEST: Duration = Duration.ofHours(24)

private const val NEWS_MINUTES = 10L

/** Two flights that follow each other through the same airport. */
data class Connection(
    val from: Flight,
    val to: Flight,
    /** By the timetable. */
    val planned: Long,
    /** By what is known now; below zero when the next flight leaves first. */
    val minutes: Long,
    /** Estimated times never make a connection tight or missed. */
    val estimated: Boolean
) {
    /** The first flight won't get there. */
    val lost = from.status.value == FlightStatus.CANCELLED || from.status.value == FlightStatus.DIVERTED
    val missed = !estimated && minutes <= 0
    val tight = !estimated && !missed && minutes < TIGHT_MINUTES
}

/** The flight that goes on from where [from] lands, or null. One straight back is a return trip, not a connection. */
fun connectionFrom(from: Flight, flights: List<Flight>): Connection? {
    val lands = (from.arrival.scheduled?.value ?: from.arrival.best) ?: return null
    fun wait(to: Flight) = (to.departure.scheduled?.value ?: to.departure.best)?.let { Duration.between(lands, it) }
    val to = flights
        .filter { it.origin.iata == from.destination.iata && it.destination.iata != from.origin.iata }
        .filter { it.status.value != FlightStatus.CANCELLED && it.status.value != FlightStatus.DIVERTED }
        .filter { f -> wait(f)?.let { !it.isNegative && it <= LONGEST } == true }
        .minByOrNull { checkNotNull(wait(it)) }
        ?: return null
    // Made, or no longer of interest.
    if (from.status.value.down && (to.status.value.airborne || to.status.value.down)) return null
    val arrives = from.arrival.run { actual ?: estimated ?: scheduled } ?: return null
    val leaves = to.departure.run { actual ?: estimated ?: scheduled } ?: return null
    return Connection(
        from,
        to,
        checkNotNull(wait(to)).toMinutes(),
        Duration.between(arrives.value, leaves.value).toMinutes(),
        arrives.source.keyless || leaves.source.keyless || arrivalUnconfirmed(from)
    )
}

fun connectionTo(to: Flight, flights: List<Flight>): Connection? =
    flights.mapNotNull { connectionFrom(it, flights) }.filter { it.to.id == to.id }.minByOrNull { it.planned }

/**
 * News when a delay leaves too little time: [told] is the layover last known to the user, the timetable at first.
 * Returns what to remember next. Small swings around the limit are no news.
 */
fun connectionNews(told: Long?, c: Connection): Pair<Change?, Long> {
    val known = told ?: c.planned
    val less = known - c.minutes
    val change = when {
        c.lost || c.estimated -> null
        c.missed && known > 0 -> Change(
            ChangeKind.CONNECTION,
            "${c.from.ident} lands too late for ${c.to.ident}",
            "Lands ${clock(c.from.arrival.best, c.from.destination)}, ${c.to.ident} leaves " +
                "${clock(c.to.departure.best, c.to.origin)}. Ask your airline about rebooking."
        )
        c.tight && less >= NEWS_MINUTES -> Change(
            ChangeKind.CONNECTION,
            "${c.from.ident} leaves only ${duration(c.minutes)} to catch ${c.to.ident}",
            listOfNotNull("In ${c.to.origin.city}", wayOf(c)).joinToString(". ") + "."
        )
        else -> null
    }
    val settled = !c.estimated && !c.lost && less <= -NEWS_MINUTES
    return change to if (change != null || settled) c.minutes else known
}

/** From where to where inside the airport, as far as anybody has said. */
private fun wayOf(c: Connection): String? {
    val (here, there) = c.from.arrival to c.to.departure
    val terminals = listOfNotNull(here.terminal?.value, there.terminal?.value)
    return when {
        here.gate != null && there.gate != null -> "Gate ${here.gate.value} to ${there.gate.value}"
        terminals.size == 2 && terminals.distinct().size == 2 -> "Terminal ${terminals[0]} to ${terminals[1]}"
        there.gate != null -> "Leaves from gate ${there.gate.value}"
        else -> null
    }
}

fun connectionTitle(c: Connection): String = when {
    c.lost -> "Connection in ${c.to.origin.city} lost"
    c.missed -> "${c.to.ident} leaves before you land"
    c.tight -> "Only ${duration(c.minutes)} in ${c.to.origin.city}"
    c.minutes <= 0 -> "Change in ${c.to.origin.city}"
    else -> "${if (c.estimated) "About " else ""}${duration(c.minutes)} in ${c.to.origin.city}"
}

/** Names the other flight: the next one, or the one before when [seenFrom] is the second. */
fun connectionDetail(c: Connection, seenFrom: Flight? = null): String {
    val other = if (seenFrom?.id == c.to.id) "After ${c.from.ident}" else "Then ${c.to.ident} to ${c.to.destination.city}"
    val more = when {
        c.lost || c.missed -> "Ask your airline"
        c.estimated -> "Estimated"
        else -> wayOf(c)
    }
    return listOfNotNull(other, more).joinToString(" · ")
}
