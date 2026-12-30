package dev.fabi.holdshort.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.absoluteValue
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.create
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url

val WireJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

internal inline fun <reified T : Any> service(http: OkHttpClient, baseUrl: String): T = Retrofit.Builder()
    .baseUrl(baseUrl)
    .client(http)
    .addConverterFactory(WireJson.asConverterFactory("application/json".toMediaType()))
    .build()
    .create()

// ---- FlightAware AeroAPI v4 ----

internal interface AeroApi {
    @GET("flights/{ident}?ident_type=designator&max_pages=1")
    suspend fun flights(
        @Header("x-apikey") key: String,
        @Path("ident") ident: String,
        @Query("start") start: String,
        @Query("end") end: String
    ): AeroFlights

    @GET("schedules/{from}/{to}?max_pages=1")
    suspend fun schedules(
        @Header("x-apikey") key: String,
        @Path("from") from: String,
        @Path("to") to: String,
        @Query("airline") airline: String,
        @Query("flight_number") number: String
    ): AeroSchedules

    @GET("flights/{id}/track")
    suspend fun track(@Header("x-apikey") key: String, @Path("id") id: String): AeroTrack
}

@Serializable
internal data class AeroFlights(val flights: List<AeroFlight> = emptyList())

@Serializable
internal data class AeroAirport(
    @SerialName("code_iata") val iata: String? = null,
    @SerialName("code_icao") val icao: String? = null,
    val code: String? = null,
    val timezone: String? = null,
    val name: String? = null,
    val city: String? = null
) {
    fun toAirport(): Airport? {
        Airports.find(iata ?: icao ?: code)?.let { return it }
        val id = iata ?: icao ?: code ?: return null
        return Airport(id, icao.orEmpty(), name ?: id, city ?: name ?: id, timezone ?: "UTC")
    }
}

@Serializable
internal data class AeroFlight(
    @SerialName("fa_flight_id") val id: String,
    val ident: String,
    @SerialName("ident_iata") val identIata: String? = null,
    @SerialName("ident_icao") val identIcao: String? = null,
    @SerialName("atc_ident") val atcIdent: String? = null,
    val registration: String? = null,
    @SerialName("aircraft_type") val aircraftType: String? = null,
    val status: String = "",
    val cancelled: Boolean = false,
    val diverted: Boolean = false,
    val origin: AeroAirport? = null,
    val destination: AeroAirport? = null,
    @SerialName("scheduled_out") val scheduledOut: String? = null,
    @SerialName("estimated_out") val estimatedOut: String? = null,
    @SerialName("actual_out") val actualOut: String? = null,
    @SerialName("scheduled_off") val scheduledOff: String? = null,
    @SerialName("estimated_off") val estimatedOff: String? = null,
    @SerialName("actual_off") val actualOff: String? = null,
    @SerialName("scheduled_on") val scheduledOn: String? = null,
    @SerialName("estimated_on") val estimatedOn: String? = null,
    @SerialName("actual_on") val actualOn: String? = null,
    @SerialName("scheduled_in") val scheduledIn: String? = null,
    @SerialName("estimated_in") val estimatedIn: String? = null,
    @SerialName("actual_in") val actualIn: String? = null,
    @SerialName("gate_origin") val gateOrigin: String? = null,
    @SerialName("gate_destination") val gateDestination: String? = null,
    @SerialName("terminal_origin") val terminalOrigin: String? = null,
    @SerialName("terminal_destination") val terminalDestination: String? = null,
    @SerialName("baggage_claim") val baggageClaim: String? = null
) {
    fun toReport(now: Instant): Report? {
        val from = origin?.toAirport() ?: return null
        val to = destination?.toAirport() ?: return null
        // Gate times when published; some flights only have runway times. Never mix the two in one row.
        val gateOut = scheduledOut != null
        val gateIn = scheduledIn != null
        val departure = StopReport(
            time(if (gateOut) scheduledOut else scheduledOff),
            time(if (gateOut) estimatedOut else estimatedOff),
            time(if (gateOut) actualOut else actualOff),
            gateOrigin,
            terminalOrigin
        )
        val arrival = StopReport(
            time(if (gateIn) scheduledIn else scheduledOn),
            time(if (gateIn) estimatedIn else estimatedOn),
            time(if (gateIn) actualIn else actualOn),
            gateDestination,
            terminalDestination,
            baggageClaim
        )
        return Report(
            provider = Provider.AEROAPI,
            fetchedAt = now,
            ident = identIata ?: ident,
            date = departure.scheduled?.atZone(from.zone)?.toLocalDate()?.toString() ?: return null,
            origin = from,
            destination = to,
            status = mapStatus(),
            departure = departure,
            arrival = arrival,
            aircraftType = aircraftType,
            registration = registration,
            callsign = atcIdent ?: identIcao,
            faFlightId = id
        )
    }

    private fun mapStatus() = when {
        // AeroAPI also sets `cancelled` when it merely stops tracking a flight, so check the text too.
        cancelled -> if (status.contains("cancel", ignoreCase = true)) FlightStatus.CANCELLED else FlightStatus.UNKNOWN
        diverted -> FlightStatus.DIVERTED
        actualIn != null -> FlightStatus.ARRIVED
        actualOn != null -> FlightStatus.LANDED
        actualOff != null -> FlightStatus.EN_ROUTE
        actualOut != null -> FlightStatus.DEPARTED
        status.contains("boarding", ignoreCase = true) -> FlightStatus.BOARDING
        else -> FlightStatus.SCHEDULED
    }
}

private fun time(iso: String?): Instant? = iso?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

@Serializable
internal data class AeroSchedules(val scheduled: List<AeroSchedule> = emptyList())

@Serializable
internal data class AeroSchedule(
    val ident: String,
    @SerialName("ident_iata") val identIata: String? = null,
    @SerialName("ident_icao") val identIcao: String? = null,
    @SerialName("actual_ident_icao") val actualIdentIcao: String? = null,
    @SerialName("aircraft_type") val aircraftType: String? = null,
    @SerialName("scheduled_out") val out: String,
    @SerialName("scheduled_in") val arrive: String,
    val origin: String,
    @SerialName("origin_iata") val originIata: String? = null,
    val destination: String,
    @SerialName("destination_iata") val destinationIata: String? = null
) {
    fun toReport(now: Instant): Report? {
        val from = Airports.find(originIata ?: origin) ?: return null
        val to = Airports.find(destinationIata ?: destination) ?: return null
        val departs = time(out) ?: return null
        return Report(
            Provider.AEROAPI,
            now,
            identIata ?: ident,
            departs.atZone(from.zone).toLocalDate().toString(),
            from,
            to,
            FlightStatus.SCHEDULED,
            StopReport(scheduled = departs),
            StopReport(scheduled = time(arrive)),
            aircraftType = aircraftType,
            callsign = actualIdentIcao ?: identIcao
        )
    }
}

@Serializable
internal data class AeroTrack(val positions: List<AeroPosition> = emptyList())

@Serializable
internal data class AeroPosition(
    val latitude: Double,
    val longitude: Double,
    val altitude: Int? = null,
    val groundspeed: Int? = null,
    val heading: Double? = null,
    val timestamp: String
) {
    fun toPosition(): AircraftPosition? = time(timestamp)?.let {
        AircraftPosition(latitude, longitude, altitude?.times(100), groundspeed, heading, it, Provider.AEROAPI)
    }
}

// ---- SkyLink ----

internal interface SkylinkApi {
    /** Knows about a week back and two days ahead. */
    @GET("flight_status/{ident}")
    suspend fun flight(@Header("x-api-key") key: String, @Path("ident") ident: String, @Query("date") date: String): SkyFlight
}

@Serializable
internal data class SkyStop(
    /** Such as "FRA • Frankfurt". */
    val airport: String = "",
    @SerialName("scheduled_time") val scheduledTime: String = "",
    @SerialName("scheduled_date") val scheduledDate: String = "",
    @SerialName("actual_time") val actualTime: String = "",
    @SerialName("actual_date") val actualDate: String = "",
    @SerialName("estimated_time") val estimatedTime: String = "",
    @SerialName("estimated_date") val estimatedDate: String = "",
    val terminal: String = "",
    val gate: String = "",
    val baggage: String = ""
) {
    // Without a known airport there is no time zone, and the times would be wrong.
    fun toAirport(): Airport? = Airports.find(airport.substringBefore(' '))
}

@Serializable
internal data class SkyFlight(val status: String = "", val departure: SkyStop, val arrival: SkyStop) {
    fun toReport(now: Instant, ident: String, asked: LocalDate): Report? {
        val from = departure.toAirport() ?: return null
        val to = arrival.toAirport() ?: return null
        val stage = mapStatus()
        val left = stage.airborne || stage.down || stage == FlightStatus.DIVERTED
        val out = skyTime(departure.scheduledTime, departure.scheduledDate, from, asked) ?: return null
        val planned = skyTime(arrival.scheduledTime, arrival.scheduledDate, to, asked)
        // "Actual" is the expected time until the flight has left. A cancelled flight still carries leftovers.
        val leaves = skyTime(departure.actualTime, departure.actualDate, from, asked).takeIf { stage != FlightStatus.CANCELLED }
        // Before departure the arrival is only the usual flying time added up, often an hour early. Only a delay means something.
        val lands = skyTime(arrival.estimatedTime, arrival.estimatedDate, to, asked)
            ?.takeIf { stage != FlightStatus.CANCELLED && (left || planned != null && it > planned) }
        return Report(
            provider = Provider.SKYLINK,
            fetchedAt = now,
            ident = ident,
            date = out.atZone(from.zone).toLocalDate().toString(),
            origin = from,
            destination = to,
            status = stage,
            departure = StopReport(
                out,
                leaves.takeIf { !left },
                leaves.takeIf { left },
                known(departure.gate),
                known(departure.terminal)
            ),
            arrival = StopReport(planned, lands, null, known(arrival.gate), known(arrival.terminal), known(arrival.baggage))
        )
    }

    /** Display text such as "Departed 17:10", not a fixed list. */
    private fun mapStatus(): FlightStatus = when (status.trim().substringBefore(' ').lowercase()) {
        "scheduled", "estimated", "expected", "delayed" -> FlightStatus.SCHEDULED
        "boarding" -> FlightStatus.BOARDING
        "departed" -> FlightStatus.DEPARTED
        "en", "airborne" -> FlightStatus.EN_ROUTE
        "landed" -> FlightStatus.LANDED
        "arrived" -> FlightStatus.ARRIVED
        "cancelled", "canceled" -> FlightStatus.CANCELLED
        "diverted" -> FlightStatus.DIVERTED
        else -> FlightStatus.UNKNOWN
    }

    /** Unpublished values are "--" or empty. */
    private fun known(text: String): String? = text.trim().takeIf { t -> t.any(Char::isLetterOrDigit) }
}

private val SKY_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.US)

/** Airport-local "17:10" on "26 Dec". The year is missing: it is the one that puts the day closest to [near]. */
private fun skyTime(time: String, day: String, at: Airport, near: LocalDate): Instant? = runCatching {
    val date = MonthDay.parse(day, SKY_DAY)
    (-1L..1L).map { date.atYear(near.plusYears(it).year) }
        .minBy { ChronoUnit.DAYS.between(near, it).absoluteValue }
        .atTime(LocalTime.parse(time)).atZone(at.zone).toInstant()
}.getOrNull()

// ---- AeroDataBox ----

internal interface AeroDataBoxApi {
    /** Answers 204 without a body when it knows no such flight. */
    @GET("flights/Number/{ident}/{date}?dateLocalRole=Departure")
    suspend fun flights(
        @Header("X-RapidAPI-Key") key: String,
        @Path("ident") ident: String,
        @Path("date") date: String
    ): Response<List<BoxFlight>>
}

/** Such as "2026-12-27 13:10Z" and "2026-12-27 14:10+01:00". */
@Serializable
internal data class BoxTime(val utc: String, val local: String) {
    fun toInstant(): Instant? = time(utc.replace(' ', 'T'))
}

@Serializable
internal data class BoxAirport(
    val name: String = "",
    val iata: String? = null,
    val icao: String? = null,
    val municipalityName: String? = null,
    val timeZone: String? = null,
    val location: BoxPlace? = null
) {
    // Without a time zone the times would be shown wrong.
    fun toAirport(): Airport? = Airports.find(iata ?: icao) ?: iata?.let { code ->
        timeZone?.let { Airport(code, icao.orEmpty(), name, municipalityName ?: name, it, location?.lat, location?.lon) }
    }
}

@Serializable
internal data class BoxPlace(val lat: Double, val lon: Double)

/** Its "predicted" time is left out on purpose: that is a guess from the past, not news about this flight. */
@Serializable
internal data class BoxStop(
    val airport: BoxAirport,
    val scheduledTime: BoxTime? = null,
    /** Expected until it happens, then real. */
    val revisedTime: BoxTime? = null,
    val runwayTime: BoxTime? = null,
    val terminal: String? = null,
    val gate: String? = null,
    val baggageBelt: String? = null
) {
    fun toReport(done: Boolean, called: Boolean): StopReport {
        val revised = (revisedTime ?: runwayTime)?.toInstant().takeIf { called }
        return StopReport(scheduledTime?.toInstant(), revised.takeIf { !done }, revised.takeIf { done }, gate, terminal, baggageBelt)
    }
}

@Serializable
internal data class BoxAircraft(val reg: String? = null, val modeS: String? = null)

@Serializable
internal data class BoxFlight(
    val departure: BoxStop,
    val arrival: BoxStop,
    val status: String = "",
    val codeshareStatus: String = "",
    val callSign: String? = null,
    val aircraft: BoxAircraft? = null
) {
    fun toReport(now: Instant, ident: String): Report? {
        val stage = mapStatus()
        val valid = stage != FlightStatus.CANCELLED
        return Report(
            provider = Provider.AERODATABOX,
            fetchedAt = now,
            ident = ident,
            date = departure.scheduledTime?.local?.take(10) ?: return null,
            origin = departure.airport.toAirport() ?: return null,
            destination = arrival.airport.toAirport() ?: return null,
            status = stage,
            departure = departure.toReport(stage.airborne || stage.down || stage == FlightStatus.DIVERTED, valid),
            arrival = arrival.toReport(stage.down, valid),
            // The type is only a name such as "Airbus A320"; the free aircraft lists give the exact code.
            registration = aircraft?.reg.tidy(),
            callsign = callSign.tidy(),
            icao24 = aircraft?.modeS.tidy()?.lowercase()
        )
    }

    private fun mapStatus(): FlightStatus = when (status) {
        "Expected", "CheckIn", "Delayed" -> FlightStatus.SCHEDULED

        "Boarding", "GateClosed" -> FlightStatus.BOARDING

        "Departed" -> FlightStatus.DEPARTED

        "EnRoute", "Approaching" -> FlightStatus.EN_ROUTE

        "Arrived" -> FlightStatus.ARRIVED

        "Canceled" -> FlightStatus.CANCELLED

        "Diverted" -> FlightStatus.DIVERTED

        // Also "CanceledUncertain": no reason to alarm anybody.
        else -> FlightStatus.UNKNOWN
    }
}

// ---- Aviationstack ----

internal interface AviationstackApi {
    @GET("flights?limit=20")
    suspend fun flights(
        @Query("access_key") key: String,
        @Query("flight_iata") iata: String?,
        @Query("flight_icao") icao: String?
    ): AvFlights
}

@Serializable
internal data class AvFlights(val data: List<AvFlight> = emptyList())

@Serializable
internal data class AvNumber(
    val iata: String? = null,
    val icao: String? = null,
    val number: String? = null,
    /** Set when this airline only sells seats: the flight that really operates. */
    val codeshared: AvOperating? = null
)

@Serializable
internal data class AvOperating(@SerialName("flight_iata") val iata: String? = null, @SerialName("flight_icao") val icao: String? = null)

@Serializable
internal data class AvAirline(val icao: String? = null)

@Serializable
internal data class AvAircraft(val registration: String? = null, val icao24: String? = null)

@Serializable
internal data class AvStop(
    val airport: String? = null,
    val timezone: String? = null,
    val iata: String? = null,
    val icao: String? = null,
    val terminal: String? = null,
    val gate: String? = null,
    val baggage: String? = null,
    val scheduled: String? = null,
    val estimated: String? = null,
    val actual: String? = null
) {
    fun toAirport(): Airport? = Airports.find(iata ?: icao)
        ?: iata?.let { Airport(it, icao.orEmpty(), airport ?: it, airport ?: it, timezone ?: "UTC") }

    /** Aviationstack sends airport-local times mislabelled as +00:00, so drop the offset and apply the real zone. */
    private fun local(iso: String?, at: Airport): Instant? =
        iso?.let { runCatching { LocalDateTime.parse(it.take(19)).atZone(at.zone).toInstant() }.getOrNull() }

    fun toReport(at: Airport) = StopReport(local(scheduled, at), local(estimated, at), local(actual, at), gate, terminal, baggage)
}

@Serializable
internal data class AvFlight(
    @SerialName("flight_date") val date: String? = null,
    @SerialName("flight_status") val status: String? = null,
    val departure: AvStop,
    val arrival: AvStop,
    val flight: AvNumber,
    val aircraft: AvAircraft? = null,
    val airline: AvAirline? = null
) {
    fun toReport(now: Instant): Report? {
        val from = departure.toAirport() ?: return null
        val to = arrival.toAirport() ?: return null
        return Report(
            provider = Provider.AVIATIONSTACK,
            fetchedAt = now,
            ident = flight.iata ?: flight.icao ?: return null,
            date = departure.scheduled?.take(10) ?: date ?: return null,
            origin = from,
            destination = to,
            status = when (status) {
                "scheduled" -> FlightStatus.SCHEDULED
                "active" -> FlightStatus.EN_ROUTE
                "landed" -> FlightStatus.LANDED
                "cancelled" -> FlightStatus.CANCELLED
                "diverted" -> FlightStatus.DIVERTED
                else -> FlightStatus.UNKNOWN
            },
            departure = departure.toReport(from),
            arrival = arrival.toReport(to),
            // Its aircraft type is left out on purpose: the free aircraft lists give the exact ICAO code.
            registration = aircraft?.registration.tidy(),
            callsign =
            flight.codeshared?.icao.tidy() ?: flight.icao.tidy()
                ?: airline?.icao.tidy()?.let { code -> flight.number.tidy()?.let { code + it } },
            icao24 = aircraft?.icao24.tidy()?.lowercase()
        )
    }
}

private fun String?.tidy(): String? = this?.trim()?.uppercase()?.ifEmpty { null }

// ---- OpenSky ----

internal interface OpenSkyApi {
    @GET("states/all")
    suspend fun states(@Header("Authorization") bearer: String?, @Query("icao24") icao24: String?): OpenSkyStates

    /** The flight in the air at [time] in epoch seconds; 0 is the one in progress. OpenSky calls this endpoint experimental. */
    @GET("tracks/all")
    suspend fun track(
        @Header("Authorization") bearer: String?,
        @Query("icao24") icao24: String,
        @Query("time") time: Long = 0
    ): OpenSkyTrack

    @FormUrlEncoded
    @POST
    suspend fun token(
        @Url url: String,
        @Field("client_id") id: String,
        @Field("client_secret") secret: String,
        @Field("grant_type") grant: String = "client_credentials"
    ): OpenSkyToken
}

@Serializable
internal data class OpenSkyToken(@SerialName("access_token") val value: String, @SerialName("expires_in") val seconds: Long = 1800)

@Serializable
internal data class OpenSkyStates(val states: List<JsonArray>? = null)

@Serializable
internal data class OpenSkyTrack(val callsign: String? = null, val path: List<JsonArray> = emptyList()) {
    /** Waypoints are time, latitude, longitude, altitude in meters, heading, on ground. */
    fun toPositions(): List<AircraftPosition> = path.mapNotNull { point ->
        fun at(i: Int) = (point.getOrNull(i) as? JsonPrimitive)?.doubleOrNull
        AircraftPosition(
            at(1) ?: return@mapNotNull null,
            at(2) ?: return@mapNotNull null,
            at(3)?.let { (it * 3.28084).toInt() },
            null,
            at(4),
            Instant.ofEpochSecond(at(0)?.toLong() ?: return@mapNotNull null),
            Provider.OPENSKY
        )
    }
}

internal data class OpenSkyState(val icao24: String, val callsign: String, val position: AircraftPosition?)

internal fun JsonArray.toState(): OpenSkyState {
    fun at(i: Int): JsonPrimitive? = (getOrNull(i) as JsonElement?) as? JsonPrimitive
    val lon = at(5)?.doubleOrNull
    val lat = at(6)?.doubleOrNull
    val seen = at(3)?.longOrNull
    val airborne = at(8)?.booleanOrNull != true
    return OpenSkyState(
        icao24 = at(0)?.contentOrNull.orEmpty(),
        callsign = at(1)?.contentOrNull.orEmpty().trim(),
        position = if (lat == null || lon == null || seen == null) {
            null
        } else {
            AircraftPosition(
                lat,
                lon,
                altitudeFt = if (airborne) at(7)?.doubleOrNull?.let { (it * 3.28084).toInt() } else 0,
                groundSpeedKt = at(9)?.doubleOrNull?.let { (it * 1.94384).toInt() },
                heading = at(10)?.doubleOrNull,
                at = Instant.ofEpochSecond(seen),
                source = Provider.OPENSKY
            )
        }
    )
}

internal fun LocalDate.utcStart(): Instant = atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
