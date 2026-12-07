package dev.unimiro.camera

import kotlin.test.Test
import kotlin.test.assertEquals

class PlayersTest {
    @Test
    fun choosesPlayer() {
        assertEquals("ffplay", Players.command("auto") { it == "ffplay" }?.first())
        assertEquals("vlc", Players.command("auto") { it == "vlc" }?.first())
        assertEquals(null, Players.command("mpv") { it == "vlc" })
        assertEquals(null, Players.command("none") { true })
    }
}
