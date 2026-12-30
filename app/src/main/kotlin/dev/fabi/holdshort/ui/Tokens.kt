package dev.fabi.holdshort.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** The only place colors, sizes and motion are defined. Values come from PLAN Appendix A. */
data class HoldColors(
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceOverlay: Color,
    val outline: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    /** Accent for text, icons and lines on surfaces. */
    val accent: Color,
    /** Accent as a fill, always with [onAccent] on top. */
    val accentFill: Color,
    val onAccent: Color,
    /** Only for actions that delete something; the label says so too. */
    val destructive: Color,
    /** Airport signs: only for where to go, a gate or a baggage belt. Always with [onSign] on top. */
    val sign: Color = Color(0xFFFFC800),
    val onSign: Color = Color(0xFF0A0A0A)
)

val DarkColors = HoldColors(
    surface = Color(0xFF0A0A0A),
    surfaceElevated = Color(0xFF141414),
    surfaceOverlay = Color(0xFF1F1F1F),
    outline = Color(0xFF2E2E2E),
    onSurface = Color(0xFFF5F5F5),
    onSurfaceMuted = Color(0xFF8C8C8C),
    accent = Color(0xFFCCFF00),
    accentFill = Color(0xFFCCFF00),
    onAccent = Color(0xFF0A0A0A),
    destructive = Color(0xFFFF7A70)
)

val LightColors = HoldColors(
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF2F2F2),
    surfaceOverlay = Color(0xFFE6E6E6),
    outline = Color(0xFFD0D0D0),
    onSurface = Color(0xFF0A0A0A),
    onSurfaceMuted = Color(0xFF5C5C5C),
    // Neon is unreadable on white, so it stays a fill only.
    accent = Color(0xFF4D6B00),
    accentFill = Color(0xFFCCFF00),
    onAccent = Color(0xFF0A0A0A),
    destructive = Color(0xFFB3261E)
)

/** Airline codes (IATA, then ICAO) and an approximate main color. Identity only: never a state, so airlines not listed get none. */
private val AIRLINES: Map<String, Color> = mapOf(
    "LH DLH" to 0x05164D, "EW EWG" to 0xA3195B, "LX SWR" to 0xE30613, "OS AUA" to 0xD81E05, "DE CFG" to 0xFFB400,
    "BA BAW" to 0x075AAA, "VS VIR" to 0xE10A0A, "U2 EZY EJU EZS" to 0xFF6600, "FR RYR" to 0x073590, "EI EIN" to 0x008374,
    "AF AFR" to 0x002157, "KL KLM" to 0x00A1DE, "IB IBE" to 0xD7192D, "VY VLG" to 0xFFCC00, "TP TAP" to 0x00A86B,
    "W6 WZZ" to 0xC6007E, "SK SAS" to 0x0F1EA0, "AY FIN" to 0x0B1560, "DY NOZ NSZ" to 0xD81939, "LO LOT" to 0x11397E,
    "SN BEL" to 0x00235F, "AZ ITY" to 0x0055A5, "TK THY" to 0xC70A0C, "PC PGT" to 0xFDB913, "X3 TUI" to 0x70CBF4,
    "EK UAE" to 0xD71A21, "QR QTR" to 0x5C0632, "EY ETD" to 0xBD8B13, "DL DAL" to 0xC8102E, "AA AAL" to 0x0078D2,
    "UA UAL" to 0x0033A0, "WN SWA" to 0x304CB2, "B6 JBU" to 0x003876, "AS ASA" to 0x01426A, "AC ACA" to 0xF01428,
    "LA LAN TAM" to 0xED1650, "SQ SIA" to 0xFCB130, "NH ANA" to 0x13448F, "JL JAL" to 0xCC0000, "CX CPA" to 0x006564,
    "KE KAL" to 0x0064D2, "QF QFA" to 0xE0001B
).flatMap { (codes, rgb) -> codes.split(' ').map { it to Color(0xFF000000 or rgb.toLong()) } }.toMap()

/** The color of the airline in a flight number or callsign, shifted until it stands out on this theme's surfaces. */
fun HoldColors.airline(ident: String): Color? {
    val code = ident.take(3).takeIf { it.all(Char::isLetter) } ?: ident.take(2)
    val dark = surface.luminance() < 0.5f
    return generateSequence(AIRLINES[code] ?: return null) { c ->
        when {
            !dark -> lerp(c, Color.Black, 0.1f)
            // Scaling keeps the hue, so navy turns into a clear blue instead of grey.
            maxOf(c.red, c.green, c.blue) < 0.9f -> Color(c.red * 1.1f, c.green * 1.1f, c.blue * 1.1f)
            else -> lerp(c, Color.White, 0.1f)
        }
    }.first { c ->
        val (hi, lo) = listOf(c.luminance(), surfaceOverlay.luminance()).sortedDescending()
        (hi + 0.05f) / (lo + 0.05f) >= 3f
    }
}

/** Sky from the zenith down to the horizon. Deep enough for [onSky] text in every light and weather. */
data class SkyColors(val top: Color, val bottom: Color)

val onSky = Color(0xFFFFFFFF)
val SunColor = Color(0xFFFFD25A)
val MoonColor = Color(0xFFE8EAF6)

private val SKIES = listOf(
    -14.0 to SkyColors(Color(0xFF0B1030), Color(0xFF1B2250)),
    -5.0 to SkyColors(Color(0xFF2A2358), Color(0xFF8A3B5E)),
    3.0 to SkyColors(Color(0xFF24507F), Color(0xFFB0501F)),
    18.0 to SkyColors(Color(0xFF1B5FA8), Color(0xFF2873B8))
)

/** Blends night, dusk, low sun and day by how high the sun stands. */
fun skyColors(sun: Double): SkyColors {
    val (from, to) = SKIES.zipWithNext().firstOrNull { (_, next) -> sun < next.first } ?: (SKIES.last() to SKIES.last())
    val t = if (from == to) 0f else ((sun - from.first) / (to.first - from.first)).coerceIn(0.0, 1.0).toFloat()
    return SkyColors(lerp(from.second.top, to.second.top, t), lerp(from.second.bottom, to.second.bottom, t))
}

/** The same sky opened up towards the horizon. Too bright for text by day. */
fun airySky(sun: Double): SkyColors {
    val sky = skyColors(sun)
    val day = ((sun + 6) / 18).coerceIn(0.0, 1.0).toFloat()
    val low = (1 - abs(sun - 2) / 10).coerceIn(0.0, 1.0).toFloat()
    val horizon = lerp(Color(0xFFBFDDF2), Color(0xFFF3C08A), low)
    return SkyColors(lerp(sky.top, Color(0xFF4A93D0), day * 0.7f), lerp(sky.bottom, horizon, day.coerceAtLeast(low * 0.8f)))
}

object Radius {
    val small = 8.dp
    val medium = 12.dp
    val large = 20.dp
    val hero = 24.dp
}

object Motion {
    /** Things that leave go quicker than things that arrive. */
    const val EXIT = 90
    const val SHORT = 200
    const val MEDIUM = 250
    const val LONG = 600

    /** A cloud from one side of the picture to the other, in the air and on the ground. */
    const val WIND_FAST = 40_000
    const val WIND = 160_000

    /** The plane crossing the hold-short line. Once per flight, so it may take its time. */
    const val TAKEOFF = 1600

    /** Between one character of a time and the next. */
    const val STAGGER = 40
    val emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val decelerate = CubicBezierEasing(0f, 0f, 0.2f, 1f)

    /** Slow at first, then gone. */
    val takeoff = CubicBezierEasing(0.5f, 0f, 0.9f, 0.6f)
}
