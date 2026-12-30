package dev.fabi.holdshort.core

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectionTest {
    /** Leaves Madrid [after] minutes after the first flight should land. */
    private fun next(after: Long, to: String = "LIS", late: Long = 0, provider: Provider = Provider.AEROAPI, gate: String? = "K81") =
        (ARRIVES + mins(after)).let { leaves ->
            reconcile(
                null,
                listOf(
                    report(
                        provider,
                        departure = StopReport(leaves, leaves + mins(late), gate = gate),
                        arrival = StopReport(leaves + mins(80))
                    ).copy(ident = "IB3100", origin = checkNotNull(Airports.find("MAD")), destination = checkNotNull(Airports.find(to)))
                )
            )
        }

    private fun first(late: Long = 0, status: FlightStatus = FlightStatus.SCHEDULED) =
        flight(status, arrival = StopReport(ARRIVES, ARRIVES + mins(late), gate = "A22"))

    private fun connect(from: Flight, to: Flight) = connectionFrom(from, listOf(from, to))

    @Test fun `flights through the same airport belong together`() {
        val c = assertNotNull(connect(first(), next(85)))
        assertEquals("1 h 25 min in Madrid" to "Then IB3100 to Lisbon · Gate A22 to K81", connectionTitle(c) to connectionDetail(c))
        assertEquals("After LH1112 · Gate A22 to K81", connectionDetail(c, c.to))
        assertEquals(c, connectionTo(c.to, listOf(c.from, c.to)))
        assertNull(connect(first(), next(85, to = "FRA")), "a return trip")
        assertNull(connect(first(), next(25 * 60)), "a stay")
        assertNull(connect(first(), next(-30)), "left before")
        // The earliest one counts.
        assertEquals(85, connectionFrom(first(), listOf(next(300), next(85)))?.minutes)
    }

    @Test fun `it ends once the next flight has left with you`() {
        val away = next(85).run { copy(status = status.copy(value = FlightStatus.DEPARTED)) }
        assertNull(connect(first(status = FlightStatus.LANDED), away))
        assertNotNull(connect(first(late = 120, status = FlightStatus.EN_ROUTE), away))
    }

    @Test fun `a delay makes it tight, then missed, and each is told once`() {
        var told: Long? = null
        fun news(late: Long, plan: Long = 85) = connectionNews(told, assertNotNull(connect(first(late), next(plan)))).also {
            told = it.second
        }.first
        assertNull(news(0))
        assertNull(news(30))
        assertEquals(
            Change(ChangeKind.CONNECTION, "LH1112 leaves only 40 min to catch IB3100", "In Madrid. Gate A22 to K81."),
            news(45)
        )
        assertNull(news(45))
        assertNull(news(48))
        assertEquals("LH1112 leaves only 25 min to catch IB3100", news(60)?.title)
        assertEquals("LH1112 lands too late for IB3100", news(90)?.title)
        assertNull(news(84), "one minute to spare is no news")
        assertNull(news(90))
        // It recovers, then gets tight again.
        assertNull(news(0))
        assertNotNull(news(50))
    }

    @Test fun `a short layover from the timetable is shown but no news`() {
        val c = assertNotNull(connect(first(), next(40)))
        assertTrue(c.tight)
        assertEquals("Only 40 min in Madrid", connectionTitle(c))
        assertNull(connectionNews(null, c).first)
    }

    @Test fun `a later departure saves it`() {
        val c = assertNotNull(connect(first(late = 90), next(85, late = 90)))
        assertFalse(c.tight || c.missed)
    }

    @Test fun `estimated times never warn`() {
        val c = assertNotNull(connect(first(late = 80), next(85, provider = Provider.ADSB_LOL)))
        assertFalse(c.tight || c.missed)
        assertNull(connectionNews(null, c).first)
        assertTrue(connectionTitle(c).startsWith("About 5 min"))
    }

    @Test fun `a cancelled first flight loses the connection`() {
        val c = assertNotNull(connect(first(status = FlightStatus.CANCELLED), next(85)))
        assertEquals("Connection in Madrid lost", connectionTitle(c))
        assertNull(connectionNews(null, c).first, "the cancellation itself is the news")
        assertEquals(Duration.ofMinutes(85).toMinutes(), c.planned)
    }
}
