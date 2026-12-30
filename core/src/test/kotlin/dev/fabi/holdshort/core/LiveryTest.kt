package dev.fabi.holdshort.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveryTest {
    @Test fun `a picture needs a known type and the airline that really flies`() {
        val f = flight().copy(ident = "LH964", callsign = "DLH964", aircraftType = "A20N")
        assertEquals("a320_DLH", liveryOf(f))
        assertEquals("a320_EWG", liveryOf(f.copy(callsign = "EWG1AB")))
        assertEquals("a320_EZY", liveryOf(f.copy(callsign = "EJU12CD")))
        assertEquals("a320_LAN", liveryOf(f.copy(callsign = "TAM12")))
        assertEquals("e170_AFR", liveryOf(f.copy(callsign = "HOP12AB", aircraftType = "E170")))
        assertEquals("a221_DAL", liveryOf(f.copy(callsign = "DAL12", aircraftType = "BCS1")))
        assertEquals("b737_DLH", liveryOf(f.copy(aircraftType = "B738")))
        assertNull(liveryOf(f.copy(aircraftType = "B38M")))
        assertNull(liveryOf(f.copy(aircraftType = null)))
        assertNull(liveryOf(f.copy(callsign = null)))
    }

    @Test fun `without the right paint the aircraft is plain`() {
        val f = flight().copy(callsign = "KLM1", aircraftType = "B738")
        assertEquals(listOf("b737_KLM", "b737_plain"), picturesOf(f))
        assertEquals(listOf("b737_plain"), picturesOf(f.copy(callsign = null)))
        // A sibling never wears the paint: it is not exactly this type.
        assertEquals(listOf("a321_plain"), picturesOf(f.copy(aircraftType = "A21N")))
        assertEquals(listOf("b767_plain"), picturesOf(f.copy(aircraftType = "B764")))
        assertEquals(emptyList(), picturesOf(f.copy(aircraftType = "ZZZZ")))
        // Nobody has said yet which aircraft it will be.
        val unknown = f.copy(aircraftType = null)
        assertEquals(listOf("a320_plain"), picturesOf(unknown))
        assertEquals(listOf("a350_plain"), picturesOf(unknown.copy(destination = Airports.find("JFK")!!)))
    }

    @Test fun `every picture has both views and an aircraft that shows it`() {
        val files = File("../app/src/main/assets/aircraft").list().orEmpty().filter { it.endsWith(".webp") }.toSet()
        val names = files.map { it.substringBeforeLast('_') }.toSet()
        assertTrue(names.isNotEmpty())
        assertEquals(names.flatMap { listOf("${it}_side.webp", "${it}_angle.webp") }.toSet(), files)
        val types =
            listOf(
                "BCS1", "BCS3", "A318", "A319", "A320", "A321", "A332", "A333", "A359", "A388", "AT76", "B463",
                "B738", "B739", "B744", "B748", "B752", "B763", "B772", "B77W", "B788", "B789", "CRJ7", "CRJ9", "DH8D",
                "E170", "E190"
            )
        val reachable = names.map { it.substringAfter('_') }.toSet().flatMap { airline ->
            types.flatMap { picturesOf(flight().copy(callsign = "${airline}1", aircraftType = it)) }
        }
        // Whatever has no paint still gets a picture.
        assertEquals(emptySet(), types.map { picturesOf(flight().copy(callsign = null, aircraftType = it)).single() }.toSet() - names)
        assertEquals(emptySet(), names - reachable.toSet())
    }
}
