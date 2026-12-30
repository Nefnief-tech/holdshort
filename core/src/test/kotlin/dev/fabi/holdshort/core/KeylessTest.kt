package dev.fabi.holdshort.core

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeylessTest {
    private val waiting = reconcile(
        null,
        listOf(report(departure = StopReport(), arrival = StopReport()).copy(provider = Provider.ADSBDB, callsign = "DLH1112"))
    )

    private fun seen(lat: Double, lon: Double, ground: Boolean = false, at: Instant = NOW) = Sighting(
        AircraftPosition(lat, lon, if (ground) 0 else 36_000, if (ground) 10 else 430, 225.0, at, Provider.ADSB_LOL),
        ground,
        "3c66a1"
    )

    private val flying = observe(waiting, seen(45.9, 2.9), NOW)

    @Test fun `an airborne aircraft gives estimated times but no delay`() {
        assertEquals(FlightState.IN_AIR, stateOf(flying, NOW))
        val left = Duration.between(NOW, flying.arrival.best).toMinutes()
        assertTrue(left in 60..90, "$left min for about 800 km")
        assertNull(deltaText(flying, NOW))
        assertNull(flying.arrival.actual)
    }

    @Test fun `estimated departure does not wander, and shifting estimates don't alert`() {
        val later = observe(flying, seen(43.0, 0.0), NOW + mins(60))
        assertEquals(flying.departure.best, later.departure.best)
        assertTrue(Duration.between(flying.arrival.best, later.arrival.best).abs() > mins(10))
        assertTrue(detectChanges(Baseline.of(flying), later).first.isEmpty())
    }

    @Test fun `takeoff and landing each alert once`() {
        val (up, known) = detectChanges(Baseline.of(waiting), flying)
        assertEquals(listOf("LH1112 departed"), up.map { it.title })
        val down = observe(flying, seen(40.49, -3.57, ground = true, at = NOW + mins(80)), NOW + mins(80))
        assertEquals(FlightStatus.LANDED, down.status.value)
        assertEquals(listOf("LH1112 landed in Madrid"), detectChanges(known, down).first.map { it.title })
        assertEquals(down.arrival, observe(down, seen(40.49, -3.57, ground = true), NOW + mins(90)).arrival)
    }

    @Test fun `another day or another route is not this flight`() {
        val tomorrow = waiting.copy(date = "2026-12-28")
        assertEquals(FlightStatus.SCHEDULED, observe(tomorrow, seen(45.9, 2.9), NOW).status.value)
        assertEquals(FlightStatus.SCHEDULED, observe(waiting, seen(35.0, 139.0), NOW).status.value)
        assertEquals(FlightStatus.SCHEDULED, observe(waiting, seen(50.03, 8.56, ground = true), NOW).status.value)
    }

    @Test fun `lost signal goes stale, then counts as landed well after the estimate`() {
        val lost = observe(flying, null, NOW + mins(50))
        assertEquals(FlightStatus.EN_ROUTE, lost.status.value)
        assertEquals(Freshness.STALE, freshness(lost, NOW + mins(50)))
        assertEquals(FlightStatus.LANDED, observe(flying, null, flying.arrival.best!! + mins(31)).status.value)
    }

    @Test fun `waiting flights are polled on their day only, then retire`() {
        val tomorrow = waiting.copy(date = "2026-12-28")
        assertEquals(mins(15), pollInterval(waiting, NOW))
        assertEquals(mins(11 * 60 + 1), pollInterval(tomorrow, NOW))
        assertNotNull(pollInterval(waiting, NOW + Duration.ofHours(30)))
        assertTrue(isPast(waiting, NOW + Duration.ofHours(40)))
    }

    @Test fun `estimated position sits on the route and points at the destination`() {
        val p = assertNotNull(estimatedPosition(flying, NOW))
        assertTrue(p.lat in 40.5..50.0 && p.lon in -3.6..8.6, "$p")
        assertTrue(p.heading!! in 200.0..250.0, "${p.heading}")
        assertNull(estimatedPosition(waiting, NOW))
    }
}
