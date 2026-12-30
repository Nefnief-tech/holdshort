package dev.fabi.holdshort

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import dev.fabi.holdshort.ui.DarkColors
import dev.fabi.holdshort.ui.HERO_WASH
import dev.fabi.holdshort.ui.LightColors
import dev.fabi.holdshort.ui.airline
import dev.fabi.holdshort.ui.onSky
import dev.fabi.holdshort.ui.skyColors
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContrastTest {
    private fun ratio(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test fun `text is readable on everything it sits on`() {
        for ((name, c) in mapOf("dark" to DarkColors, "light" to LightColors)) {
            val pairs = listOf(c.surface, c.surfaceElevated, c.surfaceOverlay).flatMap { bg ->
                listOf(c.onSurface to bg, c.onSurfaceMuted to bg, c.accent to bg, c.destructive to bg)
            } + listOf(c.onAccent to c.accentFill, c.surface to c.onSurface, c.onSign to c.sign)
            for ((fg, bg) in pairs) assertTrue(ratio(fg, bg) >= 4.5f, "$name $fg on $bg is ${ratio(fg, bg)}")
        }
    }

    @Test fun `airline colors stand out, and text stays readable on their wash`() {
        for (c in listOf(DarkColors, LightColors)) {
            for (code in listOf("LH", "DLH", "AF", "FR", "DL", "QR", "SQ", "VY", "X3", "AY", "CX", "U2")) {
                val tint = checkNotNull(c.airline(code + "123"))
                for (bg in listOf(c.surface, c.surfaceElevated, c.surfaceOverlay)) assertTrue(ratio(tint, bg) >= 3f, "$code on $bg")
                assertTrue(ratio(c.onSurface, tint.copy(alpha = HERO_WASH).compositeOver(c.surfaceElevated)) >= 4.5f, code)
                // The muted labels sit halfway down, where half the wash is left.
                val half = ratio(c.onSurfaceMuted, tint.copy(alpha = HERO_WASH / 2).compositeOver(c.surfaceElevated))
                assertTrue(half >= 4.5f, "$code muted is $half")
            }
            assertNull(c.airline("ZZ123"))
            // An unknown three-letter callsign must not borrow the color of a two-letter code.
            assertNull(c.airline("LHX123"))
        }
    }

    @Test fun `text is readable on every sky`() {
        for (sun in -90..90) {
            val sky = skyColors(sun.toDouble())
            for (bg in listOf(sky.top, sky.bottom)) assertTrue(ratio(onSky, bg) >= 4.5f, "sun $sun is ${ratio(onSky, bg)}")
        }
    }
}
