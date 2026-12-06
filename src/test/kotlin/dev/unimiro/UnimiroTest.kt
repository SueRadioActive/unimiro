package dev.unimiro

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class UnimiroTest {
    @Test
    fun parsesDiscoveryReply() {
        val p =
            Discovery.parse(
                """{"Id":"abc","Data":{"Name":"GK3 Pro","MainboardIP":"192.168.1.50","MainboardID":"0123"}}""",
                "10.0.0.1",
            )
        assertEquals(Printer("192.168.1.50", "0123", "GK3 Pro"), p)
    }

    @Test
    fun formatsStatus() {
        val msg =
            Json
                .parseToJsonElement(
                    """{"Status":{"CurrentStatus":[1],"PrintInfo":{"Status":3,"CurrentLayer":50,"TotalLayer":200,
               "CurrentTicks":60000,"TotalTicks":240000,"Filename":"a.goo"},"TempOfBox":31.5}}""",
                ).jsonObject
        val text = assertNotNull(StatusFormat.format(msg))
        assertTrue("Printing" in text && "Exposing" in text)
        assertTrue("50 / 200 (25%)" in text)
        assertTrue("remaining 0:03:00" in text)
        assertTrue(
            "Release film: 70620 layers (141% of 50000, replace soon)" in
                StatusFormat.format(
                    Json.parseToJsonElement("""{"Status":{"ReleaseFilm":70620}}""").jsonObject,
                    Json.parseToJsonElement("""{"ReleaseFilmMax":50000}""").jsonObject,
                )!!,
        )
        assertTrue("Resin temp:   31.5 °C" in text)
    }

    @Test
    fun ignoresNonStatusMessages() {
        assertEquals(null, StatusFormat.format(Json.parseToJsonElement("""{"Topic":"x"}""").jsonObject))
    }
}

class ConfigTest {
    private fun props(text: String) = java.util.Properties().apply { load(text.reader()) }

    @Test
    fun usesDefaultsForEmptyInput() {
        assertEquals(Config(), Config.from(props("printer.ip=\n")))
    }

    @Test
    fun readsValues() {
        val c = Config.from(props("printer.ip=192.168.1.50\nsdcp.refresh-seconds=10\ndisplay.clear-screen=false"))
        assertEquals("192.168.1.50", c.printerIp)
        assertEquals(10, c.refreshSeconds)
        assertEquals(false, c.clearScreen)
    }

    @Test
    fun rejectsInvalidValues() {
        assertFailsWith<IllegalArgumentException> { Config.from(props("sdcp.port=abc")) }
        assertFailsWith<IllegalArgumentException> { Config.from(props("sdcp.refresh-seconds=0")) }
    }
}
