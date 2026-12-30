package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant

/** Where the hold-short line sits on the track of 0 to [LIVE_LENGTH]: taxiing before it, flying behind it. */
const val LIVE_HOLD = 150
const val LIVE_LENGTH = 1000

/** Early enough to plan the way to the airport, short enough not to be in the way all day. */
private val LEAD_TIME: Duration = Duration.ofHours(3)

/** After landing there is still a belt to find. */
private val AFTERWARDS: Duration = Duration.ofMinutes(30)

/** Without any news, such as on a phone in flight mode, stop pretending some time after the expected arrival. */
private val PATIENCE: Duration = Duration.ofHours(2)

/** What the live notification says. It is redrawn without a connection, so everything comes from what is known. */
data class LiveView(
    val header: String,
    val title: String,
    val text: String,
    val progress: Int,
    /** What the countdown runs to. Null when there is nothing left to wait for. */
    val until: Instant?,
    /** For the few characters in the status bar. Null leaves them to the countdown. */
    val chip: String?
)

/** From when until when the flight is worth following live; null when never. */
fun liveSpan(f: Flight): ClosedRange<Instant>? {
    val leaves = f.departure.best
    val lands = f.arrival.best
    return when (f.status.value) {
        FlightStatus.CANCELLED, FlightStatus.DIVERTED -> null

        FlightStatus.LANDED, FlightStatus.ARRIVED -> Instant.EPOCH..(lands ?: f.fetchedAt) + AFTERWARDS

        FlightStatus.DEPARTED, FlightStatus.EN_ROUTE -> Instant.EPOCH..(lands ?: f.fetchedAt) + PATIENCE

        // Without a departure time it starts once the aircraft is heard in the air.
        else -> leaves?.let { it - LEAD_TIME..(lands ?: it) + PATIENCE }
    }
}

/** The one flight to show live: the same that leads the home screen. */
fun liveOf(flights: List<Flight>, hidden: Set<String>, now: Instant): Flight? =
    leadOf(flights.filter { f -> f.id !in hidden && liveSpan(f)?.contains(now) == true })

/** How long the picture stays right; null when nothing is coming up. */
fun nextLive(flights: List<Flight>, hidden: Set<String>, now: Instant): Duration? {
    if (liveOf(flights, hidden, now) != null) return Duration.ofMinutes(10)
    return flights.filter {
        it.id !in hidden
    }.mapNotNull { liveSpan(it)?.start }.filter { it > now }.minOrNull()?.let { Duration.between(now, it) }
}

fun liveView(f: Flight, now: Instant): LiveView {
    val status = f.status.value
    val gate = (if (status.airborne || status.down) f.arrival else f.departure).gate?.value
    val late = deltaText(f, now) ?: "No departure reported yet".takeIf { overdueMinutes(f, now) != null }
    // On board nobody can refresh, so say how old this is instead of leaving it out.
    val old = "Last update ${ago(f.fetchedAt, now)}".takeIf { freshness(f, now) == Freshness.STALE }
    fun text(vararg parts: String?) = parts.filterNotNull().joinToString(" · ").ifEmpty { "From ${f.origin.city}" }
    return when {
        status.down -> LiveView(
            f.ident,
            "Landed in ${f.destination.city}",
            text(
                "Taxiing to the gate".takeIf {
                    f.taxiing != null
                },
                f.arrival.baggage?.let { "Baggage at ${it.value}" },
                gate?.let { "Gate $it" },
                late
            ),
            LIVE_LENGTH,
            null,
            "Landed"
        )

        status.airborne && f.taxiing == null -> {
            val lands = f.arrival.best
            val title = when {
                lands == null -> "On the way to ${f.destination.city}"
                lands <= now -> "Due in ${f.destination.city} any moment"
                f.keyless -> "Should land in ${f.destination.city} around ${clock(lands, f.destination)}"
                else -> "Lands in ${f.destination.city} at ${clock(lands, f.destination)}"
            }
            val flown = share(f.departure.best, lands, now)
            LiveView(
                f.ident,
                title,
                text(late, gate?.let { "Gate $it" }, old),
                LIVE_HOLD + ((LIVE_LENGTH - LIVE_HOLD) * flown.coerceIn(0.02, 0.98)).toInt(),
                lands?.takeIf { it > now },
                null
            )
        }

        else -> {
            val leaves = f.departure.best
            val from = gate?.let { " gate $it" }.orEmpty()
            val time = "Departs ${clock(leaves, f.origin)}"
            val taxiing = f.taxiing != null
            val boarding = !taxiing && status == FlightStatus.BOARDING
            val title = when {
                taxiing -> "Taxiing to the runway"
                boarding -> "Boarding" + if (gate != null) " at$from" else ""
                leaves != null && leaves <= now -> "Waiting to depart"
                else -> time + if (gate != null) " from$from" else ""
            }
            val taxied = share(leaves?.minus(LEAD_TIME), leaves, now)
            LiveView(
                f.ident,
                title,
                text(
                    "To ${f.destination.city}",
                    time.takeIf {
                        boarding
                    },
                    late,
                    f.departure.terminal?.takeIf { !boarding && !taxiing }?.let { "Terminal ${it.value}" },
                    old
                ),
                // Stops short of the line, however late it gets.
                ((LIVE_HOLD - 30) * if (taxiing) 1.0 else taxied).toInt(),
                leaves?.takeIf { it > now && !taxiing },
                if (taxiing) "Taxiing" else gate?.takeIf { it.length <= 7 }
            )
        }
    }
}

/** How much of the time between [from] and [to] has passed, by the clock: this also moves on without a connection. */
private fun share(from: Instant?, to: Instant?, now: Instant): Double {
    if (from == null || to == null || to <= from) return 0.0
    return (Duration.between(from, now).seconds.toDouble() / Duration.between(from, to).seconds).coerceIn(0.0, 1.0)
}
