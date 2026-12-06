package dev.unimiro

import kotlinx.serialization.json.JsonObject
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * Unimiro: shows live status of a Uniformation (Chitu SDCP) printer on the local network.
 *
 * Usage: unimiro [--config <file>] [printer-ip]
 * Without an IP (argument or config) the printer is found via UDP broadcast.
 */
fun main(args: Array<String>) {
    val configIndex = args.indexOf("--config")
    val configPath = args.getOrNull(configIndex + 1)?.takeIf { configIndex >= 0 }?.let(Path::of)
    val positional = args.filterIndexed { i, _ -> configIndex < 0 || (i != configIndex && i != configIndex + 1) }
    val config =
        runCatching { Config.load(configPath) }.getOrElse {
            System.err.println("Config error: ${it.message}")
            exitProcess(2)
        }

    val ip = positional.firstOrNull() ?: config.printerIp
    val printer =
        if (ip != null) {
            Discovery.discover(config, target = ip).firstOrNull() ?: Printer(ip, "", "?")
        } else {
            println("Searching for printers (UDP broadcast)...")
            Discovery.discover(config).firstOrNull() ?: run {
                System.err.println("No printer found. Pass the printer IP as argument or set printer.ip in the config.")
                exitProcess(1)
            }
        }
    println("Printer: ${printer.name} @ ${printer.ip} (${printer.mainboardId})")

    val clear = config.clearScreen && System.console() != null
    var attributes: JsonObject? = null
    while (true) {
        runCatching {
            SdcpClient(printer, config) { msg ->
                StatusFormat.attributes(msg)?.let { attributes = it }
                StatusFormat.format(msg, attributes)?.let { text ->
                    if (clear) print("\u001b[H\u001b[2J")
                    println("Printer: ${printer.name} @ ${printer.ip}\n")
                    println(text)
                    attributes?.let { println("\nDevice\n" + StatusFormat.formatAttributes(it)) }
                }
            }.runOnce()
        }.onFailure { System.err.println("Connection error: ${it.message}") }
        System.err.println("Disconnected, retrying in ${config.reconnectDelaySeconds} s...")
        Thread.sleep(config.reconnectDelaySeconds * 1000)
    }
}
