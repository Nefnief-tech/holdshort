package dev.fabi.holdshort

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import dev.fabi.holdshort.data.EXTRA_FLIGHT_ID
import dev.fabi.holdshort.ui.DetailScreen
import dev.fabi.holdshort.ui.GlobeScreen
import dev.fabi.holdshort.ui.HistoryScreen
import dev.fabi.holdshort.ui.HoldshortTheme
import dev.fabi.holdshort.ui.InboundScreen
import dev.fabi.holdshort.ui.LocalHoldColors
import dev.fabi.holdshort.ui.MapScreen
import dev.fabi.holdshort.ui.Motion
import dev.fabi.holdshort.ui.SettingsScreen
import dev.fabi.holdshort.ui.SettingsViewModel
import dev.fabi.holdshort.ui.TripsScreen
import dev.fabi.holdshort.ui.WelcomeScreen

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var openFlight by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openFlight = intent.getStringExtra(EXTRA_FLIGHT_ID)
        setContent { HoldshortTheme { Navigation(openFlight) { openFlight = null } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFlight = intent.getStringExtra(EXTRA_FLIGHT_ID)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalShared = staticCompositionLocalOf<Pair<SharedTransitionScope, AnimatedVisibilityScope>?> { null }

/** Lets a trip card grow into the detail hero. Does nothing outside navigation, such as in tests. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedFlight(id: String): Modifier {
    val (shared, visibility) = LocalShared.current ?: return this
    return with(shared) {
        this@sharedFlight.sharedBounds(
            rememberSharedContentState("flight-$id"),
            visibility,
            // The defaults are slow springs, drawn on top of the next screen.
            enter = fadeIn(tween(Motion.SHORT)),
            exit = fadeOut(tween(Motion.EXIT)),
            boundsTransform = { _, _ -> tween(Motion.MEDIUM, easing = Motion.emphasized) }
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Navigation(openFlight: String?, opened: () -> Unit) {
    val nav = rememberNavController()
    LaunchedEffect(openFlight) {
        if (openFlight != null) {
            nav.navigate("flight/$openFlight") { launchSingleTop = true }
            opened()
        }
    }
    val back: () -> Unit = { nav.popBackStack() }
    SharedTransitionLayout(Modifier.background(LocalHoldColors.current.surface)) {
        val shared = this

        @Composable
        fun AnimatedVisibilityScope.Shared(content: @Composable () -> Unit) =
            CompositionLocalProvider(LocalShared provides (shared to this), content = content)

        NavHost(
            nav,
            "trips",
            enterTransition = { fadeIn(tween(Motion.SHORT)) },
            exitTransition = { fadeOut(tween(Motion.EXIT)) },
            // Back swipes have their own default: the old page shrinks at full opacity, then pops away.
            predictivePopEnterTransition = { fadeIn(tween(Motion.SHORT)) },
            predictivePopExitTransition = { fadeOut(tween(Motion.EXIT)) }
        ) {
            composable("trips") {
                Shared {
                    TripsScreen(
                        hiltViewModel(),
                        hiltViewModel(),
                        onOpen = { nav.navigate("flight/$it") },
                        onHistory = { nav.navigate("history") },
                        onSettings = { nav.navigate("settings") }
                    )
                }
            }
            composable("flight/{id}") { entry: NavBackStackEntry ->
                val id = entry.arguments?.getString("id").orEmpty()
                Shared {
                    DetailScreen(hiltViewModel(), back, { nav.navigate("flight/$it") }, { nav.navigate("flight/$id/inbound") }) {
                        nav.navigate("flight/$id/map")
                    }
                }
            }
            composable("flight/{id}/map") { MapScreen(hiltViewModel(), back) }
            composable("flight/{id}/inbound") { InboundScreen(hiltViewModel(), back) }
            composable("history") { HistoryScreen(hiltViewModel(), back, { nav.navigate("globe") }) { nav.navigate("flight/$it") } }
            composable("globe") { GlobeScreen(hiltViewModel(), back) }
            composable("settings") { SettingsScreen(hiltViewModel(), back) { nav.navigate("welcome") } }
            composable("welcome") {
                val settings by hiltViewModel<SettingsViewModel>().settings.collectAsStateWithLifecycle()
                settings?.let { WelcomeScreen(it.keys.keyless, back, back, onKey = null) }
            }
        }
    }
}
