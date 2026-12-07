package dev.unimiro.ui

import java.awt.Color
import java.awt.Cursor
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JDialog
import javax.swing.Timer
import kotlin.system.exitProcess

/**
 * The only context "menu": a small window with a Quit button. A real popup menu closes on the focus change
 * a click causes before the item fires, so this is a plain focusable dialog that closes when it loses focus.
 */
object QuitPopup {
    fun show(
        x: Int,
        y: Int,
    ) {
        val dialog = JDialog()
        val button =
            JButton("Quit").apply {
                font = font.deriveFont(Font.BOLD, 13f)
                foreground = TEXT
                background = CARD
                isFocusPainted = false
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                border = BorderFactory.createEmptyBorder(8, 22, 8, 22)
                addActionListener { exitProcess(0) }
            }
        dialog.apply {
            isUndecorated = true
            isAlwaysOnTop = true
            contentPane.background = CARD
            rootPane.border = BorderFactory.createLineBorder(Color(0x4a4e58))
            contentPane.add(button)
            pack()
        }
        val gc = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        val screen = gc.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
        // Right next to the panel: above it when the panel is at the bottom, below it when it is at the top.
        val above = y > screen.y + screen.height / 2
        dialog.setLocation(
            (x - dialog.width / 2).coerceIn(screen.x + 4, screen.x + screen.width - dialog.width - 4),
            if (above) screen.y + screen.height - insets.bottom - dialog.height - 2 else screen.y + insets.top + 2,
        )
        dialog.addWindowFocusListener(
            object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent) = dialog.dispose()
            },
        )
        dialog.isVisible = true
        dialog.toFront()
        dialog.requestFocus()
        Timer(10_000) { dialog.dispose() }.apply { isRepeats = false }.start()
    }
}
