package dev.unimiro.printer

import dev.unimiro.Config
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/** Snapshot of the printer for the UI. [percent] is null while idle or disconnected. */
data class PrinterState(
    val connected: Boolean = false,
    val percent: Int? = null,
    /** One line, e.g. "Printing 42%". */
    val summary: String = "Connecting...",
    /** Full readable text for the details window. */
    val details: String = "",
    val printerName: String = "Printer",
    /** Model and address, e.g. "UniFormation GK3 GK3Pro · 192.168.1.50". */
    val subtitle: String = "",
    val progress: PrintProgress? = null,
    /** Absolute URL of a preview image, if the printer reports one. */
    val thumbnailUrl: String? = null,
    /** General printer information (model, firmware, ...), see [StatusFormat.formatAttributes]. */
    val deviceInfo: String = "",
) {
    /** Text of the tray tooltip, e.g. "Unimiro: Printing 42% · 1:12:00 left". */
    val tooltip: String
        get() =
            "Unimiro: $summary" +
                (
                    progress
                        ?.takeIf { it.totalMs > 0 }
                        ?.let { " · ${StatusFormat.duration(maxOf(it.totalMs - it.elapsedMs, 0))} left" }
                        ?: ""
                )
}

/** Keeps a connection to the printer in a background thread (reconnects forever) and reports [PrinterState]s. */
class PrinterMonitor(
    private val config: Config,
    private val ip: String?,
    private val onState: (PrinterState) -> Unit,
) {
    @Volatile private var client: SdcpClient? = null

    /** The printer while connected, otherwise null. */
    @Volatile var printer: Printer? = null
        private set

    fun start(): Thread = thread(isDaemon = true, name = "printer-monitor") { loop() }

    /** Asks the printer for its general information again (the reply updates the state). No-op if not connected. */
    fun requestInfo() {
        client?.send(SdcpClient.CMD_ATTRIBUTES)
    }

    private fun loop() {
        while (true) {
            runCatching { connect() }.onFailure { offline("Connection failed: ${it.message}") }
            Thread.sleep(config.reconnectDelaySeconds * 1000)
        }
    }

    /**
     * Finds the printer, or null if it is off. With a configured IP and no discovery answer the printer is
     * still used if its SDCP port accepts connections (some networks drop the UDP discovery).
     */
    private fun locate(): Printer? {
        if (ip == null) return Discovery.discover(config).firstOrNull()
        Discovery.discover(config, target = ip).firstOrNull()?.let { return it.copy(ip = ip) }
        return if (reachable(ip, config.sdcpPort)) Printer(ip, "", "Printer") else null
    }

    private fun reachable(
        host: String,
        port: Int,
    ): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress(host, port), 2000) } }.isSuccess

    /** The printer being switched off is the normal case: report it quietly and check again later. */
    private fun offline(reason: String) {
        val target = ip?.let { " ($it)" }.orEmpty()
        onState(
            PrinterState(
                summary = "Printer offline",
                details =
                    "The printer$target is not reachable.\n$reason\n\n" +
                        "Waiting for it to be switched on, checking every ${config.reconnectDelaySeconds} s.",
                subtitle = ip.orEmpty(),
            ),
        )
    }

    private fun connect() {
        val printer = locate()
        if (printer == null) {
            offline("No answer to the discovery request.")
            return
        }
        val header = "Printer: ${printer.name} @ ${printer.ip}\n\n"
        var attributes: JsonObject? = null
        var state = PrinterState(summary = "Connecting to ${printer.ip}...", details = header)
        onState(state)
        val c =
            SdcpClient(printer, config) { msg ->
                val newAttributes = StatusFormat.attributes(msg)
                if (newAttributes != null) {
                    attributes = newAttributes
                    state = state.copy(deviceInfo = StatusFormat.formatAttributes(newAttributes))
                    if (!StatusFormat.isStatus(msg)) onState(state)
                }
                val text = StatusFormat.format(msg, attributes)
                if (StatusFormat.isStatus(msg) && text != null) {
                    val percent = StatusFormat.percent(msg)
                    val machine = StatusFormat.machineStatus(msg) ?: "Connected"
                    val progress = StatusFormat.progress(msg)
                    val thumb =
                        StatusFormat.thumbnail(msg)?.let { absoluteUrl(printer.ip, it) }
                            ?: state.thumbnailUrl.takeIf { progress != null && state.progress?.filename == progress.filename }
                    val model =
                        attributes?.let { a ->
                            listOf("BrandName", "MachineName").mapNotNull { (a[it] as? JsonPrimitive)?.content }.joinToString(" ")
                        }
                    state =
                        state.copy(
                            connected = true,
                            percent = percent,
                            printerName = printer.name.ifEmpty { "Printer" },
                            subtitle = listOfNotNull(model?.ifEmpty { null }, printer.ip).joinToString(" · "),
                            progress = progress,
                            thumbnailUrl = thumb,
                            summary = machine + (percent?.let { " $it%" } ?: ""),
                            details = header + text,
                        )
                    onState(state)
                }
            }
        client = c
        this.printer = printer
        try {
            c.runOnce()
        } finally {
            client = null
            this.printer = null
        }
        onState(state.copy(connected = false, percent = null, progress = null, thumbnailUrl = null, summary = "Printer offline"))
    }
}

/** Finds the printer: at the given IP (even if it reports another one) or via UDP broadcast. Null if none. */
fun resolvePrinter(
    config: Config,
    ip: String?,
): Printer? =
    if (ip != null) {
        Discovery.discover(config, target = ip).firstOrNull()?.copy(ip = ip) ?: Printer(ip, "", "?")
    } else {
        Discovery.discover(config).firstOrNull()
    }

private fun absoluteUrl(
    ip: String,
    value: String,
): String = if (value.startsWith("http://") || value.startsWith("https://")) value else "http://$ip/${value.trimStart('/')}"
