package dev.unimiro.ui

import java.awt.image.BufferedImage
import java.net.URI
import javax.imageio.ImageIO

/** Loads preview images reported by the printer (blocking; call off the UI thread). */
object Thumbnails {
    fun load(url: String): BufferedImage? =
        runCatching {
            val c = URI(url).toURL().openConnection()
            c.connectTimeout = 3000
            c.readTimeout = 5000
            c.getInputStream().use { ImageIO.read(it) }
        }.getOrNull()
}
