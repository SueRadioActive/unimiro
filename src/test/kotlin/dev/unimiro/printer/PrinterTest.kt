package dev.unimiro.printer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PrinterTest {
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
               "CurrentTicks":60000,"TotalTicks":240000,"Filename":"a.goo"}}}""",
                ).jsonObject
        val text = assertNotNull(StatusFormat.format(msg))
        assertTrue("Printing" in text && "Exposing" in text)
        assertTrue("50 / 200 (25%)" in text)
        assertTrue("Remaining:    0:03:00" in text)
        assertTrue(
            "Release film: 70620 layers (141% of 50000, replace soon)" in
                StatusFormat.format(
                    Json.parseToJsonElement("""{"Status":{"ReleaseFilm":70620}}""").jsonObject,
                    Json.parseToJsonElement("""{"ReleaseFilmMax":50000}""").jsonObject,
                )!!,
        )
    }

    @Test
    fun ignoresNonStatusMessages() {
        assertEquals(null, StatusFormat.format(Json.parseToJsonElement("""{"Topic":"x"}""").jsonObject))
    }

    @Test
    fun computesPercentAndMachineStatus() {
        val msg =
            Json
                .parseToJsonElement(
                    """{"Status":{"CurrentStatus":[1],"PrintInfo":{"Status":3,"CurrentLayer":50,"TotalLayer":200}}}""",
                ).jsonObject
        assertEquals(25, StatusFormat.percent(msg))
        assertEquals("Printing", StatusFormat.machineStatus(msg))
    }

    @Test
    fun percentFallsBackToTicksAndIsNullWhenIdle() {
        val ticks =
            Json.parseToJsonElement("""{"Status":{"PrintInfo":{"Status":3,"CurrentTicks":1,"TotalTicks":4}}}""").jsonObject
        assertEquals(25, StatusFormat.percent(ticks))
        val idle =
            Json.parseToJsonElement("""{"Status":{"PrintInfo":{"Status":0,"CurrentLayer":200,"TotalLayer":200}}}""").jsonObject
        assertEquals(null, StatusFormat.percent(idle))
    }

    @Test
    fun parsesProgressAndThumbnail() {
        val msg =
            Json
                .parseToJsonElement(
                    """{"Status":{"PrintInfo":{"Status":3,"CurrentLayer":10,"TotalLayer":40,"CurrentTicks":5000,
                    |"TotalTicks":20000,"Filename":"a.ctb","Thumbnail":"/t.png"}}}
                    """.trimMargin(),
                ).jsonObject
        assertEquals(PrintProgress(10, 40, 5000, 20000, "a.ctb"), StatusFormat.progress(msg))
        assertEquals("/t.png", StatusFormat.thumbnail(msg))
        val idle = Json.parseToJsonElement("""{"Status":{"PrintInfo":{"Status":0}}}""").jsonObject
        assertEquals(null, StatusFormat.progress(idle))
        assertEquals(null, StatusFormat.thumbnail(idle))
    }

    @Test
    fun tooltipShowsProgressAndRemainingTime() {
        assertEquals("Unimiro: Printer offline", PrinterState(summary = "Printer offline").tooltip)
        val s = PrinterState(summary = "Printing 25%", progress = PrintProgress(10, 40, 600_000, 2_400_000, "a.ctb"))
        assertEquals("Unimiro: Printing 25% · 0:30:00 left", s.tooltip)
    }

    @Test
    fun namesPrintErrors() {
        val msg =
            Json.parseToJsonElement("""{"Status":{"PrintInfo":{"Status":8,"ErrorNumber":2}}}""").jsonObject
        assertTrue("Error:        File read failed (corrupted file?) (2)" in StatusFormat.format(msg)!!)
    }
}
