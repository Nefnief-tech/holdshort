package dev.fabi.holdshort.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color.TRANSPARENT
import android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.viewinterop.AndroidView
import com.mapbox.geojson.Point
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.fabi.holdshort.core.AirportDrawings
import java.io.FileNotFoundException
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** Exists only inside the web view: everything on it comes from assets/map, or from [AirportDrawings]. */
private const val HOST = "map.holdshort.invalid"

/** MapLibre with OpenFreeMap, without any key. In a web view, because MapLibre for Android has no released globe yet. */
@Composable
fun FreeMap(scene: Scene, view: Sight, aim: List<Any?>, interactive: Boolean, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val web = LocalUriHandler.current
    val drawn = scene.json(LocalHoldColors.current.onSurface)
    // Android may end the web view's process to save memory: then a new one takes over.
    var life by remember { mutableIntStateOf(0) }
    key(dark, life) {
        var map by remember { mutableStateOf<WebView?>(null) }
        AndroidView(
            { context ->
                val client = object : MapClient(context, { runCatching { web.openUri(it) } }) {
                    override fun onPageFinished(view: WebView, url: String) {
                        map = view
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        map = null
                        life++
                        return true
                    }
                }
                mapView(context, client, interactive).apply { loadUrl("https://$HOST/index.html?dark=$dark&interactive=$interactive") }
            },
            modifier,
            onRelease = WebView::destroy
        )
        LaunchedEffect(map, aim) { map?.evaluateJavascript("look(${view.json()})", null) }
        LaunchedEffect(map, drawn) { map?.evaluateJavascript("show($drawn)", null) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun mapView(context: Context, client: WebViewClient, interactive: Boolean) = WebView(context).apply {
    // Otherwise the page takes itself for as tall as what is in it: nothing.
    layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
    setBackgroundColor(TRANSPARENT)
    settings.javaScriptEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    webViewClient = client
    // The page around it says in words what a small map shows.
    if (!interactive) importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface DrawingsEntry {
    fun drawings(): AirportDrawings
}

private open class MapClient(private val context: Context, private val open: (String) -> Unit) : WebViewClient() {
    private val drawings by lazy { EntryPointAccessors.fromApplication(context.applicationContext, DrawingsEntry::class.java).drawings() }

    // Called away from the main thread, so an airport may be loaded here.
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (request.url.host != HOST) return null
        val name = request.url.lastPathSegment.orEmpty()
        val type = when (name.substringAfterLast('.')) {
            "html" -> "text/html"
            "css" -> "text/css"
            "bin" -> "application/octet-stream"
            "jpg" -> "image/jpeg"
            "json" -> "application/json"
            else -> "text/javascript"
        }
        return try {
            // Airports are the only JSON of the page, and the only thing not in the app itself.
            val content = if (type == "application/json") {
                drawings.read(name)?.inputStream() ?: throw FileNotFoundException(name)
            } else {
                context.assets.open("map/$name")
            }
            WebResourceResponse(type, "utf-8", content)
        } catch (_: IOException) {
            WebResourceResponse(type, "utf-8", 404, "Not found", emptyMap(), null)
        }
    }

    /** The credits lead to the browser, never away from the map. */
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (request.url.scheme == "https") open(request.url.toString())
        return true
    }
}

private fun Color.css() = "#%06X".format(toArgb() and 0xFFFFFF)

private fun Point.json() = JSONArray(listOf(longitude(), latitude()))

fun Sight.json() = JSONObject().put(
    "around",
    JSONArray(
        around.map {
            it.json()
        }
    )
).put("zoom", zoom).put("top", top).put("gate", gate).toString()

/** For show() in map.js. */
fun Scene.json(dotColor: Color): String = JSONObject()
    .put(
        "lines",
        JSONArray(
            lines.map { line ->
                JSONObject().put("points", JSONArray(line.points.map { it.json() })).put("color", line.color.css()).put("width", line.width)
            }
        )
    )
    .put("dots", JSONArray(dots.map { it.json() }))
    .put("dotColor", dotColor.css())
    .put("dotRadius", dotRadius)
    .put(
        "plane",
        plane?.let { p ->
            JSONObject()
                .put("lat", p.at.lat)
                .put("lon", p.side(p.at.lon))
                .put("heading", p.at.heading ?: 90.0)
                .put("at", p.at.at.toEpochMilli())
                .put("altitude", p.at.altitudeFt)
                .put("color", p.tint.css())
                .put("opacity", p.opacity)
                .put("tail", p.tail?.let { JSONArray(listOf(p.side(it.lon), it.lat)) })
        }
    )
    .put(
        "gate",
        gate?.let { g ->
            JSONObject().put("name", g.name).put("airport", g.airport.json()).put("color", g.color.css()).put("onColor", g.onColor.css())
        }
    )
    .toString()
