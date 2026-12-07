package dev.unimiro.camera

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CameraGuardTest {
    private val dir = kotlin.io.path.createTempDirectory("unimiro-guard")

    @Test
    fun enforcesCooldownAfterAStartedSession() {
        var now = 1_000_000L
        val guard = CameraGuard(dir, cooldownSeconds = 60) { now }
        assertEquals(null, guard.acquire())
        guard.release(recordStop = true)
        now += 10_000
        val second = CameraGuard(dir, cooldownSeconds = 60) { now }
        assertTrue(second.acquire()!!.contains("try again in 50 s"))
        now += 50_000
        assertEquals(null, second.acquire())
        second.release(recordStop = false)
    }

    @Test
    fun allowsOneSessionAtATime() {
        val first = CameraGuard(dir, cooldownSeconds = 0)
        assertEquals(null, first.acquire())
        // FileChannel locks are per JVM; a second lock attempt in the same JVM throws, which counts as "locked".
        assertTrue(CameraGuard(dir, cooldownSeconds = 0).acquire()!!.contains("Another"))
        first.release(recordStop = false)
        val third = CameraGuard(dir, cooldownSeconds = 0)
        assertEquals(null, third.acquire())
        third.release(recordStop = false)
    }

    @Test
    fun checksSlotsAndAck() {
        assertEquals(null, CameraGuard.slotProblem(1, 2))
        assertEquals(null, CameraGuard.slotProblem(null, 2))
        assertTrue(CameraGuard.slotProblem(2, 2)!!.contains("2 of 2"))
        assertEquals("maximum number of simultaneous streams exceeded", CameraGuard.ackText(1))
        val reply =
            Json.parseToJsonElement("""{"Data":{"Cmd":386,"Data":{"Ack":1}}}""").jsonObject
        assertEquals("1", Camera.videoReply(reply)!!["Ack"].toString())
        assertEquals(null, Camera.videoReply(Json.parseToJsonElement("""{"Data":{"Cmd":0}}""").jsonObject))
    }
}
