package dev.fabi.holdshort

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.fabi.holdshort.core.Aircraft
import dev.fabi.holdshort.core.AircraftPosition
import dev.fabi.holdshort.core.Extras
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.FlightStatus
import dev.fabi.holdshort.core.Inbound
import dev.fabi.holdshort.core.Provider
import dev.fabi.holdshort.core.Sky
import dev.fabi.holdshort.core.Sourced
import dev.fabi.holdshort.core.Stop
import dev.fabi.holdshort.core.Weather
import dev.fabi.holdshort.ui.DetailContent
import dev.fabi.holdshort.ui.HistoryList
import dev.fabi.holdshort.ui.HoldshortTheme
import dev.fabi.holdshort.ui.LocalHoldColors
import dev.fabi.holdshort.ui.Screen
import dev.fabi.holdshort.ui.TripsContent
import dev.fabi.holdshort.ui.barSky
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.Test
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The app screens on the website: LH1112 from gate to belt. tools/website.sh turns them into the pictures there. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
class WebsiteShots {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val planned = Instant.parse("2026-12-27T12:00:00Z")
    private val samples = Samples.all(planned)

    /** Without its callsign it is in no airline's paint: these pictures advertise the app. */
    private val waiting = samples.getValue("delayed").copy(callsign = null)
    private val zone = ZoneId.of("Europe/Berlin")

    @Before fun fixZone() = TimeZone.setDefault(TimeZone.getTimeZone(zone))

    private fun at(minutes: Long) = planned.plusSeconds(minutes * 60)

    /** The same flight later on; its sources were asked two minutes ago. */
    private fun later(status: FlightStatus, now: Instant): Flight {
        val seen = now.minusSeconds(120)

        fun <T> said(value: T) = Sourced(value, Provider.AEROAPI, seen)
        fun Stop.asked() = copy(
            scheduled?.let { said(it.value) },
            estimated?.let { said(it.value) },
            null,
            gate?.let { said(it.value) },
            terminal?.let { said(it.value) }
        )
        val gone = status.airborne || status.down
        val out = waiting.departure.asked()
        val into = waiting.arrival.asked()
        return waiting.copy(
            status = said(status),
            fetchedAt = seen,
            departure = out.copy(
                estimated = if (gone) null else out.estimated,
                actual = if (gone) said(at(132)) else null
            ),
            arrival = into.copy(
                gate = if (gone) said("J48") else null,
                baggage = if (status.down) said("Belt 14") else null,
                estimated = if (status.down) null else into.estimated,
                actual = if (status.down) said(at(286)) else null
            )
        )
    }

    private fun shoot(name: String, now: Instant, bar: Color?, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            HoldshortTheme(true) {
                val c = LocalHoldColors.current
                Column(Modifier.fillMaxSize().background(c.surface)) {
                    Row(
                        Modifier.fillMaxWidth().background(bar ?: c.surface).height(40.dp).padding(horizontal = 24.dp),
                        Arrangement.SpaceBetween,
                        Alignment.CenterVertically
                    ) {
                        val clock = now.atZone(zone).toLocalTime().toString().take(5)
                        Text(clock, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(Modifier.weight(1f)) { content() }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onRoot().captureRoboImage("src/test/website/$name.png")
    }

    private fun page(name: String, flight: Flight, now: Instant, inbound: Inbound? = null) = shoot(name, now, barSky(flight, now)) {
        fun weather(celsius: Double, sky: Sky) = Sourced(Weather(celsius, sky), Provider.OPEN_METEO, now)
        val extras = Extras(
            weather(4.0, Sky.PARTLY_CLOUDY),
            weather(12.0, Sky.CLEAR),
            Sourced(Aircraft("A320 214", "D-AIZS", "Lufthansa"), Provider.ADSBDB, now)
        )
        Screen(flight.ident, {}, sky = barSky(flight, now)) { padding ->
            Box(Modifier.padding(padding)) {
                DetailContent(flight, now, null, {}, extras, home = zone, inbound = inbound, onInbound = {})
            }
        }
    }

    @Test fun home() = shoot("home", planned, null) {
        TripsContent(listOf(waiting, samples.getValue("on_time")), planned, null, false, {}, {}, {}, {}, {})
    }

    @Test fun gate() {
        val at = AircraftPosition(45.9, 2.9, 36_000, 430, 45.0, planned, Provider.ADSB_LOL)
        page("gate", waiting, planned, Inbound("D-AIZS", at, waiting.destination to waiting.origin, lands = at(75)))
    }

    @Test fun boarding() = page("boarding", later(FlightStatus.BOARDING, at(108)), at(108))

    @Test fun taxi() = page(
        "taxi",
        later(FlightStatus.BOARDING, at(127)).copy(taxiing = Sourced(true, Provider.ADSB_LOL, at(127))),
        at(127)
    )

    @Test fun air() = page("air", later(FlightStatus.EN_ROUTE, at(215)), at(215))

    @Test fun landed() = page("landed", later(FlightStatus.ARRIVED, at(292)), at(292))

    @Test fun tickets() {
        val now = at(330)
        shoot("tickets", now, null) {
            Screen("History", {}) { padding ->
                Box(Modifier.padding(padding)) {
                    HistoryList(listOf(later(FlightStatus.ARRIVED, now), samples.getValue("landed"), samples.getValue("past")), now, true) {
                    }
                }
            }
        }
    }
}
