package dev.fabi.holdshort.ui

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import dev.fabi.holdshort.R
import dev.fabi.holdshort.core.ApiKeys
import dev.fabi.holdshort.core.Provider
import dev.fabi.holdshort.data.LargeWidget
import dev.fabi.holdshort.data.MediumWidget
import dev.fabi.holdshort.data.Settings
import dev.fabi.holdshort.data.SmallWidget
import dev.fabi.holdshort.data.WidgetLook
import dev.fabi.holdshort.data.addWidget
import dev.fabi.holdshort.data.mayAddWidgets
import java.time.ZoneId
import java.util.Locale

@Composable
fun SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val saved by vm.settings.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    Screen("Settings", onBack) { padding ->
        saved?.let { SettingsContent(it, usage, Modifier.padding(padding), vm::save) { vm.deleteEverything(onBack) } }
    }
}

/** One key, and where it is kept. */
private class KeyField(val label: String, val get: (Settings) -> String, val set: Settings.(String) -> Settings)

private fun key(label: String, get: (ApiKeys) -> String, set: ApiKeys.(String) -> ApiKeys) =
    KeyField(label, { get(it.keys) }) { copy(keys = keys.set(it)) }

/** What one month may cost, in calls or whole dollars. */
private class Limit(val provider: Provider, val dollars: Boolean, val get: (Settings) -> Int, val set: Settings.(Int) -> Settings) {
    /** The ledger counts dollars in tenths of a cent. */
    fun max(s: Settings) = get(s) * if (dollars) 1000 else 1

    fun text(used: Int, s: Settings): String = if (dollars) {
        String.format(Locale.US, "\$%.2f of \$%d", used / 1000.0, get(s))
    } else {
        String.format(Locale.US, "%,d of %,d calls", used, get(s))
    }
}

/** In the order they are asked. */
private enum class Service(
    val label: String,
    val gives: String,
    val about: String,
    val site: String,
    val keys: List<KeyField>,
    val limit: Limit? = null
) {
    FLIGHTAWARE(
        "FlightAware",
        "Everything, months ahead",
        "The most complete source: times, gates, delays and flown paths, also for flights months away. It charges per request, " +
            "so set a cap in your FlightAware account too.",
        "https://www.flightaware.com/commercial/aeroapi/",
        listOf(key("AeroAPI key", { it.aeroApi }) { copy(aeroApi = it) }),
        Limit(Provider.AEROAPI, true, { it.aeroBudget }) { copy(aeroBudget = it) }
    ),
    SKYLINK(
        "SkyLink",
        "Times, gates and delays",
        "Times, gates, delays and cancellations, from a week ago to two days ahead. The free plan includes 1,000 calls a month.",
        "https://skylinkapi.com/",
        listOf(key("SkyLink key", { it.skylink }) { copy(skylink = it) }),
        Limit(Provider.SKYLINK, false, { it.skylinkBudget }) { copy(skylinkBudget = it) }
    ),
    AERODATABOX(
        "AeroDataBox",
        "Months ahead, finds aircraft",
        "Knows flights months ahead and which aircraft flies them. The free plan includes 200 lookups a month. " +
            "It is sold through RapidAPI, so the key is your RapidAPI key.",
        "https://rapid.aerodatabox.com/pricing",
        listOf(key("RapidAPI key", { it.aeroDataBox }) { copy(aeroDataBox = it) }),
        Limit(Provider.AERODATABOX, false, { it.aeroDataBoxBudget }) { copy(aeroDataBoxBudget = it) }
    ),
    AVIATIONSTACK(
        "Aviationstack",
        "Fills gaps, finds aircraft",
        "Asked when the others don't know a flight or its aircraft. The free plan includes 100 calls a month.",
        "https://aviationstack.com/",
        listOf(key("Aviationstack key", { it.aviationstack }) { copy(aviationstack = it) }),
        Limit(Provider.AVIATIONSTACK, false, { it.aviationstackBudget }) { copy(aviationstackBudget = it) }
    ),
    OPENSKY(
        "OpenSky",
        "Flown paths",
        "Draws the path a flight has taken. With a free login that includes flights that landed up to nine days ago.",
        "https://opensky-network.org/",
        listOf(
            key("Client ID", { it.openSkyId }) { copy(openSkyId = it) },
            key("Client secret", { it.openSkySecret }) { copy(openSkySecret = it) }
        )
    ),
    MAPBOX(
        "Mapbox",
        "Another map",
        "Can replace the free map, with the switch at the top of Settings. It needs a free public token, which starts with pk.",
        "https://account.mapbox.com/access-tokens/",
        listOf(KeyField("Public token", { it.mapboxToken }) { copy(mapboxToken = it) })
    );

    fun ready(s: Settings) = keys.all { it.get(s).isNotBlank() }

    fun status(s: Settings, usage: Map<Provider, Int>) = when {
        !ready(s) -> "Not set up"
        limit != null -> limit.text(usage[limit.provider] ?: 0, s)
        else -> "On"
    }
}

private enum class About { SOURCES, PRIVACY }

/** "America/New_York" -> "New York". */
private fun placeOf(zone: ZoneId) = zone.id.substringAfterLast('/').replace('_', ' ')

@Composable
fun SettingsContent(
    saved: Settings,
    usage: Map<Provider, Int>,
    modifier: Modifier = Modifier,
    onSave: (Settings) -> Unit,
    onDeleteEverything: () -> Unit
) {
    val context = LocalContext.current
    var editing by rememberSaveable { mutableStateOf<Service?>(null) }
    var reading by rememberSaveable { mutableStateOf<About?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var widgets by rememberSaveable { mutableStateOf(false) }
    var home by rememberSaveable { mutableStateOf(false) }

    // Both are changed in the system settings, so look again after every return.
    val resumed by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val alerts = remember(resumed) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val background = remember(resumed) {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }

    editing?.let { ServiceSheet(it, saved, usage, onSave) { editing = null } }
    reading?.let { AboutSheet(it) { reading = null } }
    if (home) HomeSheet(saved, onSave) { home = false }
    if (widgets) WidgetSheet(saved.widgets, { onSave(saved.copy(widgets = it)) }) { widgets = false }
    if (deleting) {
        ConfirmSheet(
            "Delete everything?",
            "All flights, history, keys and settings are removed from this phone. This can't be undone.",
            "Delete everything",
            { deleting = false },
            onDeleteEverything
        )
    }

    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(28.dp)) {
        Group(
            { ToggleRow("Metric units", saved.metric) { onSave(saved.copy(metric = it)) } },
            {
                val able = saved.mapboxToken.isNotBlank()
                val detail = if (able) "Instead of the free map" else "Needs a token, under Services"
                ToggleRow("Mapbox maps", saved.mapbox != null, detail, able) { onSave(saved.copy(useMapbox = it)) }
            },
            { GroupRow("Home time", placeOf(saved.homeZone)) { home = true } },
            { ToggleRow("Live flight", saved.live, "On the lock screen, from 3 h before departure") { onSave(saved.copy(live = it)) } },
            { GroupRow("Widgets", detail = "What they show, and adding one") { widgets = true } },
            { GroupRow("Alerts", if (alerts) "On" else "Off") { context.openAlertSettings() } },
            {
                GroupRow("Background updates", if (background) "Always" else "Limited") {
                    context.startActivity(Intent(ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            },
            note = "Your phone looks for changes itself. Battery saving can delay alerts while background updates are limited."
        )
        Group(
            *Service.entries.map<Service, @Composable () -> Unit> { service ->
                { GroupRow(service.label, service.status(saved, usage), service.gives) { editing = service } }
            }.toTypedArray(),
            title = "Services",
            note = "Live tracking works without any key. Keys stay on this phone and go only to the service they belong to."
        )
        Group(
            { GroupRow("Data and credits") { reading = About.SOURCES } },
            { GroupRow("Privacy") { reading = About.PRIVACY } },
            title = "About"
        )
        Group({
            GroupRow("Delete my data", color = LocalHoldColors.current.destructive, leadsOn = false) { deleting = true }
        })
    }
}

private fun Context.openAlertSettings() = startActivity(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, packageName))

@Composable
private fun ToggleRow(label: String, on: Boolean, detail: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 56.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically
) {
    Column(Modifier.weight(1f)) {
        Text(label)
        if (detail != null) Text(detail, color = LocalHoldColors.current.onSurfaceMuted, style = MaterialTheme.typography.labelMedium)
    }
    val c = LocalHoldColors.current
    // The same neon on light and dark, with an edge that is seen where the neon isn't.
    Switch(on, null, enabled = enabled, colors = SwitchDefaults.colors(c.onAccent, c.accentFill, c.onAccent))
}

/** Offers the zone the phone is in, so nobody has to search a list of six hundred. */
@Composable
private fun HomeSheet(saved: Settings, onSave: (Settings) -> Unit, onDismiss: () -> Unit) {
    val here = ZoneId.systemDefault()
    val change = here != saved.homeZone
    HoldSheet("Home time", onDismiss, if (change) "Use ${placeOf(here)}" else null, onDone = { onSave(saved.copy(home = here.id)) }) {
        Text(
            "Your flights show how far ahead or behind the destination is, compared with ${placeOf(saved.homeZone)}. " +
                "It stays the same while you travel. " +
                if (change) "Your phone is now on ${placeOf(here)} time." else "If you move, change it here once you have arrived.",
            color = LocalHoldColors.current.onSurfaceMuted
        )
    }
}

/** Applies at once, so the home screen is right as soon as somebody looks. */
@Composable
private fun WidgetSheet(look: WidgetLook, onChange: (WidgetLook) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = LocalHoldColors.current
    HoldSheet("Widgets", onDismiss) {
        Group(
            { ToggleRow("Aircraft picture", look.aircraft, "Where there is room for it") { onChange(look.copy(aircraft = it)) } },
            { ToggleRow("Airline colors", look.airlineColors) { onChange(look.copy(airlineColors = it)) } },
            { ToggleRow("Next flights", look.others, "Below the first one in the large size") { onChange(look.copy(others = it)) } },
            { ToggleRow("Always dark", look.dark, "Otherwise it follows your phone") { onChange(look.copy(dark = it)) } },
            title = "Show",
            color = c.surfaceOverlay
        )
        if (mayAddWidgets(context)) {
            Group(
                { GroupRow("Small", "Add", detail = "The next time and gate", leadsOn = false) { addWidget(context, SmallWidget()) } },
                { GroupRow("Medium", "Add", detail = "The whole flight", leadsOn = false) { addWidget(context, MediumWidget()) } },
                { GroupRow("Large", "Add", detail = "With your next flights", leadsOn = false) { addWidget(context, LargeWidget()) } },
                title = "Add to home screen",
                note = "Hold a widget on the home screen to resize it.",
                color = c.surfaceOverlay
            )
        } else {
            Text("To add one, hold an empty spot on your home screen and choose Widgets.", color = c.onSurfaceMuted)
        }
    }
}

@Composable
private fun ServiceSheet(service: Service, saved: Settings, usage: Map<Provider, Int>, onSave: (Settings) -> Unit, onDismiss: () -> Unit) {
    val muted = LocalHoldColors.current.onSurfaceMuted
    val web = LocalUriHandler.current
    // Not saveable on purpose: keys must not end up in the system's saved state.
    var draft by remember { mutableStateOf(saved) }
    var amount by remember { mutableStateOf(service.limit?.get?.invoke(saved)?.toString().orEmpty()) }
    val edited = service.limit?.let { limit -> amount.toIntOrNull()?.let { limit.set(draft, it) } } ?: draft

    HoldSheet(service.label, onDismiss, "Save", enabled = edited != saved, unsaved = edited != saved, onDone = { onSave(edited) }) {
        Text(service.about, color = muted)
        service.keys.forEach { field ->
            Secret(field.label, field.get(draft)) { draft = field.set(draft, it) }
        }
        if (service.limit != null && service.ready(saved)) {
            val used = usage[service.limit.provider] ?: 0
            OutlinedTextField(
                amount,
                { text -> amount = text.filter(Char::isDigit).take(5) },
                Modifier.fillMaxWidth(),
                label = { Text("Monthly limit") },
                prefix = if (service.limit.dollars) ({ Text("$") }) else null,
                suffix = if (service.limit.dollars) null else ({ Text("calls") }),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(
                    { (used.toFloat() / service.limit.max(saved).coerceAtLeast(1)).coerceIn(0f, 1f) },
                    Modifier.fillMaxWidth(),
                    LocalHoldColors.current.onSurface,
                    LocalHoldColors.current.surfaceOverlay,
                    drawStopIndicator = {}
                )
                Text(
                    "${service.limit.text(used, saved)} used this month. Nothing is requested beyond the limit.",
                    color = muted,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
        if (!service.ready(saved)) QuietButton("Get one from ${service.label}") { web.openUri(service.site) }
    }
}

@Composable
private fun Secret(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value,
    onChange,
    Modifier.fillMaxWidth(),
    label = { Text(label) },
    trailingIcon = if (value.isEmpty()) {
        null
    } else {
        { IconButton({ onChange("") }) { Icon(painterResource(R.drawable.ic_cancel), "Clear $label") } }
    },
    singleLine = true,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)
)

@Composable
private fun AboutSheet(about: About, onDismiss: () -> Unit) {
    val rows = when (about) {
        About.SOURCES -> listOf(
            "Flight status" to "FlightAware, SkyLink, AeroDataBox and Aviationstack",
            "Live positions" to "adsb.lol, adsb.fi and the OpenSky Network",
            "Routes and aircraft" to "adsbdb and hexdb.io",
            "Weather" to "Open-Meteo (CC BY 4.0)",
            "Airports" to
                "OurAirports. In detail, by the artists of the X-Plane Scenery Gateway (GPLv2 or later), listed at " +
                "github.com/Nefnief-tech/holdshort-airports. " +
                "Anyone can improve them at gateway.x-plane.com.",
            "Maps" to "Mapbox, or MapLibre (BSD) with OpenFreeMap © OpenMapTiles. Data from OpenStreetMap contributors",
            "Aircraft" to "Rendered from FlightTrace models, based on FlightGear and FGMEMBERS work (GPLv2). " +
                "Airline names and logos belong to the airlines."
        )

        About.PRIVACY -> listOf(
            "No account, no server" to "Flights and keys are stored only on this phone.",
            "What the services see" to
                "The flight numbers, aircraft and airports you look up. GitHub sees which airports you view up close.",
            "Mapbox" to "May collect data about how the map is used. The free map only sees which parts of it you open."
        )
    }
    HoldSheet(if (about == About.SOURCES) "Data and credits" else "Privacy", onDismiss) {
        Group(
            *rows.map<Pair<String, String>, @Composable () -> Unit> { (label, text) -> { GroupRow(label, detail = text) } }.toTypedArray(),
            color = LocalHoldColors.current.surfaceOverlay
        )
    }
}
