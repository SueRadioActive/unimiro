package dev.unimiro.camera

import java.io.File
import java.nio.file.Path

/** Video players the camera can be shown in, and the helpers around them. */
internal object Players {
    private const val QUIET = "--msg-level=all=error,ffmpeg=no,ffmpeg/video=no"

    /** Players that open the RTSP URL themselves (mode `direct`). */
    private val DIRECT =
        mapOf(
            "mpv" to listOf("mpv", "--profile=low-latency", "--rtsp-transport=udp", "--demuxer-lavf-o=buffer_size=4194304", QUIET),
            "ffplay" to listOf("ffplay", "-fflags", "nobuffer", "-rtsp_transport", "udp"),
            "vlc" to listOf("vlc"),
        )

    /** Players that read raw H.264 from stdin (mode `relay`). */
    private val RELAY =
        mapOf(
            "mpv" to
                listOf(
                    "mpv",
                    "--profile=low-latency",
                    "--demuxer-lavf-format=h264",
                    "--untimed",
                    "--no-cache",
                    "--force-window=immediate",
                    "--title=Unimiro camera",
                    QUIET,
                    "-",
                ),
            "ffplay" to
                listOf("ffplay", "-loglevel", "error", "-f", "h264", "-fflags", "nobuffer", "-flags", "low_delay", "-framedrop", "-i", "-"),
            "vlc" to listOf("vlc", "--demux", "h264", "-"),
        )

    /** Player command for [setting] and [mode] ("relay" or "direct"); null if none installed or "none". */
    fun command(
        setting: String,
        mode: String = "relay",
        installed: (String) -> Boolean = ::onPath,
    ): List<String>? {
        val players = if (mode == "direct") DIRECT else RELAY
        return when (setting) {
            "none" -> null
            "auto" -> players.values.firstOrNull { installed(it.first()) }
            else -> players[setting]?.takeIf { installed(it.first()) }
        }
    }

    fun onPath(cmd: String) =
        System.getenv("PATH").orEmpty().split(File.pathSeparator).any {
            File(it, cmd).canExecute()
        }

    /**
     * mpv: raw H.264 from stdin, one JPEG file per frame into [dir] (for [CameraFeed]). Single-threaded decoding
     * and a tiny probe size keep the latency low; image output (not encode mode) survives damaged frames.
     */
    fun jpegCommand(dir: Path) =
        listOf(
            "mpv",
            "--demuxer-lavf-format=h264",
            "--demuxer-lavf-probesize=32768",
            "--demuxer-lavf-analyzeduration=0.1",
            "--vd-lavc-threads=1",
            "--untimed",
            "--no-cache",
            "--no-audio",
            "--no-terminal",
            "--vo=image",
            "--vo-image-format=jpg",
            "--vo-image-jpeg-quality=75",
            "--vo-image-outdir=$dir",
            "-",
        )

    /** Hands the newest complete JPEG in [dir] to [onFrame] (older ones are skipped and deleted) until [alive] is false. */
    fun watchJpegDir(
        dir: Path,
        alive: () -> Boolean,
        onFrame: (ByteArray) -> Unit,
    ) {
        while (alive()) {
            val files =
                dir
                    .toFile()
                    .listFiles { f -> f.name.endsWith(".jpg") }
                    ?.sortedBy { it.name }
                    .orEmpty()
            val newest = files.lastOrNull()
            val bytes = newest?.let { runCatching { it.readBytes() }.getOrNull() }
            if (bytes != null && bytes.size > 4 && bytes[bytes.size - 2] == 0xff.toByte() && bytes.last() == 0xd9.toByte()) {
                onFrame(bytes)
                files.forEach { it.delete() }
            } else {
                // Incomplete (still being written) or none yet; clean up older leftovers only.
                files.dropLast(1).forEach { it.delete() }
                Thread.sleep(15)
            }
        }
    }

    /**
     * SIGTERM first so the player can shut down cleanly; force only if it hangs.
     * Returns false if it had to be killed (a player that owns an RTSP session then sends no TEARDOWN).
     */
    fun stop(p: Process): Boolean {
        if (!p.isAlive) return true
        p.destroy()
        if (p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) return true
        p.destroyForcibly()
        return false
    }
}
