package dev.fabi.holdshort.ui

import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.fabi.holdshort.R
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.FlightState
import dev.fabi.holdshort.core.clock
import dev.fabi.holdshort.core.connectionFrom
import dev.fabi.holdshort.core.deltaText
import dev.fabi.holdshort.core.distanceText
import dev.fabi.holdshort.core.groupsOf
import dev.fabi.holdshort.core.isLate
import dev.fabi.holdshort.core.isPast
import dev.fabi.holdshort.core.lapOf
import dev.fabi.holdshort.core.lapText
import dev.fabi.holdshort.core.leadOf
import dev.fabi.holdshort.core.progress
import dev.fabi.holdshort.core.relativeDay
import dev.fabi.holdshort.core.signOf
import dev.fabi.holdshort.core.stateOf
import dev.fabi.holdshort.core.statsOf
import dev.fabi.holdshort.core.sunHere
import dev.fabi.holdshort.sharedFlight
import java.time.Instant
import java.time.ZoneId

/**
 * [large] is for the top of the app: a big title, on one line with the icons at home, else below them until it shrinks into
 * the bar on scrolling. [sky] is the color of the bar where the page below starts with a sky; deep enough for [onSky].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    large: Boolean = false,
    sky: Color? = null,
    fab: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit
) {
    val name = @Composable { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    val back = @Composable { if (onBack != null) BarIcon(R.drawable.ic_arrow_back, "Back", onBack) }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val home = large && onBack == null
    StatusIcons(white = sky != null || LocalHoldColors.current.surface.luminance() < 0.5f)
    Scaffold(
        if (large && !home) Modifier.nestedScroll(scroll.nestedScrollConnection) else Modifier,
        topBar = {
            if (home) {
                val style = MaterialTheme.typography.headlineMedium
                val height = with(LocalDensity.current) { style.lineHeight.toDp() } + 16.dp
                TopAppBar(
                    { ProvideTextStyle(style, name) },
                    actions = actions,
                    expandedHeight = maxOf(height, TopAppBarDefaults.TopAppBarExpandedHeight)
                )
            } else if (large) {
                LargeTopAppBar(name, navigationIcon = back, actions = actions, scrollBehavior = scroll)
            } else {
                val colors = if (sky == null) {
                    TopAppBarDefaults.topAppBarColors()
                } else {
                    TopAppBarDefaults.topAppBarColors(sky, sky, onSky, onSky, onSky)
                }
                TopAppBar(name, navigationIcon = back, actions = actions, colors = colors)
            }
        },
        floatingActionButton = fab,
        content = content
    )
}

/** Clock and battery above the bar. Each page says it for itself once it is in front, so nothing has to be undone. */
@Composable
fun StatusIcons(white: Boolean) {
    val activity = LocalActivity.current ?: return
    LifecycleResumeEffect(white) {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).isAppearanceLightStatusBars = !white
        onPauseOrDispose {}
    }
}

@Composable
fun BarIcon(@DrawableRes icon: Int, label: String, onClick: () -> Unit) =
    IconButton(onClick) { Icon(painterResource(icon), label, Modifier.size(24.dp)) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripsScreen(vm: TripsViewModel, search: AddViewModel, onOpen: (String) -> Unit, onHistory: () -> Unit, onSettings: () -> Unit) {
    val all by vm.flights.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val now = rememberNow()
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.keepFresh() } }

    var adding by rememberSaveable { mutableStateOf(false) }
    if (adding) AddFlight(search) { adding = false }

    val settings by vm.settings.collectAsStateWithLifecycle()
    val known = settings
    // Only for a new app: whoever has flights knows it already.
    if (known != null && !known.welcomed && all?.isEmpty() == true) {
        WelcomeScreen(
            known.keys.keyless,
            onDone = {
                adding = true
                vm.welcomed()
            },
            onSkip = vm::welcomed,
            onKey = {
                vm.welcomed()
                onSettings()
            }
        )
        return
    }
    // Until the settings are read it could still be the introduction.
    val (past, next) = all?.takeIf { known != null }?.partition { isPast(it, now) } ?: (emptyList<Flight>() to null)
    val metric = known?.metric != false
    TripsContent(next, now, error, refreshing, vm::refresh, onOpen, { adding = true }, onHistory, onSettings, past, metric)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripsContent(
    flights: List<Flight>?,
    now: Instant,
    error: String?,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    past: List<Flight> = emptyList(),
    metric: Boolean = true
) {
    val list = rememberLazyListState()
    Screen(
        "Trips",
        large = true,
        actions = {
            BarIcon(R.drawable.ic_history, "History", onHistory)
            BarIcon(R.drawable.ic_settings, "Settings", onSettings)
        },
        fab = {
            // Without flights the button in the middle does it.
            if (!flights.isNullOrEmpty()) {
                ExtendedFloatingActionButton(
                    { Text("Add a flight") },
                    { Icon(painterResource(R.drawable.ic_add), null) },
                    onAdd,
                    // The component hides its text from screen readers.
                    Modifier.semantics { contentDescription = "Add a flight" },
                    // Out of the way while reading down the list.
                    expanded = !list.canScrollBackward || list.lastScrolledBackward,
                    shape = CircleShape
                )
            }
        }
    ) { padding ->
        PullToRefreshBox(refreshing, onRefresh, Modifier.fillMaxSize().padding(padding)) {
            TripsList(list, flights, now, error, onOpen, onAdd, onRefresh) {
                if (past.any { it.status.value.down }) item("so far") { SoFar(past, metric, Modifier.animateItem(), onHistory) }
            }
        }
    }
}

/** The flight that matters now comes first and large; the others follow by day. */
@Composable
private fun TripsList(
    list: LazyListState,
    flights: List<Flight>?,
    now: Instant,
    error: String?,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onRetry: () -> Unit,
    below: LazyListScope.() -> Unit
) {
    val lead = leadOf(flights.orEmpty())
    val groups = groupsOf(flights.orEmpty(), lead, now, ZoneId.systemDefault())
    LazyColumn(
        Modifier.fillMaxSize(),
        list,
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (error != null) {
            item { Banner(error) { TextButton(onRetry) { Text("Retry") } } }
        }
        if (flights?.isEmpty() == true) item { EmptyTrips(now, onAdd) }
        if (lead != null) {
            item(lead.id) {
                WithConnection(lead, flights, Modifier.animateItem(), onOpen) {
                    StatusHero(lead, now, Modifier.sharedFlight(lead.id)) { onOpen(lead.id) }
                }
            }
        }
        groups.forEach { (name, others) ->
            item(name) {
                Text(
                    name,
                    Modifier.animateItem().padding(top = 12.dp).semantics { heading() },
                    LocalHoldColors.current.onSurface,
                    style = MaterialTheme.typography.titleMedium
                )
            }
            items(others, { it.id }) { f ->
                WithConnection(f, flights, Modifier.animateItem(), onOpen) {
                    FlightCard(f, now, showDay = false, heading = name) { onOpen(f.id) }
                }
            }
        }
        if (flights != null) below()
    }
}

/** A flight, and below it the layover before the next one. */
@Composable
private fun WithConnection(
    flight: Flight,
    flights: List<Flight>?,
    modifier: Modifier,
    onOpen: (String) -> Unit,
    card: @Composable () -> Unit
) = Column(modifier, Arrangement.spacedBy(8.dp)) {
    card()
    connectionFrom(flight, flights.orEmpty())?.let { ConnectionRow(it, onOpen = onOpen) }
}

/** Nothing to follow yet: the sky outside by the time of day, and the plane waiting for a flight. */
@Composable
private fun EmptyTrips(now: Instant, onAdd: () -> Unit) {
    val c = LocalHoldColors.current
    val dark = c.surface.luminance() < 0.5f
    val sun = remember(now) { sunHere(now, ZoneId.systemDefault()) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.hero)).background(c.surfaceElevated)) {
        Box(
            Modifier
                .fillMaxWidth()
                .clipToBounds()
                .skyAround(sun, airy = true, deep = dark, wind = rememberWind(fast = false))
                .background(Brush.verticalGradient(0.6f to c.surfaceElevated.copy(alpha = 0f), 1f to c.surfaceElevated))
                .padding(vertical = 40.dp),
            Alignment.Center
        ) {
            Image(painterResource(R.drawable.brand_plane), null, Modifier.fillMaxWidth(0.85f), contentScale = ContentScale.FillWidth)
        }
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp)) {
            TrackLine(0f, Modifier.fillMaxWidth(), marker = true, held = true, markerColor = c.onSurface, behind = c.surfaceElevated)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Where to next?", Modifier.semantics { heading() }, c.onSurface, style = MaterialTheme.typography.titleLarge)
                Text("Add a flight and follow it from gate to belt.", color = c.onSurface, style = MaterialTheme.typography.bodyLarge)
            }
            AccentButton("Add a flight", Modifier.fillMaxWidth(), onClick = onAdd)
        }
    }
}

/** All flights so far, as a way around the Earth. */
@Composable
private fun SoFar(past: List<Flight>, metric: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val c = LocalHoldColors.current
    val km = remember(past) { statsOf(past).distanceKm }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.large))
            .background(c.surfaceElevated)
            .clickable(onClickLabel = "Open history", onClick = onOpen)
            .padding(16.dp),
        Arrangement.spacedBy(12.dp)
    ) {
        Text("${distanceText(km, metric)} flown", color = c.onSurface, style = MaterialTheme.typography.titleLarge)
        TrackLine(lapOf(km), Modifier.fillMaxWidth(), marker = true, behind = c.surfaceElevated, markerColor = c.onSurface)
        Text(lapText(km), color = c.onSurfaceMuted, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun FlightCard(
    flight: Flight,
    now: Instant,
    modifier: Modifier = Modifier,
    clickLabel: String = "Open flight details",
    showDay: Boolean = true,
    /** What the card stands under. A state that is already said there isn't repeated. */
    heading: String = "",
    onClick: () -> Unit
) {
    val c = LocalHoldColors.current
    val state = stateOf(flight, now)
    Column(
        modifier
            .sharedFlight(flight.id)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.large))
            .background(c.surfaceElevated)
            .background(Brush.horizontalGradient(listOf(airlineWash(flight, now), Color.Transparent)))
            .clickable(onClickLabel = clickLabel, onClick = onClick)
            .padding(16.dp),
        Arrangement.spacedBy(12.dp)
    ) {
        // Wraps when large text needs the width.
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                c.airline(flight.ident)?.let { Box(Modifier.size(4.dp, 14.dp).background(it, CircleShape)) }
                val day = if (showDay) " · ${relativeDay(flight.localDate, now, ZoneId.systemDefault())}" else ""
                Text(flight.ident + day, color = c.onSurfaceMuted, style = MaterialTheme.typography.labelMedium)
            }
            if (!heading.endsWith(state.label.lowercase())) StatusChip(state)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            val strike = TextDecoration.LineThrough.takeIf { state == FlightState.CANCELLED || state == FlightState.DIVERTED }

            // Large text needs the room itself.
            val image = aircraftImage(flight, View.SIDE).takeIf { LocalDensity.current.fontScale <= 1.4f }
            val side = if (image != null) Modifier else Modifier.weight(1f)

            @Composable
            fun Side(code: String, time: String, align: Alignment.Horizontal, m: Modifier) = Column(m, horizontalAlignment = align) {
                Text(code, color = c.onSurface, style = MaterialTheme.typography.titleLarge)
                Text(time, color = c.onSurfaceMuted, textDecoration = strike, style = MaterialTheme.typography.bodyLarge)
            }
            Side(flight.origin.iata, clock(flight.departure.best, flight.origin), Alignment.Start, side)
            if (image != null) {
                Image(image, "to", Modifier.weight(1f).padding(horizontal = 16.dp), alpha = if (strike != null) 0.5f else 1f)
            } else {
                Icon(painterResource(R.drawable.ic_plane), "to", Modifier.size(20.dp), c.onSurfaceMuted)
            }
            Side(flight.destination.iata, clock(flight.arrival.best, flight.destination), Alignment.End, side)
        }
        if (flight.status.value.airborne) TrackLine(progress(flight, now), Modifier.fillMaxWidth())
        val delta = deltaText(flight, now)?.takeIf { it != state.label }
        val sign = signOf(flight)
        if (delta != null || sign != null) {
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                val style = if (delta != null &&
                    isLate(delta)
                ) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.labelMedium
                }
                Text(delta.orEmpty().glued(), color = c.onSurface, style = style)
                if (sign != null) SignBadge(sign.text, sign.belt, sign.label)
            }
        }
    }
}
