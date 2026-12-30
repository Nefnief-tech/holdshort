package dev.fabi.holdshort.core

import java.time.Duration
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GlanceTest {
    private val flying = flight(FlightStatus.EN_ROUTE, StopReport(DEPARTS, actual = DEPARTS), StopReport(ARRIVES, ARRIVES), at = DEPARTS)

    @Test fun `the moment is the next thing to happen`() {
        assertEquals("Leaves FRA" to DEPARTS, momentOf(flight()).let { it.label to it.time })
        assertEquals("Lands in Madrid" to ARRIVES, momentOf(flying).let { it.label to it.time })
        assertEquals("Landed in Madrid", momentOf(flight(FlightStatus.LANDED)).label)
        assertEquals("To Madrid", momentOf(flight(FlightStatus.CANCELLED)).label)
    }

    @Test fun `old data says so before anything else`() {
        assertEquals("On time", glance(flying, DEPARTS))
        assertEquals("Last update 2 h ago", glance(flying, DEPARTS + Duration.ofHours(2)))
        assertEquals("2 h old", briefGlance(flying, DEPARTS + Duration.ofHours(2)))
        assertEquals("Cancelled", briefGlance(flight(FlightStatus.CANCELLED), NOW))
        assertEquals("Contact your airline to rebook.", glance(flight(FlightStatus.CANCELLED), NOW))
        val late = flight(departure = StopReport(DEPARTS, DEPARTS + mins(35)))
        assertEquals("35 min late", glance(late, NOW))
    }

    @Test fun `past flights leave and nothing is redrawn without flights`() {
        val landed = flight(FlightStatus.LANDED, arrival = StopReport(ARRIVES, actual = ARRIVES))
        assertEquals(listOf(landed), widgetFlights(listOf(landed), ARRIVES + mins(59), ZoneOffset.UTC))
        assertEquals(emptyList(), widgetFlights(listOf(landed), ARRIVES + mins(61), ZoneOffset.UTC))
        assertNull(nextGlance(listOf(landed), ARRIVES + mins(61)))
        assertNull(nextGlance(emptyList(), NOW))
        assertEquals(mins(10), nextGlance(listOf(flying), DEPARTS + mins(20)))
        assertEquals(mins(60), nextGlance(listOf(flight()), DEPARTS - Duration.ofHours(30)))
    }
}
