package dev.unimiro.ui

import dev.unimiro.printer.PrinterState
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

/** Draws the tray icon: a coloured badge with a printer glyph on top and the percentage below. */
object TrayIconImage {
    private val GRAY = Color(0x7f8c8d)
    private val BLUE = Color(0x2f6fa8)
    private val GREEN = Color(0x2e9e4f)

    fun color(state: PrinterState): Color =
        when {
            !state.connected -> GRAY
            state.percent != null -> GREEN
            else -> BLUE
        }

    fun render(
        state: PrinterState,
        size: Int,
    ): BufferedImage {
        val s = size.coerceAtLeast(16).toDouble()
        val img = BufferedImage(s.toInt(), s.toInt(), BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g.color = color(state)
            g.fill(RoundRectangle2D.Double(0.0, 0.0, s, s, s * 0.3, s * 0.3))

            g.color = Color.WHITE
            val hasText = state.percent != null
            // Printer glyph: paper on top, body, output slot. Centred when there is no number.
            val top = if (hasText) s * 0.08 else s * 0.22
            val h = if (hasText) s * 0.42 else s * 0.56
            val w = s * 0.62
            val x = (s - w) / 2
            g.fill(RoundRectangle2D.Double(x + w * 0.2, top, w * 0.6, h * 0.35, 1.5, 1.5)) // paper
            g.fill(RoundRectangle2D.Double(x, top + h * 0.3, w, h * 0.55, s * 0.12, s * 0.12)) // body
            g.color = color(state)
            g.stroke = BasicStroke(maxOf(1f, (s / 24).toFloat()))
            g.drawLine((x + w * 0.2).toInt(), (top + h * 0.7).toInt(), (x + w * 0.8).toInt(), (top + h * 0.7).toInt())

            state.percent?.let { p ->
                g.color = Color.WHITE
                val text = p.toString()
                g.font = Font(Font.SANS_SERIF, Font.BOLD, (s * if (text.length > 2) 0.38 else 0.46).toInt())
                val fm = g.fontMetrics
                g.drawString(text, ((s - fm.stringWidth(text)) / 2).toInt(), (s - s * 0.07).toInt())
            }
        } finally {
            g.dispose()
        }
        return img
    }
}
