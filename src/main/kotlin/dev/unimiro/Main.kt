package dev.unimiro

import dev.unimiro.camera.Camera
import dev.unimiro.printer.PrinterAttributes
import dev.unimiro.printer.PrinterState
import dev.unimiro.printer.PrinterStatus
import dev.unimiro.printer.SdcpClient
import dev.unimiro.printer.StatusFormat
import dev.unimiro.printer.resolvePrinter
import dev.unimiro.ui.Tray
import dev.unimiro.ui.TrayIconImage
import java.nio.file.Path
import java.util.logging.Logger
import kotlin.system.exitProcess

private val log = Logger.getLogger("unimiro")

/**
 * Unimiro: shows live status of a Uniformation (Chitu SDCP) printer on the local network.
 *
 * Usage: unimiro [--config <file>] [--tray | --icon-png <file> | --camera | --camera-stats[=seconds]] [printer-ip]
 * Without an IP (argument or config) the printer is found via UDP broadcast.
 */
fun main(args: Array<String>) {
    // One line per log record: "22:41:07 INFO unimiro: message".
    System.setProperty("java.util.logging.SimpleFormatter.format", "%1\$tH:%1\$tM:%1\$tS %4\$s %3\$s: %5\$s%6\$s%n")
    val iconIndex = args.indexOf("--icon-png")
    if (iconIndex >= 0) {
        // Used by install-linux.sh to create the launcher icon from the tray icon drawing.
        val target =
            args.getOrNull(iconIndex + 1) ?: run {
                log.severe("Usage: --icon-png <file>")
                exitProcess(2)
            }
        System.setProperty("java.awt.headless", "true")
        javax.imageio.ImageIO.write(TrayIconImage.render(PrinterState(connected = true), 256), "png", java.io.File(target))
        return
    }
    val configIndex = args.indexOf("--config")
    val configPath = args.getOrNull(configIndex + 1)?.takeIf { configIndex >= 0 }?.let(Path::of)
    val camera = "--camera" in args
    val tray = "--tray" in args
    val stats = args.firstOrNull { it.startsWith("--camera-stats") }?.let { it.substringAfter("=", "30").toIntOrNull() ?: 30 }
    val positional =
        args.filterIndexed { i, a ->
            !a.startsWith("--camera") &&
                a != "--tray" &&
                (configIndex < 0 || (i != configIndex && i != configIndex + 1))
        }
    val config =
        runCatching { Config.load(configPath) }.getOrElse {
            log.severe("Config error: ${it.message}")
            exitProcess(2)
        }

    val ip = positional.firstOrNull() ?: config.printerIp
    if (tray) {
        if (!SingleInstance.acquire("tray")) {
            log.info("Unimiro is already running in the tray.")
            exitProcess(0)
        }
        if (!Tray.start(config, ip)) {
            log.severe("No system tray available (headless or unsupported desktop).")
            exitProcess(1)
        }
        return // the AWT event thread keeps the process alive
    }
    if (ip == null) log.info("Searching for printers (UDP broadcast)...")
    val printer =
        resolvePrinter(config, ip) ?: run {
            log.severe("No printer found. Pass the printer IP as argument or set printer.ip in the config.")
            exitProcess(1)
        }
    log.info("Printer: ${printer.name} @ ${printer.ip} (${printer.mainboardId})")

    if (stats != null || camera) {
        exitProcess(
            runCatching { Camera.run(printer, config, stats) }.getOrElse {
                log.severe("Camera error: ${it.message}")
                1
            },
        )
    }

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
