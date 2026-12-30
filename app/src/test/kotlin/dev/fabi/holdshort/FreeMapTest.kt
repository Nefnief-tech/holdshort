package dev.fabi.holdshort

import androidx.compose.ui.graphics.Color
import dev.fabi.holdshort.core.AircraftPosition
import dev.fabi.holdshort.core.Provider
import dev.fabi.holdshort.ui.Line
import dev.fabi.holdshort.ui.PlaneMark
import dev.fabi.holdshort.ui.Point
import dev.fabi.holdshort.ui.Scene
import dev.fabi.holdshort.ui.json
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FreeMapTest {
    @Test fun `what map js reads`() {
        val at =
            AircraftPosition(
                lat = 50.0,
                lon = -179.0,
                altitudeFt = null,
                groundSpeedKt = null,
                heading = null,
                at = Instant.EPOCH,
                source = Provider.ADSB_LOL
            )
        val line = Line(listOf(Point(170.0, 40.0), Point(181.0, 50.0)), Color(0xFF05164D), 4.0)
        val json = JSONObject(Scene(listOf(line), emptyList(), 5.0, PlaneMark(at, Color.White, 1.0, null) { it + 360 }).json(Color.Black))
        assertEquals("[[170,40],[181,50]]", json.getJSONArray("lines").getJSONObject(0).getJSONArray("points").toString())
        assertEquals("#05164D", json.getJSONArray("lines").getJSONObject(0).getString("color"))
        assertEquals(181.0, json.getJSONObject("plane").getDouble("lon"))
        assertEquals(90.0, json.getJSONObject("plane").getDouble("heading"))
        assertFalse(json.getJSONObject("plane").has("tail"))
        assertFalse(JSONObject(Scene(emptyList(), emptyList(), 3.0).json(Color.Black)).has("plane"))
    }
}
