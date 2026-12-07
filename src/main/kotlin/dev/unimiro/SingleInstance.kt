package dev.unimiro

import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Path

/**
 * Prevents a second tray instance: holds an exclusive lock on a file for the life of the process.
 * The operating system releases the lock when the process ends, even after a crash.
 */
object SingleInstance {
    // Held (not closed) on purpose so the lock lives as long as the process.
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    /** Returns true if this process is the only one using [name]. */
    fun acquire(name: String): Boolean {
        val dir = System.getenv("XDG_RUNTIME_DIR") ?: System.getProperty("java.io.tmpdir")
        val file = Path.of(dir, "unimiro-$name.lock").toFile()
        return runCatching {
            val ch = RandomAccessFile(file, "rw").channel
            val l = ch.tryLock()
            if (l == null) {
                ch.close()
                false
            } else {
                channel = ch
                lock = l
                true
            }
        }.getOrDefault(true) // if locking is impossible, better start than refuse
    }
}
