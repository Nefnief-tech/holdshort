package dev.fabi.holdshort.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.fabi.holdshort.R
import dev.fabi.holdshort.core.Airport
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.Stop
import dev.fabi.holdshort.core.clock
import dev.fabi.holdshort.core.deltaText
import dev.fabi.holdshort.core.stateOf
import dev.fabi.holdshort.core.sunAround
import dev.fabi.holdshort.core.ticketFacts
import dev.fabi.holdshort.sharedFlight
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val NOTCH = 10.dp
private val PRINTED = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/** One of the two parts of a ticket, with a bite out of both corners where they were joined. */
private class TicketPart(private val upper: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { Radius.large.toPx() }
        val n = with(density) { NOTCH.toPx() }
        val (w, h) = size

        // Drawn as the lower part, then turned around for the upper one.
        fun y(v: Float) = if (upper) h - v else v
        fun arc(cx: Float, cy: Float, radius: Float) = Rect(cx - radius, y(cy) - radius, cx + radius, y(cy) + radius)
        val turn = if (upper) -1f else 1f
        return Outline.Generic(
            Path().apply {
                moveTo(n, y(0f))
                lineTo(w - n, y(0f))
                arcTo(arc(w, 0f, n), 180f, -90f * turn, false)
                lineTo(w, y(h - r))
                arcTo(arc(w - r, h - r, r), 0f, 90f * turn, false)
                lineTo(r, y(h))
                arcTo(arc(r, h - r, r), 90f * turn, 90f * turn, false)
                lineTo(0f, y(n))
                arcTo(arc(0f, 0f, n), 90f * turn, -90f * turn, false)
                close()
            }
        )
    }
}

/** A flight as a keepsake: the journey above the perforation, below it what is known about it. Nothing on it is made up. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Ticket(flight: Flight, now: Instant, metric: Boolean, onOpen: () -> Unit) {
    val c = LocalHoldColors.current
    val flown = flight.status.value.down
    // The sky it landed under. A flight that never left stays quiet.
    val sun = if (flown) sunAround(flight, now) else null
    val ink = if (sun != null) onSky else c.onSurface
    Column(
        Modifier
            .sharedFlight(flight.id)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.large))
            .clickable(onClickLabel = "Open flight details", onClick = onOpen)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(TicketPart(upper = true))
                .background(c.surfaceElevated)
                .then(if (sun != null) Modifier.skyAround(sun, from = 0.3f, to = 0.66f, bodies = !largeText()) else Modifier)
                .padding(16.dp),
            Arrangement.spacedBy(16.dp)
        ) {
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Text(flight.ident, color = ink, style = MaterialTheme.typography.titleMedium)
                Text(flight.localDate.format(PRINTED), color = ink, style = MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                val image = aircraftImage(flight, View.SIDE).takeIf { !largeText() }
                val side = if (image != null) Modifier.widthIn(max = 120.dp) else Modifier.weight(1f)
                End(flight.origin, flight.departure, flown, ink, TextAlign.Start, side)
                if (image != null) {
                    Image(image, "to", Modifier.weight(1f), alpha = if (flown) 1f else 0.5f)
                } else {
                    Icon(painterResource(R.drawable.ic_plane), "to", Modifier.size(20.dp), ink)
                }
                End(flight.destination, flight.arrival, flown, ink, TextAlign.End, side)
            }
        }
        val line = c.onSurfaceMuted
        Column(
            Modifier
                .fillMaxWidth()
                .clip(TicketPart(upper = false))
                .background(c.surfaceElevated)
                .drawBehind {
                    val inset = NOTCH.toPx() * 2
                    val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
                    drawLine(line, Offset(inset, 0f), Offset(size.width - inset, 0f), 3.dp.toPx(), pathEffect = dash)
                }
                .padding(16.dp),
            Arrangement.spacedBy(12.dp)
        ) {
            if (!flown) StatusChip(stateOf(flight, now))
            val facts = listOfNotNull(deltaText(flight, now)?.takeIf { flown }?.let { "Arrival" to it }) + ticketFacts(flight, metric)
            Facts(facts)
        }
    }
}

/** Small facts side by side, each under its name. */
@Composable
fun Facts(facts: List<Pair<String, String>>) {
    val c = LocalHoldColors.current
    val columns = if (largeText()) 2 else 3
    facts.chunked(columns).forEach { row ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            for ((label, value) in row) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                    Text(label, color = c.onSurfaceMuted, style = MaterialTheme.typography.labelMedium)
                    Text(value.glued(), color = c.onSurface, style = MaterialTheme.typography.titleSmall)
                }
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun End(airport: Airport, stop: Stop, flown: Boolean, ink: Color, align: TextAlign, modifier: Modifier) {
    Column(modifier, horizontalAlignment = if (align == TextAlign.End) Alignment.End else Alignment.Start) {
        Text(airport.iata, color = ink, style = MaterialTheme.typography.headlineMedium)
        Text(airport.city, color = ink, textAlign = align, style = MaterialTheme.typography.labelMedium)
        Text(
            clock(stop.best, airport),
            color = ink,
            textDecoration = if (flown) null else TextDecoration.LineThrough,
            style = MaterialTheme.typography.labelMedium
        )
    }
}
