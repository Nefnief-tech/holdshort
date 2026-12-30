package dev.fabi.holdshort.ui

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.picturesOf
import java.io.IOException

enum class View { SIDE, ANGLE }

/** The aircraft in its airline's paint, else without any, or null when its type is unknown. */
@Composable
fun aircraftImage(flight: Flight, view: View): ImageBitmap? {
    val assets = LocalContext.current.assets
    // ponytail: decoded while composing; at under 50 KB each that is quick. Move off the main thread if lists stutter.
    return remember(picturesOf(flight), view) { loadAircraft(assets, flight, view)?.asImageBitmap() }
}

fun loadAircraft(assets: AssetManager, flight: Flight, view: View): Bitmap? = picturesOf(flight).firstNotNullOfOrNull {
    try {
        assets.open("aircraft/${it}_${view.name.lowercase()}.webp").use(BitmapFactory::decodeStream)
    } catch (_: IOException) {
        null
    }
}
