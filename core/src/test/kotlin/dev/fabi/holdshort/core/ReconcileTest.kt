package dev.fabi.holdshort.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReconcileTest {
    private fun gate(g: String?) = StopReport(scheduled = DEPARTS, gate = g)

    private fun second(departure: StopReport, status: FlightStatus = FlightStatus.SCHEDULED) =
        report(Provider.AVIATIONSTACK, departure = departure, status = status)

    @Test fun `single candidate is used with its source`() {
        val f = reconcile(null, listOf(report(departure = gate(null)), second(gate("B12"))))
        assertEquals("B12", f.departure.gate?.value)
        assertEquals(Provider.AVIATIONSTACK, f.departure.gate?.source)
        assertFalse(f.departure.gate!!.conflict)
    }

    @Test fun `times within tolerance use primary without conflict`() {
        val f = reconcile(null, listOf(second(StopReport(DEPARTS + mins(10))), report()))
        assertEquals(DEPARTS, f.departure.scheduled?.value)
        assertFalse(f.departure.scheduled!!.conflict)
    }

    @Test fun `disagreement keeps primary and flags conflict, never averages`() {
        val f = reconcile(null, listOf(report(), second(StopReport(DEPARTS + mins(11)))))
        assertEquals(DEPARTS, f.departure.scheduled?.value)
        assertTrue(f.departure.scheduled!!.conflict)
    }

    @Test fun `later fetch wins for estimates`() {
        val primary = report(at = NOW - mins(5), departure = StopReport(DEPARTS, DEPARTS + mins(5)))
        val f = reconcile(null, listOf(primary, second(StopReport(DEPARTS, DEPARTS + mins(30)))))
        assertEquals(DEPARTS + mins(30), f.departure.estimated?.value)
    }

    @Test fun `missing value never erases a known one`() {
        val before = reconcile(null, listOf(report(departure = gate("B12"))))
        val after = reconcile(before, listOf(report(at = NOW + mins(5), departure = gate(null))))
        assertEquals("B12", after.departure.gate?.value)
        assertNull(after.departure.gate?.changedAt)
    }

    @Test fun `a swapped aircraft drops the old type`() {
        val known = reconcile(null, listOf(report().copy(aircraftType = "A320", registration = "D-AIUA")))
        assertEquals("A320", reconcile(known, listOf(report())).aircraftType)
        assertEquals("A320", reconcile(known, listOf(report().copy(registration = "D-AIUA"))).aircraftType)
        assertEquals(null, reconcile(known, listOf(report().copy(registration = "D-AISA"))).aircraftType)
    }

    @Test fun `changed value records when`() {
        val before = reconcile(null, listOf(report(departure = gate("B12"))))
        val after = reconcile(before, listOf(report(at = NOW + mins(5), departure = gate("B14"))))
        assertEquals(NOW + mins(5), after.departure.gate?.changedAt)
        val later = reconcile(after, listOf(report(at = NOW + mins(9), departure = gate("B14"))))
        assertEquals(NOW + mins(5), later.departure.gate?.changedAt)
    }

    @Test fun `status never goes backwards`() {
        for (old in FlightStatus.entries.filter { it <= FlightStatus.ARRIVED && it != FlightStatus.UNKNOWN }) {
            for (new in FlightStatus.entries.filter { it < old && it != FlightStatus.UNKNOWN }) {
                val after = reconcile(flight(old), listOf(report(status = new)))
                assertEquals(old, after.status.value, "$old -> $new")
                assertTrue(after.status.conflict)
            }
        }
    }

    @Test fun `unknown never replaces a known status and cancellation is always accepted`() {
        assertEquals(
            FlightStatus.BOARDING,
            reconcile(flight(FlightStatus.BOARDING), listOf(report(status = FlightStatus.UNKNOWN))).status.value
        )
        for (old in FlightStatus.entries) {
            assertEquals(FlightStatus.CANCELLED, reconcile(flight(old), listOf(report(status = FlightStatus.CANCELLED))).status.value)
        }
        assertEquals(FlightStatus.SCHEDULED, reconcile(flight(FlightStatus.CANCELLED), listOf(report())).status.value)
    }

    @Test fun `flight survives json round trip`() {
        val f = reconcile(null, listOf(report(departure = gate("B12")), second(gate("B14"))))
        assertEquals(f, WireJson.decodeFromString<Flight>(WireJson.encodeToString(f)))
    }
}
