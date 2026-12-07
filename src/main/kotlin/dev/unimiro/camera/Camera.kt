package dev.unimiro.camera

import dev.unimiro.Config
import dev.unimiro.printer.Printer
import dev.unimiro.printer.PrinterAttributes
import dev.unimiro.printer.SdcpClient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Logger
import kotlin.concurrent.thread

private val log = Logger.getLogger("unimiro.camera")

/**
 * Receives the camera as JPEG frames instead of opening a player window (used by the tray window).
 * [onFrame] and [onMessage] are called from background threads; set [stopRequested] to end the stream cleanly.
 */
class CameraFeed(
    val onFrame: (ByteArray) -> Unit,
    val onMessage: (String) -> Unit,
) {
    val stopRequested = AtomicBoolean(false)
}

/**
 * Enables the printer's camera stream (SDCP Cmd 386) and shows it in a video player.
 *
 * Mode `relay` (default): Unimiro receives the RTP stream itself, repairs the printer's non-standard
 * H.264 packetization ([H264Depacketizer], [AnnexBGate]) and pipes raw H.264 into the player. Mode `direct`:
 * the player opens the RTSP URL itself. Every exit path ends with RTSP TEARDOWN and `Enable: 0`, guarded
 * by [CameraGuard].
 */
object Camera {
    private const val NO_DATA_TIMEOUT_MS = 10_000L
    private const val KEEPALIVE_MS = 25_000L

    /** Returns the first RTSP URL found anywhere in [json], or null. */
    internal fun findUrl(json: JsonElement): String? =
        when (json) {
            is JsonPrimitive -> json.content.takeIf { json.isString && it.startsWith("rtsp://") }
            is JsonObject -> json.values.firstNotNullOfOrNull(::findUrl)
            is JsonArray -> json.firstNotNullOfOrNull(::findUrl)
        }

    /** The `Data` object of a Cmd 386 reply, or null for other messages. */
    internal fun videoReply(msg: JsonObject): JsonObject? {
        val data = msg["Data"] as? JsonObject ?: return null
        if ((data["Cmd"] as? JsonPrimitive)?.intOrNull != SdcpClient.CMD_VIDEO_STREAM) return null
        return data["Data"] as? JsonObject ?: JsonObject(emptyMap())
    }

    /** Enables the stream and shows it, or with [statsSeconds] analyzes it via [RtpStats] instead. */
    fun run(
        printer: Printer,
        config: Config,
        statsSeconds: Int? = null,
        feed: CameraFeed? = null,
    ): Int {
        fun say(message: String) {
            log.warning(message)
            feed?.onMessage(message)
        }
        val guard = CameraGuard(cooldownSeconds = config.cameraCooldownSeconds)
        guard.acquire()?.let {
            say(it)
            return 3
        }

        val attributes = AtomicReference<PrinterAttributes?>()
        val gotAttributes = CountDownLatch(1)
        val reply = AtomicReference<JsonObject?>()
        val gotReply = CountDownLatch(1)
        val client =
            SdcpClient(printer, config) { msg ->
                PrinterAttributes.from(msg)?.let {
                    attributes.compareAndSet(null, it)
                    gotAttributes.countDown()
                }
                videoReply(msg)?.let { if (reply.compareAndSet(null, it)) gotReply.countDown() }
            }
        thread(isDaemon = true) {
            runCatching { client.runOnce() }.onFailure { say("Connection error: ${it.message}") }
            gotAttributes.countDown()
            gotReply.countDown()
        }

        val enableSent = AtomicBoolean(false)
        val stops = ConcurrentLinkedDeque<() -> Unit>()
        val cleaned = AtomicBoolean(false)

        // Runs on normal exit, on errors and on SIGTERM/SIGINT (shutdown hook): stop player and RTSP
        // session (TEARDOWN frees the printer's slot), then Enable 0, then record the stop time.
        fun cleanup() {
            if (!cleaned.compareAndSet(false, true)) return
            while (true) {
                val stop = stops.pollLast() ?: break
                runCatching { stop() }
            }
            if (enableSent.get()) {
                client.send(SdcpClient.CMD_VIDEO_STREAM, buildJsonObject { put("Enable", 0) })
                Thread.sleep(300)
            }
            client.close()
            guard.release(recordStop = enableSent.get())
        }
        val hook = Thread(::cleanup)
        Runtime.getRuntime().addShutdownHook(hook)
        try {
            if (!gotAttributes.await(10, TimeUnit.SECONDS) || attributes.get() == null) {
                say("No device attributes received from the printer.")
                return 1
            }
            val attrs = attributes.get()!!

            CameraGuard.slotProblem(attrs.videoStreams, attrs.maxVideoStreams)?.let {
                say(it)
                return 3
            }

            enableSent.set(true)
            client.send(SdcpClient.CMD_VIDEO_STREAM, buildJsonObject { put("Enable", 1) })
            if (!gotReply.await(10, TimeUnit.SECONDS) || reply.get() == null) {
                say("No answer to the camera request (no retry).")
                return 1
            }
            val answer = reply.get()!!
            val url = findUrl(answer)
            if (url == null) {
                val ack = (answer["Ack"] as? JsonPrimitive)?.intOrNull ?: -1
                say("The printer refused the stream: ${CameraGuard.ackText(ack)} (no retry).")
                return 1
            }
            log.info("Camera stream: $url")
            if (statsSeconds != null) return RtpStats.run(url, statsSeconds) { stops.add(it) }
            return if (config.cameraMode == "direct" && feed == null) {
                direct(url, config) { stops.add(it) }
            } else {
                relay(url, config, feed) { stops.add(it) }
            }
        } finally {
            cleanup()
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
        }
    }

    /** The player opens the RTSP URL itself; it sends TEARDOWN when it gets SIGTERM. */
    private fun direct(
        url: String,
        config: Config,
        onStop: (() -> Unit) -> Unit,
    ): Int {
        val player = Players.command(config.cameraPlayer, "direct")
        if (player == null) {
            if (config.cameraPlayer != "none") log.warning("No video player found (mpv, ffplay, vlc). Open the URL above manually.")
            log.info("Press Enter to stop the stream.")
            readLine()
            return 0
        }
        log.info("Opening in ${player.first()} ... close the player to stop the stream.")
        val process = ProcessBuilder(player + url).inheritIO().start()
        onStop {
            if (!Players.stop(process)) {
                log.warning(
                    "The player had to be killed and could not end its RTSP session; the printer may keep the " +
                        "camera slot until it is restarted. Use camera.mode=relay to avoid this.",
                )
            }
        }
        return process.waitFor()
    }

    /** Unimiro receives RTP, repairs the H.264 stream and pipes it into the player. */
    private fun relay(
        url: String,
        config: Config,
        feed: CameraFeed?,
        onStop: (() -> Unit) -> Unit,
    ): Int {
        // In the tray (feed != null) mpv writes JPEG frames into a temp directory instead of opening a window.
        val frameDir =
            if (feed != null) {
                java.nio.file.Files
                    .createTempDirectory("unimiro-cam")
            } else {
                null
            }
        if (frameDir != null) onStop { frameDir.toFile().deleteRecursively() } // runs last: after mpv has stopped
        val player =
            if (frameDir != null) {
                Players.jpegCommand(frameDir).takeIf { Players.onPath("mpv") }
            } else {
                Players.command(config.cameraPlayer, "relay")
            }
        if (player == null) {
            val msg =
                if (frameDir != null) {
                    "mpv is needed to show the camera here."
                } else {
                    "No video player found (mpv, ffplay, vlc). Use camera.mode=direct and open the URL manually."
                }
            log.warning(msg)
            feed?.onMessage(msg)
            return 1
        }
        val rtsp = RtspSession(url)
        onStop(rtsp::teardown)
        rtsp.describe()
        val (rtp, rtcp) = RtspSession.openPortPair()
        onStop {
            rtp.close()
            rtcp.close()
        }
        val builder = ProcessBuilder(player)
        if (feed == null) {
            builder.redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT)
        } else {
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
        }
        val process = builder.start()
        onStop { Players.stop(process) }
        if (feed != null && frameDir != null) {
            thread(isDaemon = true, name = "camera-jpeg-reader") {
                runCatching { Players.watchJpegDir(frameDir, { process.isAlive && !feed.stopRequested.get() }, feed.onFrame) }
            }
        }
        val transport = rtsp.setup(rtp.localPort)
        rtsp.play()
        rtsp.punch(rtp, rtcp, transport)
        if (feed == null) log.info("Showing the camera in ${player.first()} ... close the player to stop the stream.")

        val running = AtomicBoolean(true)
        onStop { running.set(false) }
        thread(isDaemon = true, name = "rtsp-keepalive") {
            while (running.get()) {
                Thread.sleep(KEEPALIVE_MS)
                if (running.get()) {
                    runCatching { rtsp.keepAlive() }
                    rtsp.punch(rtp, rtcp, transport)
                }
            }
        }

        val gate = AnnexBGate(process.outputStream)
        val out = BufferedOutputStream(gate, 1 shl 16)
        val depacketizer = H264Depacketizer(out, onLoss = gate::resync)
        val buf = ByteArray(65536)
        val packet = DatagramPacket(buf, buf.size)
        var lastData = System.currentTimeMillis()
        try {
            while (running.get() && process.isAlive && feed?.stopRequested?.get() != true) {
                try {
                    rtp.receive(packet)
                } catch (_: SocketTimeoutException) {
                    if (System.currentTimeMillis() - lastData > NO_DATA_TIMEOUT_MS) {
                        val msg = "No video data from the printer for ${NO_DATA_TIMEOUT_MS / 1000} s, stopping (no retry)."
                        log.warning(msg)
                        feed?.onMessage(msg)
                        break
                    }
                    continue
                }
                lastData = System.currentTimeMillis()
                depacketizer.add(buf, packet.length)
                out.flush()
            }
        } catch (_: IOException) {
            // player closed its input (window closed) or the socket was closed during shutdown
        } finally {
            running.set(false)
            runCatching { out.close() }
        }
        log.info(
            "Stream stopped: ${depacketizer.packets} packets, ${depacketizer.lost} lost, ${gate.resyncs} held back after lost frames, ${gate.dropped} slices not shown.",
        )
        return if (process.waitFor(3, TimeUnit.SECONDS)) process.exitValue() else 0
    }
}
