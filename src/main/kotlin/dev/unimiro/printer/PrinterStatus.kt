package dev.unimiro.printer

import kotlinx.serialization.json.JsonArray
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

/**
 * The `PrintInfo` block of a status message. Codes stay raw strings because firmware may report values
 * this client does not know; [StatusFormat] names the known ones.
 */
data class PrintInfo(
    /** Print status code (0 = idle), see [StatusFormat]. */
    val status: String? = null,
    val filename: String = "",
    val layer: Int? = null,
    val totalLayers: Int? = null,
    val elapsedMs: Long? = null,
    val totalMs: Long? = null,
    /** Error code; "0" (no error) is stored as null. */
    val error: String? = null,
    /** Preview image address, if the firmware reports one. */
    val thumbnail: String? = null,
) {
    val isIdle: Boolean get() = status?.toIntOrNull() == 0
}

/** A status message (Cmd 0 reply or status push) parsed once; null from [from] for other messages. */
data class PrinterStatus(
    /** Machine status codes (`CurrentStatus`). */
    val machine: List<String> = emptyList(),
    val print: PrintInfo? = null,
    /** Layers printed with the current release film. */
    val releaseFilm: Long? = null,
    /** Screen on-time in seconds, raw. */
    val screenOnTime: String? = null,
    val timeLapse: String? = null,
    /** All other fields (fans, light, ...), shown as-is, in message order. */
    val other: Map<String, String> = emptyMap(),
) {
    /** Print progress in percent (0..100), from layers or else from time. Null while idle or without information. */
    val percent: Int?
        get() {
            val p = print ?: return null
            if (p.isIdle) return null
            val layers = p.layer?.toLong()
            val totalLayers = p.totalLayers?.toLong()
            if (layers != null && totalLayers != null && totalLayers > 0) return (layers * 100 / totalLayers).toInt().coerceIn(0, 100)
            val t = p.elapsedMs
            val total = p.totalMs
            if (t != null && total != null && total > 0) return (t * 100 / total).toInt().coerceIn(0, 100)
            return null
        }

    /** The running print job, or null while idle / without PrintInfo. */
    val progress: PrintProgress?
        get() {
            val p = print ?: return null
            if (p.isIdle) return null
            return PrintProgress(
                layer = p.layer ?: 0,
                totalLayers = p.totalLayers ?: 0,
                elapsedMs = p.elapsedMs ?: 0,
                totalMs = p.totalMs ?: 0,
                filename = p.filename,
            )
        }

    companion object {
        private val KNOWN = setOf("CurrentStatus", "PrintInfo", "ReleaseFilm", "PrintScreen", "TimeLapseStatus")

        /** Parses `Status` (or `Data.Status`) of [message]; null if the message has no status block. */
        fun from(message: JsonObject): PrinterStatus? {
            val status = (message["Status"] ?: message["Data"]?.jsonObject?.get("Status")) as? JsonObject ?: return null
            val info = status["PrintInfo"] as? JsonObject
            return PrinterStatus(
                machine = status["CurrentStatus"]?.let { (it as? JsonArray)?.map { c -> c.text() } ?: listOf(it.text()) }.orEmpty(),
                print =
                    info?.let {
                        PrintInfo(
                            status = it["Status"]?.text(),
                            filename = it["Filename"]?.text().orEmpty(),
                            layer = it["CurrentLayer"]?.text()?.toIntOrNull(),
                            totalLayers = it["TotalLayer"]?.text()?.toIntOrNull(),
                            elapsedMs = it["CurrentTicks"]?.text()?.toLongOrNull(),
                            totalMs = it["TotalTicks"]?.text()?.toLongOrNull(),
                            error = it["ErrorNumber"]?.text()?.takeIf { e -> e != "0" },
                            thumbnail = it["Thumbnail"]?.text()?.takeIf { t -> t.isNotBlank() },
                        )
                    },
                releaseFilm = status["ReleaseFilm"]?.text()?.toLongOrNull(),
                screenOnTime = status["PrintScreen"]?.text(),
                timeLapse = status["TimeLapseStatus"]?.text(),
                other = status.filterKeys { it !in KNOWN }.mapValues { it.value.text() },
            )
        }
    }
}

/** The device attributes (Cmd 1 reply); null from [from] for other messages. */
data class PrinterAttributes(
    val brandName: String? = null,
    val machineName: String? = null,
    val name: String? = null,
    val firmwareVersion: String? = null,
    val protocolVersion: String? = null,
    val networkStatus: String? = null,
    val ip: String? = null,
    val mainboardId: String? = null,
    val resolution: String? = null,
    /** Build volume as reported, e.g. "211.68x118.37x240". */
    val size: String? = null,
    val fileTypes: List<String>? = null,
    val capabilities: List<String>? = null,
    val remainingMemoryBytes: Long? = null,
    val usbDisk: String? = null,
    val camera: String? = null,
    val videoStreams: Int? = null,
    val maxVideoStreams: Int? = null,
    /** Layers a release film lasts, if known. */
    val releaseFilmMax: Long? = null,
) {
    /** Brand and machine name, e.g. "UniFormation GK3 GK3Pro". */
    val model: String? get() = listOfNotNull(brandName, machineName).joinToString(" ").ifEmpty { null }

    companion object {
        fun from(message: JsonObject): PrinterAttributes? {
            val a = (message["Attributes"] ?: message["Data"]?.jsonObject?.get("Attributes")) as? JsonObject ?: return null

            fun str(key: String) = a[key]?.text()

            fun list(key: String) = (a[key] as? JsonArray)?.map { it.text() }
            return PrinterAttributes(
                brandName = str("BrandName"),
                machineName = str("MachineName"),
                name = str("Name"),
                firmwareVersion = str("FirmwareVersion"),
                protocolVersion = str("ProtocolVersion"),
                networkStatus = str("NetworkStatus"),
                ip = str("MainboardIP"),
                mainboardId = str("MainboardID"),
                resolution = str("Resolution"),
                size = str("XYZsize"),
                fileTypes = list("SupportFileType"),
                capabilities = list("Capabilities"),
                remainingMemoryBytes = str("RemainingMemory")?.toLongOrNull(),
                usbDisk = str("UsbDiskStatus"),
                camera = str("CameraStatus"),
                videoStreams = str("NumberOfVideoStreamConnected")?.toIntOrNull(),
                maxVideoStreams = str("MaximumVideoStreamAllowed")?.toIntOrNull(),
                releaseFilmMax = str("ReleaseFilmMax")?.toLongOrNull()?.takeIf { it > 0 },
            )
        }
    }
}

internal fun JsonElement.text(): String = if (this is JsonPrimitive) content else toString()
