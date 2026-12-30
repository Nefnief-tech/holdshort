package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant

/** Slower is standing at the gate, faster is taking off or landing. */
private val TAXI_KNOTS = 3..60

/** How long an aircraft on its way to the runway may stay unheard: buildings get in the way of receivers. */
private val HIDDEN: Duration = Duration.ofMinutes(10)

private val AircraftPosition.onGround get() = altitudeFt == 0

/** Whether an aircraft heard now under this callsign can be this flight on its way out, not yesterday's. */
internal fun isDue(f: Flight, now: Instant): Boolean {
    val status = f.status.value
    if (status.airborne || status >= FlightStatus.LANDED) return false
    return f.departure.best?.let { Duration.between(it, now) in Duration.ofMinutes(-15)..Duration.ofHours(20) } == true
}

/** Should have left by now, but no source has said so. Later on it is more likely cancelled or a gap in the data. */
internal fun isOverdue(f: Flight, now: Instant): Boolean =
    isDue(f, now) && f.departure.best?.let { Duration.between(it, now) in Duration.ofMinutes(10)..Duration.ofHours(2) } == true

/** Whether it may be leaving about now, so that listening every few minutes tells sooner than any source. Listening is free. */
fun isAwaited(f: Flight, now: Instant): Boolean = isDue(f, now) && f.departure.best?.let { now < it + Duration.ofHours(2) } == true

/**
 * Whether [s], heard near the origin, is probably this flight under a radio callsign we don't know. [legs] is what route
 * lists say about that callsign. A callsign of digits only is a flight number, so another number is another flight.
 */
internal fun isLikely(f: Flight, s: Sighting, legs: List<Pair<Airport, Airport>>): Boolean {
    val leaving = !s.onGround || (isAt(f.origin, s.position) && (s.position.groundSpeedKt ?: 0) in TAXI_KNOTS.first..200)
    return leaving &&
        mayBe(f, s) &&
        fitsRoute(f.origin, f.destination, s.position) &&
        legs.any { (from, to) -> from.iata == f.origin.iata && to.iata == f.destination.iata }
}

/** The part of [isLikely] that needs no route. */
internal fun mayBe(f: Flight, s: Sighting): Boolean {
    val ours = f.callsign ?: return false
    val theirs = s.callsign ?: return false
    return airlineOf(ours) == airlineOf(theirs) && theirs.drop(3).any(Char::isLetter)
}

/** Whether the aircraft may be rolling at either end, so that listening for it is worth it. */
internal fun mayTaxi(f: Flight, now: Instant): Boolean = when (f.status.value) {
    FlightStatus.DEPARTED -> f.departure.best?.let { now < it + Duration.ofMinutes(45) } == true
    FlightStatus.LANDED -> f.arrival.best?.let { now < it + Duration.ofMinutes(30) } == true
    else -> isDue(f, now)
}

/** Whether the aircraft can be followed on the map: from an hour before departure until it is at its gate. */
fun canFollow(f: Flight, now: Instant): Boolean {
    val status = f.status.value
    return when {
        status.airborne -> true
        status == FlightStatus.LANDED -> mayTaxi(f, now)
        status > FlightStatus.LANDED -> false
        else -> f.departure.best?.let { now > it - Duration.ofHours(1) } ?: (now.atZone(f.origin.zone).toLocalDate() == f.localDate)
    }
}

/**
 * What a position says about the stage of the flight: taking off, landing and taxiing. Null when nobody hears it.
 * Times stay with the paid source. Without one, [observe] decides about takeoff and landing, because it estimates times too.
 */
fun heard(flight: Flight, p: AircraftPosition?, now: Instant): Flight {
    if (p == null) return flight.copy(taxiing = stillTaxiing(flight, now))
    if (!fitsRoute(flight.origin, flight.destination, p)) return flight
    val status = flight.status.value
    val stage = when {
        flight.keyless -> null
        !p.onGround -> FlightStatus.EN_ROUTE.takeIf { status == FlightStatus.DEPARTED || isDue(flight, now) }
        else -> FlightStatus.LANDED.takeIf { status.airborne && isAt(flight.destination, p) }
    }
    val current = if (stage == null) flight else flight.copy(status = Sourced(stage, p.source, now, changedAt = now))
    return current.copy(taxiing = taxiOf(current, p, now))
}

internal fun taxiOf(f: Flight, p: AircraftPosition, now: Instant): Sourced<Boolean>? {
    val status = f.status.value
    val airport = when {
        status <= FlightStatus.DEPARTED -> f.origin
        status == FlightStatus.LANDED -> f.destination
        else -> return null
    }
    if (!p.onGround || !isAt(airport, p)) return null
    // Standing in the queue for the runway still counts.
    val queueing = f.taxiing != null && status != FlightStatus.LANDED
    // Heard every few seconds, but to know that it still rolls once a minute is enough to write down.
    val known = f.taxiing?.takeIf { now < it.fetchedAt + Duration.ofMinutes(1) }
    return (known ?: Sourced(true, p.source, now)).takeIf { queueing || (p.groundSpeedKt ?: 0) in TAXI_KNOTS }
}

internal fun stillTaxiing(f: Flight, now: Instant): Sourced<Boolean>? =
    f.taxiing?.takeIf { f.status.value <= FlightStatus.DEPARTED && now < it.fetchedAt + HIDDEN }
