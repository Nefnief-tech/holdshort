package dev.fabi.holdshort.data

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

/**
 * Takes a .env file over USB, see tools/install.sh. Only adb may write here (the manifest asks for the DUMP permission),
 * nothing can be read back, and the values never appear in a command line or a log.
 */
class KeyImport : ContentProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode.startsWith("w")) { "Write only" }
        val store = SettingsStore(requireNotNull(context).applicationContext)
        val (read, write) = ParcelFileDescriptor.createPipe()
        thread {
            val text = ParcelFileDescriptor.AutoCloseInputStream(read).bufferedReader().use { it.readText() }
            runBlocking { store.save(withEnv(store.current(), text)) }
        }
        return write
    }

    override fun onCreate() = true

    override fun getType(uri: Uri): String? = null

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?) = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0

    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
}

/** Settings with the keys from NAME=value lines. Empty or missing ones keep what is saved. */
internal fun withEnv(saved: Settings, env: String): Settings {
    val values = env.lines().filter { "=" in it }.associate {
        it.substringBefore("=").trim() to it.substringAfter("=").trim().trim('"', '\'')
    }

    fun value(name: String, old: String) = values[name]?.ifBlank { null } ?: old
    return saved.copy(
        keys = saved.keys.copy(
            aeroApi = value("FLIGHTAWARE_KEY", saved.keys.aeroApi),
            aviationstack = value("AVIATIONSTACK_KEY", saved.keys.aviationstack),
            openSkyId = value("OPENSKY_CLIENT_ID", saved.keys.openSkyId),
            openSkySecret = value("OPENSKY_CLIENT_SECRET", saved.keys.openSkySecret),
            skylink = value("SKYLINK_KEY", saved.keys.skylink),
            aeroDataBox = value("AERODATABOX_KEY", saved.keys.aeroDataBox)
        ),
        mapboxToken = value("MAPBOX_TOKEN", saved.mapboxToken)
    )
}
