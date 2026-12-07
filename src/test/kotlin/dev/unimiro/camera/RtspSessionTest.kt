package dev.unimiro.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RtspSessionTest {
    @Test
    fun parsesRtspResponseAndControlUrl() {
        val sdp = "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\na=control:track0\r\n"
        val raw = "RTSP/1.0 200 OK\r\nCSeq: 1\r\nContent-Length: ${sdp.length}\r\n\r\n$sdp"
        val r = RtspSession.read(raw.byteInputStream())
        assertEquals(200, r.status)
        assertEquals(sdp, r.body)
        assertEquals("rtsp://192.168.1.50:554/video/track0", RtspSession.controlUrl(r.body, "rtsp://192.168.1.50:554/video/"))
        assertEquals("rtsp://192.168.1.50/v", RtspSession.controlUrl("m=video 0\na=control:*\n", "rtsp://192.168.1.50/v"))
        assertTrue(RtspSession.hasVideo(sdp))
        assertFalse(RtspSession.hasVideo(""))
    }

    @Test
    fun sendsTeardownAfterSetupEvenWithoutSessionHeader() {
        val requests = java.util.concurrent.LinkedBlockingQueue<String>()
        java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { server ->
            val thread =
                Thread {
                    server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        repeat(2) {
                            val first = input.readLine()
                            while (input.readLine().orEmpty().isNotEmpty()) { /* skip headers */ }
                            requests += first.substringBefore(' ')
                            socket.getOutputStream().write("RTSP/1.0 200 OK\r\nCSeq: 1\r\n\r\n".toByteArray())
                        }
                    }
                }.apply { start() }
            val session = RtspSession("rtsp://127.0.0.1:${server.localPort}/video")
            session.setup(51000)
            session.teardown()
            thread.join(2000)
        }
        assertEquals(listOf("SETUP", "TEARDOWN"), requests.toList())
    }
}
