package dev.fabi.holdshort.core

import java.time.Duration
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Bundled airport metadata (OurAirports, public domain), so lookups are free and work offline. */
object Airports {
    private val all: List<Airport> by lazy {
        checkNotNull(Airports::class.java.getResourceAsStream("/airports.tsv")).bufferedReader().useLines { lines ->
            lines.map { it.split('\t') }.map { f ->
                Airport(
                    f[0],
                    f[1],
                    f[2],
                    f[3].substringBefore(" (").substringBefore(",").ifBlank {
                        f[2]
                    },
                    f[6],
                    f[4].toDouble(),
                    f[5].toDouble()
                )
            }.toList()
        }
    }
    private val byIata by lazy { all.associateBy { it.iata } }
    private val byIcao by lazy { all.associateBy { it.icao } }

    /** The airport an aircraft on the ground stands at. */
    internal fun near(p: AircraftPosition): Airport? = all.filter { isAt(it, p) }
        .minByOrNull { distanceKm(it, Airport("", lat = p.lat, lon = p.lon)) ?: Double.MAX_VALUE }

    fun find(code: String?): Airport? = code?.let { byIata[it] ?: byIcao[it] }
}

fun distanceKm(a: Airport, b: Airport): Double? {
    val lat1 = Math.toRadians(a.lat ?: return null)
    val lat2 = Math.toRadians(b.lat ?: return null)
    val dLon = Math.toRadians((b.lon ?: return null) - (a.lon ?: return null))
    val h = sin((lat2 - lat1) / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
    return 2 * 6371.0 * asin(sqrt(h))
}

/** Points along the shortest path, as lat to lon. Longitudes may pass 180 so the line never wraps around the map. */
fun greatCircle(a: Airport, b: Airport, steps: Int = 64): List<Pair<Double, Double>> {
    val d = (distanceKm(a, b) ?: return emptyList()) / 6371.0
    if (d < 1e-6) return emptyList()
    val (lat1, lon1) = Math.toRadians(a.lat!!) to Math.toRadians(a.lon!!)
    val (lat2, lon2) = Math.toRadians(b.lat!!) to Math.toRadians(b.lon!!)
    var last: Double = a.lon!!
    return (0..steps).map { i ->
        val f = i.toDouble() / steps
        val p = sin((1 - f) * d) / sin(d)
        val q = sin(f * d) / sin(d)
        val x = p * cos(lat1) * cos(lon1) + q * cos(lat2) * cos(lon2)
        val y = p * cos(lat1) * sin(lon1) + q * cos(lat2) * sin(lon2)
        val z = p * sin(lat1) + q * sin(lat2)
        var lon = Math.toDegrees(kotlin.math.atan2(y, x))
        while (lon - last > 180) lon -= 360
        while (lon - last < -180) lon += 360
        last = lon
        Math.toDegrees(kotlin.math.atan2(z, sqrt(x * x + y * y))) to lon
    }
}

/** On the way from [a] to [b], turning the short way round. [t] runs from 0 to 1. */
fun between(a: AircraftPosition, b: AircraftPosition, t: Double): AircraftPosition {
    fun turn(from: Double, to: Double) = (to - from + 540).mod(360.0) - 180
    val heading = if (a.heading != null && b.heading != null) (a.heading + turn(a.heading, b.heading) * t).mod(360.0) else b.heading
    val lon = (a.lon + turn(a.lon, b.lon) * t + 540).mod(360.0) - 180
    return b.copy(lat = a.lat + (b.lat - a.lat) * t, lon = lon, heading = heading)
}

/** The flown flights, one for each pair of airports, the latest of them. */
fun routesOf(flights: List<Flight>): List<Flight> = flights.filter { it.status.value.down && distanceKm(it.origin, it.destination) != null }
    .sortedByDescending { it.date }
    .distinctBy { setOf(it.origin.iata, it.destination.iata) }

/** The point in the middle of all [airports], and how many degrees the farthest is away from it. Null without any. */
fun middleOf(airports: List<Airport>): Pair<Airport, Double>? {
    val known = airports.filter { it.lat != null && it.lon != null }.ifEmpty { return null }
    fun sum(axis: (lat: Double, lon: Double) -> Double) = known.sumOf { axis(Math.toRadians(it.lat!!), Math.toRadians(it.lon!!)) }
    val x = sum { lat, lon -> cos(lat) * cos(lon) }
    val y = sum { lat, lon -> cos(lat) * sin(lon) }
    val z = sum { lat, _ -> sin(lat) }
    val lat = Math.toDegrees(kotlin.math.atan2(z, sqrt(x * x + y * y)))
    val middle = Airport("", lat = lat, lon = Math.toDegrees(kotlin.math.atan2(y, x)))
    return middle to Math.toDegrees(known.maxOf { checkNotNull(distanceKm(middle, it)) } / 6371.0)
}

/**
 * The path with [p] at its end. Points stay about ten seconds apart, so that hours of listening every second don't pile up,
 * but the last one is always where the aircraft is now.
 */
fun extend(trail: List<AircraftPosition>, p: AircraftPosition): List<AircraftPosition> {
    val last = trail.lastOrNull() ?: return listOf(p)
    if (last.lat == p.lat && last.lon == p.lon) return trail
    val before = trail.getOrNull(trail.size - 2)
    val close = before != null && Duration.between(before.at, last.at) < Duration.ofSeconds(10)
    return (if (close) trail.dropLast(1) else trail) + p
}

/** The flown path cut where nobody heard the aircraft for a while, so no line is drawn over a stretch we don't know. */
fun flownLegs(trail: List<AircraftPosition>): List<List<AircraftPosition>> {
    val legs = mutableListOf<MutableList<AircraftPosition>>()
    for (p in trail) {
        val last = legs.lastOrNull()?.last()
        if (last == null || Duration.between(last.at, p.at) > Duration.ofMinutes(20)) legs += mutableListOf(p) else legs.last() += p
    }
    return legs.filter { it.size > 1 }
}
