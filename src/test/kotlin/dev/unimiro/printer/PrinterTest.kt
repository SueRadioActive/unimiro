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

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun status(text: String) = assertNotNull(PrinterStatus.from(json(text)))

    @Test
    fun formatsStatus() {
        val text =
            StatusFormat.format(
                status(
                    """{"Status":{"CurrentStatus":[1],"PrintInfo":{"Status":3,"CurrentLayer":50,"TotalLayer":200,
               "CurrentTicks":60000,"TotalTicks":240000,"Filename":"a.goo"}}}""",
                ),
            )
        assertTrue("Printing" in text && "Exposing" in text)
        assertTrue("50 / 200 (25%)" in text)
        assertTrue("Remaining:    0:03:00" in text)
        val attrs = assertNotNull(PrinterAttributes.from(json("""{"Attributes":{"ReleaseFilmMax":50000}}""")))
        assertTrue(
            "Release film: 70620 layers (141% of 50000, replace soon)" in
                StatusFormat.format(status("""{"Status":{"ReleaseFilm":70620}}"""), attrs),
        )
    }

    @Test
    fun ignoresNonStatusMessages() {
        assertEquals(null, PrinterStatus.from(json("""{"Topic":"x"}""")))
        assertEquals(null, PrinterAttributes.from(json("""{"Status":{}}""")))
    }

    @Test
    fun keepsUnknownFieldsAndCodes() {
        val s = status("""{"Data":{"Status":{"CurrentStatus":[1,42],"FanSpeed":{"Box":5},"Light":1}}}""")
        assertEquals(mapOf("FanSpeed" to """{"Box":5}""", "Light" to "1"), s.other)
        assertEquals("Printing, 42", StatusFormat.machine(s))
        assertEquals(null, StatusFormat.machine(status("""{"Status":{}}""")))
    }

    @Test
    fun computesPercentAndMachineStatus() {
        val s = status("""{"Status":{"CurrentStatus":[1],"PrintInfo":{"Status":3,"CurrentLayer":50,"TotalLayer":200}}}""")
        assertEquals(25, s.percent)
        assertEquals("Printing", StatusFormat.machine(s))
    }

    @Test
    fun percentFallsBackToTicksAndIsNullWhenIdle() {
        assertEquals(25, status("""{"Status":{"PrintInfo":{"Status":3,"CurrentTicks":1,"TotalTicks":4}}}""").percent)
        assertEquals(null, status("""{"Status":{"PrintInfo":{"Status":0,"CurrentLayer":200,"TotalLayer":200}}}""").percent)
    }

    @Test
    fun parsesProgressAndThumbnail() {
        val s =
            status(
                """{"Status":{"PrintInfo":{"Status":3,"CurrentLayer":10,"TotalLayer":40,"CurrentTicks":5000,
                    |"TotalTicks":20000,"Filename":"a.ctb","Thumbnail":"/t.png"}}}
                """.trimMargin(),
            )
        assertEquals(PrintProgress(10, 40, 5000, 20000, "a.ctb"), s.progress)
        assertEquals("/t.png", s.print?.thumbnail)
        val idle = status("""{"Status":{"PrintInfo":{"Status":0}}}""")
        assertEquals(null, idle.progress)
        assertEquals(null, idle.print?.thumbnail)
    }

    @Test
    fun parsesAndFormatsAttributes() {
        val attrs =
            assertNotNull(
                PrinterAttributes.from(
                    json(
                        """{"Attributes":{"BrandName":"UniFormation","MachineName":"GK3","FirmwareVersion":"V1.5.1",
                        |"ProtocolVersion":"V3.0.0","XYZsize":"211.68x118.37x240","SupportFileType":["goo","ctb"],
                        |"NumberOfVideoStreamConnected":1,"MaximumVideoStreamAllowed":2,"CameraStatus":1}}
                        """.trimMargin(),
                    ),
                ),
            )
        assertEquals("UniFormation GK3", attrs.model)
        assertEquals(1, attrs.videoStreams)
        assertEquals(2, attrs.maxVideoStreams)
        val text = StatusFormat.formatAttributes(attrs)
        assertTrue("Firmware:      V1.5.1 (SDCP V3.0.0)" in text)
        assertTrue("Build volume:  211.68 x 118.37 x 240 mm" in text)
        assertTrue("File types:    goo, ctb" in text)
        assertTrue("Video streams: 1 of 2 in use" in text)
    }

    @Test
    fun tooltipShowsProgressAndRemainingTime() {
        assertEquals("Unimiro: Printer offline", PrinterState(summary = "Printer offline").tooltip)
        val s = PrinterState(summary = "Printing 25%", progress = PrintProgress(10, 40, 600_000, 2_400_000, "a.ctb"))
        assertEquals("Unimiro: Printing 25% · 0:30:00 left", s.tooltip)
    }

    @Test
    fun namesPrintErrors() {
        val text = StatusFormat.format(status("""{"Status":{"PrintInfo":{"Status":8,"ErrorNumber":2}}}"""))
        assertTrue("Error:        File read failed (corrupted file?) (2)" in text)
    }
}
