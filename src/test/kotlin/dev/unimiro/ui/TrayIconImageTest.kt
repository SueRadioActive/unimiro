package dev.unimiro.ui

import dev.unimiro.printer.PrinterState
import kotlin.test.Test
import kotlin.test.assertEquals

class TrayIconImageTest {
    @Test
    fun rendersTrayIconInAllStates() {
        for (state in listOf(PrinterState(), PrinterState(connected = true), PrinterState(connected = true, percent = 100))) {
            val img = TrayIconImage.render(state, 24)
            assertEquals(24, img.width)
            assertEquals(TrayIconImage.color(state).rgb, img.getRGB(1, 12))
        }
    }
}
