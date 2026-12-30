package dev.fabi.holdshort.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.fabi.holdshort.core.AircraftPosition
import dev.fabi.holdshort.core.Airport
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.Inbound
import dev.fabi.holdshort.core.POSITION_EVERY
import dev.fabi.holdshort.core.ago
import dev.fabi.holdshort.core.canFollow
import dev.fabi.holdshort.core.distanceKm
import dev.fabi.holdshort.core.estimatedPosition
import dev.fabi.holdshort.core.flownLegs
import dev.fabi.holdshort.core.greatCircle
import dev.fabi.holdshort.core.inboundText
import dev.fabi.holdshort.core.isPast
import dev.fabi.holdshort.core.middleOf
import dev.fabi.holdshort.core.routesOf
import dev.fabi.holdshort.core.signOf
import java.time.Duration
import java.time.Instant
import kotlin.math.log2
import kotlin.math.sin

@Composable
fun MapScreen(vm: FlightViewModel, onBack: () -> Unit) {
    val flight by vm.flight.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val now = rememberNow()
    val airborne = flight?.takeIf { it.status.value.airborne }
    val followed = flight?.takeIf { canFollow(it, now) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { vm.catchUp() }
    LaunchedEffect(followed?.id) {
        if (followed != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.follow(followed, full = true) }
    }
    val landed = flight?.takeIf { it.status.value.down }
    LaunchedEffect(landed?.id) { if (landed != null) vm.recall(landed) }
    val c = LocalHoldColors.current
    Screen(flight?.let { if (followed != null) "${it.ident} live map" else "${it.ident} map" }.orEmpty(), onBack) { padding ->
        val f = flight ?: return@Screen
        val s = settings ?: return@Screen
        Box(Modifier.fillMaxSize().padding(padding)) {
            // Which end to look at closely; null is the flight itself.
            var place by rememberSaveable { mutableStateOf<String?>(null) }
            FlightMap(f, live, now, interactive = true, Modifier.fillMaxSize(), place)
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp), Arrangement.spacedBy(8.dp)) {
                ChoiceChip(f.origin.iata, place == f.origin.iata) { place = f.origin.iata }
                ChoiceChip("Flight", place == null) { place = null }
                ChoiceChip(f.destination.iata, place == f.destination.iata) { place = f.destination.iata }
            }
            val p = live.heard(now)
            val guess = live.loaded && estimatedPosition(f, now) != null
            val speed = p?.groundSpeedKt?.let { if (s.metric) "${(it * 1.852).toInt()} km/h" else "$it kt" }
            val headline = when {
                p != null && p.altitudeFt == 0 -> {
                    val stage = if (f.taxiing != null) "Taxiing" else "On the ground"
                    listOfNotNull(stage, speed).joinToString(" · ")
                }
                f.status.value.down -> "Landed"
                airborne == null -> "Not in the air yet"
                p != null -> listOfNotNull(
                    p.altitudeFt?.let { if (s.metric) "%,d m".format((it * 0.3048).toInt()) else "%,d ft".format(it) },
                    speed
                ).joinToString(" · ").ifEmpty { "Position known" }
                guess -> "Estimated position"
                live.loaded -> "Position unknown"
                else -> "Finding the aircraft"
            }
            val flown = live.trail.lastOrNull()?.takeIf { landed != null }
            val detail = when {
                followed == null && flown == null -> null
                p != null -> "Seen ${ago(p.at, now)} · ${p.source.label}"
                flown != null -> "Flown path · ${flown.source.label}"
                guess -> "No live signal right now. Placed by time along the direct route."
                live.loaded && airborne == null -> "No signal from the aircraft on the ground."
                live.loaded -> "It may be over an ocean or outside receiver coverage."
                else -> "Listening for its signal"
            }
            MapCard(headline, detail, Modifier.align(Alignment.TopCenter))
        }
    }
}

@Composable
fun FlightMap(flight: Flight, live: LiveMap, now: Instant, interactive: Boolean, modifier: Modifier = Modifier, place: String? = null) {
    val c = LocalHoldColors.current
    val route = remember(flight.id) { greatCircle(flight.origin, flight.destination).map { (lat, lon) -> Point(lon, lat) } }
    if (route.isEmpty()) return

    val tint = c.airline(flight.ident) ?: c.accent
    val heard = live.heard(now)
    val ground = heard?.takeIf { it.altitudeFt == 0 }
    // On the small map it stays in the middle; on the full one people look around for themselves.
    val sign = signOf(flight)?.takeIf { !it.belt }
    // Only the gate at the other end names its airport.
    val gateAt = if (sign?.airport == null) flight.origin else flight.destination
    val airport = listOf(flight.origin, flight.destination).find { it.iata == place }
    val view = if (airport != null) {
        Sight(listOf(Point(airport.lon!!, airport.lat!!)), AIRPORT_ZOOM, gate = sign != null && gateAt == airport)
    } else if (ground != null) {
        Sight(listOf(Point(ground.lon, ground.lat)), GROUND_ZOOM)
    } else {
        // The full map has an info card on top.
        Sight(route, top = if (interactive) 120 else 40)
    }
    val legs = remember(live.trail) { flownLegs(live.trail) }
    // The last stretch is still being flown: it grows behind the plane.
    val tail = legs.lastOrNull()?.takeIf { heard != null && it.last().lat == heard.lat && it.last().lon == heard.lon }
        ?.let { it[it.size - 2] }
    val flown = remember(legs, tail != null, route) {
        // Keep the path on the same side of the date line as the route.
        legs.mapIndexed { i, leg -> if (tail != null && i == legs.lastIndex) leg.dropLast(1) else leg }
            .map { leg -> leg.map { Point(near(it.lon, route), it.lat) } }
    }
    val ahead = remember(heard, flown, route) {
        // Once the whole way here is known, the planned line only shows what is left.
        val start = live.trail.firstOrNull()?.let { distanceKm(flight.origin, Airport("", lat = it.lat, lon = it.lon)) }
        val whole = flown.size == 1 && start != null && start < 100
        if (heard == null || !whole) {
            route
        } else {
            greatCircle(Airport("", lat = heard.lat, lon = heard.lon), flight.destination)
                .map { (lat, lon) -> Point(near(lon, route), lat) }
                .ifEmpty { route }
        }
    }
    // After landing the way it really took says it all.
    val planned = Line(ahead, c.onSurfaceMuted, 2.0).takeIf { !flight.status.value.down || flown.isEmpty() }
    val scene = Scene(
        listOfNotNull(planned) + flown.filter { it.size > 1 }.map { Line(it, tint, 4.0) },
        listOf(route.first(), route.last()),
        5.0,
        (heard ?: estimatedPosition(flight, now).takeIf { live.loaded })?.let { p ->
            PlaneMark(p, tint, if (heard != null) 1.0 else 0.5, tail) { near(it, route) }
        },
        sign?.let { GateMark(it.value, Point(gateAt.lon!!, gateAt.lat!!), c.sign, c.onSign) }
    )
    // At an airport the aircraft rolling there doesn't pull the map along.
    val aim = if (airport != null) listOf(place, sign?.value) else listOf(flight.id, ground != null, ground?.takeIf { !interactive })
    FreeMap(scene, view, aim, interactive, modifier)
}

class Line(val points: List<Point>, val color: Color, val width: Double)

/** [side] keeps it on the same side of the date line as the route. */
class PlaneMark(val at: AircraftPosition, val tint: Color, val opacity: Double, val tail: AircraftPosition?, val side: (Double) -> Double)

/** The gate to go to, which the map finds around [airport]. */
class GateMark(val name: String, val airport: Point, val color: Color, val onColor: Color)

class Point(val lon: Double, val lat: Double)

/** What is on a map. */
class Scene(val lines: List<Line>, val dots: List<Point>, val dotRadius: Double, val plane: PlaneMark? = null, val gate: GateMark? = null)

/** The first of [around] in the middle at [zoom], or all of them in sight below [top] dp. With [gate] closer to it, once found. */
class Sight(val around: List<Point>, val zoom: Double? = null, val top: Int = 40, val gate: Boolean = false)

/** The aircraft that has to come first, and the way it still has to go. */
@Composable
fun InboundScreen(vm: FlightViewModel, onBack: () -> Unit) {
    val flight by vm.flight.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val inbound by vm.inbound.collectAsStateWithLifecycle()
    val now = rememberNow()
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(flight != null) {
        if (flight != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.watchInbound(POSITION_EVERY) }
    }
    Screen("Your plane", onBack) { padding ->
        val f = flight ?: return@Screen
        val s = settings ?: return@Screen
        Box(Modifier.fillMaxSize().padding(padding)) {
            val i = inbound
            if (i?.position != null) InboundMap(i, f)
            val (title, detail) = if (i == null) "Finding the aircraft" to "Listening for its signal" else inboundText(i, f, s.metric)
            val seen = i?.position?.let { "Seen ${ago(it.at, now)} · ${it.source.label}" }
            MapCard(title, listOfNotNull(detail, seen).joinToString("\n"), Modifier.align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun InboundMap(inbound: Inbound, flight: Flight) {
    val c = LocalHoldColors.current
    val p = inbound.position ?: return
    val here = Airport("", lat = p.lat, lon = p.lon)
    val leg = inbound.leg
    // Starting at the aircraft, so everything else goes on its side of the date line.
    val ahead = remember(p.lat, p.lon, leg) {
        leg?.let { greatCircle(here, it.second) }.orEmpty().map { (lat, lon) -> Point(lon, lat) }
    }
    val ref = ahead.ifEmpty { listOf(Point(p.lon, p.lat)) }
    val ends = listOfNotNull(flight.origin, leg?.first, leg?.second).distinctBy { it.iata }.mapNotNull { a ->
        a.lat?.let { lat -> a.lon?.let { lon -> Point(near(lon, ref), lat) } }
    }
    val home = inbound.ground?.iata == flight.origin.iata
    val view = when {
        home -> Sight(ref.take(1), GROUND_ZOOM)
        ends.isEmpty() -> Sight(ref.take(1), 6.0)
        else -> Sight(ends + ref.first(), top = 160)
    }
    val scene = Scene(
        listOf(Line(ahead, c.onSurfaceMuted, 2.0)).filter { ahead.size > 1 },
        ends,
        5.0,
        PlaneMark(p, c.airline(flight.ident) ?: c.onSurface, 1.0, null) { near(it, ref) }
    )
    // Once, and again when it is up to something else.
    FreeMap(scene, view, listOf(leg?.second?.iata, inbound.ground?.iata), true, Modifier.fillMaxSize())
}

@Composable
private fun MapCard(title: String, detail: String?, modifier: Modifier) {
    val c = LocalHoldColors.current
    Column(
        modifier.padding(16.dp).fillMaxWidth().background(c.surfaceElevated, RoundedCornerShape(Radius.large)).padding(16.dp)
    ) {
        Text(title, color = c.onSurface, style = MaterialTheme.typography.titleMedium)
        if (detail != null) Text(detail.glued(), color = c.onSurfaceMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun GlobeScreen(vm: TripsViewModel, onBack: () -> Unit) {
    val all by vm.flights.collectAsStateWithLifecycle()
    val now = rememberNow()
    Screen("Your routes", onBack) { padding ->
        RoutesGlobe(routesOf(all.orEmpty().filter { isPast(it, now) }), Modifier.fillMaxSize().padding(padding))
    }
}

/** Every way flown, in the airlines' colors, turned to where they are. [whole] fits the planet into 320 dp. */
@Composable
fun RoutesGlobe(routes: List<Flight>, modifier: Modifier = Modifier, whole: Boolean = false) {
    val c = LocalHoldColors.current
    val ends = routes.flatMap { listOf(it.origin, it.destination) }.distinctBy { it.iata }
    val (middle, reach) = middleOf(ends) ?: return
    val lines = routes.map { f ->
        val way = greatCircle(f.origin, f.destination).map { (lat, lon) -> Point(lon, lat) }
        Line(way, c.airline(f.ident) ?: c.onSurface, 3.0)
    }
    val scene = Scene(lines, ends.map { Point(it.lon!!, it.lat!!) }, 3.0)
    val view = Sight(listOf(Point(middle.lon!!, middle.lat!!)), if (whole) 0.6 else globeZoom(reach))
    FreeMap(scene, view, emptyList(), !whole, modifier)
}

/** Closer for short ways, but never so close that it stops being a globe. */
private fun globeZoom(reach: Double): Double = log2(1.7 / sin(Math.toRadians(reach.coerceIn(5.0, 90.0)))).coerceIn(0.6, 1.6)

/** Close enough to tell runways and taxiways apart. */
private const val GROUND_ZOOM = 13.5

/** The runways of a large airport side by side. */
private const val AIRPORT_ZOOM = 12.7

/** The last real position, unless it is too old to pass for current. */
private fun LiveMap.heard(now: Instant): AircraftPosition? = position?.takeIf { Duration.between(it.at, now) < Duration.ofMinutes(5) }

private fun near(lon: Double, route: List<Point>): Double =
    listOf(lon, lon + 360, lon - 360).minBy { candidate -> route.minOf { kotlin.math.abs(it.lon - candidate) } }
