package dev.fabi.holdshort

import dev.fabi.holdshort.core.ApiKeys
import dev.fabi.holdshort.data.Settings
import dev.fabi.holdshort.data.withEnv
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyImportTest {
    @Test fun `env fills keys and leaves the rest alone`() {
        val saved = Settings(ApiKeys(aeroApi = "old", openSkyId = "id"), mapboxToken = "pk.old", metric = false)
        val env = listOf(
            "# keys",
            "FLIGHTAWARE_KEY=",
            "AVIATIONSTACK_KEY = abc ",
            """OPENSKY_CLIENT_SECRET="a=b" """,
            "MAPBOX_TOKEN='pk.new'",
            "SKYLINK_KEY=sky",
            "AERODATABOX_KEY=box",
            "OTHER=x"
        ).joinToString("\n")
        assertEquals(
            Settings(ApiKeys("old", "abc", "id", "a=b", "sky", "box"), mapboxToken = "pk.new", metric = false),
            withEnv(saved, env)
        )
    }
}
