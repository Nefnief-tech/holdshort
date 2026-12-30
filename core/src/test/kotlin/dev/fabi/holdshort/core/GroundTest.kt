package dev.fabi.holdshort.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroundTest {
    private fun at(airport: String, knots: Int, feet: Int = 0) = checkNotNull(Airports.find(airport)).let {
        AircraftPosition(it.lat!!, it.lon!!, feet, knots, 90.0, DEPARTS, Provider.ADSB_LOL)
    }

    private val boarding = flight(FlightStatus.BOARDING)
    private val rolling = heard(boarding, at("FRA", 15), DEPARTS)

    @Test fun `rolling at the origin is taxiing, standing at the gate is not`() {
        assertEquals(FlightState.TAXIING, stateOf(rolling, NOW))
        assertEquals("On the way to the runway.", summary(rolling, DEPARTS))
        assertEquals(0f, progress(rolling, DEPARTS))
        assertEquals(FlightState.BOARDING, stateOf(heard(boarding, at("FRA", 0), DEPARTS), NOW))
        // Somewhere else it is still another flight.
        assertNull(heard(boarding, at("MUC", 15), DEPARTS).taxiing)
        // Nothing to interrupt anybody for.
        assertTrue(detectChanges(Baseline.of(boarding), rolling).first.isEmpty())
    }

    @Test fun `the queue for the runway and a short silence still count`() {
        assertNotNull(heard(rolling, at("FRA", 0), DEPARTS + mins(3)).taxiing)
        assertNotNull(heard(rolling, null, DEPARTS + mins(9)).taxiing)
        assertNull(heard(rolling, null, DEPARTS + mins(11)).taxiing)
        // The paid source doesn't know about it.
        assertNotNull(reconcile(rolling, listOf(report())).taxiing)
    }

    @Test fun `rolling is written down once a minute, not every second`() {
        assertEquals(rolling, heard(rolling, at("FRA", 12), DEPARTS.plusSeconds(5)))
        assertEquals(DEPARTS + mins(1), heard(rolling, at("FRA", 12), DEPARTS + mins(1)).taxiing?.fetchedAt)
    }

    @Test fun `a ticket holds only what is known, and no way for a flight that never left`() {
        val flown = ticketFacts(flight(FlightStatus.ARRIVED).copy(registration = "D-AIUA"), metric = true).toMap()
        assertEquals("D-AIUA", flown["Registration"])
        assertTrue("Distance" in flown && "Time" in flown, "$flown")
        val cancelled = ticketFacts(flight(FlightStatus.CANCELLED), metric = true).toMap()
        assertTrue("Distance" !in cancelled && "Time" !in cancelled && "Registration" !in cancelled, "$cancelled")
        assertEquals("621 mi", distanceText(1000, metric = false))
    }

    @Test fun `the sky follows the aircraft and stays as it was on landing`() {
        val f = flight(FlightStatus.SCHEDULED)
        fun sun(a: Airport, t: java.time.Instant) = sunElevation(a.lat!!, a.lon!!, t)
        val early = DEPARTS - mins(300)
        assertEquals(sun(f.origin, early), sunAround(f, early))
        val landed = flight(FlightStatus.ARRIVED)
        assertEquals(sun(f.destination, landed.arrival.best!!), sunAround(landed, ARRIVES + mins(3000)))
        val half = DEPARTS + java.time.Duration.between(DEPARTS, ARRIVES).dividedBy(2)
        val over = sunAround(flight(FlightStatus.EN_ROUTE).copy(fetchedAt = half), half)!!
        val (low, high) = listOf(sun(f.origin, half), sun(f.destination, half)).sorted()
        assertTrue(over in low - 1..high + 1, "$over")
        assertNull(sunAround(f.copy(origin = f.origin.copy(lat = null)), early))
    }

    @Test fun `gliding turns the short way, over north and the date line too`() {
        val a = AircraftPosition(10.0, 179.0, 0, 0, 350.0, DEPARTS, Provider.ADSB_LOL)
        val b = a.copy(lat = 12.0, lon = -179.0, heading = 10.0)
        val half = between(a, b, 0.5)
        assertEquals(listOf(11.0, 0.0), listOf(half.lat, half.heading))
        assertEquals(180.0, kotlin.math.abs(half.lon))
        assertEquals(b, between(a, b, 1.0))
    }

    @Test fun `the globe shows each route once and turns to the middle of them`() {
        val there = flight(FlightStatus.ARRIVED)
        val back = there.copy(ident = "IB1", date = "2026-12-28", origin = there.destination, destination = there.origin)
        assertEquals(listOf("IB1"), routesOf(listOf(there, back, flight(FlightStatus.CANCELLED))).map { it.ident })
        val (middle, reach) = middleOf(listOf(there.origin, there.destination))!!
        assertTrue(middle.lat!! in 44.0..47.0 && middle.lon!! in 0.0..5.0, "$middle")
        assertEquals(6.4, reach, 0.3)
        assertNull(middleOf(emptyList()))
    }

    @Test fun `from gate to gate`() {
        val flying = heard(rolling, at("FRA", 160, 900), DEPARTS + mins(12))
        assertEquals(FlightState.IN_AIR, stateOf(flying, NOW))
        val fast = heard(flying, at("MAD", 110), ARRIVES)
        assertEquals(FlightState.LANDED, stateOf(fast, NOW))
        val inbound = heard(fast, at("MAD", 18), ARRIVES + mins(1))
        assertEquals(FlightState.TAXIING, stateOf(inbound, NOW))
        assertEquals("Landed in Madrid. On the way to the gate.", summary(inbound, ARRIVES))
        assertEquals(FlightState.LANDED, stateOf(heard(inbound, at("MAD", 0), ARRIVES + mins(8)), NOW))
        assertEquals(FlightState.LANDED, stateOf(heard(inbound, null, ARRIVES + mins(8)), NOW))
    }

    @Test fun `a source that says departed at pushback does not put it in the air`() {
        val pushed = heard(flight(FlightStatus.DEPARTED), at("FRA", 12), DEPARTS)
        assertEquals(FlightState.TAXIING, stateOf(pushed, NOW))
        assertEquals("Taxiing to the runway", liveView(pushed, DEPARTS).title)
        assertNull(estimatedPosition(pushed, DEPARTS + mins(5)))
    }

    @Test fun `the page follows the flight, and rolling out is not yet flying`() {
        assertEquals(Phase.BEFORE, phaseOf(boarding))
        assertEquals(Phase.BEFORE, phaseOf(heard(flight(FlightStatus.DEPARTED), at("FRA", 12), DEPARTS)))
        assertEquals(Phase.FLYING, phaseOf(flight(FlightStatus.EN_ROUTE)))
        assertEquals(Phase.FLYING, phaseOf(flight(FlightStatus.DIVERTED)))
        assertEquals(Phase.AFTER, phaseOf(flight(FlightStatus.LANDED)))
        assertEquals(Phase.BEFORE, phaseOf(flight(FlightStatus.CANCELLED)))
    }

    @Test fun `followed from an hour before departure until the gate`() {
        assertFalse(canFollow(boarding, DEPARTS - mins(61)))
        assertTrue(canFollow(boarding, DEPARTS - mins(59)))
        assertTrue(canFollow(flight(FlightStatus.LANDED), ARRIVES + mins(5)))
        assertFalse(canFollow(flight(FlightStatus.LANDED), ARRIVES + mins(31)))
        assertFalse(canFollow(flight(FlightStatus.ARRIVED), ARRIVES))
    }

    @Test fun `live says where it is rolling to`() {
        val out = liveView(rolling, DEPARTS - mins(2))
        assertEquals("Taxiing to the runway" to "Taxiing", out.title to out.chip)
        assertNull(out.until)
        assertTrue(out.progress < LIVE_HOLD)
    }
}
