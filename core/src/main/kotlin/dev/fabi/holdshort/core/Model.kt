package dev.fabi.holdshort.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

object InstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("Instant", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): Instant = Instant.parse(decoder.decodeString())
}

typealias Time =
    @Serializable(with = InstantSerializer::class)
    Instant

@Serializable
enum class Provider(val label: String) {
    AEROAPI("FlightAware"),
    SKYLINK("SkyLink"),
    AERODATABOX("AeroDataBox"),
    AVIATIONSTACK("Aviationstack"),
    OPENSKY("OpenSky"),
    ADSB_LOL("adsb.lol"),
    ADSB_FI("adsb.fi"),
    ADSBDB("adsbdb"),
    OPEN_METEO("Open-Meteo"),
    HEXDB("hexdb.io");

    /** Free sources without schedules, so no gates, delays or cancellations. */
    val keyless get() = this >= ADSB_LOL
}

@Serializable
enum class FlightStatus {
    UNKNOWN,
    SCHEDULED,
    BOARDING,
    DEPARTED,
    EN_ROUTE,
    LANDED,
    ARRIVED,
    CANCELLED,
    DIVERTED
    ;

    val airborne get() = this == DEPARTED || this == EN_ROUTE
    val down get() = this == LANDED || this == ARRIVED
}

/** A value plus who said so and when. [changedAt] is set once the value differs from an earlier one. */
@Serializable
data class Sourced<T>(val value: T, val source: Provider, val fetchedAt: Time, val conflict: Boolean = false, val changedAt: Time? = null)

@Serializable
data class Airport(
    val iata: String,
    val icao: String = "",
    val name: String = iata,
    val city: String = name,
    val timezone: String = "UTC",
    val lat: Double? = null,
    val lon: Double? = null
) {
    val zone: ZoneId get() = runCatching { ZoneId.of(timezone) }.getOrDefault(ZoneId.of("UTC"))
}

/** One end of a flight: gate times, gate and terminal. */
@Serializable
data class Stop(
    val scheduled: Sourced<Time>? = null,
    val estimated: Sourced<Time>? = null,
    val actual: Sourced<Time>? = null,
    val gate: Sourced<String>? = null,
    val terminal: Sourced<String>? = null,
    val baggage: Sourced<String>? = null
) {
    /** The most truthful time we have. */
    val best: Instant? get() = (actual ?: estimated ?: scheduled)?.value
    val delayMinutes: Long?
        get() {
            val planned = scheduled?.value ?: return null
            val now = (actual ?: estimated)?.value ?: return null
            return java.time.Duration.between(planned, now).toMinutes()
        }
}

@Serializable
data class Flight(
    val ident: String,
    /** Departure date, local to the origin airport (ISO). */
    val date: String,
    val origin: Airport,
    val destination: Airport,
    val status: Sourced<FlightStatus>,
    val departure: Stop,
    val arrival: Stop,
    val fetchedAt: Time,
    val aircraftType: String? = null,
    val registration: String? = null,
    val callsign: String? = null,
    val icao24: String? = null,
    val faFlightId: String? = null,
    /** When it was looked up which aircraft this is. Done once, because the main source should do. */
    val secondaryAt: Time? = null,
    /** What flew under this number last time. Only a hint until [aircraftType] is known. */
    val usualType: String? = null,
    /** When a source was asked for the aircraft ahead of departure. Done once too. */
    val expectedAt: Time? = null,
    /** Heard rolling on the ground, out to the runway or in to the gate. Null when it isn't, or nobody hears it. */
    val taxiing: Sourced<Boolean>? = null
) {
    val id: String get() = "$ident-$date-${origin.iata}"

    /** Known from free sources only. A paid flight can still get its status from a receiver, but it has a schedule. */
    val keyless: Boolean get() = status.source.keyless && departure.scheduled == null
    val localDate: LocalDate get() = LocalDate.parse(date)
    val delayMinutes: Long? get() = arrival.delayMinutes ?: departure.delayMinutes
}

@Serializable
data class AircraftPosition(
    val lat: Double,
    val lon: Double,
    val altitudeFt: Int?,
    val groundSpeedKt: Int?,
    val heading: Double?,
    val at: Time,
    val source: Provider
)

private val IDENT = Regex("([A-Z]{3}|[A-Z][A-Z0-9]|[0-9][A-Z])0*([1-9][0-9]{0,3})([A-Z]?)")

/** Radio callsigns such as RYR26JW, which often differ from the flight number. */
private val CALLSIGN = Regex("[A-Z]{3}[0-9][0-9A-Z]{0,4}")

/** "lh 0400" -> "LH400"; null when it can't be a flight number or callsign. */
fun normalizeIdent(raw: String): String? {
    val text = raw.uppercase().filterNot { it.isWhitespace() || it == '-' }
    return IDENT.matchEntire(text)?.destructured?.let { (airline, number, suffix) -> "$airline$number$suffix" }
        ?: text.takeIf { CALLSIGN.matches(it) && it.any { c -> c in '1'..'9' } }
}

fun splitIdent(ident: String): Pair<String, String> =
    IDENT.matchEntire(ident)?.destructured?.let { (airline, number, _) -> airline to number } ?: (ident to "")
