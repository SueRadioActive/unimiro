package dev.unimiro.printer

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Current print job as reported in PrintInfo. */
data class PrintProgress(
    val layer: Int,
    val totalLayers: Int,
    val elapsedMs: Long,
    val totalMs: Long,
    val filename: String,
)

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

    /** PrintInfo.ErrorNumber (SDCP V3.0.0). */
    private val PRINT_ERROR =
        mapOf(
            1 to "File MD5 check failed",
            2 to "File read failed (corrupted file?)",
            3 to "Resolution mismatch",
            4 to "Format mismatch",
            5 to "Machine model mismatch",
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
                lines += "Time:         ${duration(t)} / ${duration(tt)}"
                lines += "Remaining:    ${duration(maxOf(tt - t, 0))}"
            }
            p["ErrorNumber"]?.text()?.takeIf { it != "0" }?.let { e ->
                lines += "Error:        " + (e.toIntOrNull()?.let { PRINT_ERROR[it] }?.let { "$it ($e)" } ?: e)
            }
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
        status["TimeLapseStatus"]?.text()?.let { lines += "Time-lapse:   " + if (it == "0") "off" else "on ($it)" }
        // Everything else (fans, light, ...), shown as-is.
        val known = setOf("CurrentStatus", "PrintInfo", "ReleaseFilm", "PrintScreen", "TimeLapseStatus")
        status.filterKeys { it !in known }.forEach { (k, v) -> lines += "%-14s %s".format("$k:", v.text()) }
        return lines.joinToString("\n")
    }

    private fun statusOf(message: JsonObject): JsonObject? =
        (message["Status"] ?: message["Data"]?.jsonObject?.get("Status")) as? JsonObject

    /** True if the message carries a status block (as opposed to e.g. an attributes reply). */
    fun isStatus(message: JsonObject): Boolean = statusOf(message) != null

    /**
     * Print progress in percent (0..100), from layers or else from time.
     * Null while idle or if the message has no progress information.
     */
    fun percent(message: JsonObject): Int? {
        val p = statusOf(message)?.get("PrintInfo") as? JsonObject ?: return null
        if (p["Status"]?.text()?.toIntOrNull() == 0) return null
        val cur = p["CurrentLayer"]?.text()?.toLongOrNull()
        val total = p["TotalLayer"]?.text()?.toLongOrNull()
        if (cur != null && total != null && total > 0) return (cur * 100 / total).toInt().coerceIn(0, 100)
        val t = p["CurrentTicks"]?.text()?.toLongOrNull()
        val tt = p["TotalTicks"]?.text()?.toLongOrNull()
        if (t != null && tt != null && tt > 0) return (t * 100 / tt).toInt().coerceIn(0, 100)
        return null
    }

    /** The running print job, or null while idle / without PrintInfo. */
    fun progress(message: JsonObject): PrintProgress? {
        val p = statusOf(message)?.get("PrintInfo") as? JsonObject ?: return null
        if (p["Status"]?.text()?.toIntOrNull() == 0) return null
        return PrintProgress(
            layer = p["CurrentLayer"]?.text()?.toIntOrNull() ?: 0,
            totalLayers = p["TotalLayer"]?.text()?.toIntOrNull() ?: 0,
            elapsedMs = p["CurrentTicks"]?.text()?.toLongOrNull() ?: 0,
            totalMs = p["TotalTicks"]?.text()?.toLongOrNull() ?: 0,
            filename = p["Filename"]?.text().orEmpty(),
        )
    }

    /** Preview image address of the current job if the firmware reports one (PrintInfo.Thumbnail). */
    fun thumbnail(message: JsonObject): String? =
        ((statusOf(message)?.get("PrintInfo") as? JsonObject)?.get("Thumbnail"))?.text()?.takeIf { it.isNotBlank() }

    /** Short machine state such as "Printing" or "Idle". Null if the message has no state. */
    fun machineStatus(message: JsonObject): String? {
        val cs = statusOf(message)?.get("CurrentStatus") ?: return null
        val codes = (cs as? kotlinx.serialization.json.JsonArray)?.map { it.text() } ?: listOf(cs.text())
        return codes.joinToString { c -> c.toIntOrNull()?.let { MACHINE_STATUS[it] } ?: c }
    }

    /** SDCP reports ticks in milliseconds on resin printers; seconds on some FDM models. */
    internal fun duration(ticks: Long): String {
        val s = ticks / 1000
        return "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
    }

    private fun JsonElement.text(): String = if (this is JsonPrimitive) content else toString()
}
