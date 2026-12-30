package dev.fabi.holdshort.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fabi.holdshort.LocalShared
import dev.fabi.holdshort.R
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.normalizeIdent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val DAY_MS = 86_400_000L

@Composable
fun AccentButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalHoldColors.current
    Button(
        onClick,
        modifier.heightIn(min = 48.dp),
        enabled,
        RoundedCornerShape(Radius.medium),
        ButtonDefaults.buttonColors(c.accentFill, c.onAccent)
    ) { Text(text) }
}

/** Secondary action: full-strength text, because grey text reads as disabled. */
@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalHoldColors.current
    OutlinedButton(
        onClick,
        modifier.fillMaxWidth().heightIn(min = 48.dp),
        enabled,
        shape = RoundedCornerShape(Radius.medium),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.onSurface),
        border = BorderStroke(1.dp, c.onSurfaceMuted)
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.padding(end = 8.dp).size(20.dp))
        Text(text)
    }
}

/** Asks for the permission to alert right after a flight is added, when it is clear what for. */
@Composable
fun AddFlight(vm: AddViewModel, onDismiss: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    AddFlightSheet(state, rememberNow(), vm::search, vm::reset, {
        vm.reset()
        onDismiss()
    }) { flight ->
        vm.add(flight) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.findActivity()?.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = this as? Activity ?: (this as? ContextWrapper)?.baseContext?.findActivity()

/** One sheet from typing to adding: the button at the top finds the flight, a tap on it adds it. */
@Composable
fun AddFlightSheet(
    state: SearchState,
    now: Instant,
    onSearch: (String, LocalDate) -> Unit,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
    onAdd: (Flight) -> Unit
) {
    val today = now.atZone(ZoneId.systemDefault()).toLocalDate()
    var ident by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val find = {
        // The keyboard would cover the answer.
        focus.clearFocus()
        picking = false
        onSearch(ident, LocalDate.ofEpochDay(day))
    }
    HoldSheet(
        "Add a flight",
        onDismiss,
        "Find",
        // Once found, only another number or day needs another search.
        enabled = normalizeIdent(ident) != null && (state == SearchState.Idle || state is SearchState.Failed),
        closes = false,
        // Not when it comes back with an answer after turning the phone.
        onOpened = { if (ident.isEmpty()) field.requestFocus() },
        onDone = find
    ) { close ->
        FlightField(ident, field, find) {
            ident = it
            onEdit()
        }
        DayChoice(day, today, picking, {
            focus.clearFocus()
            picking = !picking
        }) {
            day = it
            picking = false
            onEdit()
        }
        when (state) {
            SearchState.Idle -> Unit

            SearchState.Loading -> Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(Modifier.size(20.dp), LocalHoldColors.current.onSurface, 2.dp)
                Text("Looking for the flight", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }

            is SearchState.Failed -> Text(state.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })

            is SearchState.Found -> Matches(state.flights, now) { close { onAdd(it) } }
        }
    }
}

@Composable
private fun FlightField(ident: String, focus: FocusRequester, onSearch: () -> Unit, onChange: (String) -> Unit) {
    val c = LocalHoldColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextField(
            ident,
            { onChange(it.take(10)) },
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Flight number" },
            placeholder = { Text("Flight number") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, Modifier.size(24.dp)) },
            trailingIcon = if (ident.isEmpty()) null else ({ BarIcon(R.drawable.ic_cancel, "Clear") { onChange("") } }),
            singleLine = true,
            shape = RoundedCornerShape(Radius.large),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = c.surfaceOverlay,
                unfocusedContainerColor = c.surfaceOverlay,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            ),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() })
        )
        Text(
            "Airline code and number, such as LH400",
            Modifier.padding(horizontal = 16.dp),
            c.onSurfaceMuted,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

/** The two usual days are one tap away; any other opens the calendar right here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayChoice(day: Long, today: LocalDate, picking: Boolean, onPick: () -> Unit, onChoose: (Long) -> Unit) {
    val first = today.toEpochDay()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceChip("Today", day == first) { onChoose(first) }
            ChoiceChip("Tomorrow", day == first + 1) { onChoose(first + 1) }
            val other = day !in first..first + 1
            val format = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
            ChoiceChip(if (other) LocalDate.ofEpochDay(day).format(format) else "Other day", other, onPick)
        }
        if (picking) {
            val picker = rememberDatePickerState(
                day * DAY_MS,
                selectableDates = object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / DAY_MS >= first - LOOK_BACK_DAYS
                }
            )
            val choose by rememberUpdatedState(onChoose)
            LaunchedEffect(picker.selectedDateMillis) {
                picker.selectedDateMillis?.let { if (it / DAY_MS != day) choose(it / DAY_MS) }
            }
            val clear = DatePickerDefaults.colors(containerColor = Color.Transparent)
            DatePicker(picker, title = null, headline = null, showModeToggle = false, colors = clear)
        }
    }
}

@Composable
fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalHoldColors.current
    FilterChip(
        selected,
        onClick,
        { Text(label) },
        Modifier.heightIn(min = 44.dp),
        leadingIcon = if (selected) ({ Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.size(18.dp)) }) else null,
        shape = CircleShape,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = c.surfaceOverlay,
            labelColor = c.onSurface,
            selectedContainerColor = c.onSurface,
            selectedLabelColor = c.surface,
            selectedLeadingIconColor = c.surface
        ),
        border = null
    )
}

@Composable
private fun Matches(flights: List<Flight>, now: Instant, onAdd: (Flight) -> Unit) {
    val c = LocalHoldColors.current
    Text(
        if (flights.size > 1) "Several flights use this number. Tap yours to add it." else "Tap the flight to add it.",
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
    // The cards stand out from the sheet, and must not take part in the trip cards' transition.
    CompositionLocalProvider(LocalHoldColors provides c.copy(surfaceElevated = c.surfaceOverlay), LocalShared provides null) {
        flights.forEach { f -> FlightCard(f, now, clickLabel = "Add this flight") { onAdd(f) } }
    }
    if (flights.any { it.keyless }) {
        Text(
            "This is the usual route. Check with your airline that it flies on this day.",
            Modifier.padding(horizontal = 16.dp),
            c.onSurfaceMuted,
            style = MaterialTheme.typography.labelMedium
        )
    }
}
