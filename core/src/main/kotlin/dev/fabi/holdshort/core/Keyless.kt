package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Url

// Free sources that need no key: adsbdb knows usual routes, adsb.lol and adsb.fi hear aircraft.
// They know nothing about schedules, gates, delays or cancellations.

internal interface AdsbdbApi {
    @GET("callsign/{callsign}")
    suspend fun route(@Path("callsign") callsign: String): AdsbdbReply

    @GET("airline/{code}")
    suspend fun airlines(@Path("code") code: String): AdsbdbAirlines
}

@Serializable
internal data class AdsbdbAirlines(val response: List<AvAirline>)

@Serializable
internal data class AdsbdbReply(val response: AdsbdbResponse)

@Serializable
internal data class AdsbdbResponse(@SerialName("flightroute") val route: AdsbdbRoute)

@Serializable
internal data class AdsbdbAirport(
    @SerialName("iata_code") val iata: String,
    @SerialName("icao_code") val icao: String,
    val name: String,
    val municipality: String,
    val latitude: Double,
    val longitude: Double
) {
    fun toAirport() = Airports.find(iata) ?: Airport(iata, icao, name, municipality, lat = latitude, lon = longitude)
}

@Serializable
internal data class AdsbdbRoute(
    @SerialName("callsign_icao") val callsign: String? = null,
    val origin: AdsbdbAirport,
    val destination: AdsbdbAirport
)

internal interface HexdbApi {
    @GET("route/icao/{callsign}")
    suspend fun route(@Path("callsign") callsign: String): HexdbRoute
}

/** Airports as ICAO codes in flying order, such as "KSAN-KSFO-KORD". */
@Serializable
internal data class HexdbRoute(val route: String) {
    fun legs(): List<Pair<Airport, Airport>> = route.split('-').zipWithNext().mapNotNull { (from, to) ->
        (Airports.find(from) ?: return@mapNotNull null) to
            (Airports.find(to) ?: return@mapNotNull null)
    }
}

internal fun isAt(airport: Airport, p: AircraftPosition): Boolean =
    distanceKm(airport, Airport("", lat = p.lat, lon = p.lon))?.let { it < AT_AIRPORT_KM } == true

/** Whether an aircraft here, flying this way, can be on the way from [origin] to [destination]. */
internal fun fitsRoute(origin: Airport, destination: Airport, p: AircraftPosition): Boolean {
    val here = Airport("", lat = p.lat, lon = p.lon)
    val flown = distanceKm(origin, here) ?: return false
    val left = distanceKm(here, destination) ?: return false
    val direct = distanceKm(origin, destination) ?: return false
    if (flown + left > direct * 1.25 + 150) return false
    // Close to an airport aircraft turn to line up with the runway, so the heading says little there.
    val heading = p.heading?.takeIf { minOf(flown, left) > 150 } ?: return true
    return abs((bearing(here, destination) - heading + 540) % 360 - 180) < 60
}

private fun bearing(a: Airport, b: Airport): Double {
    val (lat1, lat2) = Math.toRadians(a.lat!!) to Math.toRadians(b.lat!!)
    val east = Math.toRadians(b.lon!! - a.lon!!)
    return Math.toDegrees(atan2(sin(east) * cos(lat2), cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(east)))
}

internal interface AdsbApi {
    @GET("callsign/{callsign}")
    suspend fun byCallsign(@Path("callsign") callsign: String): AdsbReply

    @GET("hex/{address}")
    suspend fun byAddress(@Path("address") icao24: String): AdsbReply

    @GET
    suspend fun ask(@Url path: String): AdsbReply
}

/** Everything within [nm] nautical miles. adsb.fi has a newer address for this question, and only for this one. */
internal suspend fun AdsbApi.around(source: Provider, lat: Double, lon: Double, nm: Int): AdsbReply =
    ask((if (source == Provider.ADSB_FI) "../v3/" else "") + "lat/$lat/lon/$lon/dist/$nm")

@Serializable
internal data class AdsbReply(val ac: List<AdsbAircraft>? = null) {
    val all get() = ac.orEmpty()
}

@Serializable
internal data class AdsbAircraft(
    val hex: String,
    @SerialName("flight") val callsign: String? = null,
    @SerialName("r") val registration: String? = null,
    @SerialName("t") val type: String? = null,
    /** Feet, or the word "ground". */
    @SerialName("alt_baro") val altitude: JsonPrimitive? = null,
    val gs: Double? = null,
    val track: Double? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    @SerialName("seen_pos") val age: Double? = null
) {
    fun toSighting(now: Instant, source: Provider): Sighting? {
        val onGround = altitude?.contentOrNull == "ground"
        val at = now.minusMillis(((age ?: 0.0) * 1000).toLong())
        val position = AircraftPosition(
            lat ?: return null,
            lon ?: return null,
            if (onGround) 0 else altitude?.intOrNull,
            gs?.toInt(),
            track,
            at,
            source
        )
        return Sighting(position, onGround, hex, registration, type, callsign?.trim()?.ifEmpty { null })
    }
}

data class Sighting(
    val position: AircraftPosition,
    val onGround: Boolean,
    val icao24: String,
    val registration: String? = null,
    val type: String? = null,
    val callsign: String? = null
)

private const val AT_AIRPORT_KM = 15.0
private const val CRUISE_KMH = 800.0
private const val KMH_PER_KNOT = 1.852

/** Allowance for climb, approach and taxi, which distance over speed leaves out. */
private val SLACK: Duration = Duration.ofMinutes(12)

private fun hours(h: Double): Duration = Duration.ofSeconds((h * 3600).toLong())

/** Updates a flight from what receivers heard. Times are estimates from distance and speed. */
fun observe(flight: Flight, sighting: Sighting?, now: Instant): Flight {
    val status = flight.status.value
    if (status.down) return flight.copy(fetchedAt = now, taxiing = sighting?.let { taxiOf(flight, it.position, now) })
    if (sighting == null) return unheard(flight, now)

    val p = sighting.position
    val here = Airport("", lat = p.lat, lon = p.lon)
    val flown = distanceKm(flight.origin, here) ?: return unheard(flight, now)
    val left = distanceKm(here, flight.destination) ?: return unheard(flight, now)
    val direct = distanceKm(flight.origin, flight.destination) ?: return unheard(flight, now)
    val departed = now - hours(flown / CRUISE_KMH) - SLACK
    // Same number, different day or different leg: not the flight we were asked about.
    val sameDay = departed.atZone(flight.origin.zone).toLocalDate() == flight.localDate
    val onRoute = flown + left < direct * 1.5 + 300
    if (!status.airborne && (!sameDay || !onRoute)) return unheard(flight, now)

    val stage = when {
        !sighting.onGround -> FlightStatus.EN_ROUTE
        left < AT_AIRPORT_KM -> FlightStatus.LANDED
        else -> FlightStatus.SCHEDULED
    }
    val arrives = when (stage) {
        FlightStatus.EN_ROUTE -> landingAt(flight.destination, p, now)
        FlightStatus.LANDED -> p.at
        else -> null
    }
    return reconcile(
        flight,
        listOf(
            Report(
                provider = p.source,
                fetchedAt = now,
                ident = flight.ident,
                date = flight.date,
                origin = flight.origin,
                destination = flight.destination,
                status = stage,
                // Guess the departure once; repeating it would make the shown time wander.
                departure = StopReport(estimated = departed.takeIf { stage != FlightStatus.SCHEDULED && flight.departure.best == null }),
                arrival = StopReport(estimated = arrives),
                registration = sighting.registration,
                icao24 = sighting.icao24,
                aircraftType = sighting.type
            )
        )
    ).let { it.copy(taxiing = taxiOf(it, p, now)) }
}

/** A guess from distance and speed. Climbing and descending aircraft are slow; assume cruise speed for the rest. */
internal fun landingAt(airport: Airport, p: AircraftPosition, now: Instant): Instant? {
    val left = distanceKm(Airport("", lat = p.lat, lon = p.lon), airport) ?: return null
    return now + hours(left / maxOf((p.groundSpeedKt ?: 0) * KMH_PER_KNOT, CRUISE_KMH * 0.8)) + SLACK
}

/** Where the aircraft should be by the clock, for when nobody hears it. A guess, so always label it as one. */
fun estimatedPosition(flight: Flight, now: Instant): AircraftPosition? {
    if (!flight.status.value.airborne || flight.taxiing != null) return null
    val start = flight.departure.best ?: return null
    val end = flight.arrival.best ?: return null
    val path = greatCircle(flight.origin, flight.destination)
    if (path.isEmpty() || end <= start) return null
    val done = Duration.between(start, now).seconds.toDouble() / Duration.between(start, end).seconds
    val i = (done.coerceIn(0.02, 0.98) * (path.size - 1)).toInt()
    val (lat, lon) = path[i]
    val (nextLat, nextLon) = path[i + 1]
    val east = (nextLon - lon) * cos(Math.toRadians(lat))
    val heading = (Math.toDegrees(atan2(east, nextLat - lat)) + 360) % 360
    return AircraftPosition(lat, lon, null, null, heading, now, flight.status.source)
}

private fun unheard(flight: Flight, now: Instant): Flight {
    // Out of receiver range, such as over an ocean: leave the data to age visibly instead of calling it fresh.
    if (!flight.status.value.airborne) return flight.copy(fetchedAt = now, taxiing = stillTaxiing(flight, now))
    val expected = flight.arrival.best ?: return flight
    if (now < expected + Duration.ofMinutes(30)) return flight
    return flight.copy(status = flight.status.copy(value = FlightStatus.LANDED, fetchedAt = now, changedAt = now), fetchedAt = now)
}
