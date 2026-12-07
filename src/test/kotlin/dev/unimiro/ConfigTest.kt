package dev.unimiro

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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

    @Test
    fun readsCameraSettings() {
        val c = Config.from(props("camera.player=MPV\ncamera.mode=Direct\ncamera.cooldown-seconds=0"))
        assertEquals("mpv", c.cameraPlayer)
        assertEquals("direct", c.cameraMode)
        assertEquals(0, c.cameraCooldownSeconds)
    }

    @Test
    fun rejectsInvalidCameraSettings() {
        assertFailsWith<IllegalArgumentException> { Config.from(props("camera.player=firefox")) }
        assertFailsWith<IllegalArgumentException> { Config.from(props("camera.mode=push")) }
        assertFailsWith<IllegalArgumentException> { Config.from(props("camera.cooldown-seconds=-1")) }
    }
}
