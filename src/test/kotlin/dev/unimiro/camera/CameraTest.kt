package dev.unimiro.camera

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class CameraTest {
    @Test
    fun findsRtspUrlInNestedResponse() {
        val json =
            Json
                .parseToJsonElement(
                    """{"Data":{"Cmd":386,"Data":{"Ack":0,"VideoUrl":"rtsp://192.168.1.50:8554/live"}}}""",
                )
        assertEquals("rtsp://192.168.1.50:8554/live", Camera.findUrl(json))
        assertEquals(null, Camera.findUrl(Json.parseToJsonElement("""{"Status":{"A":"x"}}""")))
    }
}
