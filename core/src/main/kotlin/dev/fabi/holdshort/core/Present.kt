package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** The one state the UI leads with. */
enum class FlightState(val label: String) {
    SCHEDULED("Scheduled"),
    WAITING("Not in the air yet"),
    ON_TIME("On time"),
    DELAYED("Delayed"),

    /** Should have left, but nobody has said that it did. */
    OVERDUE("Overdue"),
    BOARDING("Boarding"),
    TAXIING("Taxiing"),
    IN_AIR("In the air"),
    LANDED("Landed"),
    CANCELLED("Cancelled"),
    DIVERTED("Diverted"),
    NO_DATA("No data")
}

/** The flight that matters now: the one in the air, else the next to leave, else one that just landed. */
fun leadOf(flights: List<Flight>): Flight? {
    val going = flights
        .filter { it.status.value != FlightStatus.CANCELLED && it.status.value != FlightStatus.DIVERTED }
        .sortedWith(compareBy({ it.localDate }, { it.departure.best ?: Instant.MAX }))
    return going.firstOrNull { it.status.value.airborne } ?: going.firstOrNull { !it.status.value.down } ?: going.lastOrNull()
}

/**
 * Headings for the flights below [lead]. Whatever is in the air belongs together, whichever day it left;
 * the others go by day, and leftovers from yesterday count as today.
 */
fun groupsOf(flights: List<Flight>, lead: Flight?, now: Instant, zone: ZoneId): List<Pair<String, List<Flight>>> {
    val today = now.atZone(zone).toLocalDate()
    val (flying, others) = flights.filter { it.id != lead?.id }.partition { it.status.value.airborne }
    val days = others.groupBy { maxOf(it.localDate, today) }.toSortedMap().map { (day, those) ->
        val also = day == today && lead?.status?.value?.airborne == false && lead.localDate <= today
        (if (also) "Also today" else relativeDay(day, now, zone)) to those
    }
    return listOf("Also in the air" to flying).filter { flying.isNotEmpty() } + days
}

/** What the traveller is busy with. It decides what the flight's page shows first. */
enum class Phase { BEFORE, FLYING, AFTER }

fun phaseOf(f: Flight): Phase = when {
    f.status.value.down -> Phase.AFTER
    // Rolling to the runway still counts as leaving: the gate and the airport are only just behind.
    f.status.value.airborne && f.taxiing == null -> Phase.FLYING
    f.status.value == FlightStatus.DIVERTED -> Phase.FLYING
    else -> Phase.BEFORE
}

private const val LATE_MINUTES = 10

fun stateOf(f: Flight, now: Instant): FlightState = if (f.taxiing != null) FlightState.TAXIING else stageOf(f, now)

private fun stageOf(f: Flight, now: Instant): FlightState = when (f.status.value) {
    FlightStatus.CANCELLED -> FlightState.CANCELLED

    FlightStatus.DIVERTED -> FlightState.DIVERTED

    FlightStatus.LANDED, FlightStatus.ARRIVED -> FlightState.LANDED

    FlightStatus.DEPARTED, FlightStatus.EN_ROUTE -> FlightState.IN_AIR

    FlightStatus.BOARDING -> FlightState.BOARDING

    else -> {
        val delay = f.departure.delayMinutes
        when {
            f.departure.best == null -> if (f.keyless) FlightState.WAITING else FlightState.NO_DATA
            overdueMinutes(f, now) != null -> FlightState.OVERDUE
            delay == null -> FlightState.SCHEDULED
            delay >= LATE_MINUTES -> FlightState.DELAYED
            // The time has come, so only a departure could still show that it is on time.
            isDueNow(f, now) -> FlightState.SCHEDULED
            else -> FlightState.ON_TIME
        }
    }
}

private fun isDueNow(f: Flight, now: Instant) = f.departure.actual == null && f.departure.best?.let { it < now } == true

/**
 * Minutes since the flight should have left, while a source that was just asked still knows of no departure. Null when it
 * isn't overdue, when the data is too old to tell, or when the times are only estimates.
 */
fun overdueMinutes(f: Flight, now: Instant): Long? {
    val status = f.status.value
    val gone = status.airborne || status >= FlightStatus.LANDED || f.taxiing != null || f.departure.actual != null
    if (gone || f.keyless || freshness(f, now) == Freshness.STALE) return null
    return f.departure.best?.let { Duration.between(it, now).toMinutes() }?.takeIf { it >= LATE_MINUTES }
}

/**
 * Left late, while the arrival is still the one from the timetable. Sources often repeat it until they notice, so it
 * neither proves that the flight is on time nor how late it will be.
 */
fun arrivalUnconfirmed(f: Flight): Boolean {
    val late = (f.departure.actual?.let { f.departure.delayMinutes } ?: 0) >= LATE_MINUTES
    return late && f.arrival.actual == null && (f.arrival.delayMinutes ?: 0) == 0L
}

fun duration(minutes: Long): String {
    val t = abs(minutes)
    return when {
        t < 60 -> "$t min"
        t < 48 * 60 -> "${t / 60} h" + if (t % 60 > 0) " ${t % 60} min" else ""
        else -> "${t / (24 * 60)} days"
    }
}

private fun deltaOf(minutes: Long) = when {
    minutes >= LATE_MINUTES -> "${duration(minutes)} late"
    minutes <= -LATE_MINUTES -> "${duration(minutes)} early"
    else -> "On time"
}

/** Whether a [deltaText] is bad news. */
fun isLate(delta: String) = delta.endsWith(" late")

/** How late the flight is, as far as somebody has said so. "On time" is only claimed when nothing speaks against it. */
fun deltaText(f: Flight, now: Instant): String? {
    val status = f.status.value
    if (status == FlightStatus.CANCELLED || status == FlightStatus.DIVERTED) return null
    val left = f.departure.delayMinutes?.let(::deltaOf)
    return when {
        status.airborne || status.down ->
            if (arrivalUnconfirmed(f) || f.arrival.delayMinutes == null) {
                left?.let { if (it == "On time") it else "Left $it" }
            } else {
                f.arrival.delayMinutes?.let(::deltaOf)
            }
        overdueMinutes(f, now) != null -> null
        else -> left?.takeIf { it != "On time" || !isDueNow(f, now) }
    }
}

/** One end of the flight against its timetable: what is known, how sure that is, and who said so. */
data class Punctuality(val label: String, val value: String, val detail: String)

/** Empty without a timetable to compare with. */
fun punctuality(f: Flight, now: Instant): List<Punctuality> {
    if (f.keyless || f.status.value == FlightStatus.CANCELLED || f.status.value == FlightStatus.DIVERTED) return emptyList()
    fun said(by: Sourced<*>) = "${by.source.label}, ${ago(by.fetchedAt, now)}"
    fun end(label: String, stop: Stop, at: Airport, open: String?): Punctuality? {
        val planned = stop.scheduled ?: return null
        val known = stop.actual ?: stop.estimated
        val delay = stop.delayMinutes
        return if (open != null || known == null || delay == null) {
            Punctuality(label, open ?: "Not known yet", "Planned ${clock(planned.value, at)}. ${said(known ?: planned)}")
        } else {
            val kind = if (stop.actual != null) "Actual" else "Expected"
            val times = "$kind ${clock(known.value, at)}, planned ${clock(planned.value, at)}"
            Punctuality(label, deltaOf(delay), "$times. ${said(known)}")
        }
    }
    val overdue = overdueMinutes(f, now)?.let { "Overdue by ${duration(it)}" }
        ?: "Not confirmed".takeIf { isDueNow(f, now) && !f.status.value.run { airborne || down } }
    return listOfNotNull(
        end("Departure", f.departure, f.origin, overdue),
        end("Arrival", f.arrival, f.destination, "Not updated yet".takeIf { arrivalUnconfirmed(f) })
    )
}

/** Local time and distance to [home] in hours, for a destination in another time zone. */
fun timeThere(at: Airport, home: ZoneId, now: Instant): String? {
    val ahead = Duration.ofSeconds((at.zone.rules.getOffset(now).totalSeconds - home.rules.getOffset(now).totalSeconds).toLong())
    if (ahead.isZero) return null
    return "${clock(now, at)} there now, ${duration(ahead.toMinutes())} ${if (ahead.isNegative) "behind" else "ahead of"} home"
}

fun summary(f: Flight, now: Instant): String {
    val until = f.departure.best?.let { Duration.between(now, it).toMinutes() }
    val left = f.arrival.best?.let { Duration.between(now, it).toMinutes() }
    return when (stateOf(f, now)) {
        FlightState.CANCELLED -> "Contact your airline to rebook."
        FlightState.DIVERTED -> "This flight was sent to a different airport."
        FlightState.LANDED -> "Arrived in ${f.destination.city}."
        FlightState.TAXIING ->
            if (f.status.value.down) "Landed in ${f.destination.city}. On the way to the gate." else "On the way to the runway."
        FlightState.IN_AIR ->
            if (left != null &&
                left > 0
            ) {
                "Arrives in ${f.destination.city} in ${duration(left)}."
            } else {
                "Due in ${f.destination.city} any moment."
            }
        FlightState.BOARDING -> if (until != null && until > 0) "Departs in ${duration(until)}." else "Boarding now."
        FlightState.WAITING -> "Live tracking starts once the aircraft sends a signal."
        FlightState.NO_DATA -> "There are no details for this flight yet."
        FlightState.OVERDUE -> "Should have left ${duration(overdueMinutes(f, now) ?: 0)} ago. No departure reported yet."
        else -> if (until != null && until > 0) "Departs in ${duration(until)}." else "Waiting for departure confirmation."
    }
}

/** Where to go next, as on the yellow signs at an airport. */
data class Sign(val belt: Boolean, val label: String, val value: String, val place: Sourced<String>, val airport: String? = null) {
    /** With the airport where it could be taken for the gate at the other end. */
    val text get() = listOfNotNull(airport, value).joinToString(" ")
}

/** The one place that matters now: the gate to leave from, then the one to arrive at, then the baggage belt. */
fun signOf(f: Flight): Sign? {
    val status = f.status.value
    val there = status.airborne || status.down
    val belt = f.arrival.baggage
    return when {
        status == FlightStatus.CANCELLED || status == FlightStatus.DIVERTED -> null
        status.down && belt != null -> Sign(true, "Baggage belt", beltNumber(belt.value), belt)
        there -> f.arrival.gate?.let { Sign(false, "Arrival gate", it.value, it, f.destination.iata) }
        else -> f.departure.gate?.let { Sign(false, "Gate", it.value, it) }
    }
}

/** Some sources say "Belt 14", others just "14". */
fun beltNumber(value: String): String = value.replace(Regex("^belt\\s+", RegexOption.IGNORE_CASE), "")

/** Journey as a sentence for screen readers. */
fun spokenJourney(f: Flight, now: Instant): String {
    if (f.departure.best == null) return "${stateOf(f, now).label}. ${f.origin.city} to ${f.destination.city}."
    val gate = f.departure.gate?.let { " gate ${it.value}" }.orEmpty()
    val delta = deltaText(f, now)?.let { ", $it" }.orEmpty()
    return "${stateOf(f, now).label}. Departs ${f.origin.city}$gate at ${clock(f.departure.best, f.origin)}$delta, " +
        "arrives ${f.destination.city} at ${clock(f.arrival.best, f.destination)}."
}

/** 0 at the origin, 1 at the destination. Stale flights freeze at the last fetch instead of guessing on. */
fun progress(f: Flight, now: Instant): Float {
    if (f.status.value.down) return 1f
    if (!f.status.value.airborne || f.taxiing != null) return 0f
    val start = f.departure.best ?: return 0f
    val end = f.arrival.best ?: return 0f
    val at = if (freshness(f, now) == Freshness.STALE) f.fetchedAt else now
    val total = Duration.between(start, end).seconds.coerceAtLeast(1)
    return (Duration.between(start, at).seconds.toFloat() / total).coerceIn(0.02f, 0.98f)
}

fun ago(at: Instant, now: Instant): String {
    val minutes = Duration.between(at, now).toMinutes()
    return if (minutes < 1) "just now" else "${duration(minutes)} ago"
}

fun freshnessText(f: Flight, now: Instant): String = if (freshness(f, now) == Freshness.STALE) {
    "Last update ${ago(f.fetchedAt, now)}"
} else {
    "Updated ${ago(f.fetchedAt, now)} · ${f.status.source.label}"
}

/**
 * How high the sun stands where the aircraft is: over the origin until it leaves, then along the way. After landing it stays
 * at the moment of arrival. Null where the place isn't known.
 */
fun sunAround(f: Flight, now: Instant): Double? {
    val (place, at) = when (phaseOf(f)) {
        Phase.BEFORE -> f.origin to minOf(now, f.departure.best ?: now)
        Phase.FLYING -> along(f, now) to now
        Phase.AFTER -> f.destination to minOf(now, f.arrival.best ?: now)
    }
    return sunElevation(place.lat ?: return null, place.lon ?: return null, at)
}

private fun along(f: Flight, now: Instant): Airport {
    val way = greatCircle(f.origin, f.destination)
    val (lat, lon) = way.getOrNull(((way.size - 1) * progress(f, now)).toInt()) ?: return f.origin
    return Airport("", lat = lat, lon = lon)
}

/** What a past flight's ticket says besides the journey. Only what is known, and way and time only if it was flown. */
fun ticketFacts(f: Flight, metric: Boolean): List<Pair<String, String>> {
    val flown = f.status.value.down
    val left = f.departure.best
    val arrived = f.arrival.best
    val minutes = if (flown && left != null && arrived != null) Duration.between(left, arrived).toMinutes().takeIf { it > 0 } else null
    val km = if (flown) distanceKm(f.origin, f.destination) else null
    return listOfNotNull(
        // Without a schedule both times are estimates.
        minutes?.let { "Time" to (if (f.keyless) "About " else "") + duration(it) },
        km?.let { "Distance" to distanceText(it.toLong(), metric) },
        f.departure.gate?.let { "Gate" to it.value },
        f.departure.terminal?.let { "Terminal" to it.value },
        f.aircraftType?.let { "Aircraft" to it },
        f.registration?.let { "Registration" to it }
    )
}

fun distanceText(km: Long, metric: Boolean): String = if (metric) "%,d km".format(km) else "%,d mi".format((km * 0.621371).toLong())

data class Stats(val flights: Int, val distanceKm: Long, val airMinutes: Long, val airports: Int, val delayedFlights: Int)

fun statsOf(flights: List<Flight>): Stats {
    val flown = flights.filter { it.status.value.down }
    return Stats(
        flights = flown.size,
        distanceKm = flown.sumOf { distanceKm(it.origin, it.destination) ?: 0.0 }.toLong(),
        airMinutes = flown.sumOf { f ->
            val a = f.departure.best
            val b = f.arrival.best
            if (a != null && b != null) Duration.between(a, b).toMinutes().coerceAtLeast(0) else 0
        },
        airports = flown.flatMap { listOf(it.origin.iata, it.destination.iata) }.distinct().size,
        delayedFlights = flown.count { (it.delayMinutes ?: 0) >= LATE_MINUTES }
    )
}

private const val EARTH_KM = 40_075L

/** How much of the current lap around the Earth is done. */
fun lapOf(km: Long): Float = (km % EARTH_KM).toFloat() / EARTH_KM

fun lapText(km: Long): String {
    val percent = "${(lapOf(km) * 100).toInt()}%"
    return when (val laps = km / EARTH_KM) {
        0L -> "$percent of the way around the Earth"
        1L -> "Once around the Earth, $percent of the second time"
        else -> "$laps times around the Earth, $percent of the next"
    }
}

fun relativeDay(date: LocalDate, now: Instant, zone: ZoneId): String = when (date) {
    now.atZone(zone).toLocalDate() -> "Today"
    now.atZone(zone).toLocalDate().plusDays(1) -> "Tomorrow"
    else -> date.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH))
}
