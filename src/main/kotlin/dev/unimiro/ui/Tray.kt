package dev.unimiro.ui

import dev.unimiro.Config
import dev.unimiro.camera.Camera
import dev.unimiro.camera.CameraFeed
import dev.unimiro.printer.PrinterMonitor
import dev.unimiro.printer.PrinterState
import java.awt.GraphicsEnvironment
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.logging.Logger
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.system.exitProcess

private val log = Logger.getLogger("unimiro.ui")

/**
 * System tray widget: icon with print progress, click opens the details window.
 * Windows (and Linux desktops with a classic tray) use AWT; Linux desktops without it
 * (Cinnamon/Linux Mint, KDE, GNOME with extension) use the StatusNotifierItem D-Bus protocol.
 */
object Tray {
    /** Returns false if no tray is available. Otherwise sets up the UI; the monitor thread keeps the process alive. */
    fun start(
        config: Config,
        ip: String?,
    ): Boolean {
        if (GraphicsEnvironment.isHeadless()) return false
        val monitor = arrayOfNulls<PrinterMonitor>(1)
        val window = arrayOfNulls<DetailsWindow>(1)
        var sink: (PrinterState) -> Unit = {}
        val ready = java.util.concurrent.CountDownLatch(1)
        var ok = false
        SwingUtilities.invokeLater {
            val details =
                DetailsWindow(
                    onRefreshInfo = { monitor[0]?.requestInfo() },
                    cameraSupported = true,
                    onCamera = { on -> if (on) startCamera(config, monitor[0], window[0]) else stopCamera() },
                )
            window[0] = details
            try {
                val backend: ((PrinterState) -> Unit)? =
                    if (SystemTray.isSupported()) awt(details) else StatusNotifierTray.create(details)
                if (backend != null) {
                    sink = backend
                    ok = true
                }
            } catch (e: Exception) {
                log.warning("Tray unavailable: ${e.message}")
            } finally {
                ready.countDown() // always, or start() would wait forever
            }
        }
        ready.await()
        if (!ok) return false
        val onState: (PrinterState) -> Unit = { s ->
            SwingUtilities.invokeLater {
                window[0]?.update(s)
                sink(s)
            }
        }
        monitor[0] = PrinterMonitor(config, ip, onState).also { it.start() }
        return true
    }

    private val feed =
        java.util.concurrent.atomic
            .AtomicReference<CameraFeed?>()

    /** Starts the live camera in a background thread (one session; ends with a clean RTSP teardown and Enable 0). */
    private fun startCamera(
        config: Config,
        monitor: PrinterMonitor?,
        window: DetailsWindow?,
    ) {
        val printer = monitor?.printer
        if (printer == null || window == null) {
            window?.cameraEnded("Printer not connected")
            return
        }
        val newFeed =
            CameraFeed(
                onFrame = { jpeg ->
                    val image = runCatching { javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(jpeg)) }.getOrNull()
                    if (image != null) SwingUtilities.invokeLater { window.cameraFrame(image) }
                },
                onMessage = { msg -> SwingUtilities.invokeLater { window.cameraEnded(msg) } },
            )
        if (!feed.compareAndSet(null, newFeed)) {
            window.cameraEnded("Camera is still shutting down, try again in a moment")
            return
        }
        thread(isDaemon = false, name = "camera") {
            try {
                Camera.run(printer, config, feed = newFeed)
            } catch (e: Exception) {
                newFeed.onMessage("Camera error: ${e.message}")
            } finally {
                feed.set(null)
                SwingUtilities.invokeLater { window.cameraEnded(null) }
            }
        }
    }

    private fun stopCamera() {
        feed.get()?.stopRequested?.set(true)
    }

    private fun awt(details: DetailsWindow): (PrinterState) -> Unit {
        val tray = SystemTray.getSystemTray()
        val iconSize = tray.trayIconSize.height
        val icon = TrayIcon(TrayIconImage.render(PrinterState(), iconSize), "Unimiro", null)
        icon.isImageAutoSize = true
        val menu = PopupMenu()
        menu.add(
            MenuItem("Quit").apply {
                addActionListener {
                    tray.remove(icon)
                    exitProcess(0)
                }
            },
        )
        icon.popupMenu = menu
        icon.addMouseListener(
            object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (e.button == MouseEvent.BUTTON1) details.toggle()
                }
            },
        )
        tray.add(icon)
        return { s ->
            icon.image = TrayIconImage.render(s, iconSize)
            icon.toolTip = s.tooltip
        }
    }
}
