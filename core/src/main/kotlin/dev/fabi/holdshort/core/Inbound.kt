package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant

/** How long before departure it says something where the aircraft is. Earlier it flies several other legs first. */
private val SHOW_FROM: Duration = Duration.ofHours(12)

/**
 * Where the aircraft for a flight is before it flies it, heard for free. [leg] is its current flight, if a route list knows
 * it and the position fits. [ground] is the airport it stands at. Without [position] nobody hears it.
 */
data class Inbound(
    val registration: String?,
    val position: AircraftPosition? = null,
    val leg: Pair<Airport, Airport>? = null,
    val ground: Airport? = null,
    /** At the origin of our flight: a guess from distance and speed, so always say "about" and never warn because of it. */
    val lands: Instant? = null
)

/** Whether to look for the aircraft: it is known, and the flight leaves soon but hasn't begun to. */
fun hasInbound(f: Flight, now: Instant): Boolean {
    val due = f.departure.best ?: return false
    val waiting = f.status.value == FlightStatus.SCHEDULED || f.status.value == FlightStatus.BOARDING
    val known = f.icao24 != null || f.registration != null
    return known && waiting && f.taxiing == null && now > due - SHOW_FROM && now < due + Duration.ofHours(3)
}

/** [legs] is what route lists say about the callsign heard. They are often wrong, so the position has to fit. */
internal fun inboundOf(f: Flight, s: Sighting?, legs: List<Pair<Airport, Airport>>, now: Instant): Inbound {
    val registration = f.registration ?: s?.registration
    if (s == null) return Inbound(registration)
    if (s.onGround) return Inbound(registration, s.position, ground = Airports.near(s.position))
    val leg = legs.filter { (from, to) -> fitsRoute(from, to, s.position) }.let { fit ->
        fit.firstOrNull { it.second.iata == f.origin.iata } ?: fit.firstOrNull()
    }
    val lands = if (leg?.second?.iata == f.origin.iata) landingAt(f.origin, s.position, now) else null
    return Inbound(registration, s.position, leg, lands = lands)
}

/** What happens now, and below it the rest that is known. */
fun inboundText(i: Inbound, f: Flight, metric: Boolean): Pair<String, String> {
    val p = i.position ?: return "No signal from your plane" to listOfNotNull(i.registration, "Probably parked").joinToString(" · ")
    val away = distanceKm(f.origin, Airport("", lat = p.lat, lon = p.lon))?.let { "${distanceText(it.toLong(), metric)} away" }
    val coming = i.leg?.second?.iata == f.origin.iata
    val title = when {
        i.ground?.iata == f.origin.iata -> "Your plane is in ${f.origin.city}"
        i.ground != null -> "Your plane is still in ${i.ground.city}"
        p.altitudeFt == 0 -> "Your plane is on the ground"
        i.leg != null && coming -> "Your plane is coming from ${i.leg.first.city}"
        i.leg != null -> "Your plane is flying to ${i.leg.second.city}"
        else -> "Your plane is in the air"
    }
    val detail = listOfNotNull(
        i.lands?.let { "Lands about ${clock(it, f.origin)}" },
        i.leg?.takeIf { !coming || i.ground != null || p.altitudeFt == 0 }?.let { "From ${it.first.city}" },
        away.takeIf { i.ground?.iata != f.origin.iata },
        // Also under "Details"; here only when there is room.
        i.registration.takeIf { i.leg == null }
    )
    return title to detail.joinToString(" · ")
}
