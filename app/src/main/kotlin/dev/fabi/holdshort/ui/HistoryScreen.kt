package dev.fabi.holdshort.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.distanceText
import dev.fabi.holdshort.core.duration
import dev.fabi.holdshort.core.isPast
import dev.fabi.holdshort.core.routesOf
import dev.fabi.holdshort.core.statsOf
import java.time.Instant

@Composable
fun HistoryScreen(vm: TripsViewModel, onBack: () -> Unit, onGlobe: () -> Unit, onOpen: (String) -> Unit) {
    val all by vm.flights.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val now = rememberNow()
    Screen("History", onBack, large = true) { padding ->
        val past = all?.filter { isPast(it, now) }
        val routes = remember(past) { routesOf(past.orEmpty()) }
        val globe: (@Composable () -> Unit)? = settings?.takeIf { routes.isNotEmpty() }?.let { s ->
            { Globe(routes, s.mapbox, onGlobe) }
        }
        HistoryList(past, now, settings?.metric != false, Modifier.padding(padding), globe, onOpen)
    }
}

/** Stands still, so that the page scrolls; a tap opens the one to turn. */
@Composable
private fun Globe(routes: List<Flight>, mapbox: String?, onOpen: () -> Unit) {
    val label = if (routes.size == 1) "Globe with your route" else "Globe with your ${routes.size} routes"
    Box(Modifier.fillMaxWidth().height(320.dp)) {
        RoutesGlobe(routes, mapbox, Modifier.fillMaxSize(), whole = true)
        Box(
            Modifier.fillMaxSize()
                .clickable(onClickLabel = "Open the globe", role = Role.Button, onClick = onOpen)
                .semantics { contentDescription = label }
        )
    }
}

@Composable
fun HistoryList(
    past: List<Flight>?,
    now: Instant,
    metric: Boolean,
    modifier: Modifier = Modifier,
    globe: (@Composable () -> Unit)? = null,
    onOpen: (String) -> Unit
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (past == null) return@LazyColumn
        if (past.isEmpty()) {
            item { NoTickets() }
            return@LazyColumn
        }
        if (past.any { it.status.value.down }) item { Flown(past, metric, globe) }
        past.sortedByDescending { it.date }.groupBy { it.localDate.year }.forEach { (year, flights) ->
            item(year) {
                Text("$year", Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            }
            items(flights, { it.id }) { f -> Ticket(f, now, metric) { onOpen(f.id) } }
        }
    }
}

/** The way so far as the one big number, what it is made of below. */
@Composable
private fun Flown(past: List<Flight>, metric: Boolean, globe: (@Composable () -> Unit)?) {
    val c = LocalHoldColors.current
    val s = statsOf(past)
    val laps = s.distanceKm / 40_075.0
    val more = listOfNotNull(
        "%.1f times around the Earth".format(laps).takeIf { laps >= 0.1 },
        "${s.delayedFlights} arrived late".takeIf { s.delayedFlights > 0 }
    )
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(distanceText(s.distanceKm, metric), color = c.onSurface, style = MaterialTheme.typography.displayLarge)
            Text((listOf("flown") + more).joinToString(" · "), color = c.onSurfaceMuted, style = MaterialTheme.typography.bodyLarge)
        }
        globe?.invoke()
        Facts(listOf("Flights" to "${s.flights}", "Airports" to "${s.airports}", "Time" to duration(s.airMinutes)))
    }
}

@Composable
private fun NoTickets() {
    val c = LocalHoldColors.current
    Column(Modifier.fillMaxWidth().padding(top = 96.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
        TrackLine(1f, Modifier.width(200.dp), marker = true, held = false, markerColor = c.onSurfaceMuted)
        Text("No tickets yet", color = c.onSurface, style = MaterialTheme.typography.titleLarge)
        Text(
            "After landing, every flight you track is kept here as a ticket.",
            color = c.onSurfaceMuted,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}
