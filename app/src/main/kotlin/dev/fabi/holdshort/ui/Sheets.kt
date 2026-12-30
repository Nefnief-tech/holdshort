package dev.fabi.holdshort.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.fabi.holdshort.R
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Large text needs the full width, so things that sit side by side are stacked. */
@Composable
fun largeText(): Boolean = LocalDensity.current.fontScale > 1.4f

/**
 * Every pop-up is one of these: a sheet that slides up, names its task and has a way out at the top. With [done] it is
 * a task with Cancel on one side and the main action on the other; without, it only shows something.
 * An action that only leads to the next step leaves the sheet open: not [closes]. The content can close it too.
 * [onOpened] runs once the sheet stands still, the moment to bring up the keyboard.
 * [unsaved] keeps a stray swipe from throwing away what was typed; Cancel still does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HoldSheet(
    title: String,
    onDismiss: () -> Unit,
    done: String? = null,
    enabled: Boolean = true,
    unsaved: Boolean = false,
    closes: Boolean = true,
    onOpened: () -> Unit = {},
    onDone: () -> Unit = {},
    content: @Composable ColumnScope.(close: (() -> Unit) -> Unit) -> Unit
) {
    Sheet(onDismiss, unsaved, onOpened) { close ->
        val c = LocalHoldColors.current
        val name: @Composable (Modifier) -> Unit = {
            Text(title, it.semantics { heading() }, c.onSurface, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 48.dp), Alignment.Center) {
            if (!largeText()) name(Modifier.padding(horizontal = 88.dp))
            Row(Modifier.fillMaxWidth(), if (done == null) Arrangement.End else Arrangement.SpaceBetween, Alignment.CenterVertically) {
                TextButton({ close {} }, colors = ButtonDefaults.textButtonColors(contentColor = c.onSurface)) {
                    Text(if (done == null) "Close" else "Cancel")
                }
                if (done != null) {
                    Button(
                        { if (closes) close(onDone) else onDone() },
                        enabled = enabled,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(c.accentFill, c.onAccent, c.surfaceOverlay, c.onSurfaceMuted)
                    ) { Text(done) }
                }
            }
        }
        if (largeText()) name(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            Arrangement.spacedBy(16.dp)
        ) { content(close) }
    }
}

/** Asks before something is lost for good. The action says what it does and stands apart; Cancel is always last. */
@Composable
fun ConfirmSheet(title: String, message: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Sheet(onDismiss) { close ->
        val c = LocalHoldColors.current
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                Modifier.fillMaxWidth().semantics { heading() },
                c.onSurface,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium
            )
            Text(message, Modifier.fillMaxWidth().padding(bottom = 16.dp), c.onSurfaceMuted, textAlign = TextAlign.Center)
            listOf(Triple(action, c.destructive, onConfirm), Triple("Cancel", c.onSurface, {})).forEach { (label, color, then) ->
                Button(
                    { close(then) },
                    Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(Radius.medium),
                    colors = ButtonDefaults.buttonColors(c.surfaceOverlay, color)
                ) { Text(label) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(
    onDismiss: () -> Unit,
    unsaved: Boolean = false,
    onOpened: () -> Unit = {},
    content: @Composable ColumnScope.(close: (() -> Unit) -> Unit) -> Unit
) {
    val c = LocalHoldColors.current
    var leaving by remember { mutableStateOf(false) }
    val held by rememberUpdatedState(unsaved)
    val state = rememberModalBottomSheetState(true) { it != SheetValue.Hidden || leaving || !held }
    val scope = rememberCoroutineScope()
    LaunchedEffect(state) {
        snapshotFlow { state.currentValue == SheetValue.Expanded && !state.isAnimationRunning }.first { it }
        onOpened()
    }
    ModalBottomSheet(
        onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = Radius.hero, topEnd = Radius.hero),
        containerColor = c.surfaceElevated,
        contentColor = c.onSurface
    ) {
        Column(Modifier.imePadding().padding(bottom = 16.dp)) {
            content { then ->
                // A second tap on the way out must not do it twice.
                if (!leaving) {
                    leaving = true
                    scope.launch { state.hide() }.invokeOnCompletion {
                        onDismiss()
                        then()
                    }
                }
            }
        }
    }
}

/** Related rows on one surface, with an optional title above and a short explanation below. */
@Composable
fun Group(
    vararg rows: @Composable () -> Unit,
    title: String? = null,
    note: String? = null,
    color: Color = LocalHoldColors.current.surfaceElevated,
    modifier: Modifier = Modifier
) {
    val c = LocalHoldColors.current
    Column(modifier) {
        if (title != null) {
            Text(
                title,
                Modifier.padding(start = 16.dp, bottom = 8.dp).semantics { heading() },
                c.onSurfaceMuted,
                style = MaterialTheme.typography.labelMedium
            )
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.large)).background(color)) {
            rows.forEachIndexed { i, row ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = c.outline)
                row()
            }
        }
        if (note != null) {
            Text(
                note,
                Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                c.onSurfaceMuted,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

/** One line of a [Group]: what it is, how it stands, and an arrow when a tap leads further. */
@Composable
fun GroupRow(
    label: String,
    value: String? = null,
    detail: String? = null,
    color: Color = LocalHoldColors.current.onSurface,
    leadsOn: Boolean = true,
    /** For a row that unfolds more below it. */
    open: Boolean? = null,
    onClick: (() -> Unit)? = null
) {
    val c = LocalHoldColors.current
    val stacked = largeText()
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics(true) {}
            )
            .then(if (open != null) Modifier.semantics { stateDescription = if (open) "Expanded" else "Collapsed" } else Modifier)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = color)
            if (detail != null) Text(detail, color = c.onSurfaceMuted, style = MaterialTheme.typography.labelMedium)
            if (stacked && value != null) Text(value, color = c.onSurfaceMuted)
        }
        if (!stacked && value != null) Text(value, color = c.onSurfaceMuted)
        val turn by animateFloatAsState(
            if (open == null) {
                0f
            } else if (open) {
                -90f
            } else {
                90f
            },
            tween(Motion.SHORT),
            label = "turn"
        )
        if (onClick != null && leadsOn) {
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp).rotate(turn), c.onSurfaceMuted)
        }
    }
}
