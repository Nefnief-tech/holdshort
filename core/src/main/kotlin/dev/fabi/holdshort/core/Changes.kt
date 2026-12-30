package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.serialization.Serializable

enum class ChangeKind { DELAY, GATE, STATUS, CONNECTION }

data class Change(val kind: ChangeKind, val title: String, val body: String)

/** What the user already knows. Comparing against this, not the last poll, catches slow creeping delays. */
@Serializable
data class Baseline(
    val status: FlightStatus,
    val departure: Time? = null,
    val arrival: Time? = null,
    val departureGate: String? = null,
    val departureTerminal: String? = null,
    val arrivalGate: String? = null,
    val arrivalTerminal: String? = null,
    /** Minutes to change planes after this flight; see [connectionNews]. */
    val layover: Long? = null
) {
    companion object {
        fun of(f: Flight) = Baseline(
            f.status.value,
            f.departure.best,
            f.arrival.best,
            f.departure.gate?.value,
            f.departure.terminal?.value,
            f.arrival.gate?.value,
            f.arrival.terminal?.value
        )
    }
}

private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

fun clock(at: Instant?, airport: Airport): String = at?.atZone(airport.zone)?.format(CLOCK) ?: "–"

/** Changes worth interrupting someone for, plus the baseline to store once they were announced. */
fun detectChanges(known: Baseline, flight: Flight): Pair<List<Change>, Baseline> {
    val ident = flight.ident
    val changes = mutableListOf<Change>()
    val status = flight.status.value
    var next = Baseline.of(flight).copy(layover = known.layover)

    statusText(known.status, flight)?.let { (title, body) -> changes += Change(ChangeKind.STATUS, "$ident $title", body) }

    val departed = status.airborne || status.down
    if (status != FlightStatus.CANCELLED && !status.down) {
        val moved = listOf(
            Triple("depart", known.departure to flight.departure.best, flight.origin).takeIf { !departed },
            // Keyless arrival times are our own estimates and wander with the wind.
            Triple("arrive", known.arrival to flight.arrival.best, flight.destination).takeIf { !flight.keyless }
        ).filterNotNull().filter { (_, times, _) -> shifted(times.first, times.second) }
        if (moved.isNotEmpty()) {
            changes += Change(
                ChangeKind.DELAY,
                moved.first().let { (what, t, airport) -> "$ident now ${what}s ${clock(t.second, airport)}" },
                moved.withIndex().joinToString(" ") { (i, m) ->
                    val (what, t, airport) = m
                    (if (i == 0) "Was" else "Now ${what}s ${clock(t.second, airport)}, was") + " ${clock(t.first, airport)}."
                }
            )
        } else {
            next = next.copy(departure = known.departure ?: next.departure, arrival = known.arrival ?: next.arrival)
        }
    }

    if (!departed && status != FlightStatus.CANCELLED) {
        place(known.departureGate, known.departureTerminal, next.departureGate, next.departureTerminal)
            ?.let { changes += Change(ChangeKind.GATE, "$ident departs from ${it.first}", "${it.second}At ${flight.origin.name}.") }
    }
    if (departed) {
        place(known.arrivalGate, known.arrivalTerminal, next.arrivalGate, next.arrivalTerminal)
            ?.let { changes += Change(ChangeKind.GATE, "$ident arrives at ${it.first}", "${it.second}At ${flight.destination.name}.") }
    }
    return changes to next
}

private fun shifted(old: Instant?, new: Instant?) = old != null && new != null && abs(Duration.between(old, new).toMinutes()) >= 10

/** The new gate or terminal, and what it was before. */
private fun place(oldGate: String?, oldTerminal: String?, gate: String?, terminal: String?): Pair<String, String>? = when {
    gate != null && gate != oldGate -> "gate $gate" to oldGate?.let { "Was gate $it. " }.orEmpty()
    terminal != null && terminal != oldTerminal -> "terminal $terminal" to oldTerminal?.let { "Was terminal $it. " }.orEmpty()
    else -> null
}

private fun statusText(old: FlightStatus, f: Flight): Pair<String, String>? {
    val new = f.status.value
    if (sameStage(old, new)) return null
    val arrival = clock(f.arrival.best, f.destination)
    return when (new) {
        FlightStatus.BOARDING -> f.departure.gate.let { gate ->
            val leaves = f.departure.best?.let { "Departs ${clock(it, f.origin)}." }
            ("boarding" + gate?.let { " at gate ${it.value}" }.orEmpty()) to
                listOfNotNull(
                    leaves,
                    "Check the screens for your gate.".takeIf {
                        gate == null
                    }
                ).joinToString(" ").ifEmpty { "At ${f.origin.name}." }
        }
        FlightStatus.DEPARTED, FlightStatus.EN_ROUTE -> "departed" to "Expected in ${f.destination.city} at $arrival."
        FlightStatus.LANDED, FlightStatus.ARRIVED ->
            "landed in ${f.destination.city}" to (f.arrival.baggage?.let { "Baggage at ${it.value}." } ?: "Arrived at $arrival.")
        FlightStatus.CANCELLED -> "cancelled" to "Contact your airline about rebooking."
        FlightStatus.DIVERTED -> "diverted" to "No longer heading to ${f.destination.city} as planned."
        FlightStatus.SCHEDULED ->
            if (old == FlightStatus.CANCELLED) "back on schedule" to "The cancellation was withdrawn." else null
        FlightStatus.UNKNOWN -> null
    }
}
