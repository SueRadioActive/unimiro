package dev.unimiro.camera

import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * Protects the printer's camera slots (2 on the GK3 Pro, often only freed by a printer restart):
 * one camera session per computer at a time (file lock), a cooldown between two sessions, and a
 * slot check before the stream is enabled. There are no automatic retries anywhere.
 */
class CameraGuard(
    private val dir: Path = defaultDir(),
    private val cooldownSeconds: Long,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    /** Takes the lock and checks the cooldown. Returns an error message, or null if the camera may start. */
    fun acquire(): String? {
        Files.createDirectories(dir)
        val ch = FileChannel.open(dir.resolve("camera.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val l = runCatching { ch.tryLock() }.getOrNull()
        if (l == null) {
            ch.close()
            return "Another Unimiro camera session is running on this computer."
        }
        channel = ch
        lock = l
        val wait = cooldownLeft()
        if (wait > 0) {
            release(recordStop = false)
            return "Camera was stopped less than $cooldownSeconds s ago; try again in $wait s (camera.cooldown-seconds)."
        }
        return null
    }

    /** Seconds until the cooldown after the last session is over. */
    fun cooldownLeft(): Long {
        val last = runCatching { Files.readString(stopFile()).trim().toLong() }.getOrNull() ?: return 0
        val left = (last + cooldownSeconds * 1000 - now() + 999) / 1000
        return left.coerceIn(0, cooldownSeconds)
    }

    /** Records the stop time (if a stream was started) and releases the lock. Safe to call twice. */
    fun release(recordStop: Boolean) {
        if (recordStop) runCatching { Files.writeString(stopFile(), now().toString()) }
        runCatching { lock?.release() }
        runCatching { channel?.close() }
        lock = null
        channel = null
    }

    private fun stopFile() = dir.resolve("camera-last-stop")

    companion object {
        fun defaultDir(): Path =
            System
                .getenv("XDG_CACHE_HOME")
                ?.takeIf { it.isNotBlank() }
                ?.let { Path.of(it, "unimiro") }
                ?: Path.of(System.getProperty("user.home"), ".cache", "unimiro")

        /** Error message if the attributes show no free stream slot, null if one is free or unknown. */
        fun slotProblem(
            connected: Int?,
            allowed: Int?,
        ): String? =
            if (connected != null && allowed != null && connected >= allowed) {
                "All camera slots are in use ($connected of $allowed). The printer frees them reliably only " +
                    "after a restart; restarting is not possible during a print."
            } else {
                null
            }

        /** Text for the `Ack` of a Cmd 386 reply (SDCP V3.0.0). */
        fun ackText(ack: Int): String =
            when (ack) {
                0 -> "success"
                1 -> "maximum number of simultaneous streams exceeded"
                2 -> "camera does not exist"
                else -> "unknown error ($ack)"
            }
    }
}
