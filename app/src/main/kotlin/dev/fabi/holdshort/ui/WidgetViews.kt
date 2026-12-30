package dev.fabi.holdshort.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.text.SpannableString
import android.text.style.StrikethroughSpan
import android.util.SizeF
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import dev.fabi.holdshort.R
import dev.fabi.holdshort.core.Airport
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.FlightState
import dev.fabi.holdshort.core.briefGlance
import dev.fabi.holdshort.core.clock
import dev.fabi.holdshort.core.glance
import dev.fabi.holdshort.core.momentOf
import dev.fabi.holdshort.core.progress
import dev.fabi.holdshort.core.relativeDay
import dev.fabi.holdshort.core.signOf
import dev.fabi.holdshort.core.spokenJourney
import dev.fabi.holdshort.core.stateOf
import dev.fabi.holdshort.data.WidgetLook
import dev.fabi.holdshort.data.openApp
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** Which layout fits. Large text needs more room, so it gets the layout of a smaller widget. */
private enum class Shape { SMALL, STRIP, MEDIUM, LARGE }

private class Fit(size: SizeF, scale: Float, look: WidgetLook) {
    val width = size.width / scale
    val height = size.height / scale
    val shape = when {
        width < 230 -> Shape.SMALL
        height < 110 -> Shape.STRIP
        height < 260 -> Shape.MEDIUM
        else -> Shape.LARGE
    }

    /** Flights below the first one, each a full touch target. */
    val rows = if (shape == Shape.LARGE && look.others) {
        ((height - if (look.aircraft) 280 else 210) / 48).toInt().coerceIn(0, 4)
    } else {
        0
    }
}

/** The cards of the home screen as a widget: [flights] with the one that matters now first. */
fun widgetViews(context: Context, flights: List<Flight>, now: Instant, size: SizeF, look: WidgetLook = WidgetLook()): RemoteViews {
    val lead = flights.firstOrNull() ?: return Painter(context, R.layout.widget_empty, look).empty(size)
    val fit = Fit(size, context.resources.configuration.fontScale.coerceAtLeast(1f), look)
    val layout = when (fit.shape) {
        Shape.SMALL -> R.layout.widget_small
        Shape.STRIP -> R.layout.widget_strip
        Shape.MEDIUM -> R.layout.widget_medium
        Shape.LARGE -> R.layout.widget_large
    }
    return Painter(context, layout, look).flight(lead, now, size, fit).also { views ->
        // A redraw reuses the views on the home screen, with the rows from last time still in them.
        views.removeAllViews(R.id.others)
        flights.drop(1).take(fit.rows).forEach { views.addView(R.id.others, Painter(context, R.layout.widget_row, look).row(it, now)) }
    }
}

/**
 * Fills one layout. Every part has the same name in each of them, and what a layout doesn't have is skipped.
 * Colors come in pairs, so that the widget follows the phone between light and dark without a redraw (from Android 12).
 */
private class Painter(private val context: Context, layout: Int, private val chosen: WidgetLook) {
    private val views = RemoteViews(context.packageName, layout)
    private val density = context.resources.displayMetrics.density
    private val night =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** What it looks like while the phone is light. */
    private val day = if (chosen.dark) DarkColors else LightColors

    private fun color(id: Int, method: String, pick: HoldColors.() -> Color) {
        val (light, dark) = day.pick().toArgb() to DarkColors.pick().toArgb()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColorInt(id, method, light, dark)
        } else {
            views.setInt(id, method, if (night) dark else light)
        }
    }

    private fun text(id: Int, text: CharSequence, pick: HoldColors.() -> Color = { onSurface }) {
        views.setTextViewText(id, text)
        color(id, "setTextColor", pick)
    }

    private fun tint(id: Int, pick: HoldColors.() -> Color) = color(id, "setColorFilter", pick)

    private fun show(id: Int, visible: Boolean) =
        views.setViewVisibility(id, if (visible) android.view.View.VISIBLE else android.view.View.GONE)

    /** How tall one line of text gets, in dp. Android enlarges small text more than large text. */
    private fun line(sp: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, context.resources.displayMetrics) / density * LINE

    fun empty(size: SizeF): RemoteViews {
        tint(R.id.card, { surfaceElevated })
        show(R.id.wash, false)
        val narrow = size.width - 32 < 7 * line(18f)
        val title = line(18f) * if (narrow) 2 else 1
        val room = size.height - 32
        views.setInt(R.id.route, "setMaxLines", if (narrow && room >= title) 2 else 1)
        show(R.id.note, room >= title + 4 + line(13f))
        show(R.id.track, room >= title + 4 + line(13f) + 32)
        val waiting = { c: HoldColors -> TrackLook(marker = true, held = true, c.onSurface, c.accent) }
        track(R.id.track, minOf(size.width - 32, 200f), 0f, waiting)
        text(R.id.route, "Holding short")
        text(R.id.note, "Tap to add a flight", { onSurfaceMuted })
        views.setOnClickPendingIntent(android.R.id.background, context.openApp(null))
        return views
    }

    fun flight(f: Flight, now: Instant, size: SizeF, fit: Fit): RemoteViews {
        val state = stateOf(f, now)
        val struck = state == FlightState.CANCELLED || state == FlightState.DIVERTED
        background(f, struck)
        views.setContentDescription(android.R.id.background, spokenJourney(f, now))
        views.setOnClickPendingIntent(android.R.id.background, context.openApp(f))

        text(R.id.ident, f.ident, { onSurfaceMuted })
        text(R.id.day, "${f.ident} · ${relativeDay(f.localDate, now, ZoneId.systemDefault())}", { onSurfaceMuted })
        chip(state)
        val brief = fit.shape == Shape.SMALL || fit.shape == Shape.STRIP
        sign(f, brief)
        // The airport in the sign needs the room, and where it left is said below.
        text(R.id.route, if (signOf(f)?.airport != null) "To ${f.destination.city}" else "${f.origin.city} to ${f.destination.city}")
        val note = if (brief) briefGlance(f, now) else glance(f, now)
        text(R.id.note, note.glued(), { if (note == "On time") accent else onSurface })
        views.setImageViewResource(R.id.state_icon, LightColors.lookOf(state).icon)
        tint(R.id.state_icon, { lookOf(state).tone })

        times(f, struck)
        val image = if (chosen.aircraft) loadAircraft(context.assets, f, View.SIDE) else null
        val pictured = image != null && (fit.shape == Shape.LARGE || fit.height >= TALL)
        show(R.id.aircraft, pictured)
        if (pictured) {
            views.setImageViewBitmap(R.id.aircraft, image)
            views.setInt(R.id.aircraft, "setImageAlpha", if (struck) 128 else 255)
        }
        // With no room or no picture the journey itself connects the two airports.
        val inner = size.width - 32
        val inline = fit.shape == Shape.STRIP || (fit.shape == Shape.MEDIUM && !pictured)
        show(R.id.track_between, inline)
        show(R.id.track, !inline)
        if (fit.shape == Shape.SMALL) {
            squeeze(size.height - 32)
            // Large text needs the width: the gate matters more than the number, the words more than their icon.
            val roomy = fit.width >= 110
            show(R.id.state_icon, roomy)
            show(R.id.ident, roomy || signOf(f) == null)
            if (!roomy && signOf(f) != null) show(R.id.airline, false)
        }
        val look = { c: HoldColors -> c.trackOf(f, now) }
        if (inline) track(R.id.track_between, inner - 170, progress(f, now), look) else track(R.id.track, inner, progress(f, now), look)
        return views
    }

    /** Gives the [room] in a small widget to what matters most: the time, which flight, how it is doing, then the rest. */
    private fun squeeze(room: Float) {
        var left = room - line(28f)
        listOf(
            R.id.top to maxOf(24f, line(13f)),
            R.id.bottom to 6 + line(13f),
            R.id.moment to 2 + line(13f),
            R.id.track to 28f
        ).forEach { (part, height) ->
            left -= height
            show(part, left >= 0)
        }
    }

    fun row(f: Flight, now: Instant): RemoteViews {
        val state = stateOf(f, now)
        val day = relativeDay(f.localDate, now, ZoneId.systemDefault()).takeIf { it != "Today" }
        val off = state == FlightState.CANCELLED || state == FlightState.DIVERTED
        color(R.id.divider, "setBackgroundColor", { outline })
        text(R.id.route, "${f.origin.iata} to ${f.destination.iata}")
        text(R.id.ident, f.ident, { onSurfaceMuted })
        val time = clock(f.departure.best, f.origin).takeIf { f.departure.best != null }
        text(R.id.departs, if (off) state.label else listOfNotNull(day, time).joinToString(", ").ifEmpty { state.label })
        views.setImageViewResource(R.id.state_icon, LightColors.lookOf(state).icon)
        tint(R.id.state_icon, { lookOf(state).tone })
        views.setContentDescription(R.id.row, "${f.ident}, ${spokenJourney(f, now)}")
        views.setOnClickPendingIntent(R.id.row, context.openApp(f))
        return views
    }

    private fun background(f: Flight, struck: Boolean) {
        tint(R.id.card, { surfaceElevated })
        val airline = chosen.airlineColors && LightColors.airline(f.ident) != null
        show(R.id.wash, airline && !struck)
        show(R.id.airline, airline)
        if (airline) {
            tint(R.id.wash, { checkNotNull(airline(f.ident)) })
            views.setInt(R.id.wash, "setImageAlpha", (HERO_WASH * 255).roundToInt())
            tint(R.id.airline, { checkNotNull(airline(f.ident)) })
        }
    }

    private fun chip(state: FlightState) {
        val look = LightColors.lookOf(state)
        views.setImageViewResource(R.id.chip_fill, if (look.outlined) R.drawable.widget_pill_outline else R.drawable.widget_pill)
        tint(R.id.chip_fill, { lookOf(state).run { fill ?: content } })
        views.setImageViewResource(R.id.chip_icon, look.icon)
        tint(R.id.chip_icon, { lookOf(state).content })
        text(R.id.chip_text, state.label, { lookOf(state).content })
    }

    private fun sign(f: Flight, brief: Boolean) {
        val sign = signOf(f)
        show(R.id.sign, sign != null)
        if (sign == null) return
        tint(R.id.sign_fill, { this.sign })
        views.setImageViewResource(R.id.sign_icon, signIcon(sign.belt))
        tint(R.id.sign_icon, { onSign })
        text(R.id.sign_text, if (brief) sign.value else sign.text, { onSign })
    }

    /** Without times the airports take their place, as in the app. */
    private fun times(f: Flight, struck: Boolean) {
        val timed = f.departure.best != null || f.arrival.best != null
        fun big(at: Airport, time: Instant?): CharSequence = when {
            !timed -> at.iata
            struck -> SpannableString(clock(time, at)).apply { setSpan(StrikethroughSpan(), 0, length, 0) }
            else -> clock(time, at)
        }
        val tone: HoldColors.() -> Color = { if (struck) onSurfaceMuted else onSurface }
        text(R.id.departs, big(f.origin, f.departure.best), tone)
        text(R.id.arrives, big(f.destination, f.arrival.best), tone)
        text(R.id.from, if (timed) f.origin.iata else f.origin.city, { onSurfaceMuted })
        text(R.id.to, if (timed) f.destination.iata else f.destination.city, { onSurfaceMuted })
        val moment = momentOf(f)
        text(R.id.time, if (moment.time != null) big(moment.at, moment.time) else f.destination.iata, tone)
        text(R.id.moment, if (moment.time != null) moment.label else "To ${f.destination.city}", { onSurfaceMuted })
    }

    private fun track(id: Int, width: Float, progress: Float, look: (HoldColors) -> TrackLook) {
        fun of(c: HoldColors) = drawTrack(width.coerceAtLeast(60f), progress, look(c), c)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setIcon(id, "setImageIcon", Icon.createWithBitmap(of(day)), Icon.createWithBitmap(of(DarkColors)))
        } else {
            views.setImageViewBitmap(id, of(if (night) DarkColors else day))
        }
    }

    /** The same line as in the app, as a picture: widgets can't draw. */
    private fun drawTrack(width: Float, progress: Float, look: TrackLook, c: HoldColors): Bitmap {
        val bitmap = createBitmap((width * density).roundToInt(), (24 * density).roundToInt())
        val canvas = Canvas(bitmap.asImageBitmap())
        val size = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, canvas, size) {
            trackLine(progress, if (look.held) 1f else 0f, look.lineColor, c)
            if (look.marker) {
                val plane = 20.dp.toPx()
                val left = (size.width - plane) * progress
                // Leaves a gap around the plane.
                drawCircle(Color.Black, plane / 2, Offset(left + plane / 2, size.height / 2), blendMode = BlendMode.Clear)
                context.getDrawable(R.drawable.ic_plane)?.mutate()?.run {
                    val top = ((size.height - plane) / 2).roundToInt()
                    setBounds(left.roundToInt(), top, (left + plane).roundToInt(), top + plane.roundToInt())
                    setTint(look.markerColor.toArgb())
                    draw(drawContext.canvas.nativeCanvas)
                }
            }
        }
        return bitmap
    }

    private companion object {
        /** From here on there is room for the aircraft between the times. */
        const val TALL = 176f

        /** Line height of the system font without extra padding. */
        const val LINE = 1.18f
    }
}
