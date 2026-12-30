package dev.fabi.holdshort.data

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.nextGlance
import dev.fabi.holdshort.core.widgetFlights
import dev.fabi.holdshort.ui.widgetViews
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One widget that fits itself to any size. It is offered in three, because the picker shows one entry per class. */
sealed class FlightWidget(val start: SizeF) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = redraw(context)

    /** Also sets the alarm for the next redraw, which a restart of the phone clears. */
    private fun redraw(context: Context) {
        val live = EntryPointAccessors.fromApplication(context.applicationContext, Entry::class.java).live()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                live.update()
            } finally {
                pending.finish()
            }
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Entry {
        fun live(): LiveFlight
    }
}

class SmallWidget : FlightWidget(SizeF(160f, 160f))

class MediumWidget : FlightWidget(SizeF(340f, 160f))

class LargeWidget : FlightWidget(SizeF(340f, 380f))

/** Whether the launcher lets an app offer its widgets; most do. */
fun mayAddWidgets(context: Context): Boolean = AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true

/** The launcher asks where to put it. */
fun addWidget(context: Context, kind: FlightWidget) {
    AppWidgetManager.getInstance(context)?.requestPinAppWidget(ComponentName(context, kind.javaClass), null, null)
}

/** Draws the widgets from what is stored. Like the live notification it must never ask a source. */
@Singleton
class Widgets @Inject constructor(@param:ApplicationContext private val context: Context) {
    // Null on devices without widgets.
    private val manager: AppWidgetManager? = AppWidgetManager.getInstance(context)

    private fun placed(): List<Pair<Int, SizeF>> = listOf(SmallWidget(), MediumWidget(), LargeWidget()).flatMap { kind ->
        manager?.getAppWidgetIds(ComponentName(context, kind.javaClass)).orEmpty().map { it to kind.start }
    }

    private fun IntArray?.orEmpty() = this ?: IntArray(0)

    /** How long the picture stays right; null without widgets or flights. */
    fun next(flights: List<Flight>, now: Instant): Duration? = if (placed().isEmpty()) null else nextGlance(flights, now)

    suspend fun draw(flights: List<Flight>, now: Instant, look: WidgetLook) = withContext(Dispatchers.Default) {
        val shown = widgetFlights(flights, now, ZoneId.systemDefault())
        placed().forEach { (id, start) ->
            val views = sizesOf(id, start).associateWith { widgetViews(context, shown, now, it, look) }
            val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) RemoteViews(views) else views.values.first()
            manager?.updateAppWidget(id, all)
        }
    }

    /** Every size it can take, upright and sideways. Before Android 12 only the upright one. */
    private fun sizesOf(id: Int, start: SizeF): List<SizeF> {
        val options = manager?.getAppWidgetOptions(id) ?: return listOf(start)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            // More than 16 are refused.
            if (!sizes.isNullOrEmpty()) return sizes.distinct().take(16)
        }
        val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        return listOf(if (width > 0 && height > 0) SizeF(width.toFloat(), height.toFloat()) else start)
    }
}
