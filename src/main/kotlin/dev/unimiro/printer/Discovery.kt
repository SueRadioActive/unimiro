package dev.unimiro.printer

import dev.unimiro.Config
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

data class Printer(
    val ip: String,
    val mainboardId: String,
    val name: String,
)

/** Finds SDCP printers via UDP broadcast `M99999` (default port 3000). */
object Discovery {
    fun discover(
        config: Config = Config(),
        target: String = config.discoveryTarget,
    ): List<Printer> {
        val found = LinkedHashMap<String, Printer>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            val msg = "M99999".toByteArray()
            socket.send(DatagramPacket(msg, msg.size, InetAddress.getByName(target), config.discoveryPort))
            val deadline = System.currentTimeMillis() + config.discoveryTimeoutMs
            val buf = ByteArray(4096)
            while (true) {
                val left = (deadline - System.currentTimeMillis()).toInt()
                if (left <= 0) break
                socket.soTimeout = left
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    break
                }
                parse(String(packet.data, 0, packet.length), packet.address.hostAddress)
                    ?.let { found[it.mainboardId] = it }
            }
        }
        return found.values.toList()
    }

    internal fun parse(
        json: String,
        fallbackIp: String,
    ): Printer? =
        runCatching {
            val data = Json.parseToJsonElement(json).jsonObject["Data"] as? JsonObject ?: return null

            fun str(key: String) = data[key]?.jsonPrimitive?.content
            Printer(
                ip = str("MainboardIP") ?: fallbackIp,
                mainboardId = str("MainboardID") ?: return null,
                name = str("Name") ?: str("MachineName") ?: "?",
            )
        }.getOrNull()
}
