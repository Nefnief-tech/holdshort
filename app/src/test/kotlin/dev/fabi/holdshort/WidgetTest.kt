package dev.fabi.holdshort

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.SizeF
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.graphics.createBitmap
import com.github.takahirom.roborazzi.captureRoboImage
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.data.WidgetLook
import dev.fabi.holdshort.ui.widgetViews
import java.time.Instant
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val NOW: Instant = Instant.parse("2026-12-27T12:00:00Z")

private val SIZES = listOf(
    SizeF(160f, 90f),
    SizeF(160f, 160f),
    SizeF(340f, 80f),
    SizeF(340f, 158f),
    SizeF(340f, 200f),
    SizeF(340f, 382f)
)

/** Every size, drawn the way a launcher does. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h1000dp-420dpi", application = android.app.Application::class)
class WidgetTest(private val dark: Boolean, private val scale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0} scale={1}")
        fun variants() = listOf(true, false).flatMap { d -> listOf(1f, 2f).map { arrayOf<Any>(d, it) } }
    }

    private val samples = Samples.all(NOW)

    @Before fun fix() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
        RuntimeEnvironment.setQualifiers(if (dark) "+night" else "+notnight")
        RuntimeEnvironment.setFontScale(scale)
    }

    private fun draw(flights: List<Flight>, size: SizeF, look: WidgetLook): Bitmap {
        val context = RuntimeEnvironment.getApplication()
        val density = context.resources.displayMetrics.density
        val (w, h) = (size.width * density).roundToInt() to (size.height * density).roundToInt()
        val parent = FrameLayout(context)
        parent.addView(widgetViews(context, flights, NOW, size, look).apply(context, parent))
        parent.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        parent.layout(0, 0, w, h)
        return createBitmap(w, h).also { parent.draw(Canvas(it)) }
    }

    /** All sizes below each other in one picture. */
    private fun shoot(name: String, flights: List<Flight>, look: WidgetLook = WidgetLook()) {
        val drawn = SIZES.map { draw(flights, it, look) }
        val sheet = createBitmap(drawn.maxOf { it.width }, drawn.sumOf { it.height + 24 })
        val canvas = Canvas(sheet)
        canvas.drawColor(0xFF7A8794.toInt())
        drawn.fold(0f) { y, one ->
            canvas.drawBitmap(one, 0f, y, null)
            y + one.height + 24
        }
        sheet.captureRoboImage("src/test/screenshots/widget_${name}_${if (dark) "dark" else "light"}_${scale.toInt()}x.png")
    }

    private fun state(name: String, vararg others: String) = shoot(name, (listOf(name) + others).map(samples::getValue))

    @Test fun delayed() = state("delayed", "on_time", "cancelled", "scheduled")

    /** For the website, which shows no airline's paint. */
    @Test fun website() = shoot(
        "website",
        listOf(samples.getValue("delayed").copy(callsign = null)) + listOf("on_time", "cancelled", "scheduled").map(samples::getValue)
    )

    @Test fun plain() = shoot(
        "plain",
        listOf("delayed", "on_time", "cancelled", "scheduled").map(samples::getValue),
        WidgetLook(aircraft = false, airlineColors = false, dark = true)
    )

    @Test fun inAir() = state("in_air", "delayed")

    @Test fun taxiIn() = state("taxi_in")

    @Test fun cancelled() = state("cancelled")

    @Test fun stale() = state("stale")

    @Test fun waiting() = state("waiting")

    @Test fun empty() = shoot("empty", emptyList())

    @Test fun `redrawing does not pile up flights`() {
        val context = RuntimeEnvironment.getApplication()
        RuntimeEnvironment.setFontScale(1f)
        val flights = listOf("delayed", "on_time", "cancelled").map(samples::getValue)
        val size = SIZES.last()
        val view = widgetViews(context, flights, NOW, size).apply(context, FrameLayout(context))
        val others = view.findViewById<ViewGroup>(R.id.others)
        repeat(3) { widgetViews(context, flights, NOW, size).reapply(context, view) }
        assertEquals(2, others.childCount)
        widgetViews(context, flights.take(1), NOW, size).reapply(context, view)
        assertEquals(0, others.childCount)
    }

    @Test fun `it speaks the whole journey`() {
        val context = RuntimeEnvironment.getApplication()
        val view = widgetViews(context, listOf(samples.getValue("delayed")), NOW, SIZES[1]).apply(context, FrameLayout(context))
        assertEquals(
            "Delayed. Departs Frankfurt am Main gate B12 at 15:10, 35 min late, arrives Madrid at 17:50.",
            view.contentDescription
        )
    }
}
