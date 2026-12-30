package dev.fabi.holdshort.core

import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import okhttp3.OkHttpClient
import retrofit2.HttpException

data class ApiKeys(
    val aeroApi: String = "",
    val aviationstack: String = "",
    val openSkyId: String = "",
    val openSkySecret: String = "",
    val skylink: String = "",
    val aeroDataBox: String = ""
) {
    val keyless get() = listOf(aeroApi, aviationstack, skylink, aeroDataBox).all { it.isBlank() }

    /** Has a source that knows schedules months ahead. */
    val farAhead get() = aeroApi.isNotBlank() || aeroDataBox.isNotBlank()

    /** Has a source that tells which aircraft flies. */
    val findsAircraft get() = aeroDataBox.isNotBlank() || aviationstack.isNotBlank()
}

/** Records spend and refuses calls that would exceed the user's budget. */
fun interface Ledger {
    suspend fun trySpend(provider: Provider, cost: Int, essential: Boolean): Boolean
}

/** [message] is written for the user. It never contains provider response bodies. */
class FlightException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class Endpoints(
    val aeroApi: String = "https://aeroapi.flightaware.com/aeroapi/",
    val aviationstack: String = "https://api.aviationstack.com/v1/",
    val openSky: String = "https://opensky-network.org/api/",
    val openSkyToken: String = "https://auth.opensky-network.org/auth/realms/opensky-network/protocol/openid-connect/token",
    val adsbdb: String = "https://api.adsbdb.com/v0/",
    val adsbLol: String = "https://api.adsb.lol/v2/",
    val adsbFi: String = "https://opendata.adsb.fi/api/v2/",
    val openMeteo: String = "https://api.open-meteo.com/v1/",
    val hexdb: String = "https://hexdb.io/api/v1/",
    val skylink: String = "https://data.skylinkapi.com/v3.1/",
    val aeroDataBox: String = "https://aerodatabox.p.rapidapi.com/"
)

// AeroAPI list prices in tenths of a US cent, checked December 2026.
private const val COST_FLIGHTS = 5
private const val COST_SCHEDULES = 20
private const val COST_TRACK = 12

/** Pause before asking again whether an overdue flight has left. */
private val ASK_AGAIN: Duration = Duration.ofMinutes(20)

/** How far around the origin an aircraft that just left is looked for, in nautical miles: about 15 minutes of flying. */
private const val SEARCH_NM = 100

/** Later than this it could be the airline's next flight on the same route. */
private val SEARCH_FOR: Duration = Duration.ofMinutes(45)

/** Callsigns looked up per search, nearest first. The free route lists shouldn't suffer from a busy hub. */
private const val MAX_LOOKUPS = 12

// OpenSky credits, checked December 2026.
private const val COST_ALL_STATES = 4
private const val COST_ONE_STATE = 1
private const val COST_TRACK_OPENSKY = 4

/**
 * What the path of a flight [days] ago costs, as charged in December 2026.
 * Null from ten days on: that takes a third of a day's credits.
 */
internal fun pastTrackCost(days: Long): Int? = when (days) {
    0L -> COST_TRACK_OPENSKY
    1L -> 30
    in 2L..9L -> 60 * (days.toInt() + 1)
    else -> null
}

class FlightSource(
    http: OkHttpClient,
    private val keys: suspend () -> ApiKeys,
    private val ledger: Ledger,
    private val clock: Clock = Clock.systemUTC(),
    private val endpoints: Endpoints = Endpoints()
) {
    private val aero: AeroApi = service(http, endpoints.aeroApi)
    private val aviationstack: AviationstackApi = service(http, endpoints.aviationstack)
    private val skylink: SkylinkApi = service(http, endpoints.skylink)
    private val aeroDataBox: AeroDataBoxApi = service(http, endpoints.aeroDataBox)
    private val openSky: OpenSkyApi = service(http, endpoints.openSky)

    private val adsbdb: AdsbdbApi = service(http, endpoints.adsbdb)
    private val aircraftApi: AdsbdbAircraftApi = service(http, endpoints.adsbdb)
    private val hexdb: HexdbApi = service(http, endpoints.hexdb)
    private val openMeteo: OpenMeteoApi = service(http, endpoints.openMeteo)
    private val receivers = listOf<Pair<Provider, AdsbApi>>(
        Provider.ADSB_LOL to service(http, endpoints.adsbLol),
        Provider.ADSB_FI to service(http, endpoints.adsbFi)
    )

    private val positionLock = Mutex()
    private val skylinkLock = Mutex()
    private var skylinkFreeAt = Instant.EPOCH
    private var token: Pair<String, Instant>? = null
    private val positions = mutableMapOf<String, Pair<Instant, AircraftPosition?>>()
    private val tracks = mutableMapOf<String, Pair<Instant, List<AircraftPosition>>>()
    private val addresses = mutableMapOf<String, String>()

    /** Transponder addresses by registration. */
    private val addressBook = mutableMapOf<String, String>()
    private val searchedAt = mutableMapOf<String, Instant>()
    private val routes = mutableMapOf<String, List<Pair<Airport, Airport>>>()

    /** Flights found under another radio callsign. */
    private val found = mutableMapOf<String, Sighting>()

    /** Receivers that asked us to slow down. */
    private val deafUntil = mutableMapOf<Provider, Instant>()
    private val openSkyRetryAt = mutableMapOf<String, Instant>()
    private val pathRetryAt = mutableMapOf<String, Instant>()

    /** In the order they are asked. */
    private val schedules: Map<Provider, Reports> = linkedMapOf(
        Provider.AEROAPI to ::aeroReports,
        Provider.SKYLINK to ::skylinkReports,
        Provider.AERODATABOX to ::aeroDataBoxReports,
        Provider.AVIATIONSTACK to ::aviationstackReports
    )
    private val restsUntil = mutableMapOf<Provider, Instant>()

    private fun now(): Instant = clock.instant()

    /** All flights operating as [ident] on [date] (origin-local). Several when the number covers multiple legs. */
    suspend fun search(ident: String, date: LocalDate): List<Flight> {
        if (keys().keyless) return keylessSearch(ident, date)
        val reports = firstAnswer { it(ident, date) }.getOrThrow()
        if (reports.isEmpty() && date !in skylinkDays() && !keys().farAhead) {
            throw FlightException("Flights on that date need a FlightAware or AeroDataBox key.")
        }
        return reports.map { listenIn(reconcile(null, listOf(it))) }
    }

    /** Newest merged state for a known flight. Throws [FlightException] when no provider could answer. */
    suspend fun refresh(flight: Flight): Flight {
        if (keys().keyless) return observe(flight, sighting(flight).getOrThrow(), now())
        // Rolling to the gate: nothing to ask the paid sources until it gets there.
        if (flight.taxiing != null && flight.status.value == FlightStatus.LANDED) {
            listenIn(flight).takeIf { it.taxiing != null }?.let { return it }
        }
        val report = firstAnswer { source ->
            source(flight.ident, flight.localDate).filter { it.origin.iata == flight.origin.iata }.take(1)
        }.getOrThrow().firstOrNull() ?: throw FlightException("No provider has data for ${flight.ident} right now.")
        return expect(listenIn(reconcile(flight, listOf(report))))
    }

    /**
     * Asks one source after the other and stops at the first that knows the flight, so nothing is paid for twice. The next
     * one gets its turn only when the one before is out of calls, fails or has never heard of the flight. When none knows
     * it, a failure is reported as a failure, not as "no such flight".
     */
    private suspend fun firstAnswer(
        sources: Map<Provider, Reports> = schedules,
        ask: suspend (Reports) -> List<Report>
    ): Result<List<Report>> {
        var failed: Result<List<Report>>? = null
        for ((provider, source) in sources) {
            if (restsUntil[provider]?.let { now() < it } == true) continue
            val answer = runCatchingFlight { ask(source) }
            if (!answer.getOrNull().isNullOrEmpty()) return answer
            if (answer.isFailure && failed == null) failed = answer
            // Out of calls: don't knock again on every refresh.
            if ((answer.exceptionOrNull()?.cause as? HttpException)?.code() ==
                429
            ) {
                restsUntil[provider] = now().plus(15, ChronoUnit.MINUTES)
            }
        }
        val resting = sources.keys.any { p -> restsUntil[p]?.let { now() < it } == true }
        return failed ?: if (resting) Result.failure(FlightException(TOO_MANY)) else Result.success(emptyList())
    }

    /**
     * Paid sources can lag behind the real departure and often leave the aircraft type out. The aircraft itself knows both.
     * Only stage and type are taken from it: times stay with the paid source, so no delay comes from an estimate.
     */
    private suspend fun listenIn(reported: Flight): Flight {
        // SkyLink doesn't say what the flight calls itself on the radio, and nothing can be heard without that.
        val flight = if (reported.callsign != null) {
            reported
        } else {
            reported.copy(callsign = usualCallsign(reported.ident))
        }
        val listening = flight.status.value.airborne || mayTaxi(flight, now())
        val heard = (if (listening) sighting(flight).getOrNull() else null)
            ?.takeIf { fitsRoute(flight.origin, flight.destination, it.position) }
        if (heard == null) identify(flight)?.let { return listenIn(it) }
        val current = heard(recognise(flight), heard?.position, now())
        if (heard?.type != null) {
            return current.copy(
                aircraftType = heard.type,
                registration = heard.registration ?: flight.registration,
                icao24 = heard.icao24,
                callsign = heard.callsign ?: flight.callsign
            )
        }
        val id = current.icao24 ?: flight.registration
        if (flight.aircraftType != null || id == null) return current
        return current.copy(aircraftType = typeOf(id))
    }

    /** From the free aircraft list, by address or registration. */
    private suspend fun typeOf(aircraft: String): String? =
        runCatchingFlight { aircraftApi.aircraft(aircraft).response.aircraft.icaoType }.getOrNull()

    /**
     * Many airlines, Ryanair and easyJet for two, use radio callsigns unlike the flight number, so nobody hears the one we
     * expect. AeroDataBox and Aviationstack often know which aircraft it is, and that can be followed by its address. Asked
     * once per flight in the air. One that should have left is asked about too, because the main source can miss the
     * departure, and again every [ASK_AGAIN] while it is late. Null when there is nothing new.
     */
    private suspend fun identify(flight: Flight): Flight? {
        val asked = flight.secondaryAt
        val finders = schedules.filterKeys { it == Provider.AERODATABOX || it == Provider.AVIATIONSTACK }
        val worthIt = if (flight.status.value.airborne) {
            flight.icao24 == null && asked == null
        } else {
            isOverdue(flight, now()) && flight.status.source !in finders && (asked == null || now() >= asked + ASK_AGAIN)
        }
        if (!worthIt || !keys().findsAircraft) return null
        val report = firstAnswer(finders) { source ->
            source(flight.ident, flight.localDate).filter {
                it.origin.iata == flight.origin.iata && (it.icao24 != null || it.status.airborne || it.status.down)
            }
        }.getOrNull()?.firstOrNull()
        val left = report?.takeIf { it.status.airborne || it.status.down }
        // Only what it knows better: that the flight has left, and when.
        val current = if (left == null || flight.status.value.airborne) {
            flight
        } else {
            val departure = StopReport(actual = left.departure.actual)
            val arrival = StopReport(estimated = left.arrival.estimated, actual = left.arrival.actual)
            reconcile(flight, listOf(left.copy(departure = departure, arrival = arrival)))
        }
        return current.copy(
            registration = report?.registration ?: flight.registration,
            icao24 = report?.icao24 ?: flight.icao24,
            // Aviationstack only guesses it.
            callsign = report?.takeIf { it.provider == Provider.AERODATABOX }?.callsign ?: flight.callsign,
            secondaryAt = now()
        )
    }

    /**
     * Which aircraft to expect, asked once per flight from the day before on. Sources rarely know it before departure, but
     * Aviationstack's answer also holds the last flights of that number. What really flies is heard for free later on.
     */
    suspend fun expect(flight: Flight): Flight {
        val today = LocalDate.now(clock)
        val settled = flight.aircraftType != null || flight.expectedAt != null || flight.secondaryAt != null
        if (settled || !keys().findsAircraft || flight.localDate !in today.minusDays(1)..today.plusDays(1)) return flight
        val finders = mapOf<Provider, Reports>(
            Provider.AERODATABOX to ::aeroDataBoxReports,
            Provider.AVIATIONSTACK to ::aviationstackEntries
        )
        val answer = firstAnswer(finders) { source ->
            source(flight.ident, flight.localDate).filter {
                it.origin.iata == flight.origin.iata && (it.icao24 ?: it.registration) != null && it.date <= flight.date
            }
        }
        // No connection or no calls left: try again with the next refresh.
        val found = answer.getOrElse { return flight }.maxByOrNull { it.date }
        val type = (found?.icao24 ?: found?.registration)?.let { typeOf(it) }
        val exact = found?.takeIf { it.date == flight.date }
        return flight.copy(
            aircraftType = type.takeIf { exact != null },
            registration = exact?.registration ?: flight.registration,
            icao24 = exact?.icao24 ?: flight.icao24,
            usualType = type,
            expectedAt = now()
        )
    }

    /** The listed callsign, else the airline's own code and the number: EK1 flies as UAE1. */
    private suspend fun usualCallsign(ident: String): String? =
        runCatchingFlight { adsbdb.route(ident).response.route.callsign }.getOrNull()
            ?: runCatchingFlight {
                val airline = splitIdent(ident).first
                adsbdb.airlines(airline).response.firstNotNullOfOrNull { it.icao }?.let { it + ident.removePrefix(airline) }
            }.getOrNull()

    /**
     * Usual routes for a flight number. Free route lists are often out of date and disagree, so when the aircraft is
     * in the air its position decides; otherwise the user picks. Nobody free can confirm that it operates on [date].
     */
    private suspend fun keylessSearch(ident: String, date: LocalDate): List<Flight> {
        if (date < LocalDate.now(clock).minusDays(1)) throw FlightException("Looking up past flights needs a FlightAware key.")
        val usual = runCatchingFlight { adsbdb.route(ident).response.route }
        val callsign = usual.getOrNull()?.callsign ?: ident
        val other = runCatchingFlight { hexdb.route(callsign).legs() }.getOrNull().orEmpty()
        val routes = other.map { Provider.HEXDB to it } +
            listOfNotNull(usual.getOrNull()).map { Provider.ADSBDB to (it.origin.toAirport() to it.destination.toAirport()) }
        if (routes.isEmpty()) {
            val e = usual.exceptionOrNull()
            if (e == null || (e.cause as? HttpException)?.code() == 404) return emptyList()
            throw e
        }
        val flights = routes.map { (source, ends) ->
            val (from, to) = ends
            reconcile(null, listOf(Report(source, now(), ident, date.toString(), from, to, FlightStatus.SCHEDULED, callsign = callsign)))
        }
        // If the receivers don't answer, the routes alone are still useful.
        val heard = sighting(flights.first()).getOrNull()
        val flying = heard?.takeIf { !it.onGround }?.let { s -> flights.firstOrNull { fitsRoute(it.origin, it.destination, s.position) } }
        // Flights are identified by where they start, so offer one per origin.
        return (flying?.let(::listOf) ?: flights.distinctBy { it.origin.iata }).map { if (heard == null) it else observe(it, heard, now()) }
    }

    /**
     * Where receivers hear this flight: null when nowhere, a failure when a service didn't answer. The aircraft's address
     * helps when the callsign is another one, but only after departure: before that it may still be flying something else.
     */
    private suspend fun sighting(asked: Flight): Result<Sighting?> {
        val flight = recognise(asked)
        val address = flight.icao24?.takeIf { flight.status.value.airborne || flight.status.value == FlightStatus.LANDED }
        if (flight.callsign == null && address == null) return Result.success(null)
        val result = listen { api, first ->
            flight.callsign?.let { first(api.byCallsign(it)) }
                ?: address?.let { first(api.byAddress(it)) }?.takeIf { fitsRoute(flight.origin, flight.destination, it.position) }
        }
        return if (result.getOrNull() != null) result else searchNearby(flight)?.let { Result.success(it) } ?: result
    }

    /** Asks one receiver after the other until one hears something. */
    private suspend fun listen(ask: suspend (AdsbApi, first: (AdsbReply) -> Sighting?) -> Sighting?): Result<Sighting?> {
        var result: Result<Sighting?> = Result.success(null)
        for ((source, api) in receivers) {
            result = runCatchingFlight {
                if (deafUntil[source]?.let { now() < it } == true) throw FlightException(TOO_MANY)
                ask(api) { reply -> reply.all.firstNotNullOfOrNull { it.toSighting(now(), source) } }
            }
            if (result.getOrNull() != null) break
            val refused = (result.exceptionOrNull()?.cause as? HttpException)?.code() == 429
            if (refused) deafUntil[source] = now() + Duration.ofMinutes(1)
        }
        return result
    }

    /**
     * Where the aircraft for this flight is before it flies it. Only from free sources. Null when it isn't known which
     * aircraft that is, or when nobody could be asked.
     */
    suspend fun inbound(flight: Flight): Inbound? {
        if (!hasInbound(flight, now())) return null
        val address = flight.icao24 ?: addressOf(flight.registration ?: return null) ?: return null
        val result = listen { api, first -> first(api.byAddress(address)) }
        val heard = result.getOrElse { return null }
        // Already on our flight; following that is another job.
        if (heard?.callsign != null && heard.callsign == recognise(flight).callsign && !heard.onGround) return null
        val callsign = heard?.callsign?.takeIf { !heard.onGround }
        return inboundOf(flight, heard, callsign?.let { legsOf(it) }.orEmpty(), now())
    }

    private suspend fun addressOf(registration: String): String? = addressBook[registration]
        ?: runCatchingFlight { aircraftApi.aircraft(registration).response.aircraft.address }.getOrNull()?.lowercase()
            ?.also { addressBook[registration] = it }

    /** The usual legs flown under a callsign, asked once each. */
    private suspend fun legsOf(callsign: String): List<Pair<Airport, Airport>> {
        routes[callsign]?.let { return it }
        val answer = runCatchingFlight { hexdb.route(callsign).legs() }
        val missing = (answer.exceptionOrNull()?.cause as? HttpException)?.code() == 404
        if (answer.isSuccess || missing) routes[callsign] = answer.getOrNull().orEmpty()
        return answer.getOrNull().orEmpty()
    }

    /** With the callsign and address it was found under, if [searchNearby] found it. */
    fun recognise(flight: Flight): Flight = found[flight.id]?.let { flight.copy(callsign = it.callsign, icao24 = it.icao24) } ?: flight

    /**
     * Looks among all aircraft around the origin for this one under another callsign, at most once a minute. Only when it
     * should be leaving now, and only if exactly one fits.
     */
    private suspend fun searchNearby(flight: Flight): Sighting? {
        val now = now()
        val due = flight.departure.best ?: return null
        if (flight.callsign == null || flight.id in found) return null
        if (!isAwaited(flight, now) || now > due + SEARCH_FOR) return null
        if (searchedAt[flight.id]?.let { now < it + Duration.ofMinutes(1) } == true) return null
        searchedAt[flight.id] = now
        val lat = flight.origin.lat ?: return null
        val lon = flight.origin.lon ?: return null
        val near = receivers.firstNotNullOfOrNull { (source, api) ->
            runCatchingFlight { api.around(source, lat, lon, SEARCH_NM).all.mapNotNull { it.toSighting(now, source) } }
                .getOrNull()?.ifEmpty { null }
        }.orEmpty().filter { mayBe(flight, it) }
            .sortedBy { distanceKm(flight.origin, Airport("", lat = it.position.lat, lon = it.position.lon)) }
        val unknown = near.mapNotNull { it.callsign }.filter { it !in routes }.take(MAX_LOOKUPS)
        unknown.forEach { legsOf(it) }
        val likely = near.filter { isLikely(flight, it, routes[it.callsign].orEmpty()) }
        // The aircraft a source announced settles it when there are two.
        return (likely.singleOrNull() ?: likely.singleOrNull { it.icao24 == flight.icao24 })?.also { found[flight.id] = it }
    }

    private suspend fun aeroReports(ident: String, date: LocalDate): List<Report> {
        val key = keys().aeroApi.ifBlank { return emptyList() }
        val today = LocalDate.now(clock)
        // Origin-local days span UTC-12 to UTC+14, so query wide and filter below.
        val start = date.utcStart().minus(14, ChronoUnit.HOURS)
        val end = date.utcStart().plus(36, ChronoUnit.HOURS)
        val live = if (date <= today.plusDays(2)) {
            spend(Provider.AEROAPI, COST_FLIGHTS)
            aero.flights(key, ident, start.toString(), end.toString()).flights
                // A diverted flight comes back twice with one id; keep the originally planned leg.
                .sortedByDescending { it.diverted }
                .distinctBy { it.id }
                .mapNotNull { it.toReport(now()) }
                .filter { it.date == date.toString() }
        } else {
            emptyList()
        }
        if (live.isNotEmpty() || date < today) return live.map { it.copy(ident = ident) }.sortedBy { it.departure.scheduled }
        val (airline, number) = splitIdent(ident)
        spend(Provider.AEROAPI, COST_SCHEDULES)
        return aero.schedules(key, start.toString(), end.toString(), airline, number).scheduled
            .mapNotNull { it.toReport(now()) }
            .filter { it.date == date.toString() }
            .distinctBy { it.origin.iata }
            .map { it.copy(ident = ident) }
            .sortedBy { it.departure.scheduled }
    }

    private fun skylinkDays() = LocalDate.now(clock).minusDays(7)..LocalDate.now(clock).plusDays(2)

    private suspend fun skylinkReports(ident: String, date: LocalDate): List<Report> {
        val key = keys().skylink.ifBlank { return emptyList() }
        if (date !in skylinkDays()) return emptyList()
        spend(Provider.SKYLINK, 1)
        val found = try {
            skylinkLock.withLock {
                // The free plan refuses a second call within the same second.
                delay(Duration.between(now(), skylinkFreeAt).toMillis().coerceIn(0, 1100))
                try {
                    skylink.flight(key, ident, date.format(SKYLINK_DATE))
                } finally {
                    skylinkFreeAt = now().plusMillis(1100)
                }
            }
        } catch (e: HttpException) {
            if (e.code() == 404) return emptyList()
            throw e
        }
        return listOfNotNull(found.toReport(now(), ident, date)?.takeIf { it.date == date.toString() })
    }

    // ponytail: no pause between calls, though the free plan allows one a second. A refusal just moves on to the next source.
    private suspend fun aeroDataBoxReports(ident: String, date: LocalDate): List<Report> {
        val key = keys().aeroDataBox.ifBlank { return emptyList() }
        spend(Provider.AERODATABOX, 1)
        val answer = aeroDataBox.flights(key, ident, date.toString())
        // 400 is a day it doesn't reach.
        if (answer.code() == 400 || answer.code() == 404) return emptyList()
        if (!answer.isSuccessful) throw HttpException(answer)
        return answer.body().orEmpty()
            .sortedBy { it.codeshareStatus == "IsCodeshared" }
            .mapNotNull { it.toReport(now(), ident) }
            .filter { it.date == date.toString() }
            .distinctBy { it.origin.iata }
    }

    private suspend fun aviationstackReports(ident: String, date: LocalDate): List<Report> =
        aviationstackEntries(ident, date).filter { it.date == date.toString() }.distinctBy { it.origin.iata }

    /** Also holds the days around [date]. */
    private suspend fun aviationstackEntries(ident: String, date: LocalDate): List<Report> {
        val key = keys().aviationstack.ifBlank { return emptyList() }
        // Without a paid plan it only knows the current day or so.
        if (date !in LocalDate.now(clock).minusDays(1)..LocalDate.now(clock).plusDays(1)) return emptyList()
        spend(Provider.AVIATIONSTACK, 1)
        val icao = splitIdent(ident).first.length == 3
        return aviationstack.flights(key, ident.takeIf { !icao }, ident.takeIf { icao }).data
            // Partner airlines' entries for the same aircraft come along, in any order. Ours first, then the one that operates.
            .sortedBy { if (ident in listOf(it.flight.iata, it.flight.icao)) 0 else 1 }
            .sortedBy { if (it.flight.codeshared == null) 0 else 1 }
            .mapNotNull { it.toReport(now()) }
            .map { it.copy(ident = ident) }
    }

    /**
     * Current position from the free receivers, made to be asked every [POSITION_EVERY], and in the air also from OpenSky.
     * Null when out of coverage.
     */
    suspend fun position(flight: Flight): AircraftPosition? = positionLock.withLock {
        val (askedAt, last) = positions[flight.id] ?: (Instant.EPOCH to null)
        val age = Duration.between(askedAt, now())
        // Less than the pace, so that a timer running early still gets a fresh one.
        if (age < POSITION_EVERY.dividedBy(2)) return last
        val airborne = flight.status.value.airborne
        sighting(flight).getOrNull()?.takeIf { airborne || fitsRoute(flight.origin, flight.destination, it.position) }?.let { heard ->
            positions[flight.id] = now() to heard.position
            addresses[flight.id] = heard.icao24
            return heard.position
        }
        // OpenSky is metered: its answer has to last a while, and after a miss it is left alone for five minutes. The free
        // receivers are still asked every time.
        if (last?.source == Provider.OPENSKY && age < OPENSKY_EVERY) return last
        if (!airborne || openSkyRetryAt[flight.id]?.let { now() < it } == true) return null
        val address = flight.icao24 ?: addresses[flight.id]
        val state = runCatchingFlight {
            val bearer = openSkyBearer()
            if (address != null) {
                spend(Provider.OPENSKY, COST_ONE_STATE)
                openSky.states(bearer, address).states?.firstOrNull()?.toState()
            } else {
                val callsign = flight.callsign ?: return@runCatchingFlight null
                spend(Provider.OPENSKY, COST_ALL_STATES)
                openSky.states(bearer, null).states?.map { it.toState() }?.firstOrNull { it.callsign == callsign }
            }
        }.getOrNull()
        state?.let { addresses[flight.id] = it.icao24 }
        if (state?.position == null) openSkyRetryAt[flight.id] = now().plus(5, ChronoUnit.MINUTES)
        positions[flight.id] = now() to state?.position
        state?.position
    }

    /** Path flown so far: from AeroAPI when [paid] is allowed, else from OpenSky. Non-essential, so it stops at 80% of either budget. */
    suspend fun track(flight: Flight, paid: Boolean): List<AircraftPosition> {
        val bought = if (paid) runCatchingFlight { aeroTrack(flight) }.getOrNull().orEmpty() else emptyList()
        return bought.ifEmpty { runCatchingFlight { openSkyTrack(flight) }.getOrNull().orEmpty() }
    }

    private suspend fun aeroTrack(flight: Flight): List<AircraftPosition> {
        val id = flight.faFlightId ?: return emptyList()
        val key = keys().aeroApi.ifBlank { return emptyList() }
        spend(Provider.AEROAPI, COST_TRACK, essential = false)
        return aero.track(key, id).positions.mapNotNull { it.toPosition() }
    }

    private suspend fun openSkyTrack(flight: Flight): List<AircraftPosition> {
        tracks[flight.id]?.let { (at, cached) -> if (Duration.between(at, now()) < Duration.ofMinutes(5)) return cached }
        // Looking for the aircraft also tells us its address.
        if (flight.icao24 == null && flight.id !in addresses) position(flight)
        val address = flight.icao24 ?: addresses[flight.id] ?: return emptyList()
        spend(Provider.OPENSKY, COST_TRACK_OPENSKY, essential = false)
        val track = openSky.track(openSkyBearer(), address)
        // The aircraft may still be listed under its previous flight.
        val same = track.callsign == null || flight.callsign == null || track.callsign.trim() == flight.callsign
        return (if (same) track.toPositions() else emptyList()).also { tracks[flight.id] = now() to it }
    }

    /**
     * The whole path of a flight that has landed; OpenSky only tells those with a login. Older days cost many credits,
     * so keep the answer. Null when there is none now, and then it isn't asked again for an hour.
     */
    suspend fun flownPath(flight: Flight): List<AircraftPosition>? {
        if (!flight.status.value.down) return null
        val address = flight.icao24 ?: addresses[flight.id] ?: return null
        val start = flight.departure.best ?: return null
        val end = flight.arrival.best ?: return null
        val cost = pastTrackCost(ChronoUnit.DAYS.between(start.truncatedTo(ChronoUnit.DAYS), now().truncatedTo(ChronoUnit.DAYS)))
        if (cost == null || pathRetryAt[flight.id]?.let { now() < it } == true) return null
        return runCatchingFlight {
            val bearer = openSkyBearer() ?: return null
            pathRetryAt[flight.id] = now().plus(1, ChronoUnit.HOURS)
            spend(Provider.OPENSKY, cost, essential = false)
            val track = openSky.track(bearer, address, start.plus(Duration.between(start, end).dividedBy(2)).epochSecond)
            val sameCallsign = track.callsign == null || flight.callsign == null || track.callsign.trim() == flight.callsign
            // Aircraft fly several legs a day, so the path has to touch at least one of the right airports.
            track.toPositions().takeIf { path ->
                path.size > 1 && sameCallsign && (isNear(flight.origin, path.first()) || isNear(flight.destination, path.last()))
            }
        }.getOrNull()
    }

    private fun isNear(airport: Airport, p: AircraftPosition) =
        distanceKm(airport, Airport("", lat = p.lat, lon = p.lon))?.let { it < 100 } == true

    /** Weather at both ends for the time the flight is there, and which aircraft it is. Whatever doesn't answer stays null. */
    suspend fun extras(flight: Flight): Extras = Extras(
        weather(flight.origin, flight.departure.best),
        weather(flight.destination, flight.arrival.best),
        (flight.icao24 ?: flight.registration)?.let { id ->
            runCatchingFlight {
                aircraftApi.aircraft(id).response.aircraft.toAircraft()
            }.getOrNull()?.let { Sourced(it, Provider.ADSBDB, now()) }
        }
    )

    private suspend fun weather(airport: Airport, at: Instant?): Sourced<Weather>? {
        val hour = at?.plus(30, ChronoUnit.MINUTES)?.truncatedTo(ChronoUnit.HOURS)?.toString()?.take(16) ?: return null
        val lat = airport.lat ?: return null
        val lon = airport.lon ?: return null
        // Too far ahead or back is refused by the service, and then there is no forecast to show.
        val weather = runCatchingFlight { openMeteo.hour(lat, lon, hour, hour).hourly.toWeather() }.getOrNull()
        return weather?.let { Sourced(it, Provider.OPEN_METEO, now()) }
    }

    private suspend fun openSkyBearer(): String? {
        val k = keys()
        if (k.openSkyId.isBlank() || k.openSkySecret.isBlank()) return null
        token?.let { (value, expires) -> if (now() < expires) return "Bearer $value" }
        // OpenSky also answers without a login, so a wrong one must not cost the position and the path.
        val fresh = runCatchingFlight { openSky.token(endpoints.openSkyToken, k.openSkyId, k.openSkySecret) }.getOrNull() ?: return null
        token = fresh.value to now().plusSeconds(fresh.seconds - 60)
        return "Bearer ${fresh.value}"
    }

    private suspend fun spend(provider: Provider, cost: Int, essential: Boolean = true) {
        if (!ledger.trySpend(provider, cost, essential)) {
            throw FlightException("${provider.label} budget reached. Showing saved data. You can raise the limit in Settings.")
        }
    }
}

private typealias Reports = suspend (ident: String, date: LocalDate) -> List<Report>

/** Pace at which an aircraft is followed while its flight is on screen. Free; adsb.fi allows one request a second. */
val POSITION_EVERY: Duration = Duration.ofSeconds(1)

/** The same while no free receiver hears it: then both are asked each time, and there is nothing to see move. */
val SEARCH_EVERY: Duration = Duration.ofSeconds(5)

private val OPENSKY_EVERY: Duration = Duration.ofSeconds(30)

private const val TOO_MANY = "Too many requests. Try again in a few minutes."

private val SKYLINK_DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.US)

private inline fun <T> runCatchingFlight(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: FlightException) {
    Result.failure(e)
} catch (e: HttpException) {
    Result.failure(
        FlightException(
            when (e.code()) {
                401, 403 -> "The provider rejected your key. Check it in Settings."
                429 -> TOO_MANY
                else -> "The flight data provider has a problem (${e.code()})."
            },
            e
        )
    )
} catch (e: IOException) {
    Result.failure(FlightException("No connection. Showing saved data.", e))
} catch (e: SerializationException) {
    Result.failure(FlightException("The provider sent data this app doesn't understand.", e))
}
