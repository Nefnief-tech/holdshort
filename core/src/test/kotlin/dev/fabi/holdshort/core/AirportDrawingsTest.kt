package dev.fabi.holdshort.core

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer

class AirportDrawingsTest {
    private val server = MockWebServer().apply { start() }
    private val dir = Files.createTempDirectory("airports").toFile()
    private val now = Instant.parse("2026-12-30T12:00:00Z")

    private fun drawings(at: Instant = now) =
        AirportDrawings(OkHttpClient(), dir, Clock.fixed(at, ZoneOffset.UTC), server.url("/").toString())

    private fun answer(bytes: ByteArray) = server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())

    private fun zip(text: String) = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
    }.toByteArray()

    @AfterTest fun close() {
        server.close()
        dir.deleteRecursively()
    }

    @Test fun `an airport is loaded once, and a newer pack replaces it`() {
        answer(zip("old"))
        assertEquals("old", drawings().read("EDDF-1.json")?.decodeToString())
        assertEquals("old", drawings().read("EDDF-1.json")?.decodeToString())
        assertEquals("/airports/EDDF.json.gz", server.takeRequest().url.encodedPath)
        answer(zip("new"))
        assertEquals("new", drawings().read("EDDF-2.json")?.decodeToString())
        assertEquals(listOf("EDDF-2.json"), dir.list()?.toList())
    }

    @Test fun `the list is asked for once a day and outlives a failure`() {
        answer("{}".toByteArray())
        assertEquals("{}", drawings().read("airports.json")?.decodeToString())
        assertEquals("{}", drawings(now + Duration.ofHours(23)).read("airports.json")?.decodeToString())
        assertEquals(1, server.requestCount)
        server.enqueue(MockResponse(code = 500))
        assertEquals("{}", drawings(now + Duration.ofHours(25)).read("airports.json")?.decodeToString())
        assertEquals(2, server.requestCount)
    }

    @Test fun `nothing broken is kept and no other path is asked for`() {
        answer("not zipped".toByteArray())
        assertNull(drawings().read("EDDF-1.json"))
        assertNull(drawings().read("../EDDF-1.json"))
        assertNull(drawings().read("map.js"))
        assertEquals(1, server.requestCount)
        assertEquals(emptyList(), dir.list()?.toList())
    }
}
