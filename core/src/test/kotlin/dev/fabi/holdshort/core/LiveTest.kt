package dev.fabi.holdshort.core

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTest {
    private val late = flight(departure = StopReport(DEPARTS, DEPARTS + mins(35), gate = "B12", terminal = "1"))
    private val flying = flight(FlightStatus.EN_ROUTE, StopReport(DEPARTS, actual = DEPARTS), StopReport(ARRIVES, ARRIVES), at = DEPARTS)

    private fun shown(f: Flight, now: java.time.Instant, hidden: Set<String> = emptySet()) = liveOf(listOf(f), hidden, now)

    @Test fun `it starts three hours before departure and ends after landing`() {
        val f = flight()
        assertNull(shown(f, DEPARTS - mins(181)))
        assertEquals(mins(1), nextLive(listOf(f), emptySet(), DEPARTS - mins(181)))
        assertEquals(f, shown(f, DEPARTS - mins(180)))
        assertEquals(mins(10), nextLive(listOf(f), emptySet(), DEPARTS))
        val landed = flight(FlightStatus.LANDED, arrival = StopReport(ARRIVES, actual = ARRIVES))
        assertEquals(landed, shown(landed, ARRIVES + mins(30)))
        assertNull(shown(landed, ARRIVES + mins(31)))
        assertNull(nextLive(listOf(landed), emptySet(), ARRIVES + mins(31)))
        // A phone in flight mode hears nothing about the landing.
        assertNull(shown(flying, ARRIVES + Duration.ofHours(3)))
        assertNull(shown(flight(FlightStatus.CANCELLED), DEPARTS))
        assertNull(shown(f, DEPARTS, setOf(f.id)))
    }

    @Test fun `the sign shows the next place to go`() {
        val gates = StopReport(DEPARTS, gate = "B12") to StopReport(ARRIVES, gate = "A4", baggage = "Belt 14")
        fun sign(status: FlightStatus) = signOf(flight(status, gates.first, gates.second))?.let { it.label to it.value }
        assertEquals("Gate" to "B12", sign(FlightStatus.BOARDING))
        assertEquals("Arrival gate" to "A4", sign(FlightStatus.EN_ROUTE))
        assertEquals("Baggage belt" to "14", sign(FlightStatus.LANDED))
        assertNull(sign(FlightStatus.CANCELLED))
        assertNull(signOf(flight()))
        // In the air the gate is the one at the other end, and says so.
        assertEquals(
            FlightStatus.EN_ROUTE.let {
                flight(it, gates.first, gates.second)
            }.run { "${destination.iata} ${arrival.gate?.value}" },
            signOf(flight(FlightStatus.EN_ROUTE, gates.first, gates.second))?.text
        )
        assertEquals("7", beltNumber("7"))
    }

    @Test fun `it says what matters at each stage`() {
        val before = liveView(late, NOW)
        assertEquals("LH1112", before.header)
        assertEquals("Departs 14:45 from gate B12", before.title)
        assertEquals("To Madrid · 35 min late · Terminal 1", before.text)
        assertEquals("B12" to DEPARTS + mins(35), before.chip to before.until)

        val boarding = liveView(flight(FlightStatus.BOARDING, StopReport(DEPARTS, gate = "B12")), NOW)
        assertEquals("Boarding at gate B12" to "To Madrid · Departs 14:10", boarding.title to boarding.text)

        val up = liveView(flying, DEPARTS + mins(10))
        assertEquals("Lands in Madrid at 16:50" to "On time", up.title to up.text)
        assertEquals(null to ARRIVES, up.chip to up.until)

        val down = liveView(flight(FlightStatus.LANDED, arrival = StopReport(ARRIVES, actual = ARRIVES, baggage = "Belt 14")), ARRIVES)
        assertEquals("Landed in Madrid" to "Baggage at Belt 14 · On time", down.title to down.text)
        assertEquals(LIVE_LENGTH to null, down.progress to down.until)
    }

    @Test fun `the plane waits at the line until departure and moves on without a connection`() {
        assertTrue(liveView(late, NOW).progress < liveView(late, DEPARTS).progress)
        val overdue = liveView(late, DEPARTS + mins(90))
        assertTrue(overdue.progress < LIVE_HOLD)
        assertEquals("Waiting to depart" to null, overdue.title to overdue.until)

        val offline = liveView(flying, DEPARTS + mins(120))
        assertTrue(offline.progress in LIVE_HOLD + 600..LIVE_LENGTH)
        assertTrue("Last update 2 h ago" in offline.text)
        assertEquals("Due in Madrid any moment" to null, liveView(flying, ARRIVES + mins(5)).let { it.title to it.until })
    }
}
