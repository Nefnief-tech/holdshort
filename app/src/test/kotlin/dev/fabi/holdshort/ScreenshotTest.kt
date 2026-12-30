package dev.fabi.holdshort

import android.appwidget.AppWidgetManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.test.espresso.Espresso
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.fabi.holdshort.core.Aircraft
import dev.fabi.holdshort.core.AircraftPosition
import dev.fabi.holdshort.core.ApiKeys
import dev.fabi.holdshort.core.Extras
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.Inbound
import dev.fabi.holdshort.core.Provider
import dev.fabi.holdshort.core.Sky
import dev.fabi.holdshort.core.Sourced
import dev.fabi.holdshort.core.Weather
import dev.fabi.holdshort.core.connectionFrom
import dev.fabi.holdshort.data.Settings
import dev.fabi.holdshort.data.WidgetLook
import dev.fabi.holdshort.ui.AddFlightSheet
import dev.fabi.holdshort.ui.DetailContent
import dev.fabi.holdshort.ui.HistoryList
import dev.fabi.holdshort.ui.HoldshortTheme
import dev.fabi.holdshort.ui.LocalHoldColors
import dev.fabi.holdshort.ui.Screen
import dev.fabi.holdshort.ui.SearchState
import dev.fabi.holdshort.ui.SettingsContent
import dev.fabi.holdshort.ui.TripsContent
import dev.fabi.holdshort.ui.WelcomeScreen
import dev.fabi.holdshort.ui.barSky
import dev.fabi.holdshort.ui.glued
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val NOW: Instant = Instant.parse("2026-12-27T12:00:00Z")

/** Every state in light and dark, at normal and doubled text size. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h1000dp-420dpi", application = android.app.Application::class)
class ScreenshotTest(private val dark: Boolean, private val scale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0} scale={1}")
        fun variants() = listOf(true, false).flatMap { d -> listOf(1f, 2f).map { arrayOf<Any>(d, it) } }
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val samples = Samples.all(NOW)

    @Before fun fixZone() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))

    private fun show(content: @Composable () -> Unit) {
        // The in-air dot pulses forever, so drive the clock by hand.
        compose.mainClock.autoAdvance = false
        // Sheets take the text size from the system, not from what surrounds them.
        RuntimeEnvironment.setFontScale(scale)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                HoldshortTheme(dark) { Box(Modifier.fillMaxSize().background(LocalHoldColors.current.surface)) { content() } }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
    }

    private fun shoot(name: String) {
        val variant = (if (dark) "dark" else "light") + "_${scale.toInt()}x"
        compose.onRoot().captureRoboImage("src/test/screenshots/${name}_$variant.png")
    }

    /** Without a forecast some flights show daylight only. */
    private fun extras(state: String): Extras {
        fun weather(celsius: Double, sky: Sky) = Sourced(Weather(celsius, sky), Provider.OPEN_METEO, NOW)
        return when (state) {
            "in_air" -> Extras(
                weather(2.0, Sky.PARTLY_CLOUDY),
                weather(-3.0, Sky.SNOW),
                Sourced(Aircraft("Airbus A340 642", "D-AIHI", "Lufthansa"), Provider.ADSBDB, NOW)
            )
            "boarding" -> Extras(weather(4.0, Sky.CLEAR), weather(9.0, Sky.RAIN))
            "delayed" -> Extras(weather(1.0, Sky.FOG), weather(12.0, Sky.THUNDER))
            "on_time" -> Extras(weather(11.0, Sky.CLEAR), weather(3.0, Sky.OVERCAST))
            else -> Extras()
        }
    }

    private fun detail(state: String) {
        val flight = samples.getValue(state)
        show {
            Screen(flight.ident, {}, sky = barSky(flight, NOW)) { padding ->
                Box(Modifier.padding(padding)) {
                    DetailContent(flight, NOW, null, {}, extras(state), home = ZoneId.of("Europe/Berlin"))
                }
            }
        }
        shoot("detail_$state")
    }

    @Test fun onTime() = detail("on_time")

    @Test fun delayed() {
        detail("delayed")
        compose.onNodeWithContentDescription(
            "Delayed. Departs Frankfurt am Main gate B12 at 15:10, 35 min late, arrives Madrid at 17:50."
        ).assertExists()
        compose.onNodeWithText("Gate changed 4 min ago".glued()).assertExists()
    }

    @Test fun connections() {
        val all = listOf("delayed", "on_time").map(samples::getValue)
        val tight = connectionFrom(all.first(), all)
        val easy = tight?.copy(from = samples.getValue("landed"), to = all.first(), minutes = 85)
        var opened = ""
        show { DetailContent(all.first(), NOW, null, {}, connections = easy to tight, onOpen = { opened = it }) }
        shoot("detail_connections")
        tap("Only 10 min in Madrid".glued())
        assertEquals(all.last().id, opened)
    }

    @Test fun inbound() {
        val flight = samples.getValue("delayed")
        val at = AircraftPosition(45.9, 2.9, 36_000, 430, 45.0, NOW, Provider.ADSB_LOL)
        val leg = flight.destination to flight.origin
        val coming = Inbound("D-AIUA", at, leg, lands = NOW.plusSeconds(4_500))
        show { DetailContent(flight, NOW, null, {}, extras("delayed"), inbound = coming, onInbound = {}) }
        shoot("detail_inbound")
        compose.onNodeWithText("Your plane is coming from Madrid").assertExists()
    }

    @Test fun overdue() = detail("overdue")

    @Test fun leftLate() = detail("left_late")

    @Test fun boarding() = detail("boarding")

    @Test fun taxiing() = detail("taxiing")

    @Test fun taxiIn() = detail("taxi_in")

    @Test fun inAir() = detail("in_air")

    @Test fun landed() = detail("landed")

    @Test fun cancelled() = detail("cancelled")

    @Test fun diverted() = detail("diverted")

    @Test fun stale() = detail("stale")

    @Test fun noData() = detail("no_data")

    @Test fun keylessWaiting() = detail("waiting")

    @Test fun keylessInAir() = detail("tracked")

    private val flown = listOf("landed", "past", "cancelled").map(samples::getValue)

    private fun home(flights: List<Flight>, error: String? = null, onOpen: (String) -> Unit = {}, onAdd: () -> Unit = {}) =
        show { TripsContent(flights, NOW, error, false, {}, onOpen, onAdd, {}, {}, flown) }

    @Test fun trips() {
        var opened = ""
        var adding = 0
        home(
            samples.filterKeys {
                it !in setOf("past", "overdue", "left_late")
            }.values.toList(),
            onOpen = { opened = it },
            onAdd = { adding++ }
        )
        shoot("trips")
        compose.onNodeWithText("LH400 · Today").performClick()
        assertEquals("LH400-2026-12-27-FRA", opened)
        compose.onNodeWithText("Also in the air").assertExists()
        compose.onNodeWithContentDescription("Add a flight").performClick()
        assertEquals(1, adding)
    }

    /** Shrunk, it covers less of the cards; it can still be found and used. */
    @Test fun `the add button makes room while scrolling down`() {
        home(samples.values.toList())
        fun width() = compose.onNodeWithContentDescription("Add a flight").fetchSemanticsNode().size.width

        fun drag(by: Float) {
            compose.onNode(hasScrollToIndexAction()).performTouchInput { swipe(center, center + Offset(0f, by), 400) }
            settle()
        }
        val wide = width()
        drag(-600f)
        assertTrue(width() < wide / 2, "${width()} of $wide")
        shoot("trips_scrolled")
        drag(150f)
        assertEquals(wide, width())
    }

    @Test fun tripsNextFlight() {
        home(listOf("delayed", "cancelled", "scheduled").map(samples::getValue))
        shoot("trips_next")
    }

    @Test fun tripsConnection() {
        home(listOf("delayed", "on_time").map(samples::getValue))
        shoot("trips_connection")
    }

    @Test fun tripsEmptyOffline() {
        home(emptyList(), "No connection. Showing saved data.")
        shoot("trips_empty")
    }

    /** By swiping: the ripple of a tapped button runs in real time and would change the pictures. */
    private fun turnPage() {
        compose.onRoot().performTouchInput { swipe(center + Offset(width / 3f, 0f), center - Offset(width / 3f, 0f), 200) }
        settle()
    }

    @Test fun `the introduction leads to the first flight`() {
        val asked = mutableListOf<String>()
        show { WelcomeScreen(keyless = true, { asked += "flight" }, { asked += "skip" }, { asked += "key" }) }
        shoot("welcome_1")
        // Hidden until the last page.
        compose.onNodeWithText("Add a key").assertDoesNotExist()
        turnPage()
        shoot("welcome_2")
        turnPage()
        shoot("welcome_3")
        tap("Add a key", scroll = false)
        tap("Add your first flight", scroll = false)
        assertEquals(listOf("key", "flight"), asked)
    }

    @Test fun `with a key the introduction says so`() {
        show { WelcomeScreen(keyless = false, {}, {}, onKey = null) }
        repeat(2) { turnPage() }
        shoot("welcome_again")
        compose.onNodeWithText("Add a key").assertDoesNotExist()
    }

    @Test fun `the introduction can be tapped through or skipped`() {
        val asked = mutableListOf<String>()
        show { WelcomeScreen(keyless = false, { asked += "done" }, { asked += "skip" }, onKey = null) }
        tap("Skip", scroll = false)
        repeat(2) { tap("Next", scroll = false) }
        tap("Done", scroll = false)
        assertEquals(listOf("skip", "done"), asked)
    }

    @Test fun historyEmpty() {
        show { HistoryList(emptyList(), NOW, true) {} }
        shoot("history_empty")
    }

    /** The aircraft at night, and a ticket of a flight that landed then. */
    @Test fun night() {
        val late = Samples.all(NOW.minusSeconds(14 * 3600))
        show {
            Column {
                Box(Modifier.weight(1f)) { HistoryList(listOf(late.getValue("landed")), NOW, true) {} }
                Box(Modifier.weight(1f)) { DetailContent(late.getValue("delayed"), NOW.minusSeconds(14 * 3600), null, {}) }
            }
        }
        shoot("night")
    }

    @Test fun history() {
        var opened = ""
        show { HistoryList(listOf("landed", "past", "cancelled").map(samples::getValue), NOW, true) { opened = it } }
        shoot("history")
        compose.onNodeWithText("LH123").performClick()
        assertEquals("LH123-2026-12-27-MUC", opened)
    }

    private val configured = Settings(ApiKeys(aviationstack = "demo", skylink = "demo"))
    private val used = mapOf(Provider.SKYLINK to 212, Provider.AVIATIONSTACK to 14)

    /** Sheets are windows of their own, so take the whole screen. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shootSheet(name: String) {
        settle()
        captureScreenRoboImage("src/test/screenshots/${name}_${if (dark) "dark" else "light"}_${scale.toInt()}x.png")
    }

    /** A sheet first opens its window, then slides in. */
    private fun settle() = repeat(4) {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun tap(text: String, scroll: Boolean = true) {
        // Scrolling only works while the clock runs by itself.
        compose.mainClock.autoAdvance = scroll
        val node = compose.onNodeWithText(text)
        if (scroll) node.performScrollTo()
        compose.mainClock.autoAdvance = false
        node.performClick()
        settle()
    }

    @Test fun settings() {
        show { SettingsContent(configured, used, onSave = {}) {} }
        shoot("settings")
        tap("Data and credits")
        shootSheet("sheet_credits")
        tap("adsb.fi", scroll = false)
        assertEquals("https://adsb.fi", shadowOf(compose.activity).nextStartedActivity?.dataString)
    }

    @Test fun `widget choices apply at once`() {
        shadowOf(AppWidgetManager.getInstance(RuntimeEnvironment.getApplication())).setRequestPinAppWidgetSupported(true)
        var saved by mutableStateOf(configured)
        show { SettingsContent(saved, used, onSave = { saved = it }) {} }
        tap("Widgets")
        shootSheet("sheet_widgets")
        tap("Aircraft picture")
        tap("Always dark")
        assertEquals(configured.copy(widgets = WidgetLook(aircraft = false, dark = true)), saved)
    }

    @Test fun `a key is saved only with Save`() {
        var saved: Settings? = null
        show { SettingsContent(configured, used, onSave = { saved = it }) {} }
        tap("SkyLink")
        shootSheet("sheet_service")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("SkyLink key").performTextReplacement("new")
        settle()
        // Going back must not lose what was typed; Cancel is the way to discard it.
        Espresso.pressBack()
        settle()
        compose.onNodeWithText("SkyLink key").assertExists()
        tap("Cancel", scroll = false)
        compose.onNodeWithText("SkyLink key").assertDoesNotExist()
        assertEquals(null, saved)

        tap("SkyLink")
        compose.onNodeWithText("SkyLink key").performTextReplacement("new")
        compose.onNodeWithText("Monthly limit").performTextReplacement("5000")
        settle()
        tap("Save", scroll = false)
        assertEquals(configured.copy(keys = configured.keys.copy(skylink = "new"), skylinkBudget = 5000), saved)
    }

    @Test fun `deleting asks first`() {
        var deleted = 0
        show { SettingsContent(configured, used, onSave = {}) { deleted++ } }
        tap("Delete my data")
        shootSheet("sheet_delete")
        tap("Cancel", scroll = false)
        assertEquals(0, deleted)
        tap("Delete my data")
        tap("Delete everything")
        assertEquals(1, deleted)
    }

    private val today = LocalDate.parse("2026-12-27")

    @Test fun `a flight is found, then added`() {
        var state by mutableStateOf<SearchState>(SearchState.Idle)
        val asked = mutableListOf<Pair<String, LocalDate>>()
        var added: Flight? = null
        val flight = samples.getValue("on_time")
        show {
            AddFlightSheet(state, NOW, { ident, day ->
                asked += ident to day
                state = SearchState.Found(listOf(flight))
            }, { state = SearchState.Idle }, {}) { added = it }
        }
        shootSheet("add_start")
        compose.onNodeWithText("Find").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Flight number").performTextReplacement("IB3201")
        tap("Tomorrow")
        tap("Find", scroll = false)
        assertEquals(listOf("IB3201" to today.plusDays(1)), asked)
        shootSheet("add_found")
        // Another number needs another search.
        compose.onNodeWithContentDescription("Flight number").performTextReplacement("IB320")
        settle()
        tap("Find", scroll = false)
        tap("IB3201 · Today")
        assertEquals(flight, added)
    }

    @Test fun `the keyboard waits until the sheet stands still`() {
        var open by mutableStateOf(false)
        show { if (open) AddFlightSheet(SearchState.Idle, NOW, { _, _ -> }, {}, {}) {} }
        open = true
        val tops = mutableListOf<Float>()
        fun field() = compose.onAllNodesWithContentDescription("Flight number").fetchSemanticsNodes().firstOrNull()
        while (field()?.config?.getOrNull(SemanticsProperties.Focused) != true) {
            check(tops.size < 200) { "never focused" }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            field()?.let { tops += it.positionOnScreen.y }
        }
        val atFocus = tops.last()
        settle()
        assertTrue(tops.distinct().size > 3, "the sheet was seen moving: $tops")
        assertEquals(field()?.positionOnScreen?.y, atFocus)
    }

    @Test fun `a tap adds one of several flights`() {
        var added: Flight? = null
        val flights = listOf(samples.getValue("on_time"), samples.getValue("waiting"))
        show { AddFlightSheet(SearchState.Found(flights), NOW, { _, _ -> }, {}, {}) { added = it } }
        settle()
        shootSheet("add_several")
        tap("LH404 · Today")
        assertEquals(flights.last(), added)
    }

    @Test fun `any other day comes from the calendar in the sheet`() {
        // Years ahead, because the calendar rings the real today, which would change the picture every day.
        val later = Instant.parse("2032-12-27T12:00:00Z")
        val asked = mutableListOf<LocalDate>()
        show { AddFlightSheet(SearchState.Idle, later, { _, day -> asked += day }, {}, {}) {} }
        settle()
        compose.onNodeWithContentDescription("Flight number").performTextReplacement("LH400")
        tap("Other day")
        shootSheet("add_calendar")
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("30", substring = true).performScrollTo().performClick()
        compose.mainClock.autoAdvance = false
        settle()
        compose.onNodeWithText("Thu 30 Dec").assertExists()
        tap("Find", scroll = false)
        assertEquals(listOf(LocalDate.parse("2032-12-30")), asked)
    }

    @Test fun sourcesSheet() {
        show { DetailContent(samples.getValue("delayed"), NOW, null, {}, extras("delayed")) }
        compose.onNodeWithText("Sources").assertDoesNotExist()
        tap("Details")
        shoot("detail_unfolded")
        tap("Sources")
        shootSheet("sheet_sources")
    }

    @Test fun `the page puts what matters now first`() {
        var flight by mutableStateOf(samples.getValue("delayed"))
        show { DetailContent(flight, NOW, null, {}, map = { Text("Map") }) }
        fun order() = listOf("Departure", "Map", "Arrival").sortedBy {
            compose.onNodeWithText(if (it == "Map") it else "$it ·", substring = it != "Map").fetchSemanticsNode().positionInRoot.y
        }
        assertEquals(listOf("Departure", "Map", "Arrival"), order())
        flight = samples.getValue("in_air")
        settle()
        assertEquals(listOf("Map", "Arrival", "Departure"), order())
        flight = samples.getValue("landed")
        settle()
        assertEquals(listOf("Arrival", "Map", "Departure"), order())
    }

    @Test fun `takeoff and a new gate are seen, then all stands still`() {
        var flight by mutableStateOf(samples.getValue("delayed"))
        show { DetailContent(flight, NOW, null, {}) }
        val gate = flight.departure.gate
        val moved = flight.departure.copy(gate = gate?.copy(value = "B40"), estimated = flight.departure.scheduled)
        flight = flight.copy(departure = moved)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(200)
        shoot("moment_gate")
        settle()
        compose.onNodeWithText("B40").assertExists()
        compose.onNodeWithText("14:35").assertExists()
        flight = flight.copy(status = samples.getValue("in_air").status)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        shoot("moment_takeoff")
        val vibrator = RuntimeEnvironment.getApplication().getSystemService(android.os.Vibrator::class.java)
        assertTrue(shadowOf(vibrator).isVibrating, "takeoff is felt")
    }
}
