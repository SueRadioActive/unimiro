package dev.unimiro.ui

import dev.unimiro.printer.PrinterState
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.DBusBoundProperty
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import java.util.logging.Logger
import javax.swing.SwingUtilities

private val log = Logger.getLogger("unimiro.ui")

/** ARGB32 icon as defined by the StatusNotifierItem spec: (width, height, bytes A,R,G,B per pixel). */
class Pixmap(
    @field:Position(0) val width: Int,
    @field:Position(1) val height: Int,
    @field:Position(2) val data: ByteArray,
) : Struct()

@DBusInterfaceName("org.kde.StatusNotifierItem")
interface StatusNotifierItem : DBusInterface {
    @DBusBoundProperty(name = "Category")
    fun getCategory(): String

    @DBusBoundProperty(name = "Id")
    fun getId(): String

    @DBusBoundProperty(name = "Title")
    fun getTitle(): String

    @DBusBoundProperty(name = "Status")
    fun getStatus(): String

    @DBusBoundProperty(name = "IconName")
    fun getIconName(): String

    @DBusBoundProperty(name = "IconPixmap")
    fun getIconPixmap(): List<Pixmap>

    @DBusBoundProperty(name = "ItemIsMenu")
    fun isItemIsMenu(): Boolean

    @DBusBoundProperty(name = "Menu")
    fun getMenu(): DBusPath

    @DBusMemberName("Activate")
    fun activate(
        x: Int,
        y: Int,
    )

    @DBusMemberName("SecondaryActivate")
    fun secondaryActivate(
        x: Int,
        y: Int,
    )

    @DBusMemberName("ContextMenu")
    fun contextMenu(
        x: Int,
        y: Int,
    )

    @DBusMemberName("Scroll")
    fun scroll(
        delta: Int,
        orientation: String,
    )

    class NewIcon(
        path: String,
    ) : DBusSignal(path)

    class NewTitle(
        path: String,
    ) : DBusSignal(path)
}

@DBusInterfaceName("org.kde.StatusNotifierWatcher")
interface StatusNotifierWatcher : DBusInterface {
    @DBusMemberName("RegisterStatusNotifierItem")
    fun registerStatusNotifierItem(service: String)
}

/**
 * Tray icon via the StatusNotifierItem protocol (what Cinnamon/Linux Mint, KDE and GNOME's
 * AppIndicator extension use). A click calls Activate and toggles the details window.
 */
class StatusNotifierTray private constructor(
    private val connection: DBusConnection,
    private val details: DetailsWindow,
) : StatusNotifierItem {
    @Volatile private var state = PrinterState()

    @Volatile private var pixmap = listOf(pixmapOf(state))

    // Some hosts (xapp-sn-watcher on Cinnamon) ignore IconPixmap, so the icon is also offered as a PNG file path.
    private val iconDir =
        java.nio.file.Files
            .createTempDirectory("unimiro-icon")
            .also { it.toFile().deleteOnExit() }
    private var iconSeq = 0
    private val iconFiles = ArrayDeque<java.io.File>()

    @Volatile private var iconFile = writeIcon(state)

    private fun writeIcon(s: PrinterState): String {
        val file = iconDir.resolve("icon-${iconSeq++}.png").toFile().also { it.deleteOnExit() }
        javax.imageio.ImageIO.write(TrayIconImage.render(s, 64), "png", file)
        // Keep the current and the previous file (a host may still be reading the old one), delete older ones.
        iconFiles.addLast(file)
        while (iconFiles.size > 2) iconFiles.removeFirst().delete()
        return file.absolutePath
    }

    override fun getObjectPath() = PATH

    override fun getCategory() = "ApplicationStatus"

    override fun getId() = "unimiro"

    override fun getTitle() = state.tooltip

    override fun getStatus() = "Active"

    override fun getIconName() = iconFile

    override fun getIconPixmap() = pixmap

    override fun isItemIsMenu() = false

    override fun getMenu() = DBusPath("/NO_DBUSMENU")

    override fun activate(
        x: Int,
        y: Int,
    ) {
        SwingUtilities.invokeLater {
            details.toggle()
        }
    }

    /** Middle click: open the window on the "Printer info" tab. */
    override fun secondaryActivate(
        x: Int,
        y: Int,
    ) {
        SwingUtilities.invokeLater {
            details.show(true)
        }
    }

    /** Right click: only offers Quit. */
    override fun contextMenu(
        x: Int,
        y: Int,
    ) {
        SwingUtilities.invokeLater {
            val p =
                java.awt.MouseInfo
                    .getPointerInfo()
                    ?.location
            QuitPopup.show(p?.x ?: x, p?.y ?: y)
        }
    }

    override fun scroll(
        delta: Int,
        orientation: String,
    ) = Unit

    fun update(s: PrinterState) {
        val iconChanged = s.percent != state.percent || s.connected != state.connected
        val titleChanged = s.tooltip != state.tooltip
        state = s
        if (iconChanged) {
            pixmap = listOf(pixmapOf(s))
            iconFile = writeIcon(s)
            connection.sendMessage(StatusNotifierItem.NewIcon(PATH))
        }
        if (titleChanged) connection.sendMessage(StatusNotifierItem.NewTitle(PATH))
    }

    companion object {
        private const val PATH = "/StatusNotifierItem"
        private const val SIZE = 32

        private fun pixmapOf(s: PrinterState): Pixmap {
            val img = TrayIconImage.render(s, SIZE)
            val data = ByteArray(SIZE * SIZE * 4)
            for (y in 0 until SIZE) {
                for (x in 0 until SIZE) {
                    val argb = img.getRGB(x, y)
                    val i = (y * SIZE + x) * 4
                    data[i] = (argb ushr 24).toByte()
                    data[i + 1] = (argb shr 16).toByte()
                    data[i + 2] = (argb shr 8).toByte()
                    data[i + 3] = argb.toByte()
                }
            }
            return Pixmap(SIZE, SIZE, data)
        }

        /** Registers the icon at the session's StatusNotifierWatcher. Returns the update function, or null if unavailable. */
        fun create(details: DetailsWindow): ((PrinterState) -> Unit)? =
            runCatching {
                val connection = DBusConnectionBuilder.forSessionBus().build()
                val name = "org.kde.StatusNotifierItem-${ProcessHandle.current().pid()}-1"
                connection.requestBusName(name)
                val item = StatusNotifierTray(connection, details)
                connection.exportObject(PATH, item)
                connection
                    .getRemoteObject("org.kde.StatusNotifierWatcher", "/StatusNotifierWatcher", StatusNotifierWatcher::class.java)
                    .registerStatusNotifierItem(name)
                val update: (PrinterState) -> Unit = { item.update(it) }
                update
            }.getOrElse {
                log.warning("StatusNotifier tray unavailable: ${it.message}")
                null
            }
    }
}
