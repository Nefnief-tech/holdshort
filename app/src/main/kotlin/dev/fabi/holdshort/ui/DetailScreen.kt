package dev.fabi.holdshort.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.fabi.holdshort.R
import dev.fabi.holdshort.core.Airport
import dev.fabi.holdshort.core.Connection
import dev.fabi.holdshort.core.Extras
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.FlightState
import dev.fabi.holdshort.core.Inbound
import dev.fabi.holdshort.core.Phase
import dev.fabi.holdshort.core.Punctuality
import dev.fabi.holdshort.core.Sourced
import dev.fabi.holdshort.core.Stop
import dev.fabi.holdshort.core.Weather
import dev.fabi.holdshort.core.ago
import dev.fabi.holdshort.core.beltNumber
import dev.fabi.holdshort.core.canFollow
import dev.fabi.holdshort.core.clock
import dev.fabi.holdshort.core.freshnessText
import dev.fabi.holdshort.core.hasInbound
import dev.fabi.holdshort.core.inboundText
import dev.fabi.holdshort.core.phaseOf
import dev.fabi.holdshort.core.punctuality
import dev.fabi.holdshort.core.signOf
import dev.fabi.holdshort.core.stateOf
import dev.fabi.holdshort.core.timeThere
import dev.fabi.holdshort.sharedFlight
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(vm: FlightViewModel, onBack: () -> Unit, onOpen: (String) -> Unit, onInbound: () -> Unit, onMap: () -> Unit) {
    val flight by vm.flight.collectAsStateWithLifecycle()
    val extras by vm.extras.collectAsStateWithLifecycle()
    val connections by vm.connections.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    var deleting by rememberSaveable { mutableStateOf(false) }
    val now = rememberNow()

    val airborne = flight?.takeIf { it.status.value.airborne }
    val followed = flight?.takeIf { canFollow(it, now) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { vm.catchUp() }
    LaunchedEffect(followed?.id) {
        if (followed != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.follow(followed, full = false) }
    }
    val inbound by vm.inbound.collectAsStateWithLifecycle()
    val coming = flight?.takeIf { hasInbound(it, now) }
    LaunchedEffect(coming?.id, coming?.registration) {
        if (coming != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.watchInbound() }
    }
    val landed = flight?.takeIf { it.status.value.down }
    LaunchedEffect(landed?.id) { if (landed != null) vm.recall(landed) }

    if (deleting) {
        ConfirmSheet(
            "Remove ${flight?.ident ?: "this flight"}?",
            "It disappears from your trips and history, and alerts stop.",
            "Remove flight",
            { deleting = false }
        ) { vm.delete(onBack) }
    }

    Screen(
        flight?.ident.orEmpty(),
        onBack,
        actions = { BarIcon(R.drawable.ic_refresh, "Refresh", vm::refresh) },
        sky = flight?.let { barSky(it, now) }
    ) { padding ->
        PullToRefreshBox(refreshing, vm::refresh, Modifier.fillMaxSize().padding(padding)) {
            flight?.let { f ->
                val located = airborne != null || live.position != null || live.trail.isNotEmpty()
                val map: (@Composable () -> Unit)? = settings?.takeIf { located }?.let { s ->
                    { FlightMap(f, live, now, s.mapbox, interactive = false, Modifier.fillMaxSize()) }
                }
                val metric = settings?.metric != false
                DetailContent(
                    f, now, error, vm::refresh, extras, metric, settings?.homeZone, connections, onOpen, map, onMap,
                    inbound.takeIf { _ -> coming != null }, onInbound
                ) {
                    deleting = true
                }
            }
        }
    }
}

/**
 * The next moment first, then what matters in this [Phase]: the airport to leave from, the way there, or the airport to
 * walk out of. What is behind follows, and what is rarely needed is folded away.
 */
@Composable
fun DetailContent(
    flight: Flight,
    now: Instant,
    error: String?,
    onRetry: () -> Unit,
    extras: Extras = Extras(),
    metric: Boolean = true,
    home: ZoneId? = null,
    connections: Pair<Connection?, Connection?> = null to null,
    onOpen: (String) -> Unit = {},
    map: (@Composable () -> Unit)? = null,
    onMap: () -> Unit = {},
    inbound: Inbound? = null,
    onInbound: (() -> Unit)? = null,
    onRemove: () -> Unit = {}
) {
    val c = LocalHoldColors.current
    Column(
        Modifier.fillMaxSize().background(c.surface).verticalScroll(rememberScrollState())
    ) {
        StatusHero(flight, now, Modifier.sharedFlight(flight.id))
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) {
            if (error != null) Banner(error) { TextButton(onRetry) { Text("Retry") } }
            val places = places(flight, extras, metric, now, home).takeIf { stateOf(flight, now) != FlightState.NO_DATA }
            val way: @Composable () -> Unit = {
                if (map != null) {
                    Box(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(Radius.large))) {
                        map()
                        Box(Modifier.fillMaxSize().clickable(onClickLabel = "Open map", role = Role.Button, onClick = onMap))
                    }
                }
            }
            // Each layover stays next to its airport.
            val from: @Composable () -> Unit = {
                connections.first?.let { ConnectionRow(it, seenFrom = flight, onOpen = onOpen) }
                inbound?.let { InboundRow(it, flight, metric, onInbound.takeIf { _ -> it.position != null }) }
                places?.first?.invoke()
            }
            val to: @Composable () -> Unit = {
                places?.second?.invoke()
                connections.second?.let { ConnectionRow(it, seenFrom = flight, onOpen = onOpen) }
            }
            // Keyed, so the map moves along instead of loading again.
            val order = when (phaseOf(flight)) {
                Phase.BEFORE -> listOf("from" to from, "way" to way, "to" to to)
                Phase.FLYING -> listOf("way" to way, "to" to to, "from" to from)
                Phase.AFTER -> listOf("to" to to, "way" to way, "from" to from)
            }
            order.forEach { (name, part) -> key(name) { part() } }
            if (flight.keyless) {
                Text(
                    "Tracked from live aircraft signals. Gates, delays and cancellations aren't available, so check with your airline.",
                    Modifier.padding(horizontal = 16.dp),
                    c.onSurfaceMuted,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Details(flight, extras, now, onMap.takeIf { map == null })
            Group({ GroupRow("Remove flight", color = c.destructive, leadsOn = false, onClick = onRemove) })
        }
    }
}

/** Where the aircraft is that has to come first. */
@Composable
private fun InboundRow(inbound: Inbound, flight: Flight, metric: Boolean, onOpen: (() -> Unit)?) {
    val c = LocalHoldColors.current
    val (title, detail) = inboundText(inbound, flight, metric)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.large)).background(c.surfaceElevated)
            .then(if (onOpen != null) Modifier.clickable(onClickLabel = "Show your plane on the map", onClick = onOpen) else Modifier)
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically
    ) {
        Icon(painterResource(R.drawable.ic_plane), null, Modifier.size(20.dp), c.onSurfaceMuted)
        Column(Modifier.weight(1f)) {
            Text(title, color = c.onSurface, style = MaterialTheme.typography.titleSmall)
            Text(detail.glued(), color = c.onSurfaceMuted, style = MaterialTheme.typography.labelMedium)
        }
        if (onOpen != null) Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), c.onSurfaceMuted)
    }
}

/** The two airports. What the yellow sign at the top already shows isn't repeated here. */
private fun places(
    flight: Flight,
    extras: Extras,
    metric: Boolean,
    now: Instant,
    home: ZoneId?
): Pair<@Composable () -> Unit, @Composable () -> Unit> {
    val sign = signOf(flight)?.place
    // Nobody will be there, or not at that airport.
    val going = stateOf(flight, now) != FlightState.CANCELLED && stateOf(flight, now) != FlightState.DIVERTED

    fun facts(stop: Stop): List<@Composable () -> Unit> = if (flight.keyless) {
        emptyList()
    } else {
        listOfNotNull<@Composable () -> Unit>(
            if (stop.gate != null && stop.gate === sign) null else ({ Fact("Gate", stop.gate, now) }),
            { Fact("Terminal", stop.terminal, now) },
            stop.baggage?.takeIf { it !== sign }?.let { { Fact("Baggage belt", it, now) } }
        )
    }

    fun place(
        title: String,
        moment: String,
        airport: Airport,
        stop: Stop,
        weather: Weather?,
        note: String? = null
    ): @Composable () -> Unit = { PlaceCard(title, moment, airport, stop.best.takeIf { going }, weather, metric, facts(stop), note) }

    val thereNow = home?.let { timeThere(flight.destination, it, now) }
    return place("Departure", "as you leave", flight.origin, flight.departure, extras.departureWeather?.value) to
        place("Arrival", "as you land", flight.destination, flight.arrival, extras.arrivalWeather?.value, thereNow)
}

@Composable
private fun Fact(label: String, value: Sourced<String>?, now: Instant) {
    val c = LocalHoldColors.current
    Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
        Text(label, color = c.onSurfaceMuted, style = MaterialTheme.typography.labelMedium)
        when {
            value == null -> Text("Not announced", color = c.onSurfaceMuted)
            else -> Text(beltNumber(value.value), color = c.onSurface, style = MaterialTheme.typography.titleMedium)
        }
        value?.changedAt?.let {
            Text("Changed ${ago(it, now)}", color = c.onSurface, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Rarely needed, so folded: how late it is and who said so, the aircraft, the sources. */
@Composable
private fun Details(flight: Flight, extras: Extras, now: Instant, onMap: (() -> Unit)?) {
    var unfolded by rememberSaveable { mutableStateOf(false) }
    var sources by rememberSaveable { mutableStateOf(false) }
    val rows = punctuality(flight, now).map<Punctuality, @Composable () -> Unit> {
        { GroupRow("${it.label} against the timetable", it.value.glued(), it.detail) }
    } + listOfNotNull<@Composable () -> Unit>(
        extras.aircraft?.value?.let { { GroupRow(it.name, detail = listOfNotNull(it.registration, it.operator).joinToString(" · ")) } },
        { GroupRow("Sources", detail = "Who said what, and when", onClick = { sources = true }) }
    )
    val weather = (extras.departureWeather ?: extras.arrivalWeather)?.let { "Weather by ${it.source.label}" }
    Group(
        *listOfNotNull<@Composable () -> Unit>(
            onMap?.let { { GroupRow("Show on map", onClick = it) } },
            { GroupRow("Details", detail = freshnessText(flight, now), open = unfolded, onClick = { unfolded = !unfolded }) },
            *(if (unfolded) rows.toTypedArray() else emptyArray())
        ).toTypedArray(),
        note = weather,
        modifier = Modifier.animateContentSize(tween(Motion.MEDIUM, easing = Motion.emphasized))
    )
    if (sources) SourcesSheet(flight, now) { sources = false }
}

@Composable
private fun SourcesSheet(flight: Flight, now: Instant, onDismiss: () -> Unit) {
    val c = LocalHoldColors.current
    HoldSheet("Sources", onDismiss) {
        sources(flight).forEach { (title, facts) ->
            Group(
                *facts.map<Triple<String, Sourced<*>, String>, @Composable () -> Unit> { (label, field, shown) ->
                    {
                        val disagrees = if (field.conflict) ". Another source disagrees." else ""
                        GroupRow(label, shown, "${field.source.label}, ${ago(field.fetchedAt, now)}$disagrees")
                    }
                }.toTypedArray(),
                title = title,
                color = c.surfaceOverlay
            )
        }
        flight.aircraftType?.let { type ->
            Group(
                { GroupRow("Type", type) },
                { GroupRow("Registration", flight.registration ?: "Unknown") },
                title = "Aircraft",
                color = c.surfaceOverlay
            )
        }
    }
}

/** What is known about each part of the flight, and who said so. */
private fun sources(f: Flight): List<Pair<String, List<Triple<String, Sourced<*>, String>>>> {
    fun stop(stop: Stop, at: Airport) = listOf("Scheduled" to stop.scheduled, "Estimated" to stop.estimated, "Actual" to stop.actual)
        .mapNotNull { (kind, t) -> t?.let { Triple(kind, it, clock(it.value, at)) } } +
        listOf("Gate" to stop.gate, "Terminal" to stop.terminal, "Baggage" to stop.baggage)
            .mapNotNull { (kind, t) -> t?.let { Triple(kind, it, it.value) } }
    val status = f.status.value.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
    return listOf(
        "Flight" to listOfNotNull(
            Triple("Status", f.status, status),
            f.taxiing?.let { Triple("On the ground", it, "Taxiing") }
        ),
        "Departure" to stop(f.departure, f.origin),
        "Arrival" to stop(f.arrival, f.destination)
    ).filter { it.second.isNotEmpty() }
}
