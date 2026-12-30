package dev.fabi.holdshort.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.fabi.holdshort.core.AircraftPosition
import dev.fabi.holdshort.core.Connection
import dev.fabi.holdshort.core.Extras
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.FlightException
import dev.fabi.holdshort.core.Inbound
import dev.fabi.holdshort.core.POSITION_EVERY
import dev.fabi.holdshort.core.Provider
import dev.fabi.holdshort.core.SEARCH_EVERY
import dev.fabi.holdshort.core.connectionFrom
import dev.fabi.holdshort.core.connectionTo
import dev.fabi.holdshort.core.extend
import dev.fabi.holdshort.core.isPast
import dev.fabi.holdshort.core.normalizeIdent
import dev.fabi.holdshort.data.FlightRepository
import dev.fabi.holdshort.data.LiveFlight
import dev.fabi.holdshort.data.Notifier
import dev.fabi.holdshort.data.RefreshScheduler
import dev.fabi.holdshort.data.Settings
import dev.fabi.holdshort.data.SettingsStore
import dev.fabi.holdshort.data.UsageLedger
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val WhileVisible = SharingStarted.WhileSubscribed(5_000)

/** Trips and History share one list; [isPast] splits it. Null means still loading. */
@HiltViewModel
class TripsViewModel @Inject constructor(
    private val repository: FlightRepository,
    private val scheduler: RefreshScheduler,
    private val notifier: Notifier,
    private val live: LiveFlight,
    private val store: SettingsStore,
    private val clock: Clock
) : ViewModel() {
    val flights: StateFlow<List<Flight>?> = repository.flights.stateIn(viewModelScope, WhileVisible, null)
    val settings: StateFlow<Settings?> = store.flow.stateIn(viewModelScope, WhileVisible, null)

    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    fun welcomed() {
        viewModelScope.launch { store.welcome() }
    }

    /** Keeps due flights fresh while the app is on screen. */
    suspend fun keepFresh() {
        store.rememberHome()
        scheduler.schedule()
        while (true) {
            repository.refreshDue(notifier::announce)
            live.update()
            delay(60_000)
        }
    }

    fun refresh() {
        if (!_refreshing.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            _error.value = null
            try {
                flights.value.orEmpty().filterNot { isPast(it, clock.instant()) }.forEach { f ->
                    try {
                        repository.refresh(f.id, notifier::announce)
                    } catch (e: FlightException) {
                        _error.value = e.message
                    }
                }
                scheduler.schedule()
            } finally {
                _refreshing.value = false
            }
        }
    }
}

/** AeroAPI's standard endpoint reaches ten days back. */
const val LOOK_BACK_DAYS = 9L

sealed interface SearchState {
    data object Idle : SearchState

    data object Loading : SearchState

    data class Found(val flights: List<Flight>) : SearchState

    data class Failed(val message: String) : SearchState
}

@HiltViewModel
class AddViewModel @Inject constructor(
    private val repository: FlightRepository,
    private val scheduler: RefreshScheduler,
    private val live: LiveFlight
) : ViewModel() {
    private val _state = MutableStateFlow<SearchState>(SearchState.Idle)
    val state = _state.asStateFlow()
    private var searching: Job? = null

    /** Also drops a search under way, so its answer can't show up under another number or date. */
    fun reset() {
        searching?.cancel()
        _state.value = SearchState.Idle
    }

    fun search(raw: String, date: LocalDate) {
        if (_state.value == SearchState.Loading) return
        val ident = normalizeIdent(raw)
        if (ident == null) {
            _state.value = SearchState.Failed("Enter an airline code and number, like LH400.")
            return
        }
        if (date < LocalDate.now(ZoneOffset.UTC).minusDays(LOOK_BACK_DAYS)) {
            _state.value = SearchState.Failed("Flights older than $LOOK_BACK_DAYS days can't be looked up.")
            return
        }
        _state.value = SearchState.Loading
        searching = viewModelScope.launch {
            _state.value = try {
                val found = repository.search(ident, date)
                if (found.isEmpty()) {
                    SearchState.Failed("No flight $ident on this day. Check the flight number and date.")
                } else {
                    SearchState.Found(found)
                }
            } catch (e: FlightException) {
                SearchState.Failed(e.message.orEmpty())
            }
        }
    }

    fun add(flight: Flight, done: () -> Unit) {
        viewModelScope.launch {
            repository.add(flight)
            scheduler.schedule()
            done()
            repository.expect(flight.id)
            live.update()
        }
    }
}

data class LiveMap(val position: AircraftPosition? = null, val trail: List<AircraftPosition> = emptyList(), val loaded: Boolean = false)

@HiltViewModel
class FlightViewModel @Inject constructor(
    handle: SavedStateHandle,
    private val repository: FlightRepository,
    private val scheduler: RefreshScheduler,
    private val notifier: Notifier,
    settings: SettingsStore,
    private val clock: Clock
) : ViewModel() {
    private val id: String = checkNotNull(handle["id"])
    val flight: StateFlow<Flight?> = repository.observe(id).stateIn(viewModelScope, WhileVisible, repository.lastSeen(id))
    val settings: StateFlow<Settings?> = settings.flow.stateIn(viewModelScope, WhileVisible, null)

    /** The layovers before and after this flight. */
    val connections: StateFlow<Pair<Connection?, Connection?>> = repository.flights.map { all ->
        val flight = all.find { it.id == id }
        flight?.let { connectionTo(it, all) } to flight?.let { connectionFrom(it, all) }
    }.stateIn(viewModelScope, WhileVisible, null to null)

    /** Asked again only when an hour at either end or the aircraft changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val extras: StateFlow<Extras> = flight.filterNotNull()
        .distinctUntilChangedBy { f ->
            listOf(f.departure.best, f.arrival.best).map { it?.truncatedTo(ChronoUnit.HOURS) } + (f.icao24 ?: f.registration)
        }
        .mapLatest(repository::extras)
        .stateIn(viewModelScope, SharingStarted.Lazily, Extras())

    private val _inbound = MutableStateFlow<Inbound?>(null)
    val inbound = _inbound.asStateFlow()
    private val _live = MutableStateFlow(LiveMap())
    val live = _live.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()

    fun refresh() {
        if (!_refreshing.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            _error.value = null
            try {
                repository.refresh(id, notifier::announce)
                scheduler.schedule()
            } catch (e: FlightException) {
                _error.value = e.message
            } finally {
                _refreshing.value = false
            }
        }
    }

    /** Listening is free without keys, so look right away instead of waiting for the next background check. */
    suspend fun catchUp() {
        val flight = repository.observe(id).first() ?: return
        if (flight.keyless && !flight.status.value.down) refresh()
    }

    /** Keeps an eye on the aircraft until it leaves for this flight. Free; [every] minute is enough to see it come closer. */
    suspend fun watchInbound(every: Duration = Duration.ofMinutes(1)) {
        while (true) {
            // One failed question doesn't make what was heard a minute ago wrong.
            val fresh = flight.value?.let { repository.inbound(it) }
            if (fresh != null) {
                _inbound.value = fresh
            } else if (_inbound.value?.position?.at?.let { it < clock.instant().minus(5, ChronoUnit.MINUTES) } == true) {
                _inbound.value = null
            }
            delay((if (fresh?.position == null) maxOf(every, SEARCH_EVERY) else every).toMillis())
        }
    }

    /** Shows the way a landed flight took, if anybody knows it. */
    suspend fun recall(flight: Flight) {
        val path = repository.flownPath(flight)
        if (path.isNotEmpty()) _live.update { it.copy(trail = path, loaded = true) }
    }

    /** Follows the aircraft, on the ground too, while its map is on screen. A paid path is bought only for the [full] map. */
    suspend fun follow(flight: Flight, full: Boolean) {
        val known = _live.value.trail
        val airborne = flight.status.value.airborne
        if (airborne && (known.size < 2 || known.last().at < clock.instant().minus(5, ChronoUnit.MINUTES))) {
            val track = repository.track(flight, paid = full)
            _live.update { live ->
                live.copy(
                    position = live.position ?: track.lastOrNull(),
                    trail = (track + live.trail).distinctBy {
                        it.at
                    }.sortedBy { it.at }
                )
            }
        }
        while (true) {
            // It takes off and lands along the way.
            val at = repository.position(this.flight.value ?: flight)
            if (repository.heard(id, at, notifier::announce)) scheduler.schedule()
            _live.update { live ->
                LiveMap(at ?: live.position, if (at == null) live.trail else extend(live.trail, at), loaded = true)
            }
            delay((if (at == null || at.source == Provider.OPENSKY) SEARCH_EVERY else POSITION_EVERY).toMillis())
        }
    }

    fun delete(done: () -> Unit) {
        viewModelScope.launch {
            repository.delete(id)
            scheduler.schedule()
            done()
        }
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val store: SettingsStore,
    private val repository: FlightRepository,
    private val scheduler: RefreshScheduler,
    private val live: LiveFlight,
    ledger: UsageLedger
) : ViewModel() {
    val settings: StateFlow<Settings?> = store.flow.stateIn(viewModelScope, WhileVisible, null)
    val usage: StateFlow<Map<Provider, Int>> = ledger.observe().stateIn(viewModelScope, WhileVisible, emptyMap())

    fun save(settings: Settings) {
        viewModelScope.launch {
            store.save(settings)
            live.update()
        }
    }

    fun deleteEverything(done: () -> Unit) {
        viewModelScope.launch {
            repository.deleteAll()
            store.clear()
            scheduler.schedule()
            done()
        }
    }
}
