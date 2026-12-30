package dev.fabi.holdshort.core

import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.util.zip.GZIPInputStream
import okhttp3.OkHttpClient
import okhttp3.Request

/** Airports drawn in detail: our own copy of X-Plane Scenery Gateway packs (holdshort-airports). Each is loaded once and kept. */
class AirportDrawings(
    private val http: OkHttpClient,
    private val dir: File,
    private val clock: Clock,
    private val base: String = "https://raw.githubusercontent.com/Nefnief-tech/holdshort-airports/main/"
) {
    /** [name] is `airports.json`, the list, or `EDDF-112456.json`: an airport and the number of its pack. Null if there is none. */
    @Synchronized
    fun read(name: String): ByteArray? {
        val file = File(dir, name)
        if (name == LIST) {
            if (clock.millis() - file.lastModified() !in 0..DAY) load("index.json", file) { it }
            // Without a connection yesterday's list is still good.
            return file.takeIf(File::exists)?.readBytes()
        }
        val icao = PACK.matchEntire(name)?.groupValues?.get(1) ?: return null
        if (!file.exists() && load("airports/$icao.json.gz", file, ::unzip)) {
            dir.listFiles { old -> old.name.startsWith("$icao-") && old.name != name }?.forEach(File::delete)
        }
        return file.takeIf(File::exists)?.let { unzip(it.readBytes()) }
    }

    /** Only what arrived whole is kept. */
    private fun load(path: String, to: File, check: (ByteArray) -> ByteArray): Boolean = try {
        http.newCall(Request.Builder().url(base + path).build()).execute().use { answer ->
            if (answer.isSuccessful) {
                val bytes = answer.body.bytes()
                check(bytes)
                dir.mkdirs()
                val part = File(dir, "part")
                part.writeBytes(bytes)
                part.setLastModified(clock.millis())
                part.renameTo(to)
            } else {
                false
            }
        }
    } catch (_: IOException) {
        false
    }

    private fun unzip(bytes: ByteArray) = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }

    private companion object {
        const val LIST = "airports.json"
        val PACK = Regex("([A-Z0-9]{3,8})-\\d+\\.json")
        val DAY = Duration.ofDays(1).toMillis()
    }
}
