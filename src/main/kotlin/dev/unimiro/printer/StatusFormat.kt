package dev.unimiro.printer

/** Turns a [PrinterStatus] and [PrinterAttributes] into readable text. */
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

    /** Readable device attributes. */
    fun formatAttributes(attrs: PrinterAttributes): String {
        val lines = mutableListOf<String>()

        fun add(
            label: String,
            value: String?,
        ) {
            if (value != null) lines += "%-14s %s".format("$label:", value)
        }
        add("Model", attrs.model)
        add("Name", attrs.name)
        add("Firmware", attrs.firmwareVersion?.let { fw -> "$fw (SDCP ${attrs.protocolVersion ?: "?"})" })
        add("Network", listOfNotNull(attrs.networkStatus?.uppercase(), attrs.ip).joinToString(" ").ifEmpty { null })
        add("Mainboard ID", attrs.mainboardId)
        add("Resolution", attrs.resolution?.replace("x", " x "))
        add(
            "Build volume",
            attrs.size
                ?.split("x")
                ?.joinToString(" x ")
                ?.plus(" mm"),
        )
        add("File types", attrs.fileTypes?.joinToString(", "))
        add("Capabilities", attrs.capabilities?.joinToString(", ") { it.lowercase().replace('_', ' ') })
        add("Free memory", attrs.remainingMemoryBytes?.let { "%.1f GiB".format(it / 1024.0 / 1024 / 1024) })
        add("USB stick", attrs.usbDisk?.let { if (it == "0") "not connected" else "connected" })
        add("Camera", attrs.camera?.let { if (it == "0") "not available" else "available" })
        if (attrs.videoStreams != null && attrs.maxVideoStreams != null) {
            add("Video streams", "${attrs.videoStreams} of ${attrs.maxVideoStreams} in use")
        }
        return lines.joinToString("\n")
    }

    /** Short machine state such as "Printing" or "Idle". Null if the status has no state. */
    fun machine(status: PrinterStatus): String? = status.machine.takeIf { it.isNotEmpty() }?.let(::machineNames)

    private fun machineNames(codes: List<String>) = codes.joinToString { c -> c.toIntOrNull()?.let { MACHINE_STATUS[it] } ?: c }

    fun format(
        status: PrinterStatus,
        attrs: PrinterAttributes? = null,
    ): String {
        val lines = mutableListOf<String>()

        if (status.machine.isNotEmpty()) lines += "Machine:      " + machineNames(status.machine)
        status.print?.let { p ->
            p.status?.let { s -> lines += "Print:        " + (s.toIntOrNull()?.let { PRINT_STATUS[it] } ?: s) }
            p.filename.takeIf { it.isNotEmpty() }?.let { lines += "File:         $it" }
            if (p.layer != null && p.totalLayers != null && p.totalLayers > 0) {
                lines += "Layer:        ${p.layer} / ${p.totalLayers} (${p.layer * 100 / p.totalLayers}%)"
            }
            if (p.elapsedMs != null && p.totalMs != null && p.totalMs > 0) {
                lines += "Time:         ${duration(p.elapsedMs)} / ${duration(p.totalMs)}"
                lines += "Remaining:    ${duration(maxOf(p.totalMs - p.elapsedMs, 0))}"
            }
            p.error?.let { e -> lines += "Error:        " + (e.toIntOrNull()?.let { PRINT_ERROR[it] }?.let { "$it ($e)" } ?: e) }
        }
        status.releaseFilm?.let { used ->
            val max = attrs?.releaseFilmMax
            lines += "Release film: $used layers" + (
                max?.let {
                    " (${used * 100 / it}% of $it" + if (used > it) ", replace soon)" else ")"
                } ?: ""
            )
        }
        status.screenOnTime?.let { v ->
            lines += "Screen:       " + (v.toLongOrNull()?.let { "${duration(it * 1000)} on-time ($it s)" } ?: v)
        }
        status.timeLapse?.let { lines += "Time-lapse:   " + if (it == "0") "off" else "on ($it)" }
        status.other.forEach { (k, v) -> lines += "%-14s %s".format("$k:", v) }
        return lines.joinToString("\n")
    }

    /** SDCP reports ticks in milliseconds on resin printers; seconds on some FDM models. */
    internal fun duration(ticks: Long): String {
        val s = ticks / 1000
        return "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
    }
}
