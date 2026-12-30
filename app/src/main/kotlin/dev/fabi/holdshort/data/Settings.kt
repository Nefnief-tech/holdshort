package dev.fabi.holdshort.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.fabi.holdshort.core.ApiKeys
import dev.fabi.holdshort.core.Ledger
import dev.fabi.holdshort.core.Provider
import dev.fabi.holdshort.core.maySpend
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("settings")

data class Settings(
    val keys: ApiKeys = ApiKeys(),
    val mapboxToken: String = "",
    val metric: Boolean = true,
    /** US dollars per month; FlightAware's personal tier includes 5. */
    val aeroBudget: Int = 5,
    /** Calls per month; Aviationstack's free plan includes 100. */
    val aviationstackBudget: Int = 100,
    /** Calls per month; SkyLink's free plan includes 1,000. */
    val skylinkBudget: Int = 1000,
    /** Lookups per month; AeroDataBox's free plan includes 400 units, and a lookup takes two. */
    val aeroDataBoxBudget: Int = 200,
    /** Whether the current flight stays visible as a notification. */
    val live: Boolean = true,
    val widgets: WidgetLook = WidgetLook(),
    /** Time zone that time differences are shown against. Stays when the phone travels. */
    val home: String = "",
    /** Mapbox instead of the free map. */
    val useMapbox: Boolean = false
) {
    /** Null means the free map. */
    val mapbox: String? get() = mapboxToken.takeIf { it.isNotBlank() && useMapbox }
    val homeZone: ZoneId get() = runCatching { ZoneId.of(home) }.getOrDefault(ZoneId.systemDefault())
}

/** What the widgets show, for all of them alike. */
data class WidgetLook(
    val aircraft: Boolean = true,
    val airlineColors: Boolean = true,
    /** The next flights, where there is room below the first. */
    val others: Boolean = true,
    /** Dark even while the phone is light. */
    val dark: Boolean = false
)

// ponytail: keys sit in app-private storage, unencrypted and excluded from backup. Wrap with Keystore if rooted devices matter.
@Singleton
class SettingsStore @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val aero = stringPreferencesKey("aeroapi")
    private val aviationstack = stringPreferencesKey("aviationstack")
    private val openSkyId = stringPreferencesKey("opensky_id")
    private val openSkySecret = stringPreferencesKey("opensky_secret")
    private val mapbox = stringPreferencesKey("mapbox")
    private val metric = booleanPreferencesKey("metric")
    private val aeroBudget = intPreferencesKey("aero_budget")
    private val aviationstackBudget = intPreferencesKey("aviationstack_budget")
    private val skylink = stringPreferencesKey("skylink")
    private val skylinkBudget = intPreferencesKey("skylink_budget")
    private val aeroDataBox = stringPreferencesKey("aerodatabox")
    private val aeroDataBoxBudget = intPreferencesKey("aerodatabox_budget")
    private val live = booleanPreferencesKey("live")
    private val widgetAircraft = booleanPreferencesKey("widget_aircraft")
    private val widgetColors = booleanPreferencesKey("widget_colors")
    private val widgetOthers = booleanPreferencesKey("widget_others")
    private val widgetDark = booleanPreferencesKey("widget_dark")
    private val home = stringPreferencesKey("home_zone")
    private val useMapbox = booleanPreferencesKey("use_mapbox")
    private val hiddenLive = stringSetPreferencesKey("live_hidden")

    val flow: Flow<Settings> = context.store.data.map { p ->
        val d = Settings()
        Settings(
            ApiKeys(
                p[aero].orEmpty(),
                p[aviationstack].orEmpty(),
                p[openSkyId].orEmpty(),
                p[openSkySecret].orEmpty(),
                p[skylink].orEmpty(),
                p[aeroDataBox].orEmpty()
            ),
            p[mapbox].orEmpty(),
            p[metric] ?: d.metric,
            p[aeroBudget] ?: d.aeroBudget,
            p[aviationstackBudget] ?: d.aviationstackBudget,
            p[skylinkBudget] ?: d.skylinkBudget,
            p[aeroDataBoxBudget] ?: d.aeroDataBoxBudget,
            p[live] ?: d.live,
            WidgetLook(
                p[widgetAircraft] ?: d.widgets.aircraft,
                p[widgetColors] ?: d.widgets.airlineColors,
                p[widgetOthers] ?: d.widgets.others,
                p[widgetDark] ?: d.widgets.dark
            ),
            p[home].orEmpty(),
            p[useMapbox] ?: d.useMapbox
        )
    }

    suspend fun current() = flow.first()

    suspend fun save(s: Settings) {
        context.store.edit { p ->
            p[aero] = s.keys.aeroApi.trim()
            p[aviationstack] = s.keys.aviationstack.trim()
            p[openSkyId] = s.keys.openSkyId.trim()
            p[openSkySecret] = s.keys.openSkySecret.trim()
            p[mapbox] = s.mapboxToken.trim()
            p[metric] = s.metric
            p[aeroBudget] = s.aeroBudget
            p[aviationstackBudget] = s.aviationstackBudget
            p[skylink] = s.keys.skylink.trim()
            p[skylinkBudget] = s.skylinkBudget
            p[aeroDataBox] = s.keys.aeroDataBox.trim()
            p[aeroDataBoxBudget] = s.aeroDataBoxBudget
            // Switched on again: also show what was swiped away before.
            if (s.live && p[live] == false) p.remove(hiddenLive)
            p[live] = s.live
            p[widgetAircraft] = s.widgets.aircraft
            p[widgetColors] = s.widgets.airlineColors
            p[widgetOthers] = s.widgets.others
            p[widgetDark] = s.widgets.dark
            p[useMapbox] = s.useMapbox
            if (s.home.isNotEmpty()) p[home] = s.home
        }
    }

    /** The app is first opened at home more often than not; Settings can change it. */
    suspend fun rememberHome() {
        context.store.edit { if (it[home] == null) it[home] = ZoneId.systemDefault().id }
    }

    /** Flights whose live notification was swiped away. */
    suspend fun hiddenLive(): Set<String> = context.store.data.first()[hiddenLive].orEmpty()

    // ponytail: old ids stay, a few bytes each. Prune them if somebody ever swipes away thousands.
    suspend fun hideLive(id: String) {
        context.store.edit { it[hiddenLive] = it[hiddenLive].orEmpty() + id }
    }

    suspend fun clear() {
        context.store.edit { it.clear() }
    }
}

@Singleton
class UsageLedger @Inject constructor(private val dao: FlightDao, private val settings: SettingsStore, private val clock: Clock) : Ledger {
    override suspend fun trySpend(provider: Provider, cost: Int, essential: Boolean): Boolean {
        val limit = limit(provider, settings.current())
        return dao.spendIf(provider.name, period(provider), cost) { spent -> maySpend(spent, cost, limit, essential) }
    }

    /** At 80% of the main source's limit, polling slows down. */
    suspend fun throttled(): Boolean {
        val s = settings.current()
        val main = when {
            s.keys.aeroApi.isNotBlank() -> Provider.AEROAPI
            s.keys.skylink.isNotBlank() -> Provider.SKYLINK
            s.keys.aeroDataBox.isNotBlank() -> Provider.AERODATABOX
            else -> Provider.AEROAPI
        }
        val spent = dao.spent(main.name, period(main)) ?: 0
        return !maySpend(spent, 1, limit(main, s), essential = false)
    }

    fun observe(): Flow<Map<Provider, Int>> = dao.observeUsage(Provider.entries.map(::period).distinct()).map { rows ->
        Provider.entries.associateWith { p -> rows.firstOrNull { it.provider == p.name && it.period == period(p) }?.spent ?: 0 }
    }

    private fun period(provider: Provider): String =
        if (provider == Provider.OPENSKY) LocalDate.now(clock).toString() else YearMonth.now(clock).toString()

    private fun limit(provider: Provider, s: Settings): Int = when (provider) {
        // Tenths of a cent.
        Provider.AEROAPI -> s.aeroBudget * 1000

        Provider.SKYLINK -> s.skylinkBudget

        Provider.AERODATABOX -> s.aeroDataBoxBudget

        Provider.AVIATIONSTACK -> s.aviationstackBudget

        // Free and never metered.
        Provider.ADSB_LOL, Provider.ADSB_FI, Provider.ADSBDB, Provider.OPEN_METEO, Provider.HEXDB -> 0

        Provider.OPENSKY -> if (s.keys.openSkyId.isBlank()) 400 else 4000
    }
}
