package dev.unimiro

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Turns an SDCP status message into readable text. Returns null for non-status messages. */
object StatusFormat {
    private val MACHINE_STATUS =
        mapOf(
            0 to "Idle",
            1 to "Printing",
            2 to "File transferring",
            3 to "Exposure testing",
            4 to "Devices testing",
            5 to "Resin handling",
        )
    private val PRINT_STATUS =
        mapOf(
            0 to "Idle",
            1 to "Homing",
            2 to "Descending",
            3 to "Exposing",
            4 to "Lifting",
            5 to "Pausing",
            6 to "Paused",
            7 to "Stopping",
            8 to "Stopped",
            9 to "Complete",
            10 to "File checking",
        )

    /** Extracts the attributes object from a Cmd 1 reply. Returns null for other messages. */
    fun attributes(message: JsonObject): JsonObject? =
        (message["Attributes"] ?: message["Data"]?.jsonObject?.get("Attributes")) as? JsonObject

    /** Readable device attributes. */
    fun formatAttributes(attrs: JsonObject): String {
        fun str(k: String) = attrs[k]?.text()

        fun list(k: String) = (attrs[k] as? kotlinx.serialization.json.JsonArray)?.joinToString(", ") { it.text() }
        val lines = mutableListOf<String>()

        fun add(
            label: String,
            value: String?,
        ) {
            if (value != null) lines += "%-14s %s".format("$label:", value)
        }
        add("Model", listOfNotNull(str("BrandName"), str("MachineName")).joinToString(" ").ifEmpty { null })
        add("Name", str("Name"))
        add("Firmware", str("FirmwareVersion")?.let { fw -> "$fw (SDCP ${str("ProtocolVersion") ?: "?"})" })
        add("Network", listOfNotNull(str("NetworkStatus")?.uppercase(), str("MainboardIP")).joinToString(" ").ifEmpty { null })
        add("Mainboard ID", str("MainboardID"))
        add("Resolution", str("Resolution")?.replace("x", " x "))
        add("Build volume", str("XYZsize")?.split("x")?.joinToString(" x ")?.plus(" mm"))
        add("File types", list("SupportFileType"))
        add(
            "Capabilities",
            list("Capabilities")?.split(", ")?.joinToString(", ") {
                it.lowercase().replace('_', ' ')
            },
        )
        add("Free memory", str("RemainingMemory")?.toLongOrNull()?.let { "%.1f GiB".format(it / 1024.0 / 1024 / 1024) })
        add("USB stick", str("UsbDiskStatus")?.let { if (it == "0") "not connected" else "connected" })
        add("Camera", str("CameraStatus")?.let { if (it == "0") "not available" else "available" })
        val streams = str("NumberOfVideoStreamConnected")
        val maxStreams = str("MaximumVideoStreamAllowed")
        if (streams != null && maxStreams != null) add("Video streams", "$streams of $maxStreams in use")
        return lines.joinToString("\n")
    }

    fun format(
        message: JsonObject,
        attrs: JsonObject? = null,
    ): String? {
        val status =
            (message["Status"] ?: message["Data"]?.jsonObject?.get("Status"))
                as? JsonObject ?: return null
        val lines = mutableListOf<String>()

        status["CurrentStatus"]?.let { cs ->
            val codes = (cs as? kotlinx.serialization.json.JsonArray)?.map { it.text() } ?: listOf(cs.text())
            lines += "Machine:      " + codes.joinToString { c -> c.toIntOrNull()?.let { MACHINE_STATUS[it] } ?: c }
        }
        (status["PrintInfo"] as? JsonObject)?.let { p ->
            p["Status"]?.text()?.let { s -> lines += "Print:        " + (s.toIntOrNull()?.let { PRINT_STATUS[it] } ?: s) }
            p["Filename"]?.text()?.takeIf { it.isNotEmpty() }?.let { lines += "File:         $it" }
            val cur = p["CurrentLayer"]?.text()?.toIntOrNull()
            val total = p["TotalLayer"]?.text()?.toIntOrNull()
            if (cur != null && total != null && total > 0) {
                lines += "Layer:        $cur / $total (${cur * 100 / total}%)"
            }
            val t = p["CurrentTicks"]?.text()?.toLongOrNull()
            val tt = p["TotalTicks"]?.text()?.toLongOrNull()
            if (t != null && tt != null && tt > 0) {
                lines += "Time:         ${duration(t)} / ${duration(tt)} (remaining ${duration(maxOf(tt - t, 0))})"
            }
            p["ErrorNumber"]?.text()?.takeIf { it != "0" }?.let { lines += "Error:        $it" }
        }
        status["ReleaseFilm"]?.text()?.toLongOrNull()?.let { used ->
            val max =
                attrs
                    ?.get("ReleaseFilmMax")
                    ?.text()
                    ?.toLongOrNull()
                    ?.takeIf { it > 0 }
            lines += "Release film: $used layers" + (
                max?.let {
                    " (${used * 100 / it}% of $it" + if (used > it) ", replace soon)" else ")"
                } ?: ""
            )
        }
        status["PrintScreen"]?.text()?.let { v ->
            lines += "Screen:       " + (v.toLongOrNull()?.let { "${duration(it * 1000)} on-time ($it s)" } ?: v)
        }
        status["TempOfBox"]?.text()?.let { lines += "Resin temp:   $it °C" }
        status["TempTargetBox"]?.text()?.let { lines += "Resin target: $it °C" }
        status["TimeLapseStatus"]?.text()?.let { lines += "Time-lapse:   " + if (it == "0") "off" else "on ($it)" }
        // Everything else (temperatures, fans, light, ...), shown as-is.
        val known = setOf("CurrentStatus", "PrintInfo", "ReleaseFilm", "PrintScreen", "TimeLapseStatus", "TempOfBox", "TempTargetBox")
        status.filterKeys { it !in known }.forEach { (k, v) -> lines += "%-14s %s".format("$k:", v.text()) }
        return lines.joinToString("\n")
    }

    /** SDCP reports ticks in milliseconds on resin printers; seconds on some FDM models. */
    internal fun duration(ticks: Long): String {
        val s = ticks / 1000
        return "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
    }

    private fun JsonElement.text(): String = if (this is JsonPrimitive) content else toString()
}
