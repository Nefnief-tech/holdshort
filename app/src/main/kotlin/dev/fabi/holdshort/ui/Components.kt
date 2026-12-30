package dev.fabi.holdshort.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.fabi.holdshort.R
import dev.fabi.holdshort.core.Airport
import dev.fabi.holdshort.core.Connection
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.FlightState
import dev.fabi.holdshort.core.Freshness
import dev.fabi.holdshort.core.Sign
import dev.fabi.holdshort.core.Stop
import dev.fabi.holdshort.core.ago
import dev.fabi.holdshort.core.clock
import dev.fabi.holdshort.core.connectionDetail
import dev.fabi.holdshort.core.connectionTitle
import dev.fabi.holdshort.core.deltaText
import dev.fabi.holdshort.core.freshness
import dev.fabi.holdshort.core.freshnessText
import dev.fabi.holdshort.core.isLate
import dev.fabi.holdshort.core.progress
import dev.fabi.holdshort.core.relativeDay
import dev.fabi.holdshort.core.signOf
import dev.fabi.holdshort.core.spokenJourney
import dev.fabi.holdshort.core.stateOf
import dev.fabi.holdshort.core.summary
import dev.fabi.holdshort.core.sunAround
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay

/** Current time, ticking every 30 seconds so relative labels stay true. */
@Composable
fun rememberNow(): Instant = produceState(Instant.now()) {
    while (true) {
        delay(30_000)
        value = Instant.now()
    }
}.value

/**
 * How a state looks. Hue is never the only signal: every state has its own icon and label. What upsets plans is filled as
 * strongly as the page allows, so that bad news is seen no later than good news.
 */
data class StateLook(@param:DrawableRes val icon: Int, val fill: Color?, val content: Color, val tone: Color, val outlined: Boolean)

fun HoldColors.lookOf(state: FlightState): StateLook {
    val c = this
    return when (state) {
        FlightState.ON_TIME -> StateLook(R.drawable.ic_check_circle, c.accentFill, c.onAccent, c.accent, false)
        FlightState.LANDED -> StateLook(R.drawable.ic_flight_land, c.accentFill, c.onAccent, c.accent, false)
        FlightState.DELAYED -> StateLook(R.drawable.ic_schedule, c.onSurface, c.surface, c.onSurface, false)
        FlightState.OVERDUE -> StateLook(R.drawable.ic_schedule, c.onSurface, c.surface, c.onSurface, false)
        FlightState.BOARDING -> StateLook(R.drawable.ic_door_open, c.surfaceOverlay, c.onSurface, c.accent, false)
        FlightState.IN_AIR -> StateLook(R.drawable.ic_flight_takeoff, c.surfaceOverlay, c.onSurface, c.onSurface, false)
        FlightState.TAXIING -> StateLook(R.drawable.ic_plane, c.surfaceOverlay, c.onSurface, c.onSurface, false)
        FlightState.CANCELLED -> StateLook(R.drawable.ic_cancel, c.onSurface, c.surface, c.onSurface, false)
        FlightState.DIVERTED -> StateLook(R.drawable.ic_alt_route, c.onSurface, c.surface, c.onSurface, false)
        FlightState.SCHEDULED, FlightState.WAITING -> StateLook(R.drawable.ic_event, null, c.onSurfaceMuted, c.onSurfaceMuted, true)
        FlightState.NO_DATA -> StateLook(R.drawable.ic_help, null, c.onSurfaceMuted, c.onSurfaceMuted, true)
    }
}

@Composable
fun StatusChip(state: FlightState, modifier: Modifier = Modifier) {
    val look = LocalHoldColors.current.lookOf(state)
    val shape = CircleShape
    Row(
        modifier
            .heightIn(min = 28.dp)
            .then(if (look.fill != null) Modifier.background(look.fill, shape) else Modifier)
            .then(if (look.outlined) Modifier.border(1.dp, look.content, shape) else Modifier)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically
    ) {
        if (state == FlightState.IN_AIR || state == FlightState.TAXIING) PulsingDot(look.content)
        Icon(painterResource(look.icon), null, Modifier.size(16.dp), look.content)
        Text(state.label, color = look.content, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun PulsingDot(color: Color) {
    val alpha by rememberInfiniteTransition(label = "pulse")
        .animateFloat(1f, 0.3f, infiniteRepeatable(tween(Motion.LONG * 2), RepeatMode.Reverse), label = "pulse")
    Box(Modifier.size(6.dp).alpha(alpha).background(color, CircleShape))
}

const val HERO_WASH = 0.18f

/** Says which airline, never how the flight is doing. A flight that won't go as planned stays quiet. */
@Composable
fun airlineWash(flight: Flight, now: Instant): Color {
    val struck = stateOf(flight, now) == FlightState.CANCELLED || stateOf(flight, now) == FlightState.DIVERTED
    return LocalHoldColors.current.airline(flight.ident)?.takeIf { !struck }?.copy(alpha = HERO_WASH) ?: Color.Transparent
}

/** With [onOpen] it stands on the home screen, where it also names the flight and shows the aircraft. */
@Composable
fun StatusHero(flight: Flight, now: Instant, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null) {
    val c = LocalHoldColors.current
    val state = stateOf(flight, now)
    val struck = state == FlightState.CANCELLED || state == FlightState.DIVERTED
    val wash = airlineWash(flight, now)
    val tone by animateColorAsState(wash, tween(Motion.SHORT), label = "tone")

    val context = LocalContext.current
    var shown by remember(flight.id) { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (shown != state) {
            context.vibrate(if (state == FlightState.IN_AIR) TAKEOFF_FEEL else NEWS_FEEL)
        }
        shown = state
    }

    // On its own page it hangs from the top of the screen, as wide as the screen.
    val top = if (onOpen != null) Radius.hero else 0.dp
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(top, top, Radius.hero, Radius.hero))
            .background(c.surfaceElevated)
            .then(if (onOpen != null) Modifier.clickable(onClickLabel = "Open flight details", onClick = onOpen) else Modifier)
    ) {
        if (onOpen == null) AircraftScene(flight, now, tone.compositeOver(c.surfaceElevated))
        Column(
            Modifier.background(Brush.verticalGradient(listOf(tone, Color.Transparent))).padding(20.dp),
            Arrangement.spacedBy(16.dp)
        ) {
            // Wraps when large text needs the width.
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                StatusChip(state)
                val day = relativeDay(flight.localDate, now, ZoneId.systemDefault())
                Text(
                    if (onOpen != null) "${flight.ident} · $day" else day,
                    color = c.onSurface,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            val timed = flight.departure.best != null || flight.arrival.best != null
            val sign = signOf(flight)
            // On its own page the flight leads with the next moment, on the home screen with where it goes.
            val news = summary(flight, now).split(". ", limit = 2)
            if (onOpen == null) {
                Headline(news.first().removeSuffix("."), sign, deltaText(flight, now).takeIf { it != state.label }, news.getOrNull(1), now)
            } else if (timed || sign != null) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    if (timed) {
                        Text(
                            // The airport in the sign needs the room, and where it left is said below.
                            if (sign?.airport !=
                                null
                            ) {
                                "To ${flight.destination.city}"
                            } else {
                                "${flight.origin.city} to ${flight.destination.city}"
                            },
                            Modifier.weight(1f).semantics { heading() },
                            color = c.onSurface,
                            // Even lines, so that no word is left over on the last one.
                            style = MaterialTheme.typography.titleMedium.copy(lineBreak = LineBreak.Heading)
                        )
                    }
                    if (sign != null) SignBadge(sign.text, sign.belt, sign.label)
                }
            }
            if (onOpen != null) {
                aircraftImage(flight, View.SIDE)?.let { Image(it, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
            }
            val times: @Composable (Modifier, TextAlign) -> Unit = { m, end ->
                if (timed) {
                    HeroTime(flight.departure, flight.origin, struck, 0, m, TextAlign.Start, named = onOpen == null)
                    HeroTime(flight.arrival, flight.destination, struck, dayOffset(flight), m, end, named = onOpen == null)
                } else {
                    HeroPlace(flight.origin, m, TextAlign.Start)
                    HeroPlace(flight.destination, m, end)
                }
            }
            // Side by side until large text would clip; then stacked, so times stay readable.
            if (LocalDensity.current.fontScale > 1.4f) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { times(Modifier.fillMaxWidth(), TextAlign.Start) }
            } else {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) { times(Modifier.weight(1f), TextAlign.End) }
            }
            val spoken = spokenJourney(flight, now)
            FlightTrack(
                flight,
                now,
                Modifier.fillMaxWidth().then(
                    if (onOpen == null) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier
                )
            )
            if (onOpen != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    deltaText(flight, now)?.takeIf { it != state.label }?.let { DeltaText(it) }
                    Text(summary(flight, now).glued(), color = c.onSurface, style = MaterialTheme.typography.bodyLarge)
                }
            } else if (freshness(flight, now) == Freshness.STALE) {
                val lost = "Position unknown. ".takeIf { flight.status.value.airborne }.orEmpty()
                Text((lost + freshnessText(flight, now)).glued(), color = c.onSurfaceMuted, style = MaterialTheme.typography.labelMedium)
            }
            if (onOpen == null && flight.aircraftType == null) {
                Text(
                    flight.usualType?.let { "Aircraft last time: $it. It can change." } ?: "Exact aircraft not known",
                    color = c.onSurfaceMuted,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

/** The sky behind the bar of the flight's page, dark enough for its white text. The picture goes on from there. */
fun barSky(flight: Flight, now: Instant): Color? = sunAround(flight, now)?.let { skyColors(it).top }

/** The aircraft in the sky it is in right now, by the local time there. Runs from the bar above into the [ground] below. */
@Composable
private fun AircraftScene(flight: Flight, now: Instant, ground: Color) {
    val image = aircraftImage(flight, View.ANGLE) ?: return
    // Towards a dark page the sky stays deep: a bright horizon would turn grey on the way down.
    val dark = LocalHoldColors.current.surface.luminance() < 0.5f
    val sky = sunAround(flight, now)?.let {
        val bar = skyColors(it).top
        Modifier.skyAround(it, airy = true, deep = dark).background(
            Brush.verticalGradient(0f to bar, 0.35f to bar.copy(alpha = 0f), 0.6f to ground.copy(alpha = 0f), 1f to ground)
        )
    }
    Box(Modifier.fillMaxWidth().clipToBounds().then(sky ?: Modifier).padding(bottom = 20.dp), Alignment.Center) {
        Image(image, null, Modifier.fillMaxWidth(0.75f), contentScale = ContentScale.FillWidth)
    }
}

@Composable
private fun DeltaText(delta: String) {
    val c = LocalHoldColors.current
    val style = if (isLate(
            delta
        )
    ) {
        MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
    } else {
        MaterialTheme.typography.titleMedium
    }
    Text(delta.glued(), color = if (delta == "On time") c.accent else c.onSurface, style = style)
}

/** The next moment and where to be for it, then how late the flight is. */
@Composable
private fun Headline(news: String, sign: Sign?, delta: String?, more: String?, now: Instant) {
    val c = LocalHoldColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(
                news.glued(),
                Modifier.weight(1f).semantics { heading() },
                color = c.onSurface,
                style = MaterialTheme.typography.titleLarge
            )
            if (sign != null) SignBadge(sign.text, sign.belt, sign.label)
        }
        delta?.let { DeltaText(it) }
        more?.let { Text(it.glued(), color = c.onSurface, style = MaterialTheme.typography.bodyLarge) }
        sign?.place?.changedAt?.let {
            Text("${sign.label} changed ${ago(it, now)}".glued(), color = c.onSurface, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** The next place to go: icon and number. [label] is what a screen reader says for the icon. */
@Composable
fun SignBadge(value: String, belt: Boolean, label: String?) {
    val c = LocalHoldColors.current
    val context = LocalContext.current
    // A new gate swells once, so that it is noticed.
    val swell = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (shown == value) return@LaunchedEffect
        shown = value
        context.vibrate(NEWS_FEEL)
        swell.animateTo(1.2f, tween(Motion.SHORT, easing = Motion.decelerate))
        swell.animateTo(1f, tween(Motion.LONG, easing = Motion.emphasized))
    }
    Row(
        Modifier
            .graphicsLayer {
                scaleX = swell.value
                scaleY = swell.value
            }
            .background(c.sign, RoundedCornerShape(Radius.small))
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 8.dp, vertical = 3.dp),
        Arrangement.spacedBy(4.dp),
        Alignment.CenterVertically
    ) {
        Icon(painterResource(signIcon(belt)), label, Modifier.size(16.dp), c.onSign)
        Text(value, color = c.onSign, style = MaterialTheme.typography.labelMedium)
    }
}

@DrawableRes
fun signIcon(belt: Boolean) = if (belt) R.drawable.ic_luggage else R.drawable.ic_door_open

/** Keeps "3 h", "40 min" and "Gate 8" on one line when text wraps. */
fun String.glued(): String = replace(
    Regex(
        """(?<=\d) (?=(h|min)\b)|(?<=\bmin) (?=ago)|(?<=\d h) (?=\d)|(?<=\b[Gg]ate) |(?<=\d) (?=(km|mi)\b)|(?<=\d (km|mi)) (?=away)"""
    ),
    "\u00A0"
)

/** Stands in for the times while none are known, so the largest text still says something. */
@Composable
private fun HeroPlace(airport: Airport, modifier: Modifier, align: TextAlign) {
    val c = LocalHoldColors.current
    Column(modifier) {
        Text(airport.iata, Modifier.fillMaxWidth(), c.onSurface, textAlign = align, style = MaterialTheme.typography.displayLarge)
        Text(airport.city, Modifier.fillMaxWidth(), c.onSurfaceMuted, textAlign = align, style = MaterialTheme.typography.labelMedium)
    }
}

private fun dayOffset(f: Flight): Long {
    val arrival = f.arrival.best?.atZone(f.destination.zone)?.toLocalDate() ?: return 0
    return ChronoUnit.DAYS.between(f.localDate, arrival)
}

@Composable
private fun HeroTime(
    stop: Stop,
    airport: Airport,
    struck: Boolean,
    days: Long,
    modifier: Modifier,
    align: TextAlign,
    /** With the city below, where no title says it. */
    named: Boolean
) {
    val c = LocalHoldColors.current
    val best = clock(stop.best, airport)
    val planned = clock(stop.scheduled?.value, airport)
    Column(modifier) {
        FlipText(
            best,
            Modifier.fillMaxWidth(),
            if (align == TextAlign.End) Arrangement.End else Arrangement.Start,
            if (struck) c.onSurfaceMuted else c.onSurface,
            MaterialTheme.typography.displayLarge.copy(textDecoration = if (struck) TextDecoration.LineThrough else null)
        )
        Text(
            (if (named) "${airport.city} " else "") + airport.iata + if (days != 0L) " · ${if (days > 0) "+" else ""}$days day" else "",
            Modifier.fillMaxWidth(),
            color = c.onSurfaceMuted,
            textAlign = align,
            style = MaterialTheme.typography.labelMedium
        )
        val note = when {
            (stop.actual ?: stop.estimated)?.source?.keyless == true -> "Estimated"
            !struck && planned != best -> "Scheduled $planned"
            else -> null
        }
        if (note != null) {
            Text(
                note,
                Modifier.fillMaxWidth(),
                color = c.onSurfaceMuted,
                textAlign = align,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

/** Text whose characters flip over when they change, one after the other, like on a departure board. */
@Composable
private fun FlipText(text: String, modifier: Modifier, arrangement: Arrangement.Horizontal, color: Color, style: TextStyle) {
    Row(modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }, arrangement) {
        text.forEachIndexed { i, char ->
            AnimatedContent(
                char,
                transitionSpec = {
                    val wait = i * Motion.STAGGER
                    val enter =
                        slideInVertically(tween(Motion.MEDIUM, wait, Motion.decelerate)) { -it / 2 } + fadeIn(tween(Motion.MEDIUM, wait))
                    val exit =
                        slideOutVertically(tween(Motion.SHORT, wait, Motion.emphasized)) { it / 2 } + fadeOut(tween(Motion.EXIT, wait))
                    enter togetherWith exit using SizeTransform(clip = true)
                },
                label = "flip"
            ) { Text(it.toString(), color = color, maxLines = 1, style = style) }
        }
    }
}

/** How the line with the plane on it looks for a flight. [held]: the plane waits at the hold-short line. */
data class TrackLook(val marker: Boolean, val held: Boolean, val markerColor: Color, val lineColor: Color)

fun HoldColors.trackOf(flight: Flight, now: Instant): TrackLook {
    val state = stateOf(flight, now)
    val dead = state == FlightState.CANCELLED || state == FlightState.NO_DATA
    // Until it is over the line it waits behind it, even when it has left the gate.
    val moving = flight.status.value.down || (flight.status.value.airborne && flight.taxiing == null)
    // Where a diverted aircraft went is unknown, so don't draw it anywhere.
    val placed = state != FlightState.DIVERTED
    val markerColor = when {
        dead -> onSurfaceMuted
        // On a light page the neon line has a dark edge, and the plane goes with that.
        moving -> if (accent == accentFill) accent else onSurface
        else -> onSurface
    }
    return TrackLook(placed, !moving && placed, markerColor, if (dead) onSurfaceMuted else accent)
}

/** The line with the plane on it: held before departure, then as far along as the flight is. */
@Composable
private fun FlightTrack(flight: Flight, now: Instant, modifier: Modifier) {
    val c = LocalHoldColors.current
    val look = c.trackOf(flight, now)
    TrackLine(progress(flight, now), modifier, look.marker, look.held, look.markerColor, look.lineColor, c.surfaceElevated)
}

@Composable
fun TrackLine(
    progress: Float,
    modifier: Modifier = Modifier,
    marker: Boolean = false,
    held: Boolean = false,
    markerColor: Color = LocalHoldColors.current.accent,
    lineColor: Color = LocalHoldColors.current.accent,
    /** What the line lies on, to keep a gap around the plane. */
    behind: Color = LocalHoldColors.current.surface
) {
    val c = LocalHoldColors.current
    // Taking off, the plane rolls over the line and the line fades behind it.
    val hold by animateFloatAsState(if (held) 1f else 0f, tween(Motion.TAKEOFF, easing = Motion.emphasized), label = "hold")
    val pace = if (hold > 0f) Motion.TAKEOFF else Motion.LONG
    val shown by animateFloatAsState(progress, tween(pace, easing = Motion.decelerate), label = "progress")
    BoxWithConstraints(modifier.heightIn(min = if (marker) 24.dp else 4.dp), Alignment.CenterStart) {
        Canvas(Modifier.size(maxWidth, if (hold > 0f) 24.dp else 4.dp)) {
            trackLine(shown, hold, lineColor, c)
        }
        if (marker) {
            Icon(
                painterResource(R.drawable.ic_plane),
                null,
                Modifier.offset((maxWidth - 20.dp) * shown).background(behind, CircleShape).size(20.dp),
                markerColor
            )
        }
    }
}

/** [hold] fades the hold-short line: 1 while the plane waits at it, 0 without it. */
fun DrawScope.trackLine(progress: Float, hold: Float, holdColor: Color, c: HoldColors) {
    val y = size.height / 2
    val width = 4.dp.toPx()
    val from = lerp(width / 2, HOLD_LINE_END.toPx() + width * 2, hold)
    val to = size.width - width / 2
    drawLine(c.onSurfaceMuted.copy(alpha = 0.3f), Offset(from, y), Offset(to, y), width, StrokeCap.Round)
    if (hold > 0f) holdShortLine(holdColor.copy(alpha = holdColor.alpha * hold))
    if (progress > 0f) {
        val end = Offset(from + (to - from) * progress, y)
        // Neon alone can't be seen on a light page.
        if (c.accent != c.accentFill) drawLine(c.onSurface, Offset(from, y), end, width + 2.dp.toPx(), StrokeCap.Round)
        drawLine(c.accentFill, Offset(from, y), end, width, StrokeCap.Round)
    }
}

private val HOLD_LINE_START = 26.dp
private val HOLD_LINE_END = 38.dp

/**
 * The marking the app is named after: two solid and two dashed lines painted where a taxiway meets a runway.
 * Aircraft wait on the solid side until cleared, just as the marker here waits until the flight departs.
 */
private fun DrawScope.holdShortLine(color: Color) {
    val stroke = 2.dp.toPx()
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
    for (i in 0..3) {
        val x = HOLD_LINE_START.toPx() + i * 4.dp.toPx()
        drawLine(color, Offset(x, 2.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), stroke, pathEffect = dash.takeIf { i > 1 })
    }
}

/**
 * What lies between two flights. Quiet while there is time; a tight one stands out by its surface, icon and words.
 * [seenFrom] is the flight whose page it is on.
 */
@Composable
fun ConnectionRow(connection: Connection, modifier: Modifier = Modifier, seenFrom: Flight? = null, onOpen: (String) -> Unit) {
    val c = LocalHoldColors.current
    val warn = connection.run { tight || missed || lost }
    val other = if (seenFrom?.id == connection.to.id) connection.from else connection.to
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.large))
            .then(if (warn) Modifier.background(c.surfaceOverlay) else Modifier)
            .clickable(onClickLabel = "Open ${other.ident}") { onOpen(other.id) }
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically
    ) {
        val icon = if (warn) R.drawable.ic_warning else R.drawable.ic_schedule
        Icon(painterResource(icon), null, Modifier.size(20.dp), if (warn) c.onSurface else c.onSurfaceMuted)
        Column(Modifier.weight(1f)) {
            Text(connectionTitle(connection).glued(), color = c.onSurface, style = MaterialTheme.typography.titleSmall)
            Text(connectionDetail(connection, seenFrom).glued(), color = c.onSurfaceMuted, style = MaterialTheme.typography.labelMedium)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), c.onSurfaceMuted)
    }
}

/** Inline notice; saved data stays visible underneath. */
@Composable
fun Banner(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val c = LocalHoldColors.current
    Row(
        modifier
            .fillMaxWidth()
            .background(c.surfaceOverlay, RoundedCornerShape(Radius.medium))
            .padding(start = 16.dp, end = 8.dp)
            .heightIn(min = 48.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically
    ) {
        Icon(painterResource(R.drawable.ic_cloud_off), null, Modifier.size(20.dp), c.onSurface)
        Text(text, Modifier.weight(1f).padding(vertical = 8.dp), c.onSurface, style = MaterialTheme.typography.labelMedium)
        action?.invoke()
    }
}
