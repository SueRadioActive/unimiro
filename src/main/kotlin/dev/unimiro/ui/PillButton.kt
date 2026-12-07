package dev.unimiro.ui

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import javax.swing.JComponent
import javax.swing.UIManager

/** Small pictograms drawn by [PillButton]. */
internal enum class PillIcon { CAMERA, STOP, REFRESH }

/**
 * Rounded button for the dark details window: icon and text, hover and pressed look, an accent fill while [active],
 * a focus ring for keyboard use, and a dimmed look while disabled. Call from the Swing event thread only.
 */
internal class PillButton(
    text: String,
    icon: PillIcon,
    private val onClick: () -> Unit,
) : JComponent() {
    var text: String = text
        set(value) {
            field = value
            revalidate()
            repaint()
        }
    var icon: PillIcon = icon
        set(value) {
            field = value
            repaint()
        }

    /** Accent fill, used while the function behind the button is on (for example the live camera). */
    var active: Boolean = false
        set(value) {
            field = value
            repaint()
        }
    private var hover = false
    private var pressed = false

    init {
        isOpaque = false
        isFocusable = true
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        font = (UIManager.getFont("Label.font") ?: Font(Font.SANS_SERIF, Font.PLAIN, 12)).deriveFont(Font.PLAIN, 12f)
        addMouseListener(
            object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) = update(hover = true)

                override fun mouseExited(e: MouseEvent) = update(hover = false, pressed = false)

                override fun mousePressed(e: MouseEvent) {
                    requestFocusInWindow()
                    update(pressed = true)
                }

                override fun mouseReleased(e: MouseEvent) {
                    val inside = contains(e.point)
                    update(pressed = false)
                    if (inside && isEnabled) onClick()
                }
            },
        )
        addKeyListener(
            object : KeyAdapter() {
                override fun keyReleased(e: KeyEvent) {
                    if (isEnabled && (e.keyCode == KeyEvent.VK_SPACE || e.keyCode == KeyEvent.VK_ENTER)) onClick()
                }
            },
        )
        addFocusListener(
            object : FocusAdapter() {
                override fun focusGained(e: FocusEvent) = repaint()

                override fun focusLost(e: FocusEvent) = repaint()
            },
        )
    }

    private fun update(
        hover: Boolean = this.hover,
        pressed: Boolean = this.pressed,
    ) {
        this.hover = hover
        this.pressed = pressed
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val textWidth = getFontMetrics(font).stringWidth(text)
        return Dimension(PAD_X * 2 + ICON + GAP + textWidth, HEIGHT)
    }

    override fun getMinimumSize(): Dimension = preferredSize

    override fun getMaximumSize(): Dimension = preferredSize

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.g2()
        val w = width - 1.0
        val h = height - 1.0
        val shape = RoundRectangle2D.Double(0.5, 0.5, w, h, h, h)
        val fill =
            when {
                !isEnabled -> CARD
                active ->
                    shade(
                        ACCENT,
                        if (pressed) {
                            -0.15f
                        } else if (hover) {
                            0.12f
                        } else {
                            0f
                        },
                    )
                pressed -> Color(0x23262c)
                hover -> Color(0x383c45)
                else -> CARD
            }
        g.color = fill
        g.fill(shape)
        g.color = if (active && isEnabled) shade(ACCENT, 0.25f) else Color(0x4a4e58)
        g.stroke = BasicStroke(1f)
        g.draw(shape)
        if (isFocusOwner) {
            g.color = Color(0x6aa6e0)
            g.draw(RoundRectangle2D.Double(2.5, 2.5, w - 4, h - 4, h - 4, h - 4))
        }

        val ink = if (isEnabled) TEXT else Color(MUTED.red, MUTED.green, MUTED.blue, 140)
        g.color = ink
        drawIcon(g, PAD_X.toDouble(), (height - ICON) / 2.0)
        g.font = font
        val fm = g.fontMetrics
        g.drawString(text, PAD_X + ICON + GAP, (height - fm.height) / 2 + fm.ascent)
        g.dispose()
    }

    private fun drawIcon(
        g: Graphics2D,
        x: Double,
        y: Double,
    ) {
        g.stroke = BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        when (icon) {
            PillIcon.CAMERA -> {
                g.draw(RoundRectangle2D.Double(x + 0.75, y + 3.5, ICON - 1.5, ICON - 6.5, 3.0, 3.0))
                g.draw(Ellipse2D.Double(x + ICON / 2.0 - 2.5, y + 5.75, 5.0, 5.0))
                g.draw(
                    Path2D.Double().apply {
                        moveTo(x + 4.5, y + 3.5)
                        lineTo(x + 5.5, y + 1.5)
                        lineTo(x + 8.5, y + 1.5)
                        lineTo(x + 9.5, y + 3.5)
                    },
                )
            }
            PillIcon.STOP -> g.fill(RoundRectangle2D.Double(x + 2.5, y + 2.5, ICON - 5.0, ICON - 5.0, 2.5, 2.5))
            PillIcon.REFRESH -> {
                g.draw(Arc2D.Double(x + 2.0, y + 2.0, ICON - 4.0, ICON - 4.0, 40.0, 280.0, Arc2D.OPEN))
                // arrow head at the start of the arc (top right)
                g.fill(
                    Path2D.Double().apply {
                        moveTo(x + ICON - 1.0, y + 1.0)
                        lineTo(x + ICON - 1.0, y + 6.0)
                        lineTo(x + ICON - 6.0, y + 5.0)
                        closePath()
                    },
                )
            }
        }
    }

    private fun shade(
        c: Color,
        amount: Float,
    ): Color {
        fun ch(v: Int) = (if (amount >= 0) v + (255 - v) * amount else v * (1 + amount)).toInt().coerceIn(0, 255)
        return Color(ch(c.red), ch(c.green), ch(c.blue))
    }

    private companion object {
        val ACCENT = Color(0x2f6fa8)
        const val HEIGHT = 28
        const val ICON = 14
        const val PAD_X = 12
        const val GAP = 7
    }
}
