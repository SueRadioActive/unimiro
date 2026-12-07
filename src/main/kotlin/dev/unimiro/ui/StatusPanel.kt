package dev.unimiro.ui

import dev.unimiro.printer.PrinterState
import dev.unimiro.printer.StatusFormat
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.util.concurrent.Executors
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.math.PI
import kotlin.math.sin

internal val BG = Color(0x1f2126)
internal val CARD = Color(0x2a2d34)
internal val TEXT = Color(0xe8e8ea)
internal val MUTED = Color(0x9a9ea8)

/** Printer picture, status, progress and layer view. Used in the details window. */
internal class StatusPanel(
    onPrinterClick: (() -> Unit)? = null,
) : JPanel(BorderLayout(0, 12)) {
    private val printer = PrinterPicture()
    private val layers = LayerView()
    private val headline = label(20f, Font.BOLD, TEXT)
    private val subtitle = label(12f, Font.PLAIN, MUTED)
    private val job = label(13f, Font.PLAIN, TEXT)
    private val times = label(12f, Font.PLAIN, MUTED)
    private val bar = ProgressBar()
    private var thumbUrl: String? = null

    init {
        if (onPrinterClick != null) {
            printer.cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
            printer.toolTipText = "Click for printer info"
            printer.addMouseListener(
                object : java.awt.event.MouseAdapter() {
                    override fun mouseClicked(e: java.awt.event.MouseEvent) = onPrinterClick()
                },
            )
        }
        isOpaque = false
        val info =
            JPanel().apply {
                isOpaque = false
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                border = BorderFactory.createEmptyBorder(6, 12, 0, 0)
                listOf<java.awt.Component>(headline, subtitle, Box.createVerticalStrut(10), job, times, Box.createVerticalStrut(8), bar)
                    .forEach { add(it) }
                add(Box.createVerticalGlue())
            }
        add(
            JPanel(BorderLayout()).apply {
                isOpaque = false
                add(printer, BorderLayout.WEST)
                add(info, BorderLayout.CENTER)
            },
            BorderLayout.NORTH,
        )
        add(layers, BorderLayout.CENTER)
        preferredSize = Dimension(WIDTH, 400)
    }

    /** Shows the live camera in place of the layer view (frame null = still waiting; [message] is the caption). */
    fun setCamera(
        on: Boolean,
        frame: BufferedImage? = null,
        message: String? = null,
    ) = layers.setCamera(on, frame, message)

    /** Shows or hides the layer view; without it the panel is just the header. */
    fun showLayers(visible: Boolean) {
        layers.isVisible = visible
        preferredSize = Dimension(WIDTH, if (visible) 400 else HEADER_HEIGHT)
    }

    fun update(state: PrinterState) {
        val accent = TrayIconImage.color(state)
        printer.set(state, accent)
        layers.set(state, accent)
        bar.set(state.percent, accent)
        headline.text = state.summary
        subtitle.text = listOf(state.printerName, state.subtitle).filter { it.isNotEmpty() }.joinToString(" · ")
        val p = state.progress
        job.text = p?.filename?.ifEmpty { null }?.let { "File: $it" } ?: " "
        times.text =
            if (p != null && p.totalMs > 0) {
                "Elapsed ${StatusFormat.duration(p.elapsedMs)} · remaining ${StatusFormat.duration(maxOf(p.totalMs - p.elapsedMs, 0))}"
            } else {
                " "
            }
        if (state.thumbnailUrl != thumbUrl) {
            thumbUrl = state.thumbnailUrl
            layers.thumbnail = null
            val url = thumbUrl
            if (url != null) {
                loader.execute {
                    val img = Thumbnails.load(url)
                    SwingUtilities.invokeLater { if (thumbUrl == url) layers.thumbnail = img }
                }
            }
        }
    }

    private fun label(
        size: Float,
        style: Int,
        color: Color,
    ) = JLabel(" ").apply {
        font = font.deriveFont(style, size)
        foreground = color
        alignmentX = 0f
    }

    companion object {
        const val WIDTH = 372
        private const val HEADER_HEIGHT = 130
        private val loader = Executors.newSingleThreadExecutor { r -> Thread(r, "thumbnail-loader").also { it.isDaemon = true } }
    }
}

internal fun Graphics.g2(): Graphics2D =
    (create() as Graphics2D).apply {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    }

/** Flat illustration of a resin printer; the screen shows the percentage. */
internal class PrinterPicture : JComponent() {
    private var state = PrinterState()
    private var accent = Color.GRAY

    init {
        preferredSize = Dimension(128, 113)
    }

    fun set(
        s: PrinterState,
        c: Color,
    ) {
        state = s
        accent = c
        repaint()
    }

    override fun paintComponent(gr: Graphics) {
        val g = gr.g2()
        g.scale(128 / 170.0, 128 / 170.0)
        // Back column and Z rail
        g.color = Color(0x4a4e58)
        g.fill(RoundRectangle2D.Double(30.0, 14.0, 110.0, 84.0, 10.0, 10.0))
        g.color = Color(0x6a6f7b)
        g.fillRect(40, 20, 6, 72)
        // Build plate arm
        g.color = Color(0xb7bcc7)
        g.fillRect(46, 40, 60, 6)
        g.fillRoundRect(50, 46, 50, 5, 3, 3)
        // Translucent orange lid
        g.color = Color(255, 140, 0, 95)
        g.fill(RoundRectangle2D.Double(24.0, 10.0, 122.0, 90.0, 14.0, 14.0))
        g.color = Color(255, 160, 40, 200)
        g.stroke = BasicStroke(2f)
        g.draw(RoundRectangle2D.Double(24.0, 10.0, 122.0, 90.0, 14.0, 14.0))
        // Base with screen
        g.color = Color(0x3a3d45)
        g.fill(RoundRectangle2D.Double(14.0, 96.0, 142.0, 48.0, 12.0, 12.0))
        g.color = Color(0x101216)
        g.fill(RoundRectangle2D.Double(26.0, 105.0, 64.0, 30.0, 6.0, 6.0))
        g.color = accent
        g.font = font.deriveFont(Font.BOLD, 16f)
        val t = state.percent?.let { "$it%" } ?: if (state.connected) "Idle" else "--"
        g.drawString(t, 58 - g.fontMetrics.stringWidth(t) / 2, 126)
        // Status LED
        g.fillOval(130, 112, 12, 12)
        g.dispose()
    }
}

/** Thin progress bar in the status colour. */
internal class ProgressBar : JComponent() {
    private var percent: Int? = null
    private var accent = Color.GRAY

    init {
        preferredSize = Dimension(10, 14)
        maximumSize = Dimension(Int.MAX_VALUE, 14)
        alignmentX = 0f
    }

    fun set(
        p: Int?,
        c: Color,
    ) {
        percent = p
        accent = c
        repaint()
    }

    override fun paintComponent(gr: Graphics) {
        val g = gr.g2()
        g.color = CARD
        g.fillRoundRect(0, 0, width, height, height, height)
        g.color = accent
        val w = (width * (percent ?: 0) / 100.0).toInt()
        if (w > 0) g.fillRoundRect(0, 0, maxOf(w, height), height, height, height)
        g.dispose()
    }
}

/** Shows the printer's preview image if there is one, otherwise an illustrated stack of layers growing with the print. */
internal class LayerView : JComponent() {
    private var state = PrinterState()
    private var accent = Color.GRAY

    @Volatile var thumbnail: BufferedImage? = null
        set(v) {
            field = v
            repaint()
        }

    /** Live camera: null = off, otherwise the latest frame (or null) plus a status [cameraMessage]. */
    @Volatile var cameraOn = false

    @Volatile var cameraFrame: BufferedImage? = null

    @Volatile var cameraMessage: String? = null

    init {
        preferredSize = Dimension(10, 250)
    }

    fun setCamera(
        on: Boolean,
        frame: BufferedImage?,
        message: String?,
    ) {
        cameraOn = on
        cameraFrame = frame
        cameraMessage = message
        repaint()
    }

    fun set(
        s: PrinterState,
        c: Color,
    ) {
        state = s
        accent = c
        repaint()
    }

    override fun paintComponent(gr: Graphics) {
        val g = gr.g2()
        g.color = CARD
        g.fillRoundRect(0, 0, width, height, 16, 16)
        val img = thumbnail
        val cam = cameraFrame
        when {
            cameraOn && cam != null -> paintImage(g, cam, cameraMessage ?: "Live camera")
            cameraOn -> {
                g.color = MUTED
                val text = cameraMessage ?: "Starting camera..."
                g.drawString(text, (width - g.fontMetrics.stringWidth(text)) / 2, height / 2)
            }
            img != null -> paintImage(g, img, "Preview from printer")
            else -> paintLayers(g)
        }
        g.dispose()
    }

    private fun paintImage(
        g: Graphics2D,
        img: BufferedImage,
        label: String,
    ) {
        val pad = 12
        val scale = minOf((width - 2.0 * pad) / img.width, (height - 2.0 * pad - 22) / img.height)
        val w = (img.width * scale).toInt()
        val h = (img.height * scale).toInt()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        val x = (width - w) / 2
        val y = pad
        g.clip = RoundRectangle2D.Double(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble(), 10.0, 10.0)
        g.drawImage(img, x, y, w, h, null)
        g.clip = null
        caption(g, label, y + h + 16)
    }

    private fun paintLayers(g: Graphics2D) {
        val p = state.percent
        val cx = width / 2.0
        val top = 34.0
        val n = 60
        val step = (height - top - 54.0) / n
        // Build plate (resin printers print upside down: the part hangs from the plate)
        g.color = Color(0xb7bcc7)
        g.fill(RoundRectangle2D.Double(cx - 110, 16.0, 220.0, 12.0, 6.0, 6.0))
        val done = if (p == null) 0 else (n * p / 100.0).toInt()
        for (i in 0 until n) {
            val t = i / (n - 1.0)
            val half = 22 + 70 * sin(PI * (0.12 + 0.88 * t)) * (1 - 0.25 * t) + 6 * sin(t * 22)
            val y = top + i * step
            val rect = RoundRectangle2D.Double(cx - half, y, half * 2, maxOf(step - 1, 1.5), 2.0, 2.0)
            when {
                p != null && i < done -> {
                    g.color = Color(accent.red, accent.green, accent.blue, 235)
                    g.fill(rect)
                }
                p != null && i == done -> {
                    g.color = Color.WHITE
                    g.fill(rect)
                }
                else -> {
                    g.color = Color(0x6a6f7b)
                    g.stroke = BasicStroke(0.6f)
                    g.draw(rect)
                }
            }
        }
        // Resin vat
        g.color = Color(0x4a4e58)
        g.stroke = BasicStroke(2f)
        val vat = Path2D.Double()
        vat.moveTo(cx - 120, height - 50.0)
        vat.lineTo(cx - 120, height - 38.0)
        vat.lineTo(cx + 120, height - 38.0)
        vat.lineTo(cx + 120, height - 50.0)
        g.draw(vat)
        val pr = state.progress
        val msg =
            when {
                pr != null && pr.totalLayers > 0 -> "Layer ${pr.layer} / ${pr.totalLayers}"
                p != null -> "$p %"
                state.connected -> "No print running"
                else -> "Not connected"
            }
        caption(g, msg, height - 16)
    }

    private fun caption(
        g: Graphics2D,
        text: String,
        y: Int,
    ) {
        g.color = MUTED
        g.font = font.deriveFont(Font.PLAIN, 12f)
        g.drawString(text, (width - g.fontMetrics.stringWidth(text)) / 2, y)
    }
}
