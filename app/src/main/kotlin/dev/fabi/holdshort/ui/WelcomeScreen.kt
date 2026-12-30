package dev.fabi.holdshort.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import dev.fabi.holdshort.R
import dev.fabi.holdshort.core.FlightState
import kotlinx.coroutines.launch

private const val PAGES = 3

/** The height of the sun over the pages: afternoon, sunset, night. */
private val SUNS = listOf(20.0, 1.0, -12.0)

/**
 * What the app does, on one evening's sky: the plane waits at the hold-short line, moves on with every page and takes off
 * at the end. [onKey] is null when it is opened again from the settings.
 */
@Composable
fun WelcomeScreen(keyless: Boolean, onDone: () -> Unit, onSkip: () -> Unit, onKey: (() -> Unit)?) = HoldshortTheme(dark = true) {
    StatusIcons(white = true)
    val pager = rememberPagerState { PAGES }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val last = pager.currentPage == PAGES - 1
    val away = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    fun turnTo(page: Int) = scope.launch { pager.animateScrollToPage(page) }
    BackHandler(pager.currentPage > 0) { turnTo(pager.currentPage - 1) }

    val at = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, PAGES - 1f)
    val from = at.toInt().coerceAtMost(PAGES - 2)
    val sun = SUNS[from] + (SUNS[from + 1] - SUNS[from]) * (at - from)
    val wind = rememberWind(fast = true)
    Box(Modifier.fillMaxSize().skyAround(sun, bodies = !largeText(), airy = true, deep = true, wind = wind, down = 0.5f)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = 16.dp)) {
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp), Alignment.CenterEnd) {
                if (!last) TextButton(onSkip, colors = ButtonDefaults.textButtonColors(contentColor = onSky)) { Text("Skip") }
            }
            // Large text needs the room itself.
            if (!largeText()) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(0.4f), Alignment.Center) {
                    Image(
                        painterResource(R.drawable.brand_plane),
                        null,
                        Modifier.fillMaxWidth(0.9f).graphicsLayer {
                            translationX = size.width * ((at - 1) * 0.05f + away.value * 1.2f)
                            translationY = size.height * ((1 - at) * 0.1f - away.value * 1.1f)
                            rotationZ = -away.value * 10
                        },
                        contentScale = ContentScale.FillWidth
                    )
                }
            }
            HorizontalPager(pager, Modifier.weight(1f)) { page ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp)) {
                    when (page) {
                        0 -> Words(
                            "Your flight, from gate to belt",
                            "Type in a flight number and Holdshort follows it: the gate, the times and the plane itself.",
                            "No account. Your flights stay on this phone."
                        )

                        1 -> AlertsPage()

                        else -> SourcesPage(keyless)
                    }
                }
            }
            Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp)) {
                val done = pager.targetPage / (PAGES - 1f) * 0.9f
                TrackLine(
                    if (leaving) 1f else done,
                    Modifier.fillMaxWidth().padding(vertical = 8.dp).clearAndSetSemantics {
                        contentDescription = "Page ${pager.currentPage + 1} of $PAGES"
                    },
                    marker = true,
                    held = pager.targetPage == 0,
                    markerColor = onSky,
                    behind = skyColors(sun).bottom
                )
                val name = if (!last) {
                    "Next"
                } else if (onKey == null) {
                    "Done"
                } else {
                    "Add your first flight"
                }
                AccentButton(name, Modifier.fillMaxWidth(), enabled = !leaving) {
                    if (!last) {
                        turnTo(pager.currentPage + 1)
                    } else {
                        leaving = true
                        context.vibrate(TAKEOFF_FEEL)
                        scope.launch {
                            away.animateTo(1f, tween(Motion.LONG, easing = Motion.takeoff))
                            onDone()
                        }
                    }
                }
                // Keeps its place on the other pages, so that the button above never jumps.
                if (onKey != null && keyless) {
                    QuietButton(
                        "Add a key",
                        if (last) Modifier else Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics {},
                        enabled = last,
                        onClick = onKey
                    )
                }
            }
        }
    }
}

@Composable
private fun Words(title: String, vararg texts: String) {
    Text(title, Modifier.semantics { heading() }, onSky, style = MaterialTheme.typography.headlineMedium)
    texts.forEach { Text(it, color = onSky, style = MaterialTheme.typography.bodyLarge) }
}

@Composable
private fun AlertsPage() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { on = it }
    Words("Know when something changes", "A new gate, a delay or a connection that gets tight: your phone tells you.")
    Row(Modifier.clearAndSetSemantics {}, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        StatusChip(FlightState.DELAYED)
        SignBadge("B12", belt = false, label = null)
    }
    if (on) {
        Text("Alerts are on.", color = onSky, style = MaterialTheme.typography.bodyLarge)
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        QuietButton("Allow alerts") { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
}

@Composable
private fun SourcesPage(keyless: Boolean) {
    if (keyless) {
        Words("Works right away, better with a key")
        Group(
            { GroupRow("Without a key", detail = "Live position and estimated times") },
            { GroupRow("With a key", detail = "Gates, delays and exact times. Some services have a free plan.") }
        )
    } else {
        Words("You're ready to go", "Your key is saved, so you get gates, delays and exact times.")
    }
}
