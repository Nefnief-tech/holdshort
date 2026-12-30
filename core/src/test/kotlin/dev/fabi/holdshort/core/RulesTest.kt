package dev.fabi.holdshort.core

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RulesTest {
    @Test fun `poll interval tightens towards departure`() {
        val expected = mapOf(100L to 24 * 60L, 30L to 360L, 10L to 120L, 3L to 60L, 1L to 20L, 0L to 5L)
        for ((hours, minutes) in expected) {
            assertEquals(mins(minutes), pollInterval(flight(), DEPARTS - Duration.ofHours(hours)), "$hours h before")
        }
    }

    @Test fun `poll interval by stage`() {
        assertEquals(mins(20), pollInterval(flight(FlightStatus.EN_ROUTE), ARRIVES - mins(90)))
        assertEquals(mins(5), pollInterval(flight(FlightStatus.EN_ROUTE), ARRIVES - mins(30)))
        assertEquals(mins(15), pollInterval(flight(FlightStatus.EN_ROUTE), ARRIVES - mins(30), throttled = true))
        assertEquals(mins(15), pollInterval(flight(FlightStatus.LANDED), ARRIVES + mins(10)))
        assertNull(pollInterval(flight(FlightStatus.LANDED), ARRIVES + mins(61)))
        assertNull(pollInterval(flight(FlightStatus.ARRIVED), ARRIVES))
        assertNull(pollInterval(flight(), ARRIVES + Duration.ofHours(25)))
    }

    @Test fun `budget stops extras at 80 percent and everything at 100`() {
        assertTrue(maySpend(79, 1, 100, essential = false))
        assertFalse(maySpend(80, 1, 100, essential = false))
        assertTrue(maySpend(99, 1, 100, essential = true))
        assertFalse(maySpend(100, 1, 100, essential = true))
    }

    @Test fun `gate change is announced exactly once`() {
        val old = flight(departure = StopReport(DEPARTS, gate = "B12"))
        val new = flight(departure = StopReport(DEPARTS, gate = "B14"))
        val (changes, baseline) = detectChanges(Baseline.of(old), new)
        assertEquals(listOf(ChangeKind.GATE), changes.map { it.kind })
        assertEquals("LH1112 departs from gate B14", changes.single().title)
        assertTrue(changes.single().body.startsWith("Was gate B12. At "))
        assertTrue(detectChanges(baseline, new).first.isEmpty())
    }

    @Test fun `creeping delay is announced once it adds up`() {
        fun late(n: Long) = flight(departure = StopReport(DEPARTS, DEPARTS + mins(n)))
        val (none, afterSix) = detectChanges(Baseline.of(flight()), late(6))
        assertTrue(none.isEmpty())
        val (some, _) = detectChanges(afterSix, late(12))
        assertEquals(Change(ChangeKind.DELAY, "LH1112 now departs 14:22", "Was 14:10."), some.single())
    }

    @Test fun `each lifecycle step is announced once`() {
        var known = Baseline.of(flight())
        val titles = listOf(
            FlightStatus.BOARDING,
            FlightStatus.DEPARTED,
            FlightStatus.EN_ROUTE,
            FlightStatus.LANDED,
            FlightStatus.ARRIVED
        ).flatMap { s -> detectChanges(known, flight(s)).also { known = it.second }.first.map { it.title.substringAfter(" ") } }
        assertEquals(listOf("boarding", "departed", "landed in Madrid"), titles)
    }

    @Test fun `on time is not claimed once the time has passed`() {
        fun echo(at: java.time.Instant) = flight(departure = StopReport(DEPARTS, DEPARTS), at = at)
        assertEquals(FlightState.ON_TIME to "On time", echo(NOW).let { stateOf(it, NOW) to deltaText(it, NOW) })
        val soon = DEPARTS + mins(5)
        assertEquals(FlightState.SCHEDULED to null, echo(soon).let { stateOf(it, soon) to deltaText(it, soon) })
        val later = DEPARTS + mins(12)
        val overdue = echo(later)
        assertEquals(FlightState.OVERDUE to null, stateOf(overdue, later) to deltaText(overdue, later))
        assertEquals("Should have left 12 min ago. No departure reported yet.", summary(overdue, later))
        assertEquals("Overdue by 12 min", punctuality(overdue, later).first().value)
        // Old data can't tell.
        assertEquals(FlightState.SCHEDULED, stateOf(echo(NOW), later))
    }

    @Test fun `a late departure with an arrival nobody updated is not on time`() {
        val echo = StopReport(ARRIVES, ARRIVES)
        val f = flight(FlightStatus.EN_ROUTE, StopReport(DEPARTS, actual = DEPARTS + mins(26)), echo, DEPARTS + mins(30))
        val now = DEPARTS + mins(30)
        assertEquals("Left 26 min late", deltaText(f, now))
        assertEquals(listOf("26 min late", "Not updated yet"), punctuality(f, now).map { it.value })
        assertEquals("Actual 14:36, planned 14:10. FlightAware, just now", punctuality(f, now).first().detail)
        val caughtUp =
            flight(FlightStatus.EN_ROUTE, StopReport(DEPARTS, actual = DEPARTS + mins(26)), StopReport(ARRIVES, ARRIVES + mins(4)))
        assertEquals("On time", deltaText(caughtUp, now))
        val punctual = flight(FlightStatus.EN_ROUTE, StopReport(DEPARTS, actual = DEPARTS + mins(3)), echo)
        assertEquals("On time", deltaText(punctual, now))
    }

    @Test fun `time at the destination against home`() {
        fun there(iata: String, home: String) = timeThere(checkNotNull(Airports.find(iata)), java.time.ZoneId.of(home), NOW)
        assertEquals("07:00 there now, 6 h behind home", there("JFK", "Europe/Berlin"))
        assertEquals("17:30 there now, 4 h 30 min ahead of home", there("DEL", "Europe/Berlin"))
        assertEquals(null, there("MAD", "Europe/Berlin"))
        // Only the clock counts, not the name of the zone.
        assertEquals(null, there("FRA", "Europe/Paris"))
    }

    @Test fun `state, delta and summary`() {
        val late = flight(departure = StopReport(DEPARTS, DEPARTS + mins(35), gate = "B12"))
        assertEquals(FlightState.DELAYED, stateOf(late, NOW))
        assertEquals("35 min late", deltaText(late, NOW))
        assertEquals("Departs in 1 h 45 min.", summary(late, NOW))
        assertTrue(isLate("35 min late") && !isLate("12 min early"))
        // The state already says "Boarding"; how long is left is news.
        val boarding = late.copy(status = late.status.copy(value = FlightStatus.BOARDING))
        assertEquals("Departs in 1 h 45 min.", summary(boarding, NOW))
        assertEquals("Boarding now.", summary(boarding, late.departure.best!!))
        assertEquals(FlightState.SCHEDULED, stateOf(flight(), NOW))
        assertEquals(
            "Delayed. Departs Frankfurt am Main gate B12 at 14:45, 35 min late, arrives Madrid at 16:50.",
            spokenJourney(late, NOW)
        )
    }

    @Test fun `stale flight freezes its progress`() {
        val f = flight(FlightStatus.EN_ROUTE, at = DEPARTS + mins(20))
        val soon = progress(f, DEPARTS + mins(30))
        assertTrue(soon > progress(f, DEPARTS + mins(20)))
        assertEquals(Freshness.STALE, freshness(f, DEPARTS + mins(120)))
        assertEquals(progress(f, DEPARTS + mins(20)), progress(f, DEPARTS + mins(120)))
    }

    @Test fun `idents normalize`() {
        assertEquals("LH400", normalizeIdent("lh 0400"))
        assertEquals("U21234", normalizeIdent("U2-1234"))
        assertEquals("DLH400", normalizeIdent("DLH400"))
        assertEquals("RYR26JW", normalizeIdent("ryr26jw"))
        assertEquals("DLH" to "400", splitIdent("DLH400"))
        for (bad in listOf("", "LH", "400", "LH00", "../x1", "LH12345", "RYR00")) assertNull(normalizeIdent(bad), bad)
    }

    @Test fun `the flight in the air leads, then the next one, then the one that landed`() {
        val landed = flight(FlightStatus.ARRIVED)
        val cancelled = flight(FlightStatus.CANCELLED)
        val later = flight().copy(date = "2026-12-29")
        // Times are unknown, but the day says it comes first.
        val next = flight().copy(date = "2026-12-28", departure = Stop())
        val flying = flight(FlightStatus.EN_ROUTE).copy(date = "2026-12-30")
        assertEquals(flying, leadOf(listOf(cancelled, landed, later, next, flying)))
        assertEquals(next, leadOf(listOf(cancelled, landed, later, next)))
        assertEquals(landed, leadOf(listOf(cancelled, landed)))
        assertNull(leadOf(listOf(cancelled)))
    }

    @Test fun `flights in the air stay together, whichever day they left`() {
        val noon = java.time.Instant.parse("2026-12-27T12:00:00Z")
        val lead = flight(FlightStatus.EN_ROUTE).copy(ident = "A1", date = "2026-12-26")
        val flying = flight(FlightStatus.EN_ROUTE).copy(ident = "A2", date = "2026-12-27")
        val landed = flight(FlightStatus.LANDED).copy(ident = "A3", date = "2026-12-26")
        val today = flight().copy(ident = "A4", date = "2026-12-27")
        val next = flight().copy(ident = "A5", date = "2026-12-28")
        fun groups(all: List<Flight>, lead: Flight) = groupsOf(all, lead, noon, java.time.ZoneOffset.UTC)
        assertEquals(
            listOf("Also in the air" to listOf(flying), "Today" to listOf(landed, today), "Tomorrow" to listOf(next)),
            groups(listOf(lead, flying, landed, today, next), lead)
        )
        assertEquals(listOf("Also today" to listOf(landed)), groups(listOf(landed, today), today))
        assertEquals(emptyList(), groups(listOf(today), today))
    }

    @Test fun `history stats and airports`() {
        val s = statsOf(listOf(flight(FlightStatus.ARRIVED), flight(FlightStatus.CANCELLED)))
        assertEquals(1, s.flights)
        assertEquals(160, s.airMinutes)
        assertTrue(s.distanceKm in 1400..1440)
        assertNotNull(Airports.find("KJFK"))
        assertEquals("Paris", Airports.find("CDG")?.city)
    }

    @Test fun `distance as laps around the Earth`() {
        assertEquals("5% of the way around the Earth", lapText(2_004))
        assertEquals("Once around the Earth, 0% of the second time", lapText(40_075))
        assertEquals("2 times around the Earth, 50% of the next", lapText(100_188))
        assertEquals(0.5f, lapOf(100_188), 0.01f)
    }

    @Test fun `great circle crosses the date line without jumping`() {
        val path = greatCircle(Airports.find("NRT")!!, Airports.find("LAX")!!)
        assertTrue(path.zipWithNext().all { (a, b) -> kotlin.math.abs(a.second - b.second) < 10 })
        assertEquals(Airports.find("LAX")!!.lon!! + 360, path.last().second, 0.01)
    }
}
