package dev.fabi.holdshort.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.fabi.holdshort.core.Airport
import dev.fabi.holdshort.core.Weather
import dev.fabi.holdshort.core.sunElevation
import java.time.Instant
import kotlin.math.roundToInt

/**
 * An airport on this trip: what the sky is like at the time you are there (real sun height, or the forecast when there is
 * one), and below it where to go. Plain, because the picture at the top already has a sky, and that one is of now.
 */
@Composable
fun PlaceCard(
    title: String,
    moment: String,
    airport: Airport,
    at: Instant?,
    weather: Weather?,
    metric: Boolean,
    facts: List<@Composable () -> Unit>,
    note: String? = null
) {
    val c = LocalHoldColors.current
    val sun = if (at != null && airport.lat != null && airport.lon != null) sunElevation(airport.lat!!, airport.lon!!, at) else null
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.large)).background(c.surfaceElevated)) {
        Column(
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { heading() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            Arrangement.spacedBy(2.dp)
        ) {
            Text("$title · ${airport.iata}", color = c.onSurface, style = MaterialTheme.typography.labelMedium)
            Text(shortName(airport), color = c.onSurface, style = MaterialTheme.typography.titleMedium)
            if (sun !=
                null
            ) {
                Text("${light(sun, weather, metric)} $moment", color = c.onSurface, style = MaterialTheme.typography.labelMedium)
            }
        }
        if (facts.isNotEmpty()) {
            val inset = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            if (largeText()) {
                Column(inset, Arrangement.spacedBy(12.dp)) { facts.forEach { it() } }
            } else {
                Row(inset, Arrangement.spacedBy(12.dp)) { facts.forEach { Box(Modifier.weight(1f)) { it() } } }
            }
        }
        if (note != null) {
            Text(
                note.glued(),
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                c.onSurface,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

/** The heading already says it is an airport. */
private fun shortName(airport: Airport) = airport.name.removeSuffix(" Airport").removeSuffix(" International")

private fun light(sun: Double, weather: Weather?, metric: Boolean): String {
    if (weather != null) return "${(if (metric) weather.celsius else weather.celsius * 9 / 5 + 32).roundToInt()}° ${weather.sky.label}"
    return when {
        sun < -6 -> "Dark"
        sun < 6 -> "Low sun"
        else -> "Daylight"
    }
}

/**
 * The sky around an aircraft, by how high the sun stands. Sun, moon and stars stay within [from]..[to] of the width, to
 * keep them from behind text; without [bodies] there are only the colors. [airy] has clouds and a wider glow, for a sky
 * that carries no text at all. Unless [deep], it gets brighter towards the horizon, where the low clouds are. [wind] is how
 * far the clouds have moved, from [rememberWind].
 */
fun Modifier.skyAround(
    sun: Double,
    from: Float = 0f,
    to: Float = 1f,
    bodies: Boolean = true,
    airy: Boolean = false,
    deep: Boolean = !airy,
    wind: State<Float>? = null,
    /** How far down sun and clouds may go, for text below them. */
    down: Float = 1f
): Modifier {
    val colors = if (deep) skyColors(sun) else airySky(sun)
    return background(Brush.verticalGradient(listOf(colors.top, colors.bottom))).drawBehind {
        if (!bodies) return@drawBehind

        fun at(x: Float, y: Float) = Offset(size.width * (from + (to - from) * x), size.height * y * down)
        if (sun < -6) {
            for ((x, y) in STARS) drawCircle(onSky.copy(alpha = 0.7f), 1.2.dp.toPx(), at(x, y))
            moon(at(0.8f, 0.25f), 16.dp.toPx())
        } else {
            // Warm when low; by day yellow would turn green on the blue.
            val light = lerp(SunColor, onSky, ((sun - 3) / 9).coerceIn(0.0, 0.85).toFloat())
            // From above the horizon at sunrise up to the top at noon.
            glow(at(0.86f, 0.5f - 0.3f * (sun / 35).coerceIn(0.0, 1.0).toFloat()), if (airy) 96.dp.toPx() else 44.dp.toPx(), light)
            if (airy) for ((x, y, w) in CLOUDS) if (!deep || y < 0.5f) haze(at(blown(x, wind?.value ?: 0f), y), size.width * w)
        }
    }
}

/** Leaves on the left and comes in again on the right, out of sight both times. */
private fun blown(x: Float, wind: Float) = (x - wind * SKY_WIDTH + CLOUD_MARGIN).mod(SKY_WIDTH) - CLOUD_MARGIN

private const val CLOUD_MARGIN = 0.4f
private const val SKY_WIDTH = 1 + 2 * CLOUD_MARGIN

/** Clouds passing by, [fast] in the air. Stands still when animations are switched off on the phone. */
@Composable
fun rememberWind(fast: Boolean): State<Float> = key(fast) {
    val pace = if (fast) Motion.WIND_FAST else Motion.WIND
    rememberInfiniteTransition(label = "wind").animateFloat(0f, 1f, infiniteRepeatable(tween(pace, easing = LinearEasing)), label = "wind")
}

/** Middle and width, in parts of the picture: low and off to the sides, where the aircraft leaves room. */
private val CLOUDS = listOf(
    Triple(0.1f, 0.86f, 0.3f),
    Triple(0.3f, 0.95f, 0.36f),
    Triple(0.68f, 0.94f, 0.32f),
    Triple(0.92f, 0.98f, 0.3f),
    Triple(0.5f, 0.2f, 0.2f),
    Triple(0.62f, 0.25f, 0.14f),
    Triple(0.07f, 0.22f, 0.16f)
)

/** The sun as light instead of a disc: bright in the middle, gone at [r]. */
private fun DrawScope.glow(at: Offset, r: Float, light: Color) = drawCircle(
    Brush.radialGradient(
        0f to onSky,
        0.09f to onSky,
        0.17f to light.copy(alpha = 0.55f),
        0.5f to light.copy(alpha = 0.16f),
        1f to light.copy(alpha = 0f),
        center = at,
        radius = r
    ),
    r,
    at
)

/** A flat cloud without an edge. */
private fun DrawScope.haze(at: Offset, r: Float) = scale(1f, 0.28f, at) {
    drawCircle(Brush.radialGradient(listOf(onSky.copy(alpha = 0.5f), onSky.copy(alpha = 0f)), at, r), r, at)
}

private val STARS = listOf(
    0.04f to 0.3f, 0.13f to 0.72f, 0.3f to 0.1f, 0.38f to 0.32f, 0.47f to 0.14f, 0.56f to 0.28f, 0.64f to 0.1f, 0.7f to 0.42f,
    0.93f to 0.12f, 0.95f to 0.5f, 0.85f to 0.86f, 0.07f to 0.92f
)

private fun DrawScope.moon(at: Offset, r: Float) {
    fun disc(at: Offset) = Path().apply { addOval(Rect(at, r)) }
    drawPath(Path.combine(PathOperation.Difference, disc(at), disc(at + Offset(-r * 0.6f, -r * 0.3f))), MoonColor)
}
