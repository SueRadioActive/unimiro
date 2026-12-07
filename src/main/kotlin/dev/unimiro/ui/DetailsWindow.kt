package dev.unimiro.ui

import dev.unimiro.printer.PrinterState
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Toolkit
import javax.swing.BorderFactory
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.ScrollPaneConstants
import javax.swing.WindowConstants

/**
 * The window shown on a click on the tray icon: status panel plus a text area with the live status.
 * A click on the printer picture switches the text area to the general printer information (with refresh)
 * and back. Call from the Swing event thread only.
 */
class DetailsWindow(
    private val onRefreshInfo: () -> Unit = {},
    /** Camera available; [onCamera] starts (true) or stops (false) the live stream. */
    private val cameraSupported: Boolean = false,
    private val onCamera: (Boolean) -> Unit = {},
) {
    private val panel = StatusPanel { toggleInfo() }
    private val statusText = textArea()
    private val infoText = textArea()
    private val cards = CardLayout()
    private val texts = JPanel(cards).apply { isOpaque = false }
    private val heading = JLabel("Status").apply { font = font.deriveFont(Font.BOLD, 12f).also { foreground = TEXT } }
    private val hint =
        JLabel("Click the printer for printer info").apply {
            font =
                font.deriveFont(Font.PLAIN, 11f).also { foreground = MUTED }
        }
    private var showingInfo = false
    private var cameraOn = false
    private var connected = false
    private val cameraButton =
        PillButton("Camera", PillIcon.CAMERA) { setCamera(!cameraOn) }.apply {
            isVisible = cameraSupported
            isEnabled = false
            toolTipText = CAMERA_NEEDS_PRINTER
        }
    private val refreshButton =
        PillButton("Refresh", PillIcon.REFRESH) { onRefreshInfo() }.apply {
            isVisible = false
            toolTipText = "Ask the printer for its information again"
        }

    private val bottom =
        JPanel(BorderLayout(0, 8)).apply {
            isOpaque = false
            add(
                JPanel(BorderLayout()).apply {
                    isOpaque = false
                    add(heading, BorderLayout.WEST)
                    add(
                        JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
                            isOpaque = false
                            add(refreshButton)
                            add(cameraButton)
                        },
                        BorderLayout.EAST,
                    )
                },
                BorderLayout.NORTH,
            )
            add(texts, BorderLayout.CENTER)
            add(hint, BorderLayout.SOUTH)
        }

    val isVisible get() = frame.isVisible

    private val frame =
        JFrame("Unimiro").apply {
            defaultCloseOperation = WindowConstants.HIDE_ON_CLOSE
            addWindowListener(
                object : java.awt.event.WindowAdapter() {
                    override fun windowClosing(e: java.awt.event.WindowEvent) = setCamera(false)
                },
            )
            texts.add(scroll(statusText), "status")
            texts.add(scroll(infoText), "info")
            texts.preferredSize = Dimension(10, 190)
            contentPane.background = BG
            contentPane.layout = BorderLayout(0, 10)
            (contentPane as JPanel).border = BorderFactory.createEmptyBorder(14, 14, 14, 14)
            contentPane.add(panel, BorderLayout.CENTER)
            contentPane.add(bottom, BorderLayout.SOUTH)
            preferredSize = Dimension(StatusPanel.WIDTH + 28, 700)
            pack()
            iconImage = TrayIconImage.render(PrinterState(), 64)
        }

    /** Shows or hides the window. */
    fun toggle() {
        if (frame.isVisible) {
            setCamera(false)
            frame.isVisible = false
        } else {
            show()
        }
    }

    /** Shows the window; with [info] on the printer information instead of the status. */
    fun show(info: Boolean? = null) {
        if (info != null) select(info)
        if (!frame.isVisible) {
            val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(screen)
            val b = screen.bounds
            // Bottom right, next to a panel at the bottom (Mint/Windows default).
            frame.setLocation(b.x + b.width - frame.width - insets.right - 8, b.y + b.height - frame.height - insets.bottom - 8)
            frame.isVisible = true
        }
        frame.toFront()
    }

    /** Turns the live camera on or off (the stream itself is started/stopped through [onCamera]). */
    private fun setCamera(on: Boolean) {
        if (!on) panel.setCamera(false)
        if (on == cameraOn || (on && !connected)) return
        cameraOn = on
        if (on) {
            select(false)
            panel.setCamera(true, null, "Starting camera...")
        } else {
            panel.setCamera(false)
        }
        showCameraState(on)
        onCamera(on)
    }

    /** A new camera image (any thread of the Swing event queue). */
    fun cameraFrame(image: java.awt.image.BufferedImage) {
        if (cameraOn) panel.setCamera(true, image, null)
    }

    /** The camera ended or failed; shows [message] and switches the live view off. */
    fun cameraEnded(message: String?) {
        if (!cameraOn) return
        cameraOn = false
        showCameraState(false)
        panel.setCamera(true, null, message ?: "Camera stopped")
    }

    private fun showCameraState(on: Boolean) {
        cameraButton.text = if (on) "Stop camera" else "Camera"
        cameraButton.icon = if (on) PillIcon.STOP else PillIcon.CAMERA
        cameraButton.active = on
    }

    fun update(state: PrinterState) {
        connected = state.connected
        cameraButton.isEnabled = state.connected
        cameraButton.toolTipText = if (state.connected) null else CAMERA_NEEDS_PRINTER
        if (!state.connected && cameraOn) setCamera(false)
        frame.iconImage = TrayIconImage.render(state, 64)
        panel.update(state)
        setText(statusText, state.details)
        val info =
            if (state.deviceInfo.isEmpty()) "No device information yet." else "Printer: ${state.printerName}\n\n${state.deviceInfo}"
        setText(infoText, info)
    }

    private fun toggleInfo() = select(!showingInfo)

    private fun select(info: Boolean) {
        if (info) setCamera(false) // also clears a leftover camera message
        showingInfo = info
        cards.show(texts, if (info) "info" else "status")
        heading.text = if (info) "Printer info" else "Status"
        hint.text = if (info) "Click the printer picture to go back" else "Click the printer picture for printer info"
        refreshButton.isVisible = info
        // Printer info needs the room: hide the layer view and give the text area the space.
        panel.showLayers(!info)
        val content = frame.contentPane
        content.remove(panel)
        content.remove(bottom)
        content.add(panel, if (info) BorderLayout.NORTH else BorderLayout.CENTER)
        content.add(bottom, if (info) BorderLayout.CENTER else BorderLayout.SOUTH)
        content.revalidate()
        content.repaint()
    }

    private fun setText(
        area: JTextArea,
        value: String,
    ) {
        if (area.text != value) {
            val caret = area.caretPosition.coerceAtMost(value.length)
            area.text = value
            area.caretPosition = caret
        }
    }

    private fun textArea() =
        JTextArea().apply {
            isEditable = false
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
            foreground = TEXT
            background = CARD
            caretColor = CARD
            margin = Insets(8, 10, 8, 10)
            lineWrap = true
        }

    private fun scroll(area: JTextArea) =
        JScrollPane(area).apply {
            border = BorderFactory.createEmptyBorder()
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            viewport.background = CARD
        }

    private companion object {
        const val CAMERA_NEEDS_PRINTER = "The camera needs a connected printer"
    }
}
