package dev.unimiro

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.UUID
import java.util.concurrent.CompletionStage
import java.util.concurrent.CountDownLatch

/**
 * Minimal SDCP client: connects to ws://<ip>:<port>/websocket, requests the status
 * periodically and reports every status message to [onStatus].
 */
class SdcpClient(
    private val printer: Printer,
    private val config: Config,
    private val onStatus: (JsonObject) -> Unit,
) {
    private val http = HttpClient.newHttpClient()

    /** Blocks until the connection is closed. */
    fun runOnce() {
        val closed = CountDownLatch(1)
        val ws =
            http
                .newWebSocketBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(config.connectTimeoutSeconds))
                .buildAsync(URI("ws://${printer.ip}:${config.sdcpPort}/websocket"), Listener(closed))
                .join()
        try {
            while (!closed.await(config.refreshSeconds, java.util.concurrent.TimeUnit.SECONDS)) {
                ws.sendText(request(CMD_STATUS), true)
            }
        } finally {
            ws.abort()
        }
    }

    private inner class Listener(
        private val closed: CountDownLatch,
    ) : WebSocket.Listener {
        private val buffer = StringBuilder()

        override fun onOpen(webSocket: WebSocket) {
            webSocket.sendText(request(CMD_ATTRIBUTES), true)
            webSocket.sendText(request(CMD_STATUS), true)
            webSocket.request(1)
        }

        override fun onText(
            webSocket: WebSocket,
            data: CharSequence,
            last: Boolean,
        ): CompletionStage<*>? {
            buffer.append(data)
            if (last) {
                val text = buffer.toString()
                buffer.setLength(0)
                runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let(onStatus)
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(
            webSocket: WebSocket,
            statusCode: Int,
            reason: String,
        ): CompletionStage<*>? {
            closed.countDown()
            return null
        }

        override fun onError(
            webSocket: WebSocket,
            error: Throwable,
        ) {
            closed.countDown()
        }
    }

    private fun request(
        cmd: Int,
        data: JsonElement = JsonObject(emptyMap()),
    ): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        return buildJsonObject {
            put("Id", id)
            put(
                "Data",
                buildJsonObject {
                    put("Cmd", cmd)
                    put("Data", data)
                    put("RequestID", id)
                    put("MainboardID", printer.mainboardId)
                    put("TimeStamp", System.currentTimeMillis())
                    put("From", 0)
                },
            )
            put("Topic", "sdcp/request/${printer.mainboardId}")
        }.toString()
    }

    companion object {
        const val CMD_STATUS = 0
        const val CMD_ATTRIBUTES = 1
    }
}
