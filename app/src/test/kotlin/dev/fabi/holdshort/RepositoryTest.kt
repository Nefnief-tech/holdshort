package dev.fabi.holdshort

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.fabi.holdshort.core.AircraftPosition
import dev.fabi.holdshort.core.Airports
import dev.fabi.holdshort.core.ApiKeys
import dev.fabi.holdshort.core.Baseline
import dev.fabi.holdshort.core.Change
import dev.fabi.holdshort.core.ChangeKind
import dev.fabi.holdshort.core.Endpoints
import dev.fabi.holdshort.core.FlightException
import dev.fabi.holdshort.core.FlightSource
import dev.fabi.holdshort.core.Provider
import dev.fabi.holdshort.core.Sourced
import dev.fabi.holdshort.core.Stop
import dev.fabi.holdshort.core.WireJson
import dev.fabi.holdshort.data.AppDatabase
import dev.fabi.holdshort.data.FlightRepository
import dev.fabi.holdshort.data.SettingsStore
import dev.fabi.holdshort.data.UsageLedger
import dev.fabi.holdshort.data.rowOf
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class TestClock(var now: Instant) : Clock() {
    override fun instant() = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId) = this
}

/** Real database, ledger and HTTP client against a fake FlightAware. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class RepositoryTest {
    private val clock = TestClock(Instant.parse("2026-12-27T08:00:00Z"))
    private val server = MockWebServer()
    private lateinit var db: AppDatabase
    private lateinit var ledger: UsageLedger
    private lateinit var settings: SettingsStore
    private val paths = File(ApplicationProvider.getApplicationContext<Context>().filesDir, "paths")
    private lateinit var repository: FlightRepository
    private val announced = mutableListOf<Change>()

    private fun answer(gate: String, lands: String = "15:50") = server.enqueue(
        MockResponse(
            body = """{"flights":[{"ident":"DLH1112","ident_iata":"LH1112","fa_flight_id":"x","status":"Scheduled",
            "origin":{"code_iata":"FRA"},"destination":{"code_iata":"MAD"},"gate_origin":"$gate",
            "scheduled_out":"2026-12-27T13:10:00Z","scheduled_in":"2026-12-27T15:50:00Z","estimated_in":"2026-12-27T$lands:00Z"}]}"""
        )
    )

    @Before fun setUp() = runBlocking {
        server.start()
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        settings = SettingsStore(ApplicationProvider.getApplicationContext())
        settings.save(settings.current().copy(keys = ApiKeys(aeroApi = "k"), aeroBudget = 1))
        ledger = UsageLedger(db.flights(), settings, clock)
        // Nothing answers there, so no test asks the real free services.
        val none = "http://localhost:1/"
        val endpoints = Endpoints(
            aeroApi = server.url("/").toString(),
            adsbdb = none,
            adsbLol = none,
            adsbFi = none,
            hexdb = none
        )
        val source = FlightSource(OkHttpClient(), { settings.current().keys }, ledger, clock, endpoints)
        repository = FlightRepository(db.flights(), source, ledger, clock, paths)
        answer("B12")
        repository.add(repository.search("LH1112", LocalDate.parse("2026-12-27")).single())
    }

    @After fun tearDown() {
        db.close()
        server.close()
    }

    private suspend fun poll() = repository.refreshDue { _, changes -> announced += changes }

    @Test fun `a gate change alerts exactly once and keeps polling on schedule`() = runBlocking {
        poll()
        assertEquals(1, server.requestCount, "nothing is due right after adding")
        clock.now += Duration.ofHours(1)
        answer("B14")
        poll()
        clock.now += Duration.ofHours(1)
        answer("B14")
        poll()
        assertEquals(listOf(ChangeKind.GATE), announced.map { it.kind })
        assertEquals(3, server.requestCount)
        assertEquals(Duration.ofHours(1), repository.nextDelay())
        assertEquals(15, ledger.observe().first()[Provider.AEROAPI])
    }

    @Test fun `a delay that endangers the next flight alerts once`() = runBlocking {
        val first = repository.flights.first().single()
        val leaves = Sourced(Instant.parse("2026-12-27T17:15:00Z"), Provider.AEROAPI, clock.now)
        val lisbon = checkNotNull(Airports.find("LIS"))
        val next = first.copy(
            ident = "IB3100",
            origin = first.destination,
            destination = lisbon,
            departure = Stop(scheduled = leaves),
            arrival = Stop()
        )
        // Only the first flight is looked up here.
        db.flights().put(rowOf(next, Baseline.of(next), (clock.now + Duration.ofHours(9)).toEpochMilli()))
        repeat(2) {
            clock.now += Duration.ofHours(1)
            answer("B12", lands = "16:35")
            poll()
        }
        assertEquals(listOf(ChangeKind.CONNECTION, ChangeKind.DELAY), announced.map { it.kind })
        assertEquals("LH1112 leaves only 40 min to catch IB3100", announced.first().title)
    }

    @Test fun `around departure it listens often and wakes the phone`() = runBlocking {
        val departs = Instant.parse("2026-12-27T13:10:00Z")
        assertEquals(departs - Duration.ofMinutes(15), repository.nextWake())
        clock.now = departs - Duration.ofMinutes(10)
        answer("B12")
        poll()
        assertEquals(Duration.ofMinutes(3), repository.nextDelay())
        assertEquals(clock.now + Duration.ofMinutes(4), repository.nextWake())
    }

    @Test fun `failure keeps saved data and backs off`() = runBlocking {
        clock.now += Duration.ofHours(1)
        server.enqueue(MockResponse(code = 500))
        poll()
        poll()
        assertEquals(2, server.requestCount)
        assertEquals("B12", repository.flights.first().single().departure.gate?.value)
    }

    @Test fun `spent budget blocks requests`() = runBlocking {
        db.flights().spendIf(Provider.AEROAPI.name, "2026-12", 994) { true }
        clock.now += Duration.ofHours(1)
        assertFailsWith<FlightException> { repository.refresh(repository.flights.first().single().id) { _, _ -> } }
        assertEquals(1, server.requestCount)
        assertEquals(Duration.ofHours(3), repository.nextDelay())
    }

    @Test fun `delete removes everything there is to poll, and the stored paths`() = runBlocking {
        val flight = repository.flights.first().single()
        val point = AircraftPosition(50.0, 8.5, 1000, null, 200.0, clock.now, Provider.OPENSKY)
        assertEquals(emptyList(), repository.flownPath(flight))
        paths.mkdirs()
        File(paths, "${flight.id}.json").writeText(WireJson.encodeToString(listOf(point)))
        assertEquals(listOf(point), repository.flownPath(flight))
        repository.deleteAll()
        assertEquals(emptyList(), repository.flownPath(flight))
        assertNull(repository.nextDelay())
    }
}
