package dev.fabi.holdshort.data

import dev.fabi.holdshort.core.AircraftPosition
import dev.fabi.holdshort.core.Baseline
import dev.fabi.holdshort.core.Change
import dev.fabi.holdshort.core.ChangeKind
import dev.fabi.holdshort.core.Extras
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.FlightException
import dev.fabi.holdshort.core.FlightSource
import dev.fabi.holdshort.core.FlightStatus
import dev.fabi.holdshort.core.Inbound
import dev.fabi.holdshort.core.WireJson
import dev.fabi.holdshort.core.connectionFrom
import dev.fabi.holdshort.core.connectionNews
import dev.fabi.holdshort.core.connectionTo
import dev.fabi.holdshort.core.detectChanges
import dev.fabi.holdshort.core.heard
import dev.fabi.holdshort.core.isAwaited
import dev.fabi.holdshort.core.pollInterval
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val MIN_REFRESH_GAP: Duration = Duration.ofMinutes(1)

/** Pause between listening for a flight that should be leaving. */
private val LISTEN_AGAIN: Duration = Duration.ofMinutes(3)

/** From when on a flight is listened for, as in [isAwaited]. */
private val LISTEN_FROM: Duration = Duration.ofMinutes(15)

@Singleton
class FlightRepository @Inject constructor(
    private val dao: FlightDao,
    private val source: FlightSource,
    private val ledger: UsageLedger,
    private val clock: Clock,
    @Named("paths") private val paths: File
) {
    private val refreshLock = Mutex()

    @Volatile private var latest = emptyList<Flight>()
    val flights: Flow<List<Flight>> = dao.observeAll().map { rows ->
        rows.map { it.flight }.sortedBy { it.departure.best ?: Instant.MAX }
    }.onEach { latest = it }

    /** What the list last showed, so that a flight opened from it is there at once instead of after a blank page. */
    fun lastSeen(id: String): Flight? = latest.find { it.id == id }

    fun observe(id: String): Flow<Flight?> = dao.observe(id).map { it?.flight }

    suspend fun search(ident: String, date: LocalDate) = source.search(ident, date)

    suspend fun add(flight: Flight) {
        if (dao.get(flight.id) == null) dao.put(rowOf(flight, Baseline.of(flight), clock.millis()))
    }

    /** Finds out which aircraft to expect, so a new flight doesn't have to wait for its next refresh. */
    suspend fun expect(id: String) = refreshLock.withLock {
        val row = dao.get(id) ?: return@withLock
        val fresh = source.expect(row.flight)
        if (fresh != row.flight) dao.update(id, WireJson.encodeToString(fresh), WireJson.encodeToString(row.known), row.attemptedAt)
    }

    suspend fun delete(id: String) {
        dao.delete(id)
        withContext(Dispatchers.IO) { pathFile(id).delete() }
    }

    suspend fun deleteAll() {
        dao.deleteAll()
        withContext(Dispatchers.IO) { paths.deleteRecursively() }
    }

    suspend fun position(flight: Flight): AircraftPosition? = source.position(flight)

    suspend fun track(flight: Flight, paid: Boolean): List<AircraftPosition> = source.track(flight, paid)

    /** The path of a landed flight. It never changes and is expensive, so it is fetched once and stays on the phone. */
    suspend fun flownPath(flight: Flight): List<AircraftPosition> = withContext(Dispatchers.IO) {
        val file = pathFile(flight.id)
        // A file cut short by a crash doesn't parse and is fetched again.
        runCatching { WireJson.decodeFromString<List<AircraftPosition>>(file.readText()) }.getOrNull()
            ?: source.flownPath(flight)?.also {
                paths.mkdirs()
                file.writeText(WireJson.encodeToString(it))
            }.orEmpty()
    }

    private fun pathFile(id: String) = File(paths, "$id.json")

    suspend fun inbound(flight: Flight): Inbound? = source.inbound(flight)

    suspend fun extras(flight: Flight): Extras = source.extras(flight)

    /** Fetches one flight and passes anything worth announcing to [announce]. Throws [FlightException] on failure. */
    suspend fun refresh(id: String, announce: (Flight, List<Change>) -> Unit) = refreshLock.withLock {
        val row = dao.get(id) ?: return@withLock
        val now = clock.instant()
        // Impatient pulls shouldn't cost money: one try per minute per flight.
        if (Duration.between(Instant.ofEpochMilli(row.attemptedAt), now) < MIN_REFRESH_GAP) return@withLock
        dao.markAttempt(id, now.toEpochMilli())
        val fresh = source.refresh(row.flight)
        store(row, fresh, now.toEpochMilli(), announce)
    }

    /** Refreshes every flight that is due; failures wait for the next round. */
    suspend fun refreshDue(announce: (Flight, List<Change>) -> Unit) {
        val throttled = ledger.throttled()
        for (row in dao.all()) {
            val due = dueAt(row, throttled) ?: continue
            if (due > clock.instant().plusSeconds(30)) {
                // Not yet time to ask a source, but the aircraft itself can be heard for free.
                if (isAwaited(row.flight, clock.instant())) heard(row.id, source.position(row.flight), announce)
            } else {
                try {
                    refresh(row.id, announce)
                } catch (_: FlightException) {
                    // attemptedAt is already stored, so this flight backs off by one interval.
                }
            }
        }
    }

    /** Wait until the next flight is due, or null when nothing needs polling. */
    suspend fun nextDelay(): Duration? {
        val throttled = ledger.throttled()
        val now = clock.instant()
        val rows = dao.all()
        val next = rows.mapNotNull { dueAt(it, throttled) }.minOrNull() ?: return null
        val wait = maxOf(Duration.between(now, next), MIN_REFRESH_GAP)
        return if (rows.any { isAwaited(it.flight, now) }) minOf(wait, LISTEN_AGAIN) else wait
    }

    /**
     * When to listen for the next departure even if the phone sleeps, or null without one. A little after the refresh that
     * is due then: if that one runs, it moves this on.
     */
    suspend fun nextWake(): Instant? {
        val now = clock.instant()
        val flights = dao.all().map { it.flight }
        if (flights.any { isAwaited(it, now) }) return now + LISTEN_AGAIN + MIN_REFRESH_GAP
        return flights.filter { it.status.value < FlightStatus.DEPARTED }
            .mapNotNull { it.departure.best?.minus(LISTEN_FROM) }.filter { it > now }.minOrNull()
    }

    /**
     * Keeps what a position tells about takeoff, landing and taxiing. It was free, so the next paid look stays when it was.
     * True when it told something new.
     */
    suspend fun heard(id: String, at: AircraftPosition?, announce: (Flight, List<Change>) -> Unit): Boolean = refreshLock.withLock {
        val row = dao.get(id) ?: return@withLock false
        val fresh = heard(if (at == null) row.flight else source.recognise(row.flight), at, clock.instant())
        if (fresh == row.flight) return@withLock false
        store(row, fresh, row.attemptedAt, announce)
    }

    /** False when the flight was deleted meanwhile. */
    private suspend fun store(row: FlightRow, fresh: Flight, attemptedAt: Long, announce: (Flight, List<Change>) -> Unit): Boolean {
        val (changes, baseline) = detectChanges(row.known, fresh)
        val others = dao.all().filter { it.id != fresh.id }
        val flights = others.map { it.flight } + fresh
        val onward = connectionFrom(fresh, flights)?.let { connectionNews(baseline.layover, it) }
        // Store first: after a crash a missed alert beats the same alert on every retry.
        val known = baseline.copy(layover = onward?.second)
        if (dao.update(fresh.id, WireJson.encodeToString(fresh), WireJson.encodeToString(known), attemptedAt) == 0) return false

        // This flight can also be the one to catch. What was told is kept with the flight before it.
        val inward = connectionTo(fresh, flights)?.let { c ->
            val before = others.first { it.id == c.from.id }
            val (news, layover) = connectionNews(before.known.layover, c)
            if (layover != before.known.layover) {
                dao.update(before.id, before.snapshot, WireJson.encodeToString(before.known.copy(layover = layover)), before.attemptedAt)
            }
            news
        }
        // Only a change of status, such as a cancellation, matters more.
        val (status, rest) = changes.partition { it.kind == ChangeKind.STATUS }
        val all = status + listOfNotNull(onward?.first, inward) + rest
        if (all.isNotEmpty()) announce(fresh, all)
        return true
    }

    private fun dueAt(row: FlightRow, throttled: Boolean): Instant? {
        val interval = pollInterval(row.flight, clock.instant(), throttled) ?: return null
        return Instant.ofEpochMilli(row.attemptedAt) + interval
    }
}
