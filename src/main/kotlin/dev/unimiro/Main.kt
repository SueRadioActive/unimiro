package dev.unimiro

import dev.unimiro.printer.PrinterAttributes
import dev.unimiro.printer.PrinterStatus
import dev.unimiro.printer.SdcpClient
import dev.unimiro.printer.StatusFormat
import dev.unimiro.printer.resolvePrinter
import java.nio.file.Path
import java.util.logging.Logger
import kotlin.system.exitProcess

/**
 * Unimiro: shows live status of a Uniformation (Chitu SDCP) printer on the local network.
 *
 * Usage: unimiro [--config <file>] [printer-ip]
 * Without an IP (argument or config) the printer is found via UDP broadcast.
 */
private val log = Logger.getLogger("unimiro")

fun main(args: Array<String>) {
    // One line per log record: "22:41:07 INFO unimiro: message".
    System.setProperty("java.util.logging.SimpleFormatter.format", "%1\$tH:%1\$tM:%1\$tS %4\$s %3\$s: %5\$s%6\$s%n")
    val configIndex = args.indexOf("--config")
    val configPath = args.getOrNull(configIndex + 1)?.takeIf { configIndex >= 0 }?.let(Path::of)
    val positional = args.filterIndexed { i, _ -> configIndex < 0 || (i != configIndex && i != configIndex + 1) }
    val config =
        runCatching { Config.load(configPath) }.getOrElse {
            log.severe("Config error: ${it.message}")
            exitProcess(2)
        }

    val ip = positional.firstOrNull() ?: config.printerIp
    if (ip == null) log.info("Searching for printers (UDP broadcast)...")
    val printer =
        resolvePrinter(config, ip) ?: run {
            log.severe("No printer found. Pass the printer IP as argument or set printer.ip in the config.")
            exitProcess(1)
        }
    log.info("Printer: ${printer.name} @ ${printer.ip} (${printer.mainboardId})")

    val clear = config.clearScreen && System.console() != null
    var attributes: PrinterAttributes? = null
    while (true) {
        runCatching {
            SdcpClient(printer, config) { msg ->
                PrinterAttributes.from(msg)?.let { attributes = it }
                PrinterStatus.from(msg)?.let { status ->
                    val text = StatusFormat.format(status, attributes)
                    if (clear) print("\u001b[H\u001b[2J")
                    log.info("Printer: ${printer.name} @ ${printer.ip}\n")
                    log.info(text)
                    attributes?.let { log.info("\nDevice\n" + StatusFormat.formatAttributes(it)) }
                }
            }.runOnce()
        }.onFailure { log.warning("Connection error: ${it.message}") }
        log.info("Disconnected, retrying in ${config.reconnectDelaySeconds} s...")
        Thread.sleep(config.reconnectDelaySeconds * 1000)
    }
}
