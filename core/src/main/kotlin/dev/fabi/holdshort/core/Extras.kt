package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

// Nice to have around a flight, from free sources without keys. Missing ones are simply not shown.

data class Extras(
    val departureWeather: Sourced<Weather>? = null,
    val arrivalWeather: Sourced<Weather>? = null,
    val aircraft: Sourced<Aircraft>? = null
)

data class Weather(val celsius: Double, val sky: Sky)

enum class Sky(val label: String) {
    CLEAR("Clear"),
    PARTLY_CLOUDY("Partly cloudy"),
    OVERCAST("Overcast"),
    FOG("Fog"),
    RAIN("Rain"),
    SNOW("Snow"),
    THUNDER("Storms")
}

data class Aircraft(val name: String, val registration: String, val operator: String?)

internal interface OpenMeteoApi {
    @GET("forecast?hourly=temperature_2m,weather_code&timeformat=unixtime")
    suspend fun hour(
        @Query("latitude") lat: Double,
        @Query("longitude") lon: Double,
        @Query("start_hour") from: String,
        @Query("end_hour") to: String
    ): OpenMeteoReply
}

@Serializable
internal data class OpenMeteoReply(val hourly: OpenMeteoHours)

@Serializable
internal data class OpenMeteoHours(
    @SerialName("temperature_2m") val celsius: List<Double?> = emptyList(),
    @SerialName("weather_code") val code: List<Int?> = emptyList()
) {
    fun toWeather(): Weather? = Weather(celsius.firstOrNull() ?: return null, skyOf(code.firstOrNull() ?: return null) ?: return null)
}

/** WMO weather codes, grouped into what a traveller cares about. */
internal fun skyOf(code: Int): Sky? = when (code) {
    0 -> Sky.CLEAR
    1, 2 -> Sky.PARTLY_CLOUDY
    3 -> Sky.OVERCAST
    45, 48 -> Sky.FOG
    in 51..67, in 80..82 -> Sky.RAIN
    in 71..77, 85, 86 -> Sky.SNOW
    in 95..99 -> Sky.THUNDER
    else -> null
}

internal interface AdsbdbAircraftApi {
    /** By transponder address or registration. */
    @GET("aircraft/{id}")
    suspend fun aircraft(@Path("id") id: String): AdsbdbAircraftReply
}

@Serializable
internal data class AdsbdbAircraftReply(val response: Body) {
    @Serializable
    data class Body(val aircraft: Details)

    @Serializable
    data class Details(
        val type: String,
        val manufacturer: String,
        val registration: String,
        @SerialName("mode_s") val address: String? = null,
        @SerialName("icao_type") val icaoType: String? = null,
        @SerialName("registered_owner") val owner: String? = null
    ) {
        fun toAircraft() = Aircraft("$manufacturer $type", registration, owner?.ifBlank { null })
    }
}

/** Roughly how high the sun stands where clocks show this [zone]'s time: the app never asks where the phone is. */
fun sunHere(at: Instant, zone: ZoneId): Double = sunElevation(45.0, zone.rules.getStandardOffset(at).totalSeconds / 240.0, at)

/** Degrees of the sun above the horizon, to about a tenth of a degree. */
fun sunElevation(lat: Double, lon: Double, at: Instant): Double {
    fun rad(degrees: Double) = Math.toRadians(degrees)
    val days = Duration.between(Instant.parse("2000-01-01T12:00:00Z"), at).seconds / 86_400.0
    val anomaly = rad(357.529 + 0.98560028 * days)
    val along = rad(280.459 + 0.98564736 * days + 1.915 * sin(anomaly) + 0.02 * sin(2 * anomaly))
    val tilt = rad(23.439)
    val declination = asin(sin(tilt) * sin(along))
    val ascension = atan2(cos(tilt) * sin(along), cos(along))
    val hour = rad((18.697374558 + 24.06570982441908 * days) * 15 + lon) - ascension
    return Math.toDegrees(asin(sin(rad(lat)) * sin(declination) + cos(rad(lat)) * cos(declination) * cos(hour)))
}
